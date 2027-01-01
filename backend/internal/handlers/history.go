package handlers

import (
	"database/sql"
	"log"
	"net/http"
	"time"

	"github.com/codyuhi/copy-paste-tool/backend/internal/auth"
	"github.com/codyuhi/copy-paste-tool/backend/internal/history"
	"github.com/codyuhi/copy-paste-tool/backend/internal/models"
	"github.com/codyuhi/copy-paste-tool/backend/internal/snippets"
	"github.com/go-chi/chi/v5"
)

// library is where one of a user's snippet sets is stored. Saving records what the
// change removes, so every route into a library fills the trash.
type library struct {
	load func(q querier, userID string) (d snippets.Data, revision int64, updatedAt time.Time, err error)
	save func(tx *sql.Tx, userID string, d snippets.Data, revision int64, now time.Time) error
	log  func(userID string) history.Log
}

func (h *Handler) regularLibrary() library {
	return library{
		load: loadUserData,
		save: saveUserData,
		log:  func(userID string) history.Log { return history.Log{UserID: userID} },
	}
}

// commit stores after if it differs from before, and remembers what was removed.
func (l library) commit(tx *sql.Tx, userID string, before, after snippets.Data, revision int64, updatedAt, now time.Time) (int64, time.Time, error) {
	if revision != 0 && after.Equal(before) {
		return revision, updatedAt, nil
	}
	if err := l.log(userID).Add(tx, now, snippets.Diff(before, after)); err != nil {
		return 0, now, err
	}
	revision++
	return revision, now, l.save(tx, userID, after, revision, now)
}

func (h *Handler) historyRoutes(r chi.Router, lib func() library) {
	with := func(f func(http.ResponseWriter, *http.Request, library, string)) http.HandlerFunc {
		return func(w http.ResponseWriter, r *http.Request) {
			user, err := auth.GetUserFromContext(r.Context())
			if err != nil {
				respondError(w, http.StatusUnauthorized, "Unauthorized")
				return
			}
			w.Header().Set("Cache-Control", "no-store")
			f(w, r, lib(), user.ID)
		}
	}
	r.Get("/trash", with(h.listTrash))
	r.Delete("/trash", with(h.emptyTrash))
	r.Get("/snippets/{snippetID}/versions", with(h.listVersions))
	r.Post("/history/{id}/restore", with(h.restore))
	r.Delete("/history/{id}", with(h.deleteForever))
}

// historyItem is an entry as clients see it.
type historyItem struct {
	ID          string              `json:"id"`
	Kind        string              `json:"kind"`
	SectionName string              `json:"sectionName"`
	Snippets    []models.CopyButton `json:"snippets"`
	CreatedAt   time.Time           `json:"createdAt"`
	ExpiresAt   time.Time           `json:"expiresAt"`
}

func (h *Handler) respondEntries(w http.ResponseWriter, lib library, userID string, keep func(history.Entry) bool) {
	entries, err := lib.log(userID).List(h.db, h.now())
	if err != nil {
		historyError(w, "list", err)
		return
	}
	items := []historyItem{}
	for _, e := range entries {
		if keep(e) {
			items = append(items, historyItem{e.ID, e.Kind, e.SectionName, e.Snippets, e.CreatedAt, e.ExpiresAt})
		}
	}
	respondJSON(w, http.StatusOK, map[string]any{"items": items})
}

func (h *Handler) listTrash(w http.ResponseWriter, _ *http.Request, lib library, userID string) {
	h.respondEntries(w, lib, userID, func(e history.Entry) bool { return e.Kind != snippets.KindVersion })
}

func (h *Handler) listVersions(w http.ResponseWriter, r *http.Request, lib library, userID string) {
	id := chi.URLParam(r, "snippetID")
	h.respondEntries(w, lib, userID, func(e history.Entry) bool {
		return e.Kind == snippets.KindVersion && e.Snippets[0].ID == id
	})
}

// restore puts an item back. The content it replaces becomes an earlier version.
func (h *Handler) restore(w http.ResponseWriter, r *http.Request, lib library, userID string) {
	h.changeHistory(w, "restore", lib, userID, func(tx *sql.Tx, now time.Time, entries []history.Entry) (int, error) {
		e, ok := findEntry(entries, chi.URLParam(r, "id"))
		if !ok {
			return http.StatusNotFound, nil
		}
		before, revision, updatedAt, err := lib.load(tx, userID)
		if err != nil {
			return 0, err
		}
		after, ok := snippets.Restore(before, e.Removed)
		if !ok {
			return http.StatusConflict, nil
		}
		if _, _, err := lib.commit(tx, userID, before, after, revision, updatedAt, now); err != nil {
			return 0, err
		}
		return http.StatusOK, lib.log(userID).Delete(tx, e.ID)
	})
}

