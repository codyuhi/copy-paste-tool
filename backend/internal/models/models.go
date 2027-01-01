package models

import (
	"encoding/json"
	"time"
)

// User represents an account holder
type User struct {
	ID           string    `json:"id"`
	Username     string    `json:"username"`
	PasswordHash string    `json:"-"`
	IsAdmin      bool      `json:"isAdmin,omitempty"`
	CreatedAt    time.Time `json:"createdAt"`
	UpdatedAt    time.Time `json:"updatedAt"`
}

// CopyButton represents an individual copy/paste item. ID is stable across
// renames, edits and reordering; the server fills it in when a client omits it.
type CopyButton struct {
	ID         string `json:"id,omitempty"`
	ButtonName string `json:"buttonName"`
	PasteValue string `json:"pasteValue"`
}

// CopySection represents a category of buttons
type CopySection struct {
	ID             string       `json:"id,omitempty"`
	SectionName    string       `json:"sectionName"`
	SectionButtons []CopyButton `json:"sectionButtons"`
}

// FavoriteButton references a favorited snippet by SnippetID. The remaining
// fields are derived from that snippet for display and for older clients.
type FavoriteButton struct {
	SnippetID  string `json:"snippetId,omitempty"`
	ButtonName string `json:"buttonName"`
	PasteValue string `json:"pasteValue"`
	SectionID  int    `json:"sectionId"`
	ButtonID   int    `json:"buttonId"`
}

// UserDataPayload represents the complete payload sent/received for user snippets
type UserDataPayload struct {
	Sections  []CopySection    `json:"sections"`
	Favorites []FavoriteButton `json:"favorites"`
	UpdatedAt time.Time        `json:"updatedAt,omitempty"`
	Revision  int64            `json:"revision"`
}

// SyncBase is the server state a client last synced with.
type SyncBase struct {
	Sections  []CopySection    `json:"sections"`
	Favorites []FavoriteButton `json:"favorites"`
}

// PutDataRequest saves a client's full copy. BaseRevision is the revision the
// client last synced with (0 when it never has); web before 2.2 and Android before 1.2 omit it.
// Base is that revision's content, needed to merge when the server moved on.
type PutDataRequest struct {
	Sections     []CopySection    `json:"sections"`
	Favorites    []FavoriteButton `json:"favorites"`
	BaseRevision *int64           `json:"baseRevision"`
	Base         *SyncBase        `json:"base"`
}

// RegisterRequest payload for creating an account
type RegisterRequest struct {
	Username         string           `json:"username"`
	Password         string           `json:"password"`
	InitialSections  []CopySection    `json:"initialSections,omitempty"`
	InitialFavorites []FavoriteButton `json:"initialFavorites,omitempty"`
}

// LoginRequest payload for logging in
type LoginRequest struct {
	Username string `json:"username"`
	Password string `json:"password"`
}

// AuthResponse payload returned on login/register
type AuthResponse struct {
	Token string `json:"token"`
	User  User   `json:"user"`
}

// RawUserData stores the database representations
type RawUserData struct {
	UserID        string          `json:"userId"`
	SectionsJSON  json.RawMessage `json:"sections"`
	FavoritesJSON json.RawMessage `json:"favorites"`
	UpdatedAt     time.Time       `json:"updatedAt"`
}
