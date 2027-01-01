package handlers

import (
	"database/sql"
	"encoding/json"
	"errors"
	"log"
	"net/http"
	"strings"
	"time"

	"github.com/codyuhi/copy-paste-tool/backend/internal/auth"
	"github.com/codyuhi/copy-paste-tool/backend/internal/history"
	"github.com/codyuhi/copy-paste-tool/backend/internal/models"
	"github.com/codyuhi/copy-paste-tool/backend/internal/snippets"
	"github.com/go-chi/chi/v5"
)

// maxLihimPayload bounds a single lihim save.
const maxLihimPayload = 5 << 20

// sealedPayload is the plaintext that is encrypted into lihim_data.sealed.
type sealedPayload struct {
	Sections  []models.CopySection    `json:"sections"`
	Favorites []models.FavoriteButton `json:"favorites"`
}

// isAdmin reports whether username is on the configured admin allow-list.
func (h *Handler) isAdmin(username string) bool {
	_, ok := h.admins[strings.ToLower(strings.TrimSpace(username))]
	return ok
}

func (h *Handler) lihimRoutes(r chi.Router) {
	// Every failure (feature disabled, no session, not an admin) is a plain 404,
	// so the endpoint does not reveal that it exists.
	r.Use(func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
			if h.keyring == nil {
				http.NotFound(w, req)
				return
			}
			parts := strings.SplitN(req.Header.Get("Authorization"), " ", 2)
			if len(parts) != 2 || !strings.EqualFold(parts[0], "Bearer") {
				http.NotFound(w, req)
				return
			}
			claims, err := auth.ValidateToken(strings.TrimSpace(parts[1]))
			if err != nil {
				http.NotFound(w, req)
				return
			}
			// Re-read the username so a deleted account's token cannot get in.
			var username string
			if err := h.db.QueryRow("SELECT username FROM users WHERE id = ?", claims.UserID).Scan(&username); err != nil || !h.isAdmin(username) {
				http.NotFound(w, req)
				return
			}
			w.Header().Set("Cache-Control", "no-store")
			ctx := auth.WithUser(req.Context(), &models.User{ID: claims.UserID, Username: username})
			next.ServeHTTP(w, req.WithContext(ctx))
		})
	})
	r.Get("/data", h.GetLihimData)
	r.Put("/data", h.PutLihimData)
	h.historyRoutes(r, h.lihimLibrary)
}

// lihimLibrary stores the sealed set. It has no revisions: the last save wins.
func (h *Handler) lihimLibrary() library {
	return library{
		load: h.loadLihimData,
		save: h.saveLihimData,
		log:  func(userID string) history.Log { return history.Log{UserID: userID, Sealer: h.keyring} },
	}
}

func (h *Handler) loadLihimData(q querier, userID string) (d snippets.Data, revision int64, updatedAt time.Time, err error) {
	var sealed []byte
	err = q.QueryRow("SELECT sealed, updated_at FROM lihim_data WHERE user_id = ?", userID).Scan(&sealed, &updatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return snippets.Normalize(snippets.Data{}), 0, time.Now().UTC(), nil
	} else if err != nil {
		return d, 0, updatedAt, err
	}
	plain, err := h.keyring.Open(userID, sealed)
	if err != nil {
		return d, 0, updatedAt, err
	}
	var p sealedPayload
	if err := json.Unmarshal(plain, &p); err != nil {
		return d, 0, updatedAt, err
	}
	return snippets.Normalize(snippets.Data{Sections: p.Sections, Favorites: p.Favorites}), 1, updatedAt, nil
}

func (h *Handler) saveLihimData(tx *sql.Tx, userID string, d snippets.Data, _ int64, now time.Time) error {
	plain, err := json.Marshal(sealedPayload{Sections: d.Sections, Favorites: d.Favorites})
	if err != nil {
		return err
	}
	sealed, err := h.keyring.Seal(userID, plain)
	if err != nil {
		return err
	}
	_, err = tx.Exec(`
	INSERT INTO lihim_data (user_id, sealed, updated_at) VALUES (?, ?, ?)
	ON CONFLICT(user_id) DO UPDATE SET sealed = excluded.sealed, updated_at = excluded.updated_at;
	`, userID, sealed, now)
	return err
}

// GetLihimData decrypts and returns the admin's lihim sections and favorites.
func (h *Handler) GetLihimData(w http.ResponseWriter, r *http.Request) {
	user, _ := auth.GetUserFromContext(r.Context())
	d, _, updatedAt, err := h.loadLihimData(h.db, user.ID)
	if err != nil {
		log.Printf("lihim: failed to load data for user %s: %v", user.ID, err)
		respondError(w, http.StatusInternalServerError, "Failed to retrieve data")
		return
	}
	respondJSON(w, http.StatusOK, dataPayload(d, 0, updatedAt))
}

// PutLihimData encrypts and stores the admin's lihim sections and favorites.
func (h *Handler) PutLihimData(w http.ResponseWriter, r *http.Request) {
	user, _ := auth.GetUserFromContext(r.Context())

	var req models.UserDataPayload
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, maxLihimPayload)).Decode(&req); err != nil {
		respondError(w, http.StatusBadRequest, "Invalid request payload")
		return
	}

	updatedAt, err := h.replaceLihimData(user.ID, snippets.Data{Sections: req.Sections, Favorites: req.Favorites})
	if err != nil {
		log.Printf("lihim: failed to save data for user %s: %v", user.ID, err)
		respondError(w, http.StatusInternalServerError, "Failed to save data")
		return
	}
	respondJSON(w, http.StatusOK, map[string]interface{}{
		"success":   true,
		"updatedAt": updatedAt.Format(time.RFC3339),
	})
}

func (h *Handler) replaceLihimData(userID string, d snippets.Data) (time.Time, error) {
	tx, err := h.db.Begin()
	if err != nil {
		return time.Time{}, err
	}
	defer func() { _ = tx.Rollback() }()
	current, revision, updatedAt, err := h.loadLihimData(tx, userID)
	if err != nil {
		return updatedAt, err
	}
	// Older clients send no IDs. Match by content, or everything would look deleted.
	d = snippets.Adopt(d, current)
	_, updatedAt, err = h.lihimLibrary().commit(tx, userID, current, d, revision, updatedAt, h.now().UTC())
	if err != nil {
		return updatedAt, err
	}
	return updatedAt, tx.Commit()
}
