// Package history stores deleted items and earlier versions of snippets for a
// limited time. Only the owner and the timestamps are stored in the clear when the
// content is sealed.
package history

import (
	"database/sql"
	"encoding/json"
	"fmt"
	"time"

	"github.com/codyuhi/copy-paste-tool/backend/internal/snippets"
	"github.com/google/uuid"
)

// Retention is how long an item can be restored.
const Retention = 7 * 24 * time.Hour

// Sealer encrypts the content of private items. *lihim.Keyring implements it.
type Sealer interface {
	Seal(id string, plaintext []byte) ([]byte, error)
	Open(id string, sealed []byte) ([]byte, error)
}

// Entry is one stored item.
type Entry struct {
	ID        string
	CreatedAt time.Time
	ExpiresAt time.Time
	snippets.Removed
}

// Log is the history of one of a user's libraries. A non-nil Sealer selects the
// private library.
type Log struct {
	UserID string
	Sealer Sealer
}

// DB is satisfied by *sql.DB and *sql.Tx.
type DB interface {
	Exec(query string, args ...any) (sql.Result, error)
	Query(query string, args ...any) (*sql.Rows, error)
}

func (l Log) sealID(entryID string) string { return l.UserID + "|history|" + entryID }

// Add stores items that were removed at now.
func (l Log) Add(db DB, now time.Time, items []snippets.Removed) error {
	for _, item := range items {
		id := uuid.NewString()
		payload, err := json.Marshal(item)
		if err != nil {
			return err
		}
		if l.Sealer != nil {
			if payload, err = l.Sealer.Seal(l.sealID(id), payload); err != nil {
				return err
			}
		}
		_, err = db.Exec("INSERT INTO history (id, user_id, private, payload, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?)",
			id, l.UserID, l.Sealer != nil, payload, now.UnixMilli(), now.Add(Retention).UnixMilli())
		if err != nil {
			return err
		}
	}
	return nil
}

// List returns the items that have not expired, newest first.
func (l Log) List(db DB, now time.Time) ([]Entry, error) {
	rows, err := db.Query(`SELECT id, payload, created_at, expires_at FROM history
		WHERE user_id = ? AND private = ? AND expires_at > ? ORDER BY created_at DESC, rowid DESC`,
		l.UserID, l.Sealer != nil, now.UnixMilli())
	if err != nil {
		return nil, err
	}
	defer func() { _ = rows.Close() }()
	entries := []Entry{}
	for rows.Next() {
		var e Entry
		var payload []byte
		var created, expires int64
		if err := rows.Scan(&e.ID, &payload, &created, &expires); err != nil {
			return nil, err
		}
		if l.Sealer != nil {
			if payload, err = l.Sealer.Open(l.sealID(e.ID), payload); err != nil {
				return nil, fmt.Errorf("history entry %s: %w", e.ID, err)
			}
		}
		if err := json.Unmarshal(payload, &e.Removed); err != nil {
			return nil, fmt.Errorf("history entry %s: %w", e.ID, err)
		}
		e.CreatedAt, e.ExpiresAt = time.UnixMilli(created).UTC(), time.UnixMilli(expires).UTC()
		entries = append(entries, e)
	}
	return entries, rows.Err()
}

// Delete permanently removes entries.
func (l Log) Delete(db DB, ids ...string) error {
	for _, id := range ids {
		if _, err := db.Exec("DELETE FROM history WHERE id = ? AND user_id = ? AND private = ?", id, l.UserID, l.Sealer != nil); err != nil {
			return err
		}
	}
	return nil
}

// Purge permanently removes everything that has expired, for all users.
func Purge(db DB, now time.Time) (int64, error) {
	res, err := db.Exec("DELETE FROM history WHERE expires_at <= ?", now.UnixMilli())
	if err != nil {
		return 0, err
	}
	return res.RowsAffected()
}
