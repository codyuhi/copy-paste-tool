package handlers_test

import (
	"bytes"
	"database/sql"
	"encoding/json"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/codyuhi/copy-paste-tool/backend/internal/database"
	"github.com/codyuhi/copy-paste-tool/backend/internal/handlers"
	"github.com/codyuhi/copy-paste-tool/backend/internal/lihim"
	"github.com/codyuhi/copy-paste-tool/backend/internal/models"
	"github.com/go-chi/chi/v5"
)

type item struct {
	ID, Kind, SectionName string
	Snippets              []models.CopyButton
	CreatedAt, ExpiresAt  time.Time
}

// historyApp is a server with a fake clock, a signed-in admin and one of the
// admin's two libraries.
type historyApp struct {
	t      *testing.T
	r      http.Handler
	h      *handlers.Handler
	db     *sql.DB
	dbPath string
	now    time.Time
	token  string
	prefix string
}

func newHistoryApp(t *testing.T, prefix string) *historyApp {
	t.Helper()
	a := &historyApp{t: t, prefix: prefix, now: time.Date(2027, 1, 1, 12, 0, 0, 0, time.UTC), dbPath: filepath.Join(t.TempDir(), "test.db")}
	db, err := database.InitDB(a.dbPath)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = db.Close() })
	k, err := lihim.NewKeyring(bytes.Repeat([]byte{3}, 32))
	if err != nil {
		t.Fatal(err)
	}
	a.db = db
	a.h = handlers.NewHandler(db, handlers.WithAdmins("boss"), handlers.WithLihim(k), handlers.WithClock(func() time.Time { return a.now }))
	r := chi.NewRouter()
	r.Mount("/api", a.h.Routes())
	a.r = r
	a.token = register(t, r, "boss").Token
	return a
}

func (a *historyApp) call(method, path string, want int) []byte {
	a.t.Helper()
	rec := doJSON(a.t, a.r, method, a.prefix+path, a.token, nil)
	if rec.Code != want {
		a.t.Fatalf("%s %s: got %d, want %d: %s", method, path, rec.Code, want, rec.Body)
	}
	return rec.Body.Bytes()
}

func (a *historyApp) items(path string) []item {
	a.t.Helper()
	var res struct{ Items []item }
	if err := json.Unmarshal(a.call("GET", path, 200), &res); err != nil {
		a.t.Fatal(err)
	}
	return res.Items
}

func (a *historyApp) data() models.UserDataPayload {
	a.t.Helper()
	var d models.UserDataPayload
	if err := json.Unmarshal(a.call("GET", "/data", 200), &d); err != nil {
		a.t.Fatal(err)
	}
	return d
}

// save replaces the library, written as "Section: name=value name=value*" lines
// (* = favorite). Names double as IDs.
func (a *historyApp) save(lines ...string) {
	a.t.Helper()
	cur := a.data()
	body := map[string]any{"baseRevision": cur.Revision, "base": map[string]any{"sections": cur.Sections, "favorites": cur.Favorites}}
	sections, favorites := []models.CopySection{}, []models.FavoriteButton{}
	for _, l := range lines {
		name, rest, _ := strings.Cut(l, ":")
		s := models.CopySection{ID: name, SectionName: name, SectionButtons: []models.CopyButton{}}
		for _, f := range strings.Fields(rest) {
			n, v, _ := strings.Cut(f, "=")
			if strings.HasSuffix(v, "*") {
				v = strings.TrimSuffix(v, "*")
				favorites = append(favorites, models.FavoriteButton{SnippetID: n})
			}
			s.SectionButtons = append(s.SectionButtons, models.CopyButton{ID: n, ButtonName: n, PasteValue: v})
		}
		sections = append(sections, s)
	}
	body["sections"], body["favorites"] = sections, favorites
	if rec := doJSON(a.t, a.r, "PUT", a.prefix+"/data", a.token, body); rec.Code != 200 {
		a.t.Fatalf("save: %d %s", rec.Code, rec.Body)
	}
}

func (a *historyApp) expect(want string) {
	a.t.Helper()
	d := a.data()
	fav := map[string]bool{}
	for _, f := range d.Favorites {
		fav[f.SnippetID] = true
	}
	var out []string
	for _, s := range d.Sections {
		line := s.SectionName + ":"
		for _, b := range s.SectionButtons {
			line += " " + b.ButtonName + "=" + b.PasteValue
			if fav[b.ID] {
				line += "*"
			}
		}
		out = append(out, line)
	}
	if got := strings.Join(out, " | "); got != want {
		a.t.Fatalf("library:\n got %s\nwant %s", got, want)
	}
}

func (a *historyApp) rows() (n int) {
	_ = a.db.QueryRow("SELECT COUNT(*) FROM history").Scan(&n)
	return n
}

// Both libraries have the same trash and history behavior.
func eachLibrary(t *testing.T, f func(*testing.T, *historyApp)) {
	for name, prefix := range map[string]string{"regular": "/api", "lihim": "/api/lihim"} {
		t.Run(name, func(t *testing.T) { f(t, newHistoryApp(t, prefix)) })
	}
}

