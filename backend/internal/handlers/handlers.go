package handlers

import (
	"database/sql"
	"encoding/json"
	"errors"
	"log"
	"net/http"
	"regexp"
	"strings"
	"time"

	"github.com/codyuhi/copy-paste-tool/backend/internal/auth"
	"github.com/codyuhi/copy-paste-tool/backend/internal/lihim"
	"github.com/codyuhi/copy-paste-tool/backend/internal/models"
	"github.com/codyuhi/copy-paste-tool/backend/internal/snippets"
	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"
)

var usernameRegex = regexp.MustCompile(`^[a-zA-Z0-9_\-\.]{3,32}$`)

type Handler struct {
	db      *sql.DB
	keyring *lihim.Keyring      // nil when LIHIM_KEY is not configured
	admins  map[string]struct{} // lower-cased admin usernames
	now     func() time.Time
}

// Option configures optional Handler features.
type Option func(*Handler)

// WithLihim enables the encrypted lihim store.
func WithLihim(k *lihim.Keyring) Option {
	return func(h *Handler) { h.keyring = k }
}

// WithClock replaces the clock that history timestamps and expiry use.
func WithClock(now func() time.Time) Option {
	return func(h *Handler) { h.now = now }
}

// WithAdmins sets the usernames that are treated as admins.
func WithAdmins(usernames ...string) Option {
	return func(h *Handler) {
		for _, u := range usernames {
			if u = strings.ToLower(strings.TrimSpace(u)); u != "" {
				h.admins[u] = struct{}{}
			}
		}
	}
}

func NewHandler(db *sql.DB, opts ...Option) *Handler {
	h := &Handler{db: db, admins: map[string]struct{}{}, now: time.Now}
	for _, opt := range opts {
		opt(h)
	}
	return h
}

func (h *Handler) Routes() chi.Router {
	r := chi.NewRouter()

	// Public routes
	r.Post("/auth/register", h.Register)
	r.Post("/auth/login", h.Login)
	r.Post("/auth/logout", h.Logout)

	// Authenticated routes
	r.Group(func(protected chi.Router) {
		protected.Use(auth.RequireAuth)
		protected.Get("/auth/me", h.Me)
		protected.Get("/data", h.GetData)
		protected.Put("/data", h.PutData)
		protected.Put("/usage", h.PutUsage)
		protected.Delete("/usage", h.ClearUsage)
		h.historyRoutes(protected, h.regularLibrary)
	})

	r.Route("/lihim", h.lihimRoutes)

	return r
}

func (h *Handler) HealthCheck(w http.ResponseWriter, r *http.Request) {
	respondJSON(w, http.StatusOK, map[string]interface{}{
		"status":    "ok",
		"service":   "copy-paste-tool",
		"timestamp": time.Now().UTC().Format(time.RFC3339),
	})
}

// Register creates a new user and returns a token
func (h *Handler) Register(w http.ResponseWriter, r *http.Request) {
	var req models.RegisterRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		respondError(w, http.StatusBadRequest, "Invalid request payload")
		return
	}

	req.Username = strings.TrimSpace(req.Username)
	if !usernameRegex.MatchString(req.Username) {
		respondError(w, http.StatusBadRequest, "Username must be 3-32 characters and contain only letters, numbers, dots, dashes, or underscores")
		return
	}

	if len(req.Password) < 6 {
		respondError(w, http.StatusBadRequest, "Password must be at least 6 characters")
		return
	}

	// Check if username already exists
	var existingID string
	err := h.db.QueryRow("SELECT id FROM users WHERE username = ? COLLATE NOCASE", req.Username).Scan(&existingID)
	if err == nil {
		respondError(w, http.StatusConflict, "Username is already taken")
		return
	} else if !errors.Is(err, sql.ErrNoRows) {
		respondError(w, http.StatusInternalServerError, "Database check failed")
		return
	}

	hashedPassword, err := auth.HashPassword(req.Password)
	if err != nil {
		respondError(w, http.StatusInternalServerError, "Failed to hash password")
		return
	}

	userID := uuid.New().String()
	now := time.Now().UTC()

	sectionsJSON, favoritesJSON, err := snippets.Encode(snippets.Normalize(snippets.Data{
		Sections:  req.InitialSections,
		Favorites: req.InitialFavorites,
	}))
	if err != nil {
		respondError(w, http.StatusInternalServerError, "Failed to encode user data")
		return
	}

	tx, err := h.db.Begin()
	if err != nil {
		respondError(w, http.StatusInternalServerError, "Transaction begin failed")
		return
	}
	defer tx.Rollback()

	_, err = tx.Exec(
		"INSERT INTO users (id, username, password_hash, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
		userID, req.Username, hashedPassword, now, now,
	)
	if err != nil {
		respondError(w, http.StatusInternalServerError, "Failed to create user record")
		return
	}

	_, err = tx.Exec(
		"INSERT INTO user_data (user_id, sections_json, favorites_json, updated_at) VALUES (?, ?, ?, ?)",
		userID, sectionsJSON, favoritesJSON, now,
	)
	if err != nil {
		respondError(w, http.StatusInternalServerError, "Failed to initialize user data")
		return
	}

	if err := tx.Commit(); err != nil {
		respondError(w, http.StatusInternalServerError, "Failed to commit user creation")
		return
	}

	user := &models.User{
		ID:        userID,
		Username:  req.Username,
		IsAdmin:   h.isAdmin(req.Username),
		CreatedAt: now,
		UpdatedAt: now,
	}

	token, err := auth.GenerateToken(user)
	if err != nil {
		respondError(w, http.StatusInternalServerError, "Failed to generate authorization token")
		return
	}

	respondJSON(w, http.StatusCreated, models.AuthResponse{
		Token: token,
		User:  *user,
	})
}

