// Helpers for the snippet library. Sections and snippets have stable IDs;
// favorites reference a snippet by `snippetId`.

export const newId = () => {
  if (globalThis.crypto?.randomUUID) return crypto.randomUUID();
  // randomUUID only exists on https and localhost.
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
};

/** Finds a snippet by ID. Returns its current position, or null if it is gone. */
export const findSnippet = (sections, id) => {
  for (let sectionIdx = 0; sectionIdx < sections.length; sectionIdx++) {
    const buttonIdx = sections[sectionIdx].sectionButtons.findIndex((b) => b.id === id);
    if (buttonIdx !== -1) return { sectionIdx, buttonIdx, button: sections[sectionIdx].sectionButtons[buttonIdx] };
  }
  return null;
};

/** Refreshes favorites from their snippets and drops those whose snippet is gone. */
export const linkFavorites = (sections, favorites) =>
  favorites.flatMap(({ snippetId }) => {
    const found = findSnippet(sections, snippetId);
    if (!found) return [];
    const { buttonName, pasteValue } = found.button;
    return [{ snippetId, buttonName, pasteValue, sectionId: found.sectionIdx, buttonId: found.buttonIdx }];
  });

/** Adds missing IDs, e.g. to data stored locally before IDs existed. */
export const withIds = ({ sections, favorites }) => {
  const withSectionIds = (sections || []).map((s) => ({
    ...s,
    id: s.id || newId(),
    sectionButtons: (s.sectionButtons || []).map((b) => ({ ...b, id: b.id || newId() }))
  }));
  const all = withSectionIds.flatMap((s) => s.sectionButtons);
  const linked = (favorites || []).flatMap((f) => {
    if (f.snippetId) return [f];
    const matches = (b) => b && b.buttonName === f.buttonName && b.pasteValue === f.pasteValue;
    const atPosition = withSectionIds[f.sectionId]?.sectionButtons[f.buttonId];
    const match = matches(atPosition) ? atPosition : all.find(matches);
    return match ? [{ ...f, snippetId: match.id }] : [];
  });
  return { sections: withSectionIds, favorites: linkFavorites(withSectionIds, linked) };
};

const fingerprint = ({ sections, favorites }) =>
  JSON.stringify([
    sections.map((s) => [s.id, s.sectionName, s.sectionButtons.map((b) => [b.id, b.buttonName, b.pasteValue])]),
    favorites.map((f) => f.snippetId)
  ]);

export const sameLibrary = (a, b) => fingerprint(a) === fingerprint(b);
