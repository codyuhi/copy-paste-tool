package database

import (
	"database/sql"
	"fmt"
	"log"
	"os"
	"path/filepath"

	"github.com/codyuhi/copy-paste-tool/backend/internal/snippets"
	_ "modernc.org/sqlite"
)

// InitDB initializes SQLite with WAL mode and bootstraps schemas
func InitDB(dbPath string) (*sql.DB, error) {
	dir := filepath.Dir(dbPath)
	if err := os.MkdirAll(dir, 0755); err != nil {
		return nil, fmt.Errorf("failed to create database directory %s: %w", dir, err)
	}

	dsn := fmt.Sprintf("file:%s?_pragma=journal_mode(WAL)&_pragma=busy_timeout(5000)&_pragma=synchronous(NORMAL)&_pragma=foreign_keys(1)&_pragma=secure_delete(1)", dbPath)
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, fmt.Errorf("failed to open sqlite database: %w", err)
	}

	// Set connection pool limits for SQLite single-writer safety
	db.SetMaxOpenConns(1)
	db.SetMaxIdleConns(1)

	if err := db.Ping(); err != nil {
		return nil, fmt.Errorf("failed to ping sqlite database: %w", err)
	}

	if err := runMigrations(db); err != nil {
		return nil, fmt.Errorf("failed to run migrations: %w", err)
	}

	return db, nil
}

func runMigrations(db *sql.DB) error {
	schema := `
	CREATE TABLE IF NOT EXISTS users (
		id TEXT PRIMARY KEY,
		username TEXT COLLATE NOCASE UNIQUE NOT NULL,
		password_hash TEXT NOT NULL,
		created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
		updated_at DATETIME DEFAULT CURRENT_TIMESTAMP
	);

	CREATE INDEX IF NOT EXISTS idx_users_username ON users(username);

	CREATE TABLE IF NOT EXISTS user_data (
		user_id TEXT PRIMARY KEY,
		sections_json TEXT NOT NULL DEFAULT '[]',
		favorites_json TEXT NOT NULL DEFAULT '[]',
		updated_at DATETIME DEFAULT CURRENT_TIMESTAMP,
		FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
	);

	-- Lihim snippets: sections + favorites JSON sealed with AES-256-GCM.
	CREATE TABLE IF NOT EXISTS lihim_data (
		user_id TEXT PRIMARY KEY,
		sealed BLOB NOT NULL,
		updated_at DATETIME DEFAULT CURRENT_TIMESTAMP,
		FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
	);

	-- Trash and earlier versions. Times are Unix milliseconds. The payload of
	-- private (lihim) rows is sealed.
	CREATE TABLE IF NOT EXISTS history (
		id TEXT PRIMARY KEY,
		user_id TEXT NOT NULL,
		private INTEGER NOT NULL DEFAULT 0,
		payload BLOB NOT NULL,
		created_at INTEGER NOT NULL,
		expires_at INTEGER NOT NULL,
		FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
	);
	CREATE INDEX IF NOT EXISTS idx_history_user ON history(user_id, private, created_at);
	CREATE INDEX IF NOT EXISTS idx_history_expiry ON history(expires_at);

	-- How often each device copied each snippet. Times are Unix milliseconds.
	CREATE TABLE IF NOT EXISTS usage (
		user_id TEXT NOT NULL,
		device_id TEXT NOT NULL,
		snippet_id TEXT NOT NULL,
		count INTEGER NOT NULL,
		last_copied_at INTEGER NOT NULL,
		PRIMARY KEY (user_id, device_id, snippet_id),
		FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
	) WITHOUT ROWID;

	-- Counts how often a user cleared their usage.
	CREATE TABLE IF NOT EXISTS usage_epochs (
		user_id TEXT PRIMARY KEY,
		epoch INTEGER NOT NULL,
		FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
	);
	`

	_, err := db.Exec(schema)
	if err != nil {
		return err
	}

	if err := addRevisionColumn(db); err != nil {
		return err
	}
	if err := assignSnippetIDs(db); err != nil {
		return err
	}

	log.Println("Database migrations applied successfully")
	return nil
}

// addRevisionColumn adds user_data.revision, which counts saves so that stale
// clients can be detected.
func addRevisionColumn(db *sql.DB) error {
	var n int
	if err := db.QueryRow("SELECT COUNT(*) FROM pragma_table_info('user_data') WHERE name = 'revision'").Scan(&n); err != nil {
		return err
	}
	if n > 0 {
		return nil
	}
	_, err := db.Exec("ALTER TABLE user_data ADD COLUMN revision INTEGER NOT NULL DEFAULT 1")
	return err
}

// assignSnippetIDs gives stable IDs to data stored before they existed and links
// favorites to their snippet. It changes nothing once every row has been done.
func assignSnippetIDs(db *sql.DB) error {
	type row struct{ userID, sections, favorites string }
	rows, err := db.Query("SELECT user_id, sections_json, favorites_json FROM user_data")
	if err != nil {
		return err
	}
	var all []row
	for rows.Next() {
		var r row
		if err := rows.Scan(&r.userID, &r.sections, &r.favorites); err != nil {
			_ = rows.Close()
			return err
		}
		all = append(all, r)
	}
	if err := rows.Close(); err != nil {
		return err
	}
	if err := rows.Err(); err != nil {
		return err
	}

	for _, r := range all {
		before, err := snippets.Decode(r.sections, r.favorites)
		if err != nil {
			log.Printf("migration: user %s has unreadable data, left untouched: %v", r.userID, err)
			continue
		}
		after := snippets.Normalize(before)
		sections, favorites, err := snippets.Encode(after)
		if err != nil {
			return err
		}
		if sections == r.sections && favorites == r.favorites {
			continue
		}
		if _, err := db.Exec("UPDATE user_data SET sections_json = ?, favorites_json = ? WHERE user_id = ?", sections, favorites, r.userID); err != nil {
			return err
		}
		log.Printf("migration: assigned snippet IDs for user %s (sections %d -> %d, snippets %d -> %d, favorites %d -> %d)",
			r.userID, len(before.Sections), len(after.Sections), before.SnippetCount(), after.SnippetCount(), len(before.Favorites), len(after.Favorites))
	}
	return nil
}
