# Copy-Paste Tool — AI Agent Context & SOP

## Project Overview
- **Application Repository**: `copy-paste-tool` (`/Users/codyuhi/dev/repos/copy-paste-tool`)
- **Deployment Repository**: `app-deployments` (`/Users/codyuhi/dev/repos/app-deployments/minipc/copy-paste-tool`)
- **Canonical Ingress Domain**: `https://copy-paste-tool.lan.codyuhi.online`
- **Container Registry**: Harbor (`harbor.minipc.local/apps/copy-paste-tool:<tag>`)
- **Origin Ticket**: COPY-2 (Build native Android client for copy-paste-tool using create-android-app skill)

## Architecture
- **Backend (`/backend`)**: Go, Chi router, pure-Go SQLite (`modernc.org/sqlite`, single connection WAL). DB at `/app/data/copypaste.db`.
  - `internal/auth`: bcrypt password hashing, JWT Bearer token generation and context extraction.
  - `internal/database`: SQLite initialization and schema migration for `users` and `user_data`.
  - `internal/handlers`: REST API endpoints for `/api/auth/register`, `/api/auth/login`, `/api/auth/me`, `/api/auth/logout`, `/api/data` (GET/PUT), `/api/lihim/data` (GET/PUT), `/api/usage` (PUT/DELETE), and `/healthz`.
  - `internal/history`: trash and earlier versions (`history` table) with a 7-day expiry.
  - `internal/lihim`: AES-256-GCM sealing for the lihim snippet set (`lihim_data` table, user id bound as AAD). Key from `LIHIM_KEY`; admins from `ADMIN_USERNAMES` (comma separated). Both come from Vault `secret/copy-paste-tool/lihim`. Without a key, or for non-admins, every `/api/lihim/*` request is a 404.
- **Web Frontend (`/app`)**: React SPA + Vite, Cedar design tokens in `index.css`, offline `localStorage` helper (`storage.js`) and REST sync client (`api.js`). Served by Go backend runner.
- **Android Client (`/android`)**: Native Kotlin + Jetpack Compose + Material 3 themed with Cedar (`cedar-design-system`), Room DB offline cache (`copypaste.db`), WorkManager background sync, OkHttp with Sablier cold-start wake handling, 1-tap copy to system clipboard with tactile haptic feedback, Quick Settings tile (`CopyPasteTileService`), home screen widget (`widget/`, Glance), Android Share Target (`ACTION_SEND`), and Galaxy Z Fold content-first adaptive layout (≥85% width to main content).

## Golden Rules
1. **Zero CGO**: only `modernc.org/sqlite`; builder image `golang:alpine`.
2. **Pure GitOps**: manifests live in `app-deployments/minipc/copy-paste-tool`; never use imperative `kubectl` mutations.
3. **Cedar Design Language**: Colors, typography, and radii come strictly from Cedar tokens. Custom in-app Light/Dark theme toggle persisted in DataStore. No Material You / dynamic color. No sparkle/AI icons.
4. **Foldable Content-First (Galaxy Z Fold 8 Ultra)**: Slim 72dp icon rail on wide screens (≥600dp), allocating ≥85% width to main snippet cards and fluid grids. Single pane with bottom navigation on compact screens (<600dp).
5. **Offline-First Resilience**: Room DB is the local source of truth. The app functions with zero network access and sends unsent edits to the homelab backend when connectivity is restored.
6. **One app, one icon**: All variants share `online.codyuhi.copypastetool` application ID. Always install using `install_apk.py`.

## Sync
- Sections and snippets have a stable `id`; favorites reference `snippetId`. Never identify a snippet by position or name.
- `user_data.revision` counts saves. Clients keep the last synced server state (the "base": `cpt_sync_base` in web `localStorage`, the `sync_state` table in Room) and have unsent edits when their local data differs from it.
- `PUT /api/data` takes the full library plus `baseRevision` and `base`, and returns the resulting library. When the server moved on, `internal/snippets.Merge` does a three-way merge. This is the only merge implementation; clients just apply the answer. An edit wins over a delete; conflicting edits to one snippet keep both ("conflict copy").
- A PUT without `baseRevision` (web before 2.2, Android before 1.2) gets a 409 and changes nothing.
- Android pulls when the app opens; the 30-minute worker only contacts the server when there are unsent edits. Web syncs on load, focus and reconnect.
- Lihim data has IDs but no revision or merge: the last save wins.