func TestDeletedSnippetCanBeRestored(t *testing.T) {
	eachLibrary(t, func(t *testing.T, a *historyApp) {
		a.save("A: a=1 b=2* c=3")
		a.save("A: a=1 c=3")
		trash := a.items("/trash")
		if len(trash) != 1 || trash[0].Kind != "snippet" || trash[0].SectionName != "A" || trash[0].Snippets[0].PasteValue != "2" {
			t.Fatalf("trash: %+v", trash)
		}
		if got := trash[0].ExpiresAt.Sub(a.now); got != 7*24*time.Hour {
			t.Fatalf("expires after %v", got)
		}
		revision := a.data().Revision
		a.call("POST", "/history/"+trash[0].ID+"/restore", 200)
		a.expect("A: a=1 b=2* c=3")
		if a.prefix == "/api" && a.data().Revision != revision+1 {
			t.Fatal("restore must bump the revision so other devices pick it up")
		}
		if got := a.items("/trash"); len(got) != 0 {
			t.Fatalf("still in trash: %+v", got)
		}
	})
}

func TestRestoreRecreatesSection(t *testing.T) {
	eachLibrary(t, func(t *testing.T, a *historyApp) {
		a.save("A: a=1 b=2", "B: c=3")
		a.save("A: b=2", "B: c=3") // trash a
		a.save("B: c=3")           // trash section A with b
		trash := a.items("/trash")
		if len(trash) != 2 || trash[0].Kind != "section" {
			t.Fatalf("trash: %+v", trash)
		}
		a.call("POST", "/history/"+trash[1].ID+"/restore", 200)
		a.expect("B: c=3 | A: a=1")
		a.call("POST", "/history/"+trash[0].ID+"/restore", 200)
		a.expect("B: c=3 | A: a=1 b=2")
	})
}

func TestClearAllGoesToTrash(t *testing.T) {
	eachLibrary(t, func(t *testing.T, a *historyApp) {
		a.save("A: a=1", "B: b=2*")
		a.save()
		trash := a.items("/trash")
		if len(trash) != 2 {
			t.Fatalf("trash: %+v", trash)
		}
		for _, e := range trash {
			a.call("POST", "/history/"+e.ID+"/restore", 200)
		}
		a.expect("A: a=1 | B: b=2*")
	})
}

func TestVersions(t *testing.T) {
	eachLibrary(t, func(t *testing.T, a *historyApp) {
		a.save("A: a=1 b=x")
		a.save("A: a=2 b=x")
		a.save("B:", "A: b=x a=3") // also reordered: only the edit counts
		v := a.items("/snippets/a/versions")
		if len(v) != 2 || v[0].Snippets[0].PasteValue != "2" || v[1].Snippets[0].PasteValue != "1" {
			t.Fatalf("versions: %+v", v)
		}
		if len(a.items("/snippets/b/versions")) != 0 || len(a.items("/trash")) != 0 {
			t.Fatal("unchanged snippets must have no versions, and versions do not belong in the trash")
		}
		a.call("POST", "/history/"+v[1].ID+"/restore", 200)
		a.expect("B: | A: b=x a=1")
		// The replaced content is itself kept.
		if v := a.items("/snippets/a/versions"); len(v) != 2 || v[0].Snippets[0].PasteValue != "3" {
			t.Fatalf("versions after restore: %+v", v)
		}
	})
}

func TestPermanentDelete(t *testing.T) {
	eachLibrary(t, func(t *testing.T, a *historyApp) {
		a.save("A: a=old b=2 c=3")
		a.save("A: a=1 b=new c=3")
		a.save("A: b=new")
		trash := a.items("/trash")
		var id string
		for _, e := range trash {
			if e.Snippets[0].ID == "a" {
				id = e.ID
			}
		}
		a.call("DELETE", "/history/"+id, 200)
		if len(a.items("/trash")) != 1 || len(a.items("/snippets/a/versions")) != 0 {
			t.Fatal("the item and its versions must be gone")
		}
		a.call("POST", "/history/"+id+"/restore", 404)
		a.call("DELETE", "/trash", 200)
		if len(a.items("/trash")) != 0 || len(a.items("/snippets/b/versions")) != 1 {
			t.Fatal("emptying the trash must keep versions of snippets still in use")
		}
		a.expect("A: b=new")
	})
}

func TestExpiryAfterOneWeek(t *testing.T) {
	eachLibrary(t, func(t *testing.T, a *historyApp) {
		a.save("A: a=1 b=2")
		a.save("A: a=changed")
		id := a.items("/trash")[0].ID

		a.now = a.now.Add(7*24*time.Hour - time.Second)
		a.h.PurgeExpired()
		if len(a.items("/trash")) != 1 || len(a.items("/snippets/a/versions")) != 1 {
			t.Fatal("expired too early")
		}

		// Expired but not purged yet, as after the server slept through the deadline.
		a.now = a.now.Add(time.Second)
		if len(a.items("/trash")) != 0 || len(a.items("/snippets/a/versions")) != 0 {
			t.Fatal("expired items must not be returned")
		}
		a.call("POST", "/history/"+id+"/restore", 404)
		if a.rows() != 2 {
			t.Fatalf("rows before purge: %d", a.rows())
		}
		a.h.PurgeExpired()
		if a.rows() != 0 {
			t.Fatal("purge left expired rows")
		}
		a.expect("A: a=changed")
	})
}

