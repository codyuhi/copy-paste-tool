package snippets

import (
	"fmt"
	"strings"
	"testing"

	"github.com/codyuhi/copy-paste-tool/backend/internal/models"
)

// lib builds a library from "section: id=value id=value*" lines; * marks a
// favorite. Section IDs and names are equal, as are snippet IDs and names.
func lib(lines ...string) Data {
	var d Data
	for _, l := range lines {
		name, rest, _ := strings.Cut(l, ":")
		sec := models.CopySection{ID: name, SectionName: name}
		for _, f := range strings.Fields(rest) {
			id, val, _ := strings.Cut(f, "=")
			if v, ok := strings.CutSuffix(val, "*"); ok {
				val = v
				d.Favorites = append(d.Favorites, models.FavoriteButton{SnippetID: id})
			}
			sec.SectionButtons = append(sec.SectionButtons, models.CopyButton{ID: id, ButtonName: id, PasteValue: val})
		}
		d.Sections = append(d.Sections, sec)
	}
	return d
}

func show(d Data) string {
	var out []string
	fav := map[string]bool{}
	for _, f := range d.Favorites {
		fav[f.SnippetID] = true
	}
	for _, s := range d.Sections {
		line := s.SectionName + ":"
		for _, b := range s.SectionButtons {
			line += fmt.Sprintf(" %s=%s", b.ButtonName, b.PasteValue)
			if fav[b.ID] {
				line += "*"
			}
		}
		out = append(out, line)
	}
	return strings.Join(out, " | ")
}

func TestMerge(t *testing.T) {
	base := lib("A: a=1 b=2* c=3", "B: d=4")
	for _, tc := range []struct {
		name         string
		ours, theirs Data
		want         string
	}{
		{"no changes", base, base, "A: a=1 b=2* c=3 | B: d=4"},
		{"stale copy keeps the server edit", base, lib("A: a=new b=2* c=3", "B: d=4"), "A: a=new b=2* c=3 | B: d=4"},
		{"edits to different snippets", lib("A: a=ours b=2* c=3", "B: d=4"), lib("A: a=1 b=2* c=theirs", "B: d=4"), "A: a=ours b=2* c=theirs | B: d=4"},
		{"both add", lib("A: a=1 b=2* c=3 x=o", "B: d=4"), lib("A: a=1 b=2* c=3 y=t", "B: d=4", "C: z=5"), "A: a=1 b=2* c=3 x=o y=t | B: d=4 | C: z=5"},
		{"conflict keeps both", lib("A: a=ours b=2* c=3", "B: d=4"), lib("A: a=theirs b=2* c=3", "B: d=4"), "A: a=theirs a (conflict copy)=ours b=2* c=3 | B: d=4"},
		{"same edit is no conflict", lib("A: a=x b=2* c=3", "B: d=4"), lib("A: a=x b=2* c=3", "B: d=4"), "A: a=x b=2* c=3 | B: d=4"},
		{"deletes on each side", lib("A: b=2* c=3", "B: d=4"), lib("A: a=1 b=2* c=3"), "A: b=2* c=3"},
		{"clear all by us", lib(), base, ""},
		{"clear all by them", base, lib(), ""},
		{"clear all keeps a concurrent edit", lib(), lib("A: a=1 b=2* c=3", "B: d=edited"), "B: d=edited"},
		{"edit survives a section delete", lib("A: a=1 b=2* c=ours", "B: d=4"), lib("B: d=4"), "A: c=ours | B: d=4"},
		{"favorites from both sides", lib("A: a=1* b=2* c=3", "B: d=4"), lib("A: a=1 b=2 c=3", "B: d=4*"), "A: a=1* b=2 c=3 | B: d=4*"},
		{"our section order wins if we reordered", lib("B: d=4", "A: a=1 b=2* c=3"), lib("A: a=1 b=2* c=3 y=t", "B: d=4"), "B: d=4 | A: a=1 b=2* c=3 y=t"},
		{"their section order is kept", lib("A: a=ours b=2* c=3", "B: d=4"), lib("B: d=4", "A: a=1 b=2* c=3"), "B: d=4 | A: a=ours b=2* c=3"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			got := Merge(&base, tc.ours, tc.theirs)
			if show(got) != tc.want {
				t.Fatalf("\n got %s\nwant %s", show(got), tc.want)
			}
			// Saving again after a lost response must not change anything.
			if again := Merge(&base, tc.ours, got); tc.name == "conflict keeps both" && !again.Equal(got) {
				t.Fatalf("retry changed the result:\n got %s\nwant %s", show(again), show(got))
			}
		})
	}
}

func TestFirstSyncWithoutBaseMatchesByContentAndDeletesNothing(t *testing.T) {
	server := Normalize(Data{Sections: []models.CopySection{
		{SectionName: "Links", SectionButtons: []models.CopyButton{{ButtonName: "Blog", PasteValue: "new"}, {ButtonName: "Same", PasteValue: "s"}}},
	}})
	phone := Data{
		Sections: []models.CopySection{
			{SectionName: "Links", SectionButtons: []models.CopyButton{{ButtonName: "Blog", PasteValue: "old"}, {ButtonName: "Same", PasteValue: "s"}}},
			{SectionName: "Phone only", SectionButtons: []models.CopyButton{{ButtonName: "P", PasteValue: "p"}}},
		},
		// Placeholder positions, as older Android versions upload them.
		Favorites: []models.FavoriteButton{{ButtonName: "Same", PasteValue: "s", SectionID: 0, ButtonID: 0}},
	}
	got := Merge(nil, phone, server)
	if want := "Links: Blog=old Blog=new Same=s* | Phone only: P=p"; show(got) != want {
		t.Fatalf("\n got %s\nwant %s", show(got), want)
	}
	if got.Sections[0].ID != server.Sections[0].ID {
		t.Fatal("section ID was not kept")
	}
}

func TestNormalizeLinksLegacyFavorites(t *testing.T) {
	in := Data{
		Sections: []models.CopySection{{SectionName: "A", SectionButtons: []models.CopyButton{
			{ButtonName: "one", PasteValue: "1"}, {ButtonName: "two", PasteValue: "2"}, {ButtonName: "two", PasteValue: "2"}}}},
		Favorites: []models.FavoriteButton{
			{ButtonName: "two", PasteValue: "2", SectionID: 0, ButtonID: 2}, // right position
			{ButtonName: "one", PasteValue: "1", SectionID: 0, ButtonID: 1}, // wrong position
			{ButtonName: "gone", PasteValue: "text", SectionID: 9, ButtonID: 9},
		},
	}
	got := Normalize(in)
	var favs []string
	for _, f := range got.Favorites {
		favs = append(favs, fmt.Sprintf("%s@%d.%d", f.ButtonName, f.SectionID, f.ButtonID))
	}
	if s := strings.Join(favs, " "); s != "two@0.2 one@0.0 gone@1.0" {
		t.Fatalf("favorites: %s", s)
	}
	if got.Sections[1].SectionName != recoveredSection {
		t.Fatalf("lost favorite text was not recovered: %s", show(got))
	}
	if !Normalize(in).Equal(got) || !Normalize(got).Equal(got) {
		t.Fatal("normalizing is not stable")
	}
}

func TestNormalizeReplacesDuplicateIDs(t *testing.T) {
	got := Normalize(Data{Sections: []models.CopySection{{ID: "s", SectionButtons: []models.CopyButton{{ID: "x"}, {ID: "x"}}}}})
	b := got.Sections[0].SectionButtons
	if b[0].ID != "x" || b[1].ID == "x" || b[1].ID == "" {
		t.Fatalf("ids: %+v", b)
	}
}
