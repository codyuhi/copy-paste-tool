package handlers_test

import (
	"encoding/json"
	"fmt"
	"net/http"
	"testing"
	"time"
)

type usageTotals struct {
	Epoch int64 `json:"epoch"`
	Items []struct {
		SnippetID    string `json:"snippetId"`
		Count        int64  `json:"count"`
		LastCopiedAt int64  `json:"lastCopiedAt"`
	} `json:"items"`
}

func putUsage(t *testing.T, r http.Handler, token, body string) usageTotals {
	t.Helper()
	rec := doJSON(t, r, "PUT", "/api/usage", token, json.RawMessage(body))
	if rec.Code != http.StatusOK {
		t.Fatalf("usage: %d %s", rec.Code, rec.Body.String())
	}
	var got usageTotals
	if err := json.Unmarshal(rec.Body.Bytes(), &got); err != nil {
		t.Fatal(err)
	}
	return got
}

func (u usageTotals) String() string {
	s := fmt.Sprintf("epoch %d", u.Epoch)
	for _, i := range u.Items {
		s += fmt.Sprintf(" %s=%d@%d", i.SnippetID, i.Count, i.LastCopiedAt)
	}
	return s
}

func expectUsage(t *testing.T, got usageTotals, want string) {
	t.Helper()
	if got.String() != want {
		t.Fatalf("got %q, want %q", got, want)
	}
}

func TestUsageAddsDevicesUp(t *testing.T) {
	r, _ := setupLihimApp(t, false)
	u, other := register(t, r, "usage_user"), register(t, r, "usage_other")

	web := `{"deviceId":"web","items":[{"snippetId":"a","count":2,"lastCopiedAt":100}]}`
	expectUsage(t, putUsage(t, r, u.Token, web), "epoch 0 a=2@100")
	expectUsage(t, putUsage(t, r, u.Token, web), "epoch 0 a=2@100") // a retry counts once
	expectUsage(t, putUsage(t, r, u.Token, `{"deviceId":"phone","epoch":0,"items":[{"snippetId":"a","count":3,"lastCopiedAt":90},{"snippetId":"b","count":1,"lastCopiedAt":95}]}`), "epoch 0 a=5@100 b=1@95")
	// A late, older upload changes nothing, and neither do invalid items.
	expectUsage(t, putUsage(t, r, u.Token, `{"deviceId":"phone","epoch":0,"items":[{"snippetId":"a","count":1,"lastCopiedAt":999},{"snippetId":"","count":1},{"snippetId":"c","count":-1}]}`), "epoch 0 a=5@100 b=1@95")
	expectUsage(t, putUsage(t, r, other.Token, `{"deviceId":"web","items":[]}`), "epoch 0")

	var lib struct{ Revision int64 }
	_ = json.Unmarshal(doJSON(t, r, "GET", "/api/data", u.Token, nil).Body.Bytes(), &lib)
	if lib.Revision != 1 {
		t.Fatalf("usage changed the library revision to %d", lib.Revision)
	}
}

func TestClearedUsageDoesNotComeBack(t *testing.T) {
	r, _ := setupLihimApp(t, false)
	u, other := register(t, r, "usage_user"), register(t, r, "usage_other")
	body := `{"deviceId":"phone","epoch":0,"items":[{"snippetId":"a","count":3,"lastCopiedAt":90}]}`
	putUsage(t, r, u.Token, body)
	putUsage(t, r, other.Token, body)

	if rec := doJSON(t, r, "DELETE", "/api/usage", u.Token, nil); rec.Code != http.StatusOK {
		t.Fatalf("clear: %d %s", rec.Code, rec.Body.String())
	}
	expectUsage(t, putUsage(t, r, u.Token, body), "epoch 1") // was offline during the clear
	expectUsage(t, putUsage(t, r, u.Token, `{"deviceId":"phone","epoch":1,"items":[{"snippetId":"a","count":1,"lastCopiedAt":99}]}`), "epoch 1 a=1@99")
	expectUsage(t, putUsage(t, r, other.Token, body), "epoch 0 a=3@90")
}

func TestUsageRejectsBadRequestsAndFutureTimes(t *testing.T) {
	r, _ := setupLihimApp(t, false)
	u := register(t, r, "usage_user")
	if rec := doJSON(t, r, "PUT", "/api/usage", "", json.RawMessage(`{"deviceId":"x"}`)); rec.Code != http.StatusUnauthorized {
		t.Fatalf("no token: %d", rec.Code)
	}
	if rec := doJSON(t, r, "PUT", "/api/usage", u.Token, json.RawMessage(`{"items":[]}`)); rec.Code != http.StatusBadRequest {
		t.Fatalf("no device: %d", rec.Code)
	}
	got := putUsage(t, r, u.Token, fmt.Sprintf(`{"deviceId":"x","items":[{"snippetId":"a","count":1,"lastCopiedAt":%d}]}`, time.Now().AddDate(1, 0, 0).UnixMilli()))
	if got.Items[0].LastCopiedAt > time.Now().UnixMilli() {
		t.Fatalf("a time in the future was stored: %s", got)
	}
}