// deleteForever removes an item. Earlier versions of a trashed snippet go with it.
func (h *Handler) deleteForever(w http.ResponseWriter, r *http.Request, lib library, userID string) {
	h.changeHistory(w, "delete", lib, userID, func(tx *sql.Tx, _ time.Time, entries []history.Entry) (int, error) {
		e, ok := findEntry(entries, chi.URLParam(r, "id"))
		if !ok {
			return http.StatusNotFound, nil
		}
		return http.StatusOK, h.deleteEntries(tx, lib, userID, entries, func(x history.Entry) bool { return x.ID == e.ID })
	})
}

// emptyTrash removes everything in the trash. Versions of snippets that are still in
// the library stay.
func (h *Handler) emptyTrash(w http.ResponseWriter, _ *http.Request, lib library, userID string) {
	h.changeHistory(w, "empty", lib, userID, func(tx *sql.Tx, _ time.Time, entries []history.Entry) (int, error) {
		return http.StatusOK, h.deleteEntries(tx, lib, userID, entries, func(x history.Entry) bool { return x.Kind != snippets.KindVersion })
	})
}

// deleteEntries deletes the matching entries, and the versions of every snippet that
// is then neither in the library nor in the trash.
func (h *Handler) deleteEntries(tx *sql.Tx, lib library, userID string, entries []history.Entry, match func(history.Entry) bool) error {
	current, _, _, err := lib.load(tx, userID)
	if err != nil {
		return err
	}
	var ids []string
	gone := map[string]bool{}
	for _, e := range entries {
		if match(e) {
			ids = append(ids, e.ID)
			for _, s := range e.Snippets {
				gone[s.ID] = e.Kind != snippets.KindVersion && !current.Has(s.ID)
			}
		}
	}
	for _, e := range entries {
		if e.Kind != snippets.KindVersion && !match(e) {
			for _, s := range e.Snippets {
				gone[s.ID] = false
			}
		}
	}
	for _, e := range entries {
		if e.Kind == snippets.KindVersion && gone[e.Snippets[0].ID] && !match(e) {
			ids = append(ids, e.ID)
		}
	}
	return lib.log(userID).Delete(tx, ids...)
}

func findEntry(entries []history.Entry, id string) (history.Entry, bool) {
	for _, e := range entries {
		if e.ID == id {
			return e, true
		}
	}
	return history.Entry{}, false
}

// changeHistory runs f in a transaction and commits when it returns 200.
func (h *Handler) changeHistory(w http.ResponseWriter, action string, lib library, userID string, f func(*sql.Tx, time.Time, []history.Entry) (int, error)) {
	tx, err := h.db.Begin()
	if err != nil {
		historyError(w, action, err)
		return
	}
	defer func() { _ = tx.Rollback() }()
	now := h.now()
	entries, err := lib.log(userID).List(tx, now)
	if err != nil {
		historyError(w, action, err)
		return
	}
	status, err := f(tx, now, entries)
	if err != nil {
		historyError(w, action, err)
		return
	}
	switch status {
	case http.StatusNotFound:
		respondError(w, status, "This item has expired or was already removed")
		return
	case http.StatusConflict:
		respondError(w, status, "Restore the deleted snippet first")
		return
	}
	if err := tx.Commit(); err != nil {
		historyError(w, action, err)
		return
	}
	h.scrubWAL()
	respondJSON(w, http.StatusOK, map[string]any{"success": true})
}

func historyError(w http.ResponseWriter, action string, err error) {
	log.Printf("history: %s failed: %v", action, err)
	respondError(w, http.StatusInternalServerError, "Something went wrong. Nothing was changed.")
}

// PurgeExpired permanently deletes expired items. It runs at startup, because the
// server may have been scaled to zero when they expired, and then periodically.
func (h *Handler) PurgeExpired() {
	n, err := history.Purge(h.db, h.now())
	if err != nil {
		log.Printf("history: purge failed: %v", err)
		return
	}
	if n > 0 {
		log.Printf("history: permanently deleted %d expired item(s)", n)
		h.scrubWAL()
	}
}

// scrubWAL moves the write-ahead log into the database and empties it, so deleted
// content does not linger there. secure_delete overwrites it in the database itself.
func (h *Handler) scrubWAL() {
	if _, err := h.db.Exec("PRAGMA wal_checkpoint(TRUNCATE)"); err != nil {
		log.Printf("history: checkpoint failed: %v", err)
	}
}
