package snippets

import (
	"github.com/codyuhi/copy-paste-tool/backend/internal/models"
	"github.com/google/uuid"
)

const conflictSuffix = " (conflict copy)"

// placed is a snippet together with the section it sits in.
type placed struct {
	models.CopyButton
	section string
}

// side is one version of the library, indexed by ID.
type side struct {
	sections map[string]string // ID -> name
	snippets map[string]placed
	favs     map[string]bool

	sectionOrder []string
	snippetOrder map[string][]string // section ID -> snippet IDs
	favOrder     []string
}

func index(d Data) side {
	s := side{sections: map[string]string{}, snippets: map[string]placed{}, favs: map[string]bool{}, snippetOrder: map[string][]string{}}
	for _, sec := range d.Sections {
		s.sections[sec.ID] = sec.SectionName
		s.sectionOrder = append(s.sectionOrder, sec.ID)
		for _, b := range sec.SectionButtons {
			s.snippets[b.ID] = placed{b, sec.ID}
			s.snippetOrder[sec.ID] = append(s.snippetOrder[sec.ID], b.ID)
		}
	}
	for _, f := range d.Favorites {
		s.favs[f.SnippetID] = true
		s.favOrder = append(s.favOrder, f.SnippetID)
	}
	return s
}

// Merge combines a client's copy (ours) with the server's (theirs), given the
// version both started from. Changes to different items are all kept. When both
// sides changed the same snippet, the server's version stays in place and the
// client's is added next to it as a copy. An edit wins over a delete.
//
// A nil base means the client has never synced with IDs: items are matched by
// content and nothing is deleted.
func Merge(base *Data, ours, theirs Data) Data {
	theirs = Normalize(theirs)
	var b side
	if base == nil {
		ours = adoptIDs(ours, theirs)
		b = index(Data{})
	} else {
		b = index(Normalize(*base))
	}
	ours = Normalize(ours)
	o, t := index(ours), index(theirs)

	result := map[string]placed{}
	copies := map[string]models.CopyButton{} // original ID -> conflicting copy
	for _, id := range union(snippetIDs(ours), snippetIDs(theirs)) {
		bs, inB := b.snippets[id]
		os, inO := o.snippets[id]
		ts, inT := t.snippets[id]
		switch {
		case inO && inT:
			oursChanged := !inB || os.CopyButton != bs.CopyButton
			theirsChanged := !inB || ts.CopyButton != bs.CopyButton
			merged := ts
			if oursChanged && os.CopyButton != ts.CopyButton {
				if theirsChanged {
					copies[id] = conflictCopy(os.CopyButton)
				} else {
					merged.CopyButton = os.CopyButton
				}
			}
			if inB && os.section != bs.section {
				merged.section = os.section
			}
			result[id] = merged
		case inO && (!inB || os != bs):
			result[id] = os
		case inT && (!inB || ts != bs):
			result[id] = ts
		}
	}

	needed := map[string]bool{}
	for _, s := range result {
		needed[s.section] = true
	}
	names := map[string]string{}
	for _, id := range union(o.sectionOrder, t.sectionOrder) {
		bn, inB := b.sections[id]
		on, inO := o.sections[id]
		tn, inT := t.sections[id]
		switch {
		case inO && inT:
			names[id] = tn
			if !inB || on != bn {
				names[id] = on
			}
		case inO && (!inB || on != bn || needed[id]):
			names[id] = on
		case inT && (!inB || tn != bn || needed[id]):
			names[id] = tn
		}
	}

	out := Data{}
	for _, secID := range mergeOrder(b.sectionOrder, o.sectionOrder, t.sectionOrder) {
		name, ok := names[secID]
		if !ok {
			continue
		}
		sec := models.CopySection{ID: secID, SectionName: name}
		for _, id := range mergeOrder(b.snippetOrder[secID], o.snippetOrder[secID], t.snippetOrder[secID]) {
			s, ok := result[id]
			if !ok || s.section != secID {
				continue
			}
			sec.SectionButtons = append(sec.SectionButtons, s.CopyButton)
			if c, ok := copies[id]; ok {
				// Already there when a client retries a save whose response was lost.
				if _, exists := result[c.ID]; !exists {
					sec.SectionButtons = append(sec.SectionButtons, c)
				}
			}
		}
		out.Sections = append(out.Sections, sec)
	}

	for _, id := range mergeOrder(b.favOrder, o.favOrder, t.favOrder) {
		if (o.favs[id] && t.favs[id]) || (!b.favs[id] && (o.favs[id] || t.favs[id])) {
			out.Favorites = append(out.Favorites, models.FavoriteButton{SnippetID: id})
		}
	}
	return Normalize(out)
}

