package database

import (
	"database/sql"
	"path/filepath"
	"strings"
	"testing"
)

// The schema and data as version 2.1.x left them.
const legacyDB = `
CREATE TABLE users (id TEXT PRIMARY KEY, username TEXT COLLATE NOCASE UNIQUE NOT NULL, password_hash TEXT NOT NULL,
	created_at DATETIME DEFAULT CURRENT_TIMESTAMP, updated_at DATETIME DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE user_data (user_id TEXT PRIMARY KEY, sections_json TEXT NOT NULL DEFAULT '[]', favorites_json TEXT NOT NULL DEFAULT '[]',
	updated_at DATETIME DEFAULT CURRENT_TIMESTAMP, FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE);
INSERT INTO users (id, username, password_hash) VALUES ('u1', 'one', 'x'), ('u2', 'two', 'x');
INSERT INTO user_data (user_id, sections_json, favorites_json) VALUES
	('u1', '[{"sectionName":"A","sectionButtons":[{"buttonName":"a","pasteValue":"1"},{"buttonName":"b","pasteValue":"2"}]},{"sectionName":"Empty","sectionButtons":null}]',
	 '[{"buttonName":"b","pasteValue":"2","sectionId":0,"buttonId":0}]'),
	('u2', 'not json', '[]');`

func TestMigratesLegacyData(t *testing.T) {
	path := filepath.Join(t.TempDir(), "legacy.db")
	old, err := sql.Open("sqlite", "file:"+path)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := old.Exec(legacyDB); err != nil {
		t.Fatal(err)
	}
	_ = old.Close()

	read := func(db *sql.DB, user string) (sections, favorites string, revision int) {
		t.Helper()
		if err := db.QueryRow("SELECT sections_json, favorites_json, revision FROM user_data WHERE user_id = ?", user).Scan(&sections, &favorites, &revision); err != nil {
			t.Fatal(err)
		}
		return
	}

	db, err := InitDB(path)
	if err != nil {
		t.Fatal(err)
	}
	s, f, rev := read(db, "u1")
	if strings.Count(s, `"id":`) != 4 || !strings.Contains(s, `"pasteValue":"1"`) || !strings.Contains(s, "Empty") || rev != 1 {
		t.Fatalf("sections not migrated: rev=%d %s", rev, s)
	}
	if !strings.Contains(f, `"snippetId":`) || !strings.Contains(f, `"buttonId":1`) {
		t.Fatalf("favorite not linked to its snippet: %s", f)
	}
	if bad, _, _ := read(db, "u2"); bad != "not json" {
		t.Fatalf("unreadable data was changed: %s", bad)
	}
	_ = db.Close()

	// Restarting changes nothing.
	db, err = InitDB(path)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	if s2, f2, _ := read(db, "u1"); s2 != s || f2 != f {
		t.Fatal("second migration changed the data")
	}
}