func (a *historyApp) onDisk(s string) bool {
	for _, suffix := range []string{"", "-wal"} {
		b, err := os.ReadFile(a.dbPath + suffix)
		if err == nil && bytes.Contains(b, []byte(s)) {
			return true
		}
	}
	return false
}

func TestPermanentlyDeletedContentLeavesTheDatabaseFile(t *testing.T) {
	const secret = "correct-horse-battery"
	for name, remove := range map[string]func(a *historyApp){
		"manual": func(a *historyApp) { a.call("DELETE", "/trash", 200) },
		"expiry": func(a *historyApp) { a.now = a.now.Add(8 * 24 * time.Hour); a.h.PurgeExpired() },
	} {
		t.Run(name, func(t *testing.T) {
			a := newHistoryApp(t, "/api")
			a.save("A: a=" + secret)
			a.save("A:")
			if !a.onDisk(secret) {
				t.Fatal("trashed content should be stored")
			}
			remove(a)
			if a.onDisk(secret) {
				t.Fatal("content is still in the database file")
			}
		})
	}
}

func TestLihimHistoryIsSealedAndSeparate(t *testing.T) {
	const secret = "correct-horse-battery"
	a := newHistoryApp(t, "/api/lihim")
	a.save("Hidden: a=" + secret)
	a.save("Hidden: a=2" + secret)
	a.save()
	if len(a.items("/trash")) != 1 {
		t.Fatal("lihim trash is empty")
	}
	if a.onDisk(secret) || a.onDisk("Hidden") {
		t.Fatal("lihim content is readable on disk")
	}
	id := a.items("/trash")[0].ID
	a.prefix = "/api"
	if len(a.items("/trash")) != 0 || len(a.items("/snippets/a/versions")) != 0 {
		t.Fatal("lihim items show in the regular view")
	}
	a.call("POST", "/history/"+id+"/restore", 404)
	a.call("DELETE", "/history/"+id, 404)
	a.call("DELETE", "/trash", 200)

	a.prefix = "/api/lihim"
	if len(a.items("/trash")) != 1 {
		t.Fatal("emptying the regular trash touched lihim")
	}
	a.token = register(t, a.r, "someone").Token
	for _, c := range []string{"GET /trash", "DELETE /trash", "GET /snippets/a/versions", "POST /history/" + id + "/restore", "DELETE /history/" + id} {
		method, path, _ := strings.Cut(c, " ")
		a.call(method, path, 404)
	}
}

func TestHistoryBelongsToOneUser(t *testing.T) {
	a := newHistoryApp(t, "/api")
	a.save("A: a=1")
	a.save()
	id := a.items("/trash")[0].ID
	owner := a.token
	a.token = register(t, a.r, "someone").Token
	if len(a.items("/trash")) != 0 {
		t.Fatal("another user's trash is visible")
	}
	a.call("POST", "/history/"+id+"/restore", 404)
	a.call("DELETE", "/history/"+id, 404)
	a.call("DELETE", "/trash", 200)
	a.token = owner
	if len(a.items("/trash")) != 1 {
		t.Fatal("another user removed it")
	}
	a.token = ""
	a.call("GET", "/trash", 401)
}

func TestLihimSaveWithoutIDsIsNotADelete(t *testing.T) {
	a := newHistoryApp(t, "/api/lihim")
	a.save("A: a=1 b=2")
	body := `{"sections":[{"sectionName":"A","sectionButtons":[{"buttonName":"a","pasteValue":"1"},{"buttonName":"b","pasteValue":"2"}]}],"favorites":[]}`
	if rec := doJSON(t, a.r, "PUT", "/api/lihim/data", a.token, json.RawMessage(body)); rec.Code != 200 {
		t.Fatal(rec.Code)
	}
	if got := a.items("/trash"); len(got) != 0 {
		t.Fatalf("trash: %+v", got)
	}
}

// An edit on another device wins over a delete. Restoring then keeps both.
func TestRestoreNextToAnEditedSurvivor(t *testing.T) {
	a := newHistoryApp(t, "/api")
	a.save("A: a=1")
	base := a.data()
	a.save("A:")
	edited := `{"baseRevision":%d,"base":{"sections":%s,"favorites":[]},"sections":[{"id":"A","sectionName":"A","sectionButtons":[{"id":"a","buttonName":"a","pasteValue":"2"}]}],"favorites":[]}`
	s, _ := json.Marshal(base.Sections)
	if code, _ := putData(t, a.r, a.token, fmt.Sprintf(edited, base.Revision, s)); code != 200 {
		t.Fatal(code)
	}
	a.expect("A: a=2")
	a.call("POST", "/history/"+a.items("/trash")[0].ID+"/restore", 200)
	a.expect("A: a=1 a=2")
}