// conflictCopy derives its ID from the content, so retrying gives the same copy.
func conflictCopy(b models.CopyButton) models.CopyButton {
	return models.CopyButton{
		ID:         uuid.NewSHA1(idNamespace, []byte("conflict|"+b.ID+"|"+b.ButtonName+"|"+b.PasteValue)).String(),
		ButtonName: b.ButtonName + conflictSuffix,
		PasteValue: b.PasteValue,
	}
}

// adoptIDs gives ID-less sections and snippets in d the ID of the same content in
// from, so a first sync does not duplicate what both sides already have.
func adoptIDs(d, from Data) Data {
	used := map[string]bool{}
	out := Data{Favorites: d.Favorites}
	for _, s := range d.Sections {
		sec := models.CopySection{ID: s.ID, SectionName: s.SectionName}
		var match models.CopySection
		for _, f := range from.Sections {
			if (s.ID == "" && f.SectionName == s.SectionName && !used[f.ID]) || (s.ID != "" && f.ID == s.ID) {
				match = f
				sec.ID = f.ID
				used[f.ID] = true
				break
			}
		}
		for _, b := range s.SectionButtons {
			if b.ID == "" {
				for _, f := range match.SectionButtons {
					if f.ButtonName == b.ButtonName && f.PasteValue == b.PasteValue && !used[f.ID] {
						b.ID = f.ID
						used[f.ID] = true
						break
					}
				}
			}
			sec.SectionButtons = append(sec.SectionButtons, b)
		}
		out.Sections = append(out.Sections, sec)
	}
	return out
}

func snippetIDs(d Data) []string {
	var ids []string
	for _, s := range d.Sections {
		for _, b := range s.SectionButtons {
			ids = append(ids, b.ID)
		}
	}
	return ids
}

func union(a, b []string) []string {
	seen := map[string]bool{}
	var out []string
	for _, list := range [][]string{a, b} {
		for _, id := range list {
			if !seen[id] {
				seen[id] = true
				out = append(out, id)
			}
		}
	}
	return out
}

// mergeOrder returns every ID of ours and theirs. It follows the server's order
// unless the client reordered items, and puts each remaining ID after the item it
// follows in its own list.
func mergeOrder(base, ours, theirs []string) []string {
	main, other := theirs, ours
	if reordered(base, ours) {
		main, other = ours, theirs
	}
	out := append([]string(nil), main...)
	pos := map[string]bool{}
	for _, id := range out {
		pos[id] = true
	}
	prev := ""
	for _, id := range other {
		if !pos[id] {
			at := 0
			for i, x := range out {
				if x == prev {
					at = i + 1
					break
				}
			}
			out = append(out[:at], append([]string{id}, out[at:]...)...)
			pos[id] = true
		}
		prev = id
	}
	return out
}

// reordered reports whether the items common to both lists changed order.
func reordered(base, list []string) bool {
	rank := map[string]int{}
	for i, id := range base {
		rank[id] = i
	}
	last := -1
	for _, id := range list {
		if r, ok := rank[id]; ok {
			if r < last {
				return true
			}
			last = r
		}
	}
	return false
}
