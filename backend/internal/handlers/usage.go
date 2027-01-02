package handlers

import (
	"database/sql"
	"encoding/json"
	"errors"
	"log"
	"net/http"

	"github.com/codyuhi/copy-paste-tool/backend/internal/auth"
)

// Usage is separate from the library: it has no revision, so a copy can never
// cause an edit conflict. Each device uploads its own running totals, which makes
// retries harmless, and the server adds the devices up.

type usageItem struct {
	SnippetID    string `json:"snippetId"`
	Count        int64  `json:"count"`
	LastCopiedAt int64  `json:"lastCopiedAt"` // Unix milliseconds
}

type usageRequest struct {
	DeviceID string `json:"deviceId"`
	// Epoch is nil for a device that has never synced its usage.
	Epoch *int64      `json:"epoch"`
	Items []usageItem `json:"items"`
}

type usageResponse struct {
	Epoch int64       `json:"epoch"`
	Items []usageItem `json:"items"`
}

const (
	maxUsageBody  = 4 << 20
	maxUsageID    = 200
	maxUsageCount = 1_000_000_000
)

func usageEpoch(tx *sql.Tx, userID string) (epoch int64, err error) {
	err = tx.QueryRow("SELECT epoch FROM usage_epochs WHERE user_id = ?", userID).Scan(&epoch)
	if errors.Is(err, sql.ErrNoRows) {
		err = nil
	}
	return epoch, err
}

// PutUsage stores a device's totals and returns those of all devices. Totals from
// before the user last cleared their usage are ignored; the device can tell from
// the epoch in the answer.
func (h *Handler) PutUsage(w http.ResponseWriter, r *http.Request) {
	user, err := auth.GetUserFromContext(r.Context())
	if err != nil {
		respondError(w, http.StatusUnauthorized, "Unauthorized")
		return
	}
	var req usageRequest
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, maxUsageBody)).Decode(&req); err != nil || req.DeviceID == "" || len(req.DeviceID) > maxUsageID {
		respondError(w, http.StatusBadRequest, "Invalid request payload")
		return
	}
	res, err := h.saveUsage(user.ID, req)
	if err != nil {
		log.Printf("usage: failed to save for user %s: %v", user.ID, err)
		respondError(w, http.StatusInternalServerError, "Failed to save usage")
		return
	}
	respondJSON(w, http.StatusOK, res)
}

func (h *Handler) saveUsage(userID string, req usageRequest) (res usageResponse, err error) {
	tx, err := h.db.Begin()
	if err != nil {
		return res, err
	}
	defer func() { _ = tx.Rollback() }()

	if res.Epoch, err = usageEpoch(tx, userID); err != nil {
		return res, err
	}
	if req.Epoch == nil || *req.Epoch == res.Epoch {
		now := h.now().UnixMilli()
		for _, item := range req.Items {
			if item.SnippetID == "" || len(item.SnippetID) > maxUsageID || item.Count < 1 || item.Count > maxUsageCount {
				continue
			}
			// A device whose clock is ahead must not stay on top of "Recent".
			if _, err := tx.Exec(`
			INSERT INTO usage (user_id, device_id, snippet_id, count, last_copied_at) VALUES (?, ?, ?, ?, ?)
			ON CONFLICT(user_id, device_id, snippet_id) DO UPDATE SET
				count = excluded.count,
				last_copied_at = excluded.last_copied_at
			WHERE excluded.count > count`,
				userID, req.DeviceID, item.SnippetID, item.Count, min(item.LastCopiedAt, now)); err != nil {
				return res, err
			}
		}
	}

	rows, err := tx.Query("SELECT snippet_id, SUM(count), MAX(last_copied_at) FROM usage WHERE user_id = ? GROUP BY snippet_id", userID)
	if err != nil {
		return res, err
	}
	defer rows.Close()
	res.Items = []usageItem{}
	for rows.Next() {
		var item usageItem
		if err := rows.Scan(&item.SnippetID, &item.Count, &item.LastCopiedAt); err != nil {
			return res, err
		}
		res.Items = append(res.Items, item)
	}
	if err := rows.Err(); err != nil {
		return res, err
	}
	return res, tx.Commit()
}

// ClearUsage deletes the totals of every device and starts a new epoch, so that
// devices that were offline cannot bring old totals back.
func (h *Handler) ClearUsage(w http.ResponseWriter, r *http.Request) {
	user, err := auth.GetUserFromContext(r.Context())
	if err != nil {
		respondError(w, http.StatusUnauthorized, "Unauthorized")
		return
	}
	epoch, err := h.clearUsage(user.ID)
	if err != nil {
		log.Printf("usage: failed to clear for user %s: %v", user.ID, err)
		respondError(w, http.StatusInternalServerError, "Failed to clear usage")
		return
	}
	respondJSON(w, http.StatusOK, usageResponse{Epoch: epoch, Items: []usageItem{}})
}

func (h *Handler) clearUsage(userID string) (epoch int64, err error) {
	tx, err := h.db.Begin()
	if err != nil {
		return 0, err
	}
	defer func() { _ = tx.Rollback() }()
	if _, err := tx.Exec("DELETE FROM usage WHERE user_id = ?", userID); err != nil {
		return 0, err
	}
	err = tx.QueryRow(`
	INSERT INTO usage_epochs (user_id, epoch) VALUES (?, 1)
	ON CONFLICT(user_id) DO UPDATE SET epoch = epoch + 1
	RETURNING epoch`, userID).Scan(&epoch)
	if err != nil {
		return 0, err
	}
	return epoch, tx.Commit()
}