## Trash and version history
- The server records what a save removes (`snippets.Diff` in `library.commit`), so deletes and edits from any client are caught. Every write to a library must go through `library.commit`.
- Routes, under `/api` and `/api/lihim`: `GET`/`DELETE /trash`, `GET /snippets/{id}/versions`, `POST /history/{id}/restore`, `DELETE /history/{id}`.
- Items expire 7 days after the delete or edit (`history.Retention`). Expired items are never returned, and are purged at startup (the server may have been scaled to zero) and every hour. Tests set the clock with `handlers.WithClock`.
- Permanent deletion also overwrites the content in the database file (`secure_delete` plus a WAL checkpoint). Velero backups still hold it.
- Deleting a trashed snippet forever also deletes its earlier versions.
- Clients keep no copy of the trash. They send unsent edits before reading it and sync again after a restore. An Android phone without an account has no trash.

## Placeholders
- `{{name}}` asks for a value, `{{name=default}}` prefills it, `{{env=dev|prod}}` is a dropdown with the first choice selected, `{{date}}` (YYYY-MM-DD) and `{{time}}` (24-hour HH:MM) are filled in from the device's clock, `{{snippet:Name}}` inserts another snippet. A snippet with no fields copies without a prompt.
- There are two parsers: `app/src/utils/templates.js` and `domain/TemplateHelper.kt`. Both test suites run `testdata/template-cases.json`. Change all three together.
- A default or first choice wins over the last value used. Only plain `{{name}}` fields are prefilled from memory (`cpt_template_vars` on the web, `template_values` in DataStore).
- Snippets are found by exact name (the first match wins) within the current view, so lihim snippets can't be inserted from the regular view or the other way round.

## Android backup
- The sign-in token, username and user ID are in the `session` DataStore, which is left out of cloud backup (`data_extraction_rules.xml`). Keep secrets out of `settings`: that file is uploaded. `SessionMigration` moves the session of an app from before 1.5.1.

## Usage (Recent and Most used)
- Every copy is counted per snippet ID. Each device keeps its own running totals (`cpt_usage` on the web, the `usage` DataStore on Android) and sends them whole with `PUT /api/usage`, so a retry counts nothing twice. The server adds the devices up.
- Usage is sent only right after a library sync that contacted the server. A copy must never cause a request itself, because that would wake the backend.
- `DELETE /api/usage` clears all devices and raises the epoch. Uploads with an older epoch are ignored.
- Never put the Android usage state in the `settings` DataStore: that one is backed up, and two phones with the same device ID would overwrite each other's totals.
- Both lists join usage with the current library, so deleted snippets drop out and a restored one gets its count back.
- Search order is the same on both clients (`searchSections`): matches in a name first, then by copies, then by last copy.

## Android home screen widget
- It lists favorites by name only, because a home screen is seen by others. A tap copies in the background (`CopyAction`). Snippets with fields or errors open `SnippetPromptActivity`, a dialog without the rest of the app.
- It reads `CopyPasteRepository.storedSnippets` (Room). Never give it `favorites` or `sectionsWithButtons`: those switch to lihim while it is open.
- The row itself says "Copied". Don't use a toast: Android hides background toasts from apps without the notification permission.
- Redrawn when favorites, their text or the theme change (`FavoritesWidget.keepUpdated`). Widget copies count as usage and never contact the server.

## Lihim
- Admins open it by tapping the header title 5 times within 2.5s (web and Android); tap 5 times again or use Exit to leave.
- Copies in the lihim view are not counted, and the usage lists are hidden there.
- Values entered in a placeholder prompt and unfinished "Add Button" drafts are not stored in the lihim view either.
- The lihim view shows only lihim sections/favorites. Decrypted data lives in memory only: never `localStorage` (web) or Room (Android). The lihim trash and history are sealed the same way and follow the same rule. Android drops it in `onStop`; the web drops it on refresh, exit, or sign out.

## Android Client Notes
- Build & Lint: `cd android && ./gradlew lintDebug testDebugUnitTest assembleDebug`
- Release Build: `cd android && ./gradlew assembleRelease -PappVersionName=1.0.0`
- Releases are minified with R8, debug builds are not. Drive new API calls in a minified build on an emulator before releasing: R8 once removed a response class, which broke every call that returned it.
- Install: `python3 ~/dev/repos/skills/skills/create-android-app/scripts/install_apk.py copy-paste-tool 1.0.0` or `--apk android/app/build/outputs/apk/debug/app-debug.apk`
