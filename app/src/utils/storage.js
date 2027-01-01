export const loadSections = () => {
  try {
    const data = localStorage.getItem('allSections');
    if (!data) return [];
    const parsed = JSON.parse(data);
    return Array.isArray(parsed) ? parsed : [];
  } catch (err) {
    console.error('Failed to parse allSections from localStorage:', err);
    return [];
  }
};

export const saveSections = (sections) => {
  try {
    localStorage.setItem('allSections', JSON.stringify(sections));
  } catch (err) {
    console.error('Failed to save allSections to localStorage:', err);
  }
};

export const loadFavorites = () => {
  try {
    const data = localStorage.getItem('favoriteButtons');
    if (!data) return [];
    const parsed = JSON.parse(data);
    return Array.isArray(parsed) ? parsed : [];
  } catch (err) {
    console.error('Failed to parse favoriteButtons from localStorage:', err);
    return [];
  }
};

export const saveFavorites = (favorites) => {
  try {
    localStorage.setItem('favoriteButtons', JSON.stringify(favorites));
  } catch (err) {
    console.error('Failed to save favoriteButtons to localStorage:', err);
  }
};

// The server state the local copy was last synced with (see sync.js).
export const loadSyncBase = () => {
  try {
    const base = JSON.parse(localStorage.getItem('cpt_sync_base') || 'null');
    return base && Array.isArray(base.sections) && Array.isArray(base.favorites) ? base : null;
  } catch (err) {
    console.error('Failed to parse sync state from localStorage:', err);
    return null;
  }
};

export const saveSyncBase = (base) => {
  try {
    if (base) {
      localStorage.setItem('cpt_sync_base', JSON.stringify(base));
    } else {
      localStorage.removeItem('cpt_sync_base');
    }
  } catch (err) {
    console.error('Failed to save sync state to localStorage:', err);
  }
};
