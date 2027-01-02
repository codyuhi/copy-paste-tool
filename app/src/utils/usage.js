import { apiClearUsage, apiSendUsage, getAuthToken } from './api';
import { newId } from './snippets';

/**
 * Counts copies per snippet ID, separately from the library.
 *
 * `own` holds this browser's running totals, which are sent as they are: repeating
 * an upload changes nothing. `others` holds what the other devices add to them.
 * `epoch` changes when the user clears their usage on any device.
 */
const STORAGE_KEY = 'cpt_usage';
const LIST_LENGTH = 10;

const freshState = (userId) => ({ userId, deviceId: newId(), epoch: null, own: {}, others: {} });

export const createUsage = ({ onChange }) => {
  let userId = null;
  let running = null;

  // Read from storage every time, because other tabs count into the same totals.
  const read = () => {
    try {
      const state = JSON.parse(localStorage.getItem(STORAGE_KEY) || 'null');
      if (state?.userId === userId && state.deviceId && state.own && state.others) return state;
    } catch (err) {
      console.warn('Failed to read usage:', err);
    }
    return freshState(userId);
  };
  const show = (state) => {
    const totals = new Map();
    for (const part of [state.own, state.others]) {
      for (const [id, { count, last }] of Object.entries(part)) {
        const sum = totals.get(id) || { count: 0, last: 0 };
        totals.set(id, { count: sum.count + count, last: Math.max(sum.last, last) });
      }
    }
    onChange(totals);
  };
  const write = (state) => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
    } catch (err) {
      console.warn('Failed to store usage:', err);
    }
    show(state);
  };

  const syncOnce = async () => {
    const sent = read();
    write(sent); // keeps a new device ID
    const res = await apiSendUsage({
      deviceId: sent.deviceId,
      epoch: sent.epoch,
      items: Object.entries(sent.own).map(([snippetId, { count, last }]) => ({ snippetId, count, lastCopiedAt: last }))
    });
    if (!Array.isArray(res?.items)) return;
    const state = read();
    // Signed out, or cleared in another tab, while the request was running.
    if (state.deviceId !== sent.deviceId || state.epoch !== sent.epoch) return;

    const accepted = sent.epoch === null || sent.epoch === res.epoch;
    const sentCount = (id) => (Object.hasOwn(sent.own, id) ? sent.own[id].count : 0);
    const own = accepted
      ? state.own
      : // Cleared on another device: keep only what was copied since the upload.
        Object.fromEntries(
          Object.entries(state.own)
            .map(([id, { count, last }]) => [id, { count: count - sentCount(id), last }])
            .filter(([, { count }]) => count > 0)
        );
    const others = Object.fromEntries(
      res.items.map(({ snippetId, count, lastCopiedAt }) => [
        snippetId,
        { count: Math.max(0, count - (accepted ? sentCount(snippetId) : 0)), last: lastCopiedAt }
      ])
    );
    write({ ...state, epoch: res.epoch, own, others });
  };

  const exclusive = async (task) => {
    while (running) await running.catch(() => {});
    running = task();
    try {
      return await running;
    } finally {
      running = null;
    }
  };

  return {
    /** Shows the totals of the user who is signed in. */
    load(user) {
      userId = user?.id ?? null;
      show(read());
    },

    /** Counts a copy. It is sent along with the next sync. */
    record(id) {
      if (!userId || !id) return;
      const state = read();
      const previous = Object.hasOwn(state.own, id) ? state.own[id] : { count: 0, last: 0 };
      write({ ...state, own: { ...state.own, [id]: { count: previous.count + 1, last: Math.max(previous.last, Date.now()) } } });
    },

    /** Exchanges totals. Only call this when the server has just been contacted anyway. */
    async sync() {
      if (running || !userId || !getAuthToken()) return;
      try {
        await exclusive(syncOnce);
      } catch (err) {
        console.warn('Usage sync failed:', err);
      }
    },

    /** Forgets all usage on every device. */
    clear: () =>
      exclusive(async () => {
        const { epoch } = await apiClearUsage();
        write({ ...read(), epoch, own: {}, others: {} });
      })
  };
};

const NONE = { count: 0, last: 0 };
const allSnippets = (sections) => sections.flatMap((s) => s.sectionButtons);
const byCount = (usage) => (a, b) => {
  const [x, y] = [usage.get(a.id) || NONE, usage.get(b.id) || NONE];
  return y.count - x.count || y.last - x.last;
};

export const recentSnippets = (sections, usage) =>
  allSnippets(sections)
    .filter((b) => usage.has(b.id))
    .sort((a, b) => usage.get(b.id).last - usage.get(a.id).last)
    .slice(0, LIST_LENGTH);

export const mostUsedSnippets = (sections, usage) =>
  allSnippets(sections)
    .filter((b) => usage.has(b.id))
    .sort(byCount(usage))
    .slice(0, LIST_LENGTH);

/**
 * The sections and snippets that match a search. Matches in a name come before
 * matches in the text only, and equal matches are ordered by how often they are
 * copied. Without a query everything keeps its own order.
 */
export const searchSections = (sections, searchQuery, usage) => {
  const query = searchQuery.toLowerCase().trim();
  const indexed = sections.map((sec, originalIndex) => ({ ...sec, originalIndex, matchedButtons: sec.sectionButtons }));
  if (!query) return indexed;

  const inName = (b) => b.buttonName.toLowerCase().includes(query);
  const compare = (a, b) => inName(b) - inName(a) || byCount(usage)(a, b);
  const matches = [];
  const onlySectionName = [];
  for (const sec of indexed) {
    const matchedButtons = sec.sectionButtons
      .filter((b) => inName(b) || b.pasteValue.toLowerCase().includes(query))
      .sort(compare);
    if (matchedButtons.length > 0) matches.push({ ...sec, matchedButtons });
    else if (sec.sectionName.toLowerCase().includes(query)) onlySectionName.push(sec);
  }
  matches.sort((a, b) => compare(a.matchedButtons[0], b.matchedButtons[0]));
  return [...matches, ...onlySectionName];
};
