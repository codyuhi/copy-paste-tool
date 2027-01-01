package handlers_test

import (
	"encoding/json"
	"net/http"
	"strings"
	"testing"

	"github.com/codyuhi/copy-paste-tool/backend/internal/models"
)

// Payload exactly as the 2.1.x Android app uploads it every 30 minutes: its own
// full copy, no revision.
const legacyPhoneUpload = `{"sections":[{"sectionName":"Links","sectionButtons":[{"buttonName":"Blog","pasteValue":"old"}]}],"favorites":[],"updatedAt":null}`

// COPY-7: a stale phone upload must not replace a newer web edit.
func TestStaleLegacyUploadCannotOverwriteWebEdit(t *testing.T) {
	r, _ := setupLihimApp(t, false)
	u := register(t, r, "sync_user")

	web := json.RawMessage(`{"baseRevision":1,"sections":[{"sectionName":"Links","sectionButtons":[{"buttonName":"Blog","pasteValue":"new from web"}]}],"favorites":[]}`)
	if rec := doJSON(t, r, "PUT", "/api/data", u.Token, web); rec.Code != http.StatusOK {
		t.Fatalf("web save: %d %s", rec.Code, rec.Body.String())
	}

	rec := doJSON(t, r, "PUT", "/api/data", u.Token, json.RawMessage(legacyPhoneUpload))
	t.Logf("legacy upload returned %d", rec.Code)

	var got models.UserDataPayload
	rec = doJSON(t, r, "GET", "/api/data", u.Token, nil)
	_ = json.Unmarshal(rec.Body.Bytes(), &got)
	if !strings.Contains(rec.Body.String(), "new from web") {
		t.Fatalf("web edit was overwritten by the stale phone copy: %s", rec.Body.String())
	}
}

func putData(t *testing.T, r http.Handler, token string, body string) (int, models.UserDataPayload) {
	t.Helper()
	rec := doJSON(t, r, "PUT", "/api/data", token, json.RawMessage(body))
	var got models.UserDataPayload
	_ = json.Unmarshal(rec.Body.Bytes(), &got)
	return rec.Code, got
}

func TestTwoDevicesMerge(t *testing.T) {
	r, _ := setupLihimApp(t, false)
	u := register(t, r, "sync_user")

	const base = `"sections":[{"id":"s","sectionName":"S","sectionButtons":[{"id":"a","buttonName":"a","pasteValue":"1"},{"id":"b","buttonName":"b","pasteValue":"2"}]}],"favorites":[]`
	code, first := putData(t, r, u.Token, `{"baseRevision":1,`+base+`}`)
	if code != http.StatusOK || first.Revision != 2 {
		t.Fatalf("first save: %d rev %d", code, first.Revision)
	}
	// The same save again is not a new revision.
	if _, again := putData(t, r, u.Token, `{"baseRevision":2,`+base+`}`); again.Revision != 2 {
		t.Fatalf("unchanged save bumped the revision to %d", again.Revision)
	}

	web := strings.Replace(base, `"pasteValue":"1"`, `"pasteValue":"web"`, 1)
	if code, got := putData(t, r, u.Token, `{"baseRevision":2,`+web+`}`); code != http.StatusOK || got.Revision != 3 {
		t.Fatalf("web save: %d rev %d", code, got.Revision)
	}

	phone := strings.Replace(base, `"pasteValue":"2"`, `"pasteValue":"phone"`, 1)
	code, got := putData(t, r, u.Token, `{"baseRevision":2,"base":{`+base+`},`+phone+`}`)
	if code != http.StatusOK || got.Revision != 4 {
		t.Fatalf("phone save: %d rev %d", code, got.Revision)
	}
	b := got.Sections[0].SectionButtons
	if len(b) != 2 || b[0].PasteValue != "web" || b[1].PasteValue != "phone" {
		t.Fatalf("edits were not both kept: %+v", b)
	}

	// Stale without the base content: refused, with the current data.
	code, got = putData(t, r, u.Token, `{"baseRevision":2,`+phone+`}`)
	if code != http.StatusConflict || got.Revision != 4 || len(got.Sections) != 1 {
		t.Fatalf("expected 409 with current data, got %d %+v", code, got)
	}
}

func TestUnreadableDataIsAnErrorNotAnEmptyLibrary(t *testing.T) {
	r, db := setupLihimApp(t, false)
	u := register(t, r, "sync_user")
	if _, err := db.Exec("UPDATE user_data SET sections_json = '{'"); err != nil {
		t.Fatal(err)
	}
	if rec := doJSON(t, r, "GET", "/api/data", u.Token, nil); rec.Code != http.StatusInternalServerError {
		t.Fatalf("GET: %d %s", rec.Code, rec.Body.String())
	}
	if code, _ := putData(t, r, u.Token, `{"baseRevision":1,"sections":[],"favorites":[]}`); code != http.StatusInternalServerError {
		t.Fatalf("PUT: %d", code)
	}
}
