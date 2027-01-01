// Package snippets holds the rules for a user's snippet library: stable IDs,
// favorites that reference snippets, and merging edits from several devices.
package snippets

import (
	"encoding/json"
	"fmt"
	"reflect"

	"github.com/codyuhi/copy-paste-tool/backend/internal/models"
	"github.com/google/uuid"
)

// idNamespace scopes the IDs derived for content that arrives without one.
var idNamespace = uuid.MustParse("6f0c1a54-6a0e-4c0e-9a55-0f5b8f6f7c07")

const recoveredSection = "Recovered favorites"

// Data is a user's whole library.
type Data struct {
	Sections  []models.CopySection
	Favorites []models.FavoriteButton
}

// SnippetCount returns the number of snippets in all sections.
func (d Data) SnippetCount() int {
	n := 0
	for _, s := range d.Sections {
		n += len(s.SectionButtons)
	}
	return n
}

// Equal reports whether two normalized libraries are the same.
func (d Data) Equal(o Data) bool { return reflect.DeepEqual(d, o) }

// Decode parses the stored JSON columns.
func Decode(sectionsJSON, favoritesJSON string) (Data, error) {
	var d Data
	if err := json.Unmarshal([]byte(sectionsJSON), &d.Sections); err != nil {
		return Data{}, fmt.Errorf("sections: %w", err)
	}
	if err := json.Unmarshal([]byte(favoritesJSON), &d.Favorites); err != nil {
		return Data{}, fmt.Errorf("favorites: %w", err)
	}
	return d, nil
}

// Encode returns the JSON columns to store.
func Encode(d Data) (sectionsJSON, favoritesJSON string, err error) {
	s, err := json.Marshal(d.Sections)
	if err != nil {
		return "", "", err
	}
	f, err := json.Marshal(d.Favorites)
	if err != nil {
		return "", "", err
	}
	return string(s), string(f), nil
}

// Normalize returns a copy in which every section and snippet has a unique ID and
// every favorite points at an existing snippet. Derived IDs depend only on the
// content, so normalizing the same input twice gives the same result.
func Normalize(d Data) Data {
	seen := map[string]bool{}
	claim := func(id, seed string) string {
		for n := 0; id == "" || seen[id]; n++ {
			id = uuid.NewSHA1(idNamespace, []byte(fmt.Sprintf("%s|%d", seed, n))).String()
		}
		seen[id] = true
		return id
	}

	out := Data{Sections: make([]models.CopySection, 0, len(d.Sections)), Favorites: []models.FavoriteButton{}}
	for i, s := range d.Sections {
		sec := models.CopySection{
			ID:             claim(s.ID, fmt.Sprintf("section|%d|%s", i, s.SectionName)),
			SectionName:    s.SectionName,
			SectionButtons: make([]models.CopyButton, 0, len(s.SectionButtons)),
		}
		for j, b := range s.SectionButtons {
			b.ID = claim(b.ID, fmt.Sprintf("snippet|%d|%d|%s|%s", i, j, b.ButtonName, b.PasteValue))
			sec.SectionButtons = append(sec.SectionButtons, b)
		}
		out.Sections = append(out.Sections, sec)
	}

	ids, orphans := resolveFavorites(out.Sections, d.Favorites)
	if len(orphans) > 0 {
		// Favorites stored before IDs existed can hold text that is no longer in
		// any section. Keep it rather than dropping it.
		sec := models.CopySection{ID: claim("", "recovered"), SectionName: recoveredSection}
		for i, f := range orphans {
			id := claim("", fmt.Sprintf("recovered|%d|%s|%s", i, f.ButtonName, f.PasteValue))
			sec.SectionButtons = append(sec.SectionButtons, models.CopyButton{ID: id, ButtonName: f.ButtonName, PasteValue: f.PasteValue})
			ids = append(ids, id)
		}
		out.Sections = append(out.Sections, sec)
	}
	out.Favorites = favoritesFor(out.Sections, ids)
	return out
}

// resolveFavorites maps favorites to snippet IDs. Favorites without an ID come
// from older data: their position is only trusted when the content there matches,
// because older Android versions uploaded placeholder positions.
func resolveFavorites(sections []models.CopySection, favs []models.FavoriteButton) (ids []string, orphans []models.FavoriteButton) {
	exists := map[string]bool{}
	for _, s := range sections {
		for _, b := range s.SectionButtons {
			exists[b.ID] = true
		}
	}
	used := map[string]bool{}
	for _, f := range favs {
		if f.SnippetID != "" {
			if exists[f.SnippetID] && !used[f.SnippetID] {
				used[f.SnippetID] = true
				ids = append(ids, f.SnippetID)
			}
			continue
		}
		id, found := matchLegacyFavorite(sections, f, used)
		if !found {
			orphans = append(orphans, f)
		} else if id != "" {
			used[id] = true
			ids = append(ids, id)
		}
	}
	return ids, orphans
}

// matchLegacyFavorite finds the snippet an ID-less favorite refers to. An empty ID
// with found=true means it duplicates a favorite that is already listed.
func matchLegacyFavorite(sections []models.CopySection, f models.FavoriteButton, used map[string]bool) (id string, found bool) {
	if f.SectionID >= 0 && f.SectionID < len(sections) {
		btns := sections[f.SectionID].SectionButtons
		if f.ButtonID >= 0 && f.ButtonID < len(btns) {
			b := btns[f.ButtonID]
			if b.ButtonName == f.ButtonName && b.PasteValue == f.PasteValue && !used[b.ID] {
				return b.ID, true
			}
		}
	}
	for _, sameValue := range []bool{true, false} {
		for _, s := range sections {
			for _, b := range s.SectionButtons {
				if b.ButtonName != f.ButtonName || (sameValue && b.PasteValue != f.PasteValue) {
					continue
				}
				found = true
				if !used[b.ID] {
					return b.ID, true
				}
			}
		}
		if found {
			return "", true
		}
	}
	return "", false
}

// favoritesFor builds favorites from snippet IDs, skipping unknown ones.
func favoritesFor(sections []models.CopySection, ids []string) []models.FavoriteButton {
	byID := map[string]models.FavoriteButton{}
	for i, s := range sections {
		for j, b := range s.SectionButtons {
			byID[b.ID] = models.FavoriteButton{SnippetID: b.ID, ButtonName: b.ButtonName, PasteValue: b.PasteValue, SectionID: i, ButtonID: j}
		}
	}
	out := make([]models.FavoriteButton, 0, len(ids))
	for _, id := range ids {
		if f, ok := byID[id]; ok {
			out = append(out, f)
		}
	}
	return out
}
