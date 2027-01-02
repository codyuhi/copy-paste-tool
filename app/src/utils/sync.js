import { loadSections, saveSections, loadFavorites, saveFavorites, loadSyncBase, saveSyncBase } from './storage';
import { getAuthToken, apiFetchUserData, apiSaveUserData } from './api';
import { withIds, sameLibrary } from './snippets';

/**
 * Keeps the regular (non-lihim) library in step with the server.
 *
 * `base` is the server state this tab last synced with. Local data that differs
 * from it has unsaved edits, which are sent together with the base so the server
 * can merge them with changes from other devices. `onContact` is called after every
 * successful exchange.
 */
export const createSync = ({ onChange, onStatus, onContact }) => {
  let data = { sections: [], favorites: [] };
  let base = null; // { userId, revision, sections, favorites }
  let userId = null;
  let running = null;
  let rerun = false;

  const persist = () => {
    saveSections(data.sections);
    saveFavorites(data.favorites);
    saveSyncBase(base);
  };
  const isDirty = () => !base || !sameLibrary(data, base);

  const save = async (sent) => {
    onStatus('saving');
    try {
      const res = await apiSaveUserData({
        ...sent,
        baseRevision: base?.revision ?? 0,
        ...(base && { base: { sections: base.sections, favorites: base.favorites } })
      });
      onStatus('saved');
      return res;
    } catch (err) {
      onStatus('error');
      throw err;
    }
  };

  const syncOnce = async () => {
    const sent = data;
    const sentBase = base;
    const sentUser = userId;
    let saved = Boolean(base) && isDirty();
    let res = saved ? await save(sent) : await apiFetchUserData();
    if (!base && !res?.sections?.length && sent.sections.length > 0) {
      // First sync of an account that has nothing on the server yet.
      res = await save(sent);
      saved = true;
    }
    if (sentUser !== userId) return; // signed out or switched accounts meanwhile
    if (!Array.isArray(res?.sections)) throw new Error('Unexpected sync response');

    if (data !== sent) {
      // Edited while the request was running. Those edits build on what was sent,
      // so make that the base and go again; the server merges the rest.
      if (saved || !sentBase) {
        base = { userId, revision: sentBase?.revision ?? 0, sections: sent.sections, favorites: sent.favorites };
        persist();
      }
      rerun = true;
      return;
    }
    const next = withIds(res);
    const changed = !sameLibrary(data, next);
    if (changed) data = next;
    base = { userId, revision: res.revision, ...next };
    persist();
    if (changed) onChange(data);
  };

  return {
    getData: () => data,

    /** Loads the local copy. Edits that never reached the server are kept. */
    load(user) {
      userId = user?.id ?? null;
      data = withIds({ sections: loadSections(), favorites: loadFavorites() });
      const stored = loadSyncBase();
      base = stored && (!user || stored.userId === userId) ? stored : null;
      return data;
    },

    /** Switches to a user who just signed in, keeping only their own local data. */
    signIn(user) {
      userId = user.id;
      if (base?.userId === userId) return data;
      data = { sections: [], favorites: [] };
      base = null;
      persist();
      return data;
    },

    signOut() {
      userId = null;
    },

    /** Records a local edit. Call sync() to send it. */
    edit(next) {
      data = next;
      persist();
    },

    /** Sends unsaved edits, or fetches newer data when there are none. */
    sync() {
      if (running) {
        rerun = true;
        return running;
      }
      running = (async () => {
        try {
          do {
            rerun = false;
            if (!getAuthToken() || !userId) return;
            await syncOnce();
          } while (rerun && isDirty());
          onContact?.();
        } finally {
          running = null;
        }
      })();
      return running;
    },

    /** Like sync(), but never settles for a request that was already on its way. */
    async refresh() {
      await running?.catch(() => {});
      return this.sync();
    }
  };
};