// Login authenticates credentials and returns a token
func (h *Handler) Login(w http.ResponseWriter, r *http.Request) {
	var req models.LoginRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		respondError(w, http.StatusBadRequest, "Invalid request payload")
		return
	}

	req.Username = strings.TrimSpace(req.Username)
	if req.Username == "" || req.Password == "" {
		respondError(w, http.StatusBadRequest, "Username and password are required")
		return
	}

	var user models.User
	var passwordHash string
	err := h.db.QueryRow(
		"SELECT id, username, password_hash, created_at, updated_at FROM users WHERE username = ? COLLATE NOCASE",
		req.Username,
	).Scan(&user.ID, &user.Username, &passwordHash, &user.CreatedAt, &user.UpdatedAt)

	if errors.Is(err, sql.ErrNoRows) || !auth.CheckPasswordHash(req.Password, passwordHash) {
		respondError(w, http.StatusUnauthorized, "Invalid username or password")
		return
	} else if err != nil {
		respondError(w, http.StatusInternalServerError, "Database query failed")
		return
	}

	user.IsAdmin = h.isAdmin(user.Username)
	token, err := auth.GenerateToken(&user)
	if err != nil {
		respondError(w, http.StatusInternalServerError, "Failed to generate authorization token")
		return
	}

	respondJSON(w, http.StatusOK, models.AuthResponse{
		Token: token,
		User:  user,
	})
}

// Logout responds successfully
func (h *Handler) Logout(w http.ResponseWriter, r *http.Request) {
	respondJSON(w, http.StatusOK, map[string]interface{}{
		"success": true,
		"message": "Logged out successfully",
	})
}

// Me returns the current authenticated user
func (h *Handler) Me(w http.ResponseWriter, r *http.Request) {
	user, err := auth.GetUserFromContext(r.Context())
	if err != nil {
		respondError(w, http.StatusUnauthorized, "Unauthorized")
		return
	}

	var fullUser models.User
	err = h.db.QueryRow(
		"SELECT id, username, created_at, updated_at FROM users WHERE id = ?",
		user.ID,
	).Scan(&fullUser.ID, &fullUser.Username, &fullUser.CreatedAt, &fullUser.UpdatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		respondError(w, http.StatusNotFound, "User not found")
		return
	}
	if err != nil { // clients sign out on a 404, so don't report a database error as one
		respondError(w, http.StatusInternalServerError, "Could not load user")
		return
	}
	fullUser.IsAdmin = h.isAdmin(fullUser.Username)

	respondJSON(w, http.StatusOK, map[string]interface{}{
		"user": fullUser,
	})
}

// querier is satisfied by both *sql.DB and *sql.Tx.
type querier interface {
	QueryRow(query string, args ...any) *sql.Row
}

// loadUserData returns a user's stored snippets. Unreadable data is an error, not
// an empty library: clients would sync an empty library and delete their copy.
func loadUserData(q querier, userID string) (d snippets.Data, revision int64, updatedAt time.Time, err error) {
	var sectionsRaw, favoritesRaw string
	err = q.QueryRow(
		"SELECT sections_json, favorites_json, revision, updated_at FROM user_data WHERE user_id = ?",
		userID,
	).Scan(&sectionsRaw, &favoritesRaw, &revision, &updatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return snippets.Normalize(snippets.Data{}), 0, time.Now().UTC(), nil
	} else if err != nil {
		return d, 0, updatedAt, err
	}
	if d, err = snippets.Decode(sectionsRaw, favoritesRaw); err != nil {
		return d, 0, updatedAt, err
	}
	return snippets.Normalize(d), revision, updatedAt, nil
}

