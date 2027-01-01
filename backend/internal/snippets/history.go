package snippets

import "github.com/codyuhi/copy-paste-tool/backend/internal/models"

// Kinds of Removed items.
const (
	KindSnippet = "snippet" // a deleted snippet
	KindSection = "section" // a deleted section with the snippets that went with it
	KindVersion = "version" // the earlier content of an edited snippet
)

// Removed is content that a save took out of the library, with what is needed to
// put it back.
type Removed struct {
	Kind        string              `json:"kind"`
	SectionID   string              `json:"sectionId"`
	SectionName string              `json:"sectionName"`
	Position    int                 `json:"position"` // in the section, or of the section
	Snippets    []models.CopyButton `json:"snippets"` // exactly one unless Kind is KindSection
	Favorites   []string            `json:"favorites,omitempty"`
}

// Diff lists what is lost when a normalized library changes from before to after.
func Diff(before, after Data) []Removed {
	b, a := index(before), index(after)
	var out []Removed
	for i, sec := range before.Sections {
		_, sectionKept := a.sections[sec.ID]
		whole := Removed{Kind: KindSection, SectionID: sec.ID, SectionName: sec.SectionName, Position: i, Snippets: []models.CopyButton{}}
		for j, old := range sec.SectionButtons {
			now, kept := a.snippets[old.ID]
			switch {
			case kept && now.CopyButton == old:
			case !kept && !sectionKept:
				whole.Snippets = append(whole.Snippets, old)
				if b.favs[old.ID] {
					whole.Favorites = append(whole.Favorites, old.ID)
				}
			default:
				r := Removed{Kind: KindVersion, SectionID: sec.ID, SectionName: sec.SectionName, Position: j, Snippets: []models.CopyButton{old}}
				if !kept {
					r.Kind = KindSnippet
					if b.favs[old.ID] {
						r.Favorites = []string{old.ID}
					}
				}
				out = append(out, r)
			}
		}
		if !sectionKept {
			out = append(out, whole)
		}
	}
	return out
}

// Restore puts r back into d. A missing section is recreated. It reports false when
// r is an earlier version of a snippet that is no longer in the library.
func Restore(d Data, r Removed) (Data, bool) {
	d = Normalize(d)
	if r.Kind == KindVersion {
		for i := range d.Sections {
			for j := range d.Sections[i].SectionButtons {
				if d.Sections[i].SectionButtons[j].ID == r.Snippets[0].ID {
					d.Sections[i].SectionButtons[j] = r.Snippets[0]
					return Normalize(d), true
				}
			}
		}
		return d, false
	}

	at := -1
	for i, s := range d.Sections {
		if s.ID == r.SectionID {
			at = i
		}
	}
	if at == -1 {
		at = len(d.Sections)
		if r.Kind == KindSection {
			at = min(r.Position, at)
		}
		d.Sections = append(d.Sections[:at:at], append([]models.CopySection{{ID: r.SectionID, SectionName: r.SectionName}}, d.Sections[at:]...)...)
	}

	existing := index(d).snippets
	btns := d.Sections[at].SectionButtons
	for _, s := range r.Snippets {
		if now, ok := existing[s.ID]; ok {
			// It came back another way, e.g. an edit on another device won over the
			// delete. Keep both unless they are the same.
			if now.CopyButton == s {
				continue
			}
			s.ID = ""
		}
		pos := len(btns)
		if r.Kind == KindSnippet {
			pos = min(r.Position, pos)
		}
		btns = append(btns[:pos:pos], append([]models.CopyButton{s}, btns[pos:]...)...)
	}
	d.Sections[at].SectionButtons = btns
	for _, id := range r.Favorites {
		d.Favorites = append(d.Favorites, models.FavoriteButton{SnippetID: id})
	}
	return Normalize(d), true
}

// Has reports whether the library contains the snippet.
func (d Data) Has(snippetID string) bool {
	for _, s := range d.Sections {
		for _, b := range s.SectionButtons {
			if b.ID == snippetID {
				return true
			}
		}
	}
	return false
}

// Adopt gives ID-less content in d the IDs of the same content in current.
func Adopt(d, current Data) Data { return Normalize(adoptIDs(d, current)) }