func saveUserData(tx *sql.Tx, userID string, d snippets.Data, revision int64, now time.Time) error {
	sectionsJSON, favoritesJSON, err := snippets.Encode(d)
	if err != nil {
		return err
	}
	_, err = tx.Exec(`
	INSERT INTO user_data (user_id, sections_json, favorites_json, revision, updated_at)
	VALUES (?, ?, ?, ?, ?)
	ON CONFLICT(user_id) DO UPDATE SET
		sections_json = excluded.sections_json,
		favorites_json = excluded.favorites_json,
		revision = excluded.revision,
		updated_at = excluded.updated_at;
	`, userID, sectionsJSON, favoritesJSON, revision, now)
	return err
}

func dataPayload(d snippets.Data, revision int64, updatedAt time.Time) models.UserDataPayload {
	return models.UserDataPayload{Sections: d.Sections, Favorites: d.Favorites, Revision: revision, UpdatedAt: updatedAt}
}

// GetData fetches copy-paste data for the authenticated user
func (h *Handler) GetData(w http.ResponseWriter, r *http.Request) {
	user, err := auth.GetUserFromContext(r.Context())
	if err != nil {
		respondError(w, http.StatusUnauthorized, "Unauthorized")
		return
	}

	data, revision, updatedAt, err := loadUserData(h.db, user.ID)
	if err != nil {
		log.Printf("data: failed to load user %s: %v", user.ID, err)
		respondError(w, http.StatusInternalServerError, "Failed to retrieve user data")
		return
	}
	respondJSON(w, http.StatusOK, dataPayload(data, revision, updatedAt))
}

// PutData saves a client's copy and returns the resulting data. When another
// device saved since the client last synced, both sets of changes are merged.
func (h *Handler) PutData(w http.ResponseWriter, r *http.Request) {
	user, err := auth.GetUserFromContext(r.Context())
	if err != nil {
		respondError(w, http.StatusUnauthorized, "Unauthorized")
		return
	}

	var req models.PutDataRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		respondError(w, http.StatusBadRequest, "Invalid request payload")
		return
	}

	tx, err := h.db.Begin()
	if err != nil {
		respondError(w, http.StatusInternalServerError, "Failed to save user data")
		return
	}
	defer func() { _ = tx.Rollback() }()

	current, revision, updatedAt, err := loadUserData(tx, user.ID)
	if err != nil {
		log.Printf("data: failed to load user %s: %v", user.ID, err)
		respondError(w, http.StatusInternalServerError, "Failed to read current user data")
		return
	}

	// Older clients (web before 2.2, Android before 1.2) upload their whole copy without saying what it is based
	// on, so there is no telling a new edit from a stale one. Never accept those.
	// The same goes for a stale revision sent without the content to merge from.
	if req.BaseRevision == nil {
		respondConflict(w, "This app version is out of date. Update or reload it to sync.", dataPayload(current, revision, updatedAt))
		return
	}
	if req.Base == nil && *req.BaseRevision != 0 && *req.BaseRevision != revision {
		respondConflict(w, "Newer data exists on the server", dataPayload(current, revision, updatedAt))
		return
	}

	ours := snippets.Data{Sections: req.Sections, Favorites: req.Favorites}
	var merged snippets.Data
	switch {
	case *req.BaseRevision == revision && revision != 0:
		merged = snippets.Normalize(ours)
	case req.Base != nil:
		base := snippets.Data{Sections: req.Base.Sections, Favorites: req.Base.Favorites}
		merged = snippets.Merge(&base, ours, current)
	default:
		merged = snippets.Merge(nil, ours, current)
	}

	revision, updatedAt, err = h.regularLibrary().commit(tx, user.ID, current, merged, revision, updatedAt, h.now().UTC())
	if err != nil {
		log.Printf("data: failed to save user %s: %v", user.ID, err)
		respondError(w, http.StatusInternalServerError, "Failed to save user data")
		return
	}
	if err := tx.Commit(); err != nil {
		respondError(w, http.StatusInternalServerError, "Failed to save user data")
		return
	}

	respondJSON(w, http.StatusOK, dataPayload(merged, revision, updatedAt))
}

func respondConflict(w http.ResponseWriter, message string, current models.UserDataPayload) {
	respondJSON(w, http.StatusConflict, struct {
		Error string `json:"error"`
		models.UserDataPayload
	}{message, current})
}

func respondJSON(w http.ResponseWriter, status int, data interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(data)
}

func respondError(w http.ResponseWriter, status int, message string) {
	respondJSON(w, status, map[string]string{"error": message})
}
