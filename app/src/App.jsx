import React, { useState, useEffect, useRef, useCallback, useMemo } from 'react';
import Sidebar from './components/Sidebar';
import MainContent from './components/MainContent';
import FavoritesPane from './components/FavoritesPane';
import ContextMenu from './components/ContextMenu';
import Modals from './components/Modals';
import TemplateModal from './components/TemplateModal';
import AuthView from './components/AuthView';
import { createSync } from './utils/sync';
import { createUsage, mostUsedSnippets, recentSnippets, searchSections } from './utils/usage';
import { findSnippet, linkFavorites, newId, withIds } from './utils/snippets';
import { getAuthToken, getStoredUser, apiGetMe, apiLogout, apiFetchLihimData, apiSaveLihimData, apiFetchTrash, apiFetchVersions, apiRestoreItem, apiDeleteItem, apiEmptyTrash } from './utils/api';
import { parseTemplate, renderTemplate } from './utils/templates';
import ThemeToggle from './components/ThemeToggle';

// Tapping the header title this many times in quick succession toggles the
// lihim view (admins only).
const LIHIM_TAPS = 5;
const LIHIM_TAP_WINDOW_MS = 2500;

function App() {
  // App States
  const [sections, setSections] = useState([]);
  const [favorites, setFavorites] = useState([]);
  const [searchQuery, setSearchQuery] = useState('');
  
  // Auth & Cloud Sync States
  const [user, setUser] = useState(() => getStoredUser());
  const [syncStatus, setSyncStatus] = useState('idle'); // 'idle' | 'saving' | 'saved' | 'error'
  const syncTimeoutRef = useRef(null);

  // Mobile Tab State: 'snippets' | 'sections' | 'favorites'
  const [mobileTab, setMobileTab] = useState('snippets');

  // Modal / Selection States
  const [activeModal, setActiveModal] = useState(null); // 'section-add' | 'button-add' | 'button-edit' | 'settings' | 'import' | 'export' | 'reorder-sections'
  const [activeSectionIdx, setActiveSectionIdx] = useState(null);
  const [activeButtonCoords, setActiveButtonCoords] = useState(null); // { id, sectionIdx, buttonIdx }
  const addTargetIdRef = useRef(null); // ID of the section the add-button form is for
  
  // Custom Context Menu State
  const [contextMenu, setContextMenu] = useState({
    x: 0,
    y: 0,
    visible: false,
    type: null, // 'button' | 'favorite'
    data: null // coords or index
  });

  // Toast Notification State
  const [toast, setToast] = useState({ visible: false, message: '', isError: false });
  const toastTimeoutRef = useRef(null);

  // Template Prompt State (COPY-4)
  const [templatePrompt, setTemplatePrompt] = useState(null); // { name, template, usageId }

  // Keyboard Navigation & Hotkeys State (COPY-5)
  const [keyboardNavIndex, setKeyboardNavIndex] = useState(-1);
  const [isAltPressed, setIsAltPressed] = useState(false);
  const searchInputRef = useRef(null);

  // Active Section navigation tracker (highlight sidebar item based on scroll/click)
  const [activeSectionId, setActiveSectionId] = useState('top');

  // Lihim view: sections/favorites hold the decrypted lihim set, which lives only
  // in memory (never localStorage) and is saved straight to the encrypted store.
  const [isLihim, setIsLihim] = useState(false);
  const lihimRef = useRef(false);
  // Bumped on every switch between views so late async results for the other
  // view are dropped instead of overwriting what is on screen.
  const viewGenRef = useRef(0);
  const lihimTapsRef = useRef([]);
  const lihimSaveRef = useRef(null); // the newest lihim save

  const showSyncStatus = useCallback((status) => {
    if (syncTimeoutRef.current) clearTimeout(syncTimeoutRef.current);
    setSyncStatus(status);
    if (status === 'saved') {
      syncTimeoutRef.current = setTimeout(() => setSyncStatus('idle'), 2500);
    }
  }, []);

  // Copies per snippet ID, from all devices. Nothing in the lihim view is counted.
  const [usage, setUsage] = useState(() => new Map());
  const [usageSync] = useState(() => createUsage({ onChange: setUsage }));
  const recent = useMemo(() => recentSnippets(sections, usage), [sections, usage]);
  const mostUsed = useMemo(() => mostUsedSnippets(sections, usage), [sections, usage]);

  // The regular library. It keeps syncing behind the lihim view without showing.
  const [librarySync] = useState(() => createSync({
    onChange: (data) => {
      if (lihimRef.current) return;
      setSections(data.sections);
      setFavorites(data.favorites);
    },
    onStatus: (status) => {
      if (!lihimRef.current) showSyncStatus(status);
    },
    // Usage only travels when the server is awake anyway.
    onContact: () => usageSync.sync()
  }));

  // Show an edit, store it locally and send it to the server
  const commit = async (newSections, newFavorites) => {
    const linked = linkFavorites(newSections, newFavorites);
    setSections(newSections);
    setFavorites(linked);

    try {
      if (lihimRef.current) {
        showSyncStatus('saving');
        lihimSaveRef.current = apiSaveLihimData(newSections, linked);
        await lihimSaveRef.current;
        showSyncStatus('saved');
      } else {
        librarySync.edit({ sections: newSections, favorites: linked });
        await librarySync.sync();
      }
    } catch (err) {
      console.error('Failed to save:', err);
      showSyncStatus('error');
    }
  };

  // Load initial state and verify session
  useEffect(() => {
    const local = librarySync.load(getStoredUser());
    setSections(local.sections);
    setFavorites(local.favorites);
    usageSync.load(getStoredUser());

    const initAuthAndSync = async () => {
      if (!getAuthToken()) return;
      try {
        const currentUser = await apiGetMe();
        setUser(currentUser || null);
        if (currentUser) await librarySync.sync();
      } catch (err) {
        console.warn('Initial session sync failed:', err);
      }
    };

    initAuthAndSync();
  }, [librarySync, usageSync]);

  const sectionsRef = useRef(sections);
  sectionsRef.current = sections;
  const favoritesRef = useRef(favorites);
  favoritesRef.current = favorites;

  // Auto-sync when returning to tab, switching devices or coming back online
  useEffect(() => {
    const handleVisibilitySync = async () => {
      if (!getAuthToken()) return;
      const gen = viewGenRef.current;
      try {
        if (lihimRef.current) {
          const fetched = await apiFetchLihimData();
          if (gen !== viewGenRef.current || !fetched) return;
          const data = withIds(fetched);
          if (JSON.stringify(sectionsRef.current) !== JSON.stringify(data.sections)) {
            setSections(data.sections);
          }
          if (JSON.stringify(favoritesRef.current) !== JSON.stringify(data.favorites)) {
            setFavorites(data.favorites);
          }
          return;
        }
        await librarySync.sync();
      } catch (err) {
        console.warn('Background sync error:', err);
      }
    };

    window.addEventListener('focus', handleVisibilitySync);
    window.addEventListener('online', handleVisibilitySync);
    const onVisibilityChange = () => {
      if (document.visibilityState === 'visible') {
        handleVisibilitySync();
      }
    };
    document.addEventListener('visibilitychange', onVisibilityChange);

    return () => {
      window.removeEventListener('focus', handleVisibilitySync);
      window.removeEventListener('online', handleVisibilitySync);
      document.removeEventListener('visibilitychange', onVisibilityChange);
      if (syncTimeoutRef.current) clearTimeout(syncTimeoutRef.current);
    };
  }, [librarySync]);

  // Display Toast Notification
  const showToast = (message, isError = false) => {
    if (toastTimeoutRef.current) {
      clearTimeout(toastTimeoutRef.current);
    }
    setToast({ visible: true, message, isError });
    toastTimeoutRef.current = setTimeout(() => {
      setToast((t) => ({ ...t, visible: false }));
    }, isError ? 6000 : 3000);
  };

  // Cleanup timeout on unmount
  useEffect(() => {
    return () => {
      if (toastTimeoutRef.current) clearTimeout(toastTimeoutRef.current);
    };
  }, []);

  // Flattened searchable snippets for keyboard navigation (COPY-5)
  const flattenedButtons = useMemo(
    () => searchSections(sections, searchQuery, usage).flatMap((sec) => sec.matchedButtons),
    [sections, searchQuery, usage]
  );

  // Reset keyboard navigation index when search query changes
  useEffect(() => {
    setKeyboardNavIndex(-1);
  }, [searchQuery]);

  // Low-level Clipboard Copy execution
  const performCopy = async (name, value, usageId) => {
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) {
        await navigator.clipboard.writeText(value);
      } else {
        // Fallback
        const textarea = document.createElement('textarea');
        textarea.value = value;
        textarea.style.position = 'fixed';
        textarea.style.opacity = '0';
        document.body.appendChild(textarea);
        textarea.select();
        document.execCommand('copy');
        document.body.removeChild(textarea);
      }
      showToast(`Copied "${name}" text data to clipboard!`);
      if (usageId) usageSync.record(usageId);
    } catch (err) {
      console.error('Failed to copy to clipboard:', err);
      showToast('Failed to copy text.');
    }
  };

  // Copy a snippet, first asking for values if it has fields to fill in (COPY-4, COPY-9)
  // Accepts a snippet or a favorite.
  const handleCopy = async ({ id, snippetId, buttonName: name, pasteValue: value }) => {
    const usageId = lihimRef.current ? null : (snippetId ?? id);
    let template;
    try {
      template = parseTemplate(value, sections.flatMap((s) => s.sectionButtons));
    } catch (err) {
      showToast(`Can't copy "${name}". ${err.message}`, true);
      return;
    }
    if (template.fields.length > 0) {
      setTemplatePrompt({ name, template, usageId });
      return;
    }
    await performCopy(name, renderTemplate(template), usageId);
  };

  // Confirm and copy interpolated template (COPY-4)
  const handleConfirmTemplate = async (interpolatedText) => {
    const { name, usageId } = templatePrompt;
    setTemplatePrompt(null);
    await performCopy(name, interpolatedText, usageId);
  };

  // Global Keyboard Shortcuts (COPY-5)
  useEffect(() => {
    const handleKeyDown = (e) => {
      if (e.key === 'Alt') {
        setIsAltPressed(true);
      }

      const activeEl = document.activeElement;
      const isInputActive = activeEl && (
        activeEl.tagName === 'INPUT' ||
        activeEl.tagName === 'TEXTAREA' ||
        activeEl.isContentEditable ||
        activeEl.tagName === 'SELECT'
      );

      // 1. Search focus: Cmd+K / Ctrl+K
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        searchInputRef.current?.focus();
        searchInputRef.current?.select();
        return;
      }

      // 2. Search focus: '/' when not typing in an input and no modal is open
      if (e.key === '/' && !isInputActive && !activeModal && !templatePrompt) {
        e.preventDefault();
        searchInputRef.current?.focus();
        searchInputRef.current?.select();
        return;
      }

      // If active modal or template dialog is open, skip general shortcuts
      if (activeModal || templatePrompt) {
        return;
      }

      // 3. Quick-copy hotkeys: numbers 1-9 to copy top pinned favorites
      if (!isInputActive && !e.metaKey && !e.ctrlKey && e.key >= '1' && e.key <= '9') {
        const favIdx = parseInt(e.key, 10) - 1;
        if (favorites[favIdx]) {
          e.preventDefault();
          handleCopy(favorites[favIdx]);
        }
        return;
      }

      // 4. Arrow Navigation
      if (e.key === 'ArrowDown') {
        if (flattenedButtons.length > 0) {
          e.preventDefault();
          setKeyboardNavIndex((prev) => {
            const next = prev < flattenedButtons.length - 1 ? prev + 1 : 0;
            return next;
          });
        }
        return;
      }

      if (e.key === 'ArrowUp') {
        if (flattenedButtons.length > 0) {
          e.preventDefault();
          setKeyboardNavIndex((prev) => {
            const next = prev > 0 ? prev - 1 : flattenedButtons.length - 1;
            return next;
          });
        }
        return;
      }

      // 5. Enter key to copy
      if (e.key === 'Enter') {
        if (isInputActive && activeEl === searchInputRef.current) {
          if (flattenedButtons.length > 0) {
            e.preventDefault();
            const targetIdx = keyboardNavIndex >= 0 && keyboardNavIndex < flattenedButtons.length
              ? keyboardNavIndex
              : 0;
            const target = flattenedButtons[targetIdx];
            handleCopy(target);
          }
        } else if (!isInputActive && keyboardNavIndex >= 0 && keyboardNavIndex < flattenedButtons.length) {
          e.preventDefault();
          const target = flattenedButtons[keyboardNavIndex];
          handleCopy(target);
        }
        return;
      }

      // 6. Escape key
      if (e.key === 'Escape') {
        if (activeEl === searchInputRef.current) {
          if (searchQuery) {
            setSearchQuery('');
          } else {
            searchInputRef.current.blur();
          }
        }
        setKeyboardNavIndex(-1);
      }
    };

    const handleKeyUp = (e) => {
      if (e.key === 'Alt') {
        setIsAltPressed(false);
      }
    };

    const handleWindowBlur = () => {
      setIsAltPressed(false);
    };

    window.addEventListener('keydown', handleKeyDown);
    window.addEventListener('keyup', handleKeyUp);
    window.addEventListener('blur', handleWindowBlur);

    return () => {
      window.removeEventListener('keydown', handleKeyDown);
      window.removeEventListener('keyup', handleKeyUp);
      window.removeEventListener('blur', handleWindowBlur);
    };
  }, [favorites, activeModal, templatePrompt, flattenedButtons, keyboardNavIndex, searchQuery]);

  // Section CRUD Operations
  const handleAddSection = (name) => {
    commit([...sections, { id: newId(), sectionName: name, sectionButtons: [] }], favorites);
    showToast(`Created section "${name}"`);
  };

  const handleDeleteSection = (index) => {
    const sec = sections[index];
    if (confirm(`Move the section "${sec.sectionName}" and all of its buttons to Trash? You can restore it for 7 days.`)) {
      commit(sections.filter((s) => s.id !== sec.id), favorites);
      showToast(`Moved section "${sec.sectionName}" to Trash`);
    }
  };

  // Button CRUD Operations. Snippets are looked up by ID, because a sync can move
  // them while a menu or form is open.
  const replaceButtons = (sectionIdx, update) =>
    sections.map((sec, idx) => (idx === sectionIdx ? { ...sec, sectionButtons: update(sec.sectionButtons) } : sec));

  const handleSetActiveSection = (index) => {
    setActiveSectionIdx(index);
    addTargetIdRef.current = sections[index]?.id ?? null;
  };

  const handleAddButton = (_secIdx, buttonName, pasteValue) => {
    const sectionIdx = sections.findIndex((s) => s.id === addTargetIdRef.current);
    if (sectionIdx === -1) {
      showToast('That section was deleted on another device.');
      return;
    }
    commit(replaceButtons(sectionIdx, (btns) => [...btns, { id: newId(), buttonName, pasteValue }]), favorites);
    showToast(`Created button "${buttonName}"`);
  };

  const handleEditButton = (_secIdx, _btnIdx, buttonName, pasteValue) => {
    const { id } = activeButtonCoords;
    const found = findSnippet(sections, id);
    if (!found) {
      showToast('That button was deleted on another device.');
      return;
    }
    commit(
      replaceButtons(found.sectionIdx, (btns) => btns.map((b) => (b.id === id ? { ...b, buttonName, pasteValue } : b))),
      favorites
    );
    showToast(`Updated button "${buttonName}"`);
  };

  const handleDeleteButton = ({ id }) => {
    const found = findSnippet(sections, id);
    if (!found) return;
    const { buttonName } = found.button;
    if (confirm(`Move the button "${buttonName}" to Trash? You can restore it for 7 days.`)) {
      commit(replaceButtons(found.sectionIdx, (btns) => btns.filter((b) => b.id !== id)), favorites);
      showToast(`Moved button "${buttonName}" to Trash`);
    }
  };

  // Favorites Operations
  const handleAddFavorite = ({ id }) => {
    const found = findSnippet(sections, id);
    if (!found) return;
    const { buttonName } = found.button;
    if (favorites.some((fav) => fav.snippetId === id)) {
      showToast(`"${buttonName}" is already favorited!`);
      return;
    }
    commit(sections, [...favorites, { snippetId: id }]);
    showToast(`Added "${buttonName}" to Favorites!`);
  };

  const handleRemoveFavorite = (snippetId) => {
    const fav = favorites.find((f) => f.snippetId === snippetId);
    if (!fav) return;
    commit(sections, favorites.filter((f) => f.snippetId !== snippetId));
    showToast(`Removed "${fav.buttonName}" from Favorites`);
  };

  // Reorder Sections. Only the order is taken from the dialog, whose copy of the
  // sections may be older than what is on screen.
  const handleReorderSections = (newOrder) => {
    const rank = new Map(newOrder.map((sec, idx) => [sec.id, idx]));
    const rankOf = (sec) => rank.get(sec.id) ?? rank.size;
    commit([...sections].sort((a, b) => rankOf(a) - rankOf(b)), favorites);
    showToast('Sections reordered successfully!');
  };

  // Import JSON Data
  const handleImportData = (importedSections) => {
    const imported = withIds({ sections: importedSections, favorites: [] });
    commit([...sections, ...imported.sections], favorites);
    showToast(`Successfully imported ${importedSections.length} sections!`);
  };

  // Clear all data
  const handleClearAll = () => {
    commit([], []);
    showToast('Moved everything to Trash.');
  };

  // Trash and earlier versions live on the server, so unsent edits go first and the
  // library is fetched again after a restore.
  const flushEdits = async () => {
    if (!lihimRef.current) {
      await librarySync.refresh();
      return;
    }
    try {
      await lihimSaveRef.current;
    } catch {
      lihimSaveRef.current = apiSaveLihimData(sectionsRef.current, favoritesRef.current);
      await lihimSaveRef.current;
    }
  };
  const history = {
    loadTrash: async () => {
      await flushEdits();
      return apiFetchTrash(lihimRef.current);
    },
    loadVersions: async (snippetId) => {
      await flushEdits();
      return apiFetchVersions(lihimRef.current, snippetId);
    },
    restore: async (item) => {
      const gen = viewGenRef.current;
      const lihim = lihimRef.current;
      await flushEdits();
      await apiRestoreItem(lihim, item.id);
      if (!lihim) {
        await librarySync.refresh();
      } else {
        const fetched = await apiFetchLihimData();
        if (!fetched || gen !== viewGenRef.current) return;
        const data = withIds(fetched);
        setSections(data.sections);
        setFavorites(data.favorites);
      }
      showToast(`Restored "${item.kind === 'section' ? item.sectionName : item.snippets[0].buttonName}"`);
    },
    remove: (item) => apiDeleteItem(lihimRef.current, item.id),
    emptyTrash: () => apiEmptyTrash(lihimRef.current)
  };

  const handleClearUsage = async () => {
    if (!confirm('Clear the Recent and Most used lists on all your devices? Your snippets and favorites are kept.')) return;
    try {
      await usageSync.clear();
      showToast('Cleared usage data');
    } catch (err) {
      showToast(`Usage data was not cleared. ${err.message}`, true);
    }
  };

  // Auth Success Handler
  const handleAuthSuccess = async (newUser) => {
    setUser(newUser);
    const local = librarySync.signIn(newUser);
    usageSync.load(newUser);
    setSections(local.sections);
    setFavorites(local.favorites);
    try {
      await librarySync.sync();
    } catch (err) {
      console.error('Failed to load user data on login:', err);
    }
  };

  // Switch between the regular and lihim views, resetting transient UI state.
  const switchView = (lihim, lihimData) => {
    const data = lihim ? withIds(lihimData) : librarySync.getData();
    viewGenRef.current += 1;
    lihimRef.current = lihim;
    setIsLihim(lihim);
    setSections(data.sections);
    setFavorites(data.favorites);
    setSearchQuery('');
    setKeyboardNavIndex(-1);
    setActiveModal(null);
    setTemplatePrompt(null);
    setContextMenu((m) => ({ ...m, visible: false }));
    setActiveSectionIdx(null);
    setActiveButtonCoords(null);
    setActiveSectionId('top');
    setMobileTab('snippets');
    setSyncStatus('idle');
  };

  const handleTitleTap = async () => {
    if (!user?.isAdmin) return;
    const now = Date.now();
    const taps = [...lihimTapsRef.current, now].filter((t) => now - t < LIHIM_TAP_WINDOW_MS);
    lihimTapsRef.current = taps;
    if (taps.length < LIHIM_TAPS) return;
    lihimTapsRef.current = [];

    if (lihimRef.current) {
      switchView(false);
      return;
    }
    const gen = viewGenRef.current;
    try {
      const data = await apiFetchLihimData();
      if (data && gen === viewGenRef.current) switchView(true, data);
    } catch (err) {
      console.warn('Could not open view:', err);
    }
  };

  // Sign out Handler
  const handleLogout = async () => {
    if (lihimRef.current) switchView(false);
    await apiLogout();
    librarySync.signOut();
    usageSync.load(null);
    setUser(null);
    setSyncStatus('idle');
    showToast('Signed out successfully');
  };

  // Scroll to section element smoothly
  const handleScrollToSection = (idx) => {
    setMobileTab('snippets');
    setTimeout(() => {
      const el = document.getElementById(`section-${idx}`);
      if (el) {
        el.scrollIntoView({ behavior: 'smooth' });
        setActiveSectionId(`section-${idx}`);
      }
    }, 50);
  };

  // Context Menu Trigger Hook
  const handleContextMenuTrigger = (e, type, data) => {
    if (e && e.preventDefault) e.preventDefault();
    setContextMenu({
      x: e?.clientX ?? (window.innerWidth / 2),
      y: e?.clientY ?? (window.innerHeight / 2),
      visible: true,
      type,
      data
    });
  };

  // Route Custom Dialog Callbacks
  const handleContextMenuAction = (action, data) => {
    if (action === 'favorite') {
      handleAddFavorite(data);
    } else if (action === 'edit') {
      const found = findSnippet(sections, data.id);
      if (!found) return;
      setActiveButtonCoords({ id: data.id, sectionIdx: found.sectionIdx, buttonIdx: found.buttonIdx });
      setActiveModal('button-edit');
    } else if (action === 'history') {
      const found = findSnippet(sections, data.id);
      if (!found) return;
      setActiveButtonCoords({ ...data, buttonName: found.button.buttonName });
      setActiveModal('history');
    } else if (action === 'delete') {
      handleDeleteButton(data);
    } else if (action === 'remove-favorite') {
      handleRemoveFavorite(data);
    }
  };

  // Modals settings transition route
  const handleSettingsNav = (sectionsData, mode) => {
    if (mode === 'import') {
      setActiveModal('import');
    } else if (mode === 'export') {
      setActiveModal('export');
    } else {
      setActiveModal('reorder-sections');
    }
  };

  // Gate unauthenticated visitors with centered Auth screen
  if (!user) {
    return (
      <div className="app-container">
        <AuthView 
          onSuccess={handleAuthSuccess}
          localSections={sections}
          localFavorites={favorites}
          showToast={showToast}
        />
        <div className={`toast ${toast.visible ? 'show' : ''} ${toast.isError ? 'error' : ''}`}>
          {toast.message}
        </div>
      </div>
    );
  }

  return (
    <div className={`app-container tab-${mobileTab}${isLihim ? ' lihim' : ''}`}>
      {/* Header Banner */}
      <header className="app-header">
        <div className="header-left">
          <button 
            className="settings-btn" 
            onClick={() => setActiveModal('settings')}
            title="Open Menu"
            aria-label="Open Settings Menu"
          >
            <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round">
              <circle cx="12" cy="12" r="3"></circle>
              <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z"></path>
            </svg>
          </button>
          <span
            className="brand-title"
            onClick={handleTitleTap}
            data-testid="brand-title"
          >
            {isLihim ? 'Lihim' : 'Chat Agent Tool'}
          </span>
          {isLihim && (
            <button
              type="button"
              className="btn-lihim-exit"
              onClick={() => switchView(false)}
              title="Exit Lihim"
              aria-label="Exit Lihim"
            >
              Exit
            </button>
          )}
        </div>
        
        <div className="header-right">
          <div className={`sync-indicator ${syncStatus}`} title="Cloud Sync Status">
            {syncStatus === 'saving' && (
              <>
                <svg xmlns="http://www.w3.org/2000/svg" width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5">
                  <path d="M21.5 2v6h-6M21.34 15.57a10 10 0 1 1-.57-8.38l5.67-5.67"></path>
                </svg>
                <span>Saving...</span>
              </>
            )}
            {syncStatus === 'saved' && (
              <>
                <svg xmlns="http://www.w3.org/2000/svg" width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5">
                  <polyline points="20 6 9 17 4 12"></polyline>
                </svg>
                <span>Saved</span>
              </>
            )}
            {syncStatus === 'error' && (
              <>
                <svg xmlns="http://www.w3.org/2000/svg" width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5">
                  <circle cx="12" cy="12" r="10"></circle>
                  <line x1="12" y1="8" x2="12" y2="12"></line>
                  <line x1="12" y1="16" x2="12.01" y2="16"></line>
                </svg>
                <span>Offline</span>
              </>
            )}
            {syncStatus === 'idle' && (
              <>
                <svg xmlns="http://www.w3.org/2000/svg" width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
                  <path d="M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9Z"></path>
                </svg>
                <span>Synced</span>
              </>
            )}
          </div>

          <div className="user-badge" title={`Signed in as ${user.username}`}>
            <svg xmlns="http://www.w3.org/2000/svg" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
              <path d="M19 21v-2a4 4 0 0 0-4-4H9a4 4 0 0 0-4 4v2"></path>
              <circle cx="12" cy="7" r="4"></circle>
            </svg>
            <span>{user.username}</span>
          </div>
          <button 
            className="btn-auth-logout" 
            onClick={handleLogout}
            title="Sign Out"
            aria-label="Sign Out"
          >
            Sign Out
          </button>

          <span className="brand-version">Version 2.1.0</span>
          <ThemeToggle />
        </div>
      </header>

      {/* Navigation Sidebar */}
      <Sidebar 
        sections={sections}
        onOpenModal={setActiveModal}
        activeSectionId={activeSectionId}
        onScrollToSection={handleScrollToSection}
        onNavigateMobile={() => setMobileTab('snippets')}
      />

      {/* Central Content Panel */}
      <MainContent 
        sections={sections}
        usage={usage}
        searchQuery={searchQuery}
        onSearchChange={setSearchQuery}
        onCopy={handleCopy}
        onContextMenu={handleContextMenuTrigger}
        onOpenModal={setActiveModal}
        onDeleteSection={handleDeleteSection}
        onSetActiveSection={handleSetActiveSection}
        onNavigateToSections={() => setMobileTab('sections')}
        searchInputRef={searchInputRef}
        keyboardNavIndex={keyboardNavIndex}
        isAltPressed={isAltPressed}
      />

      {/* Favorites Sidebar */}
      <FavoritesPane 
        key={isLihim ? 'lihim' : 'regular'}
        favorites={favorites}
        recent={recent}
        mostUsed={mostUsed}
        usage={usage}
        showUsage={!isLihim}
        onCopy={handleCopy}
        onContextMenu={handleContextMenuTrigger}
        onRemoveFavorite={handleRemoveFavorite}
        isAltPressed={isAltPressed}
      />

      {/* Mobile Bottom Navigation Bar (Visible on screens < 1024px) */}
      <nav className="mobile-bottom-nav" aria-label="Mobile Navigation">
        <button
          className={`mobile-nav-tab ${mobileTab === 'snippets' ? 'active' : ''}`}
          onClick={() => setMobileTab('snippets')}
          type="button"
          aria-label="Snippets"
        >
          <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
            <rect width="14" height="14" x="8" y="8" rx="2" ry="2"></rect>
            <path d="M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2"></path>
          </svg>
          <span>Snippets</span>
        </button>

        <button
          className={`mobile-nav-tab ${mobileTab === 'sections' ? 'active' : ''}`}
          onClick={() => setMobileTab('sections')}
          type="button"
          aria-label="Sections"
        >
          <div className="mobile-tab-icon-wrap">
            <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="M4 22V4c0-.5.2-1 .6-1.4C5 2.2 5.5 2 6 2h8l6 6v14c0 .5-.2 1-.6 1.4-.4.4-.9.6-1.4.6H6c-.5 0-1-.2-1.4-.6-.4-.4-.6-.9-.6-1.4Z"></path>
              <path d="M14 2v6h6"></path>
            </svg>
            {sections.length > 0 && <span className="mobile-tab-counter">{sections.length}</span>}
          </div>
          <span>Sections</span>
        </button>

        <button
          className={`mobile-nav-tab ${mobileTab === 'favorites' ? 'active' : ''}`}
          onClick={() => setMobileTab('favorites')}
          type="button"
          aria-label="Favorites"
        >
          <div className="mobile-tab-icon-wrap">
            <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <polygon points="12 2 15.09 8.26 22 9.27 17 14.14 18.18 21.02 12 17.77 5.82 21.02 7 14.14 2 9.27 8.91 8.26 12 2"></polygon>
            </svg>
            {favorites.length > 0 && <span className="mobile-tab-counter">{favorites.length}</span>}
          </div>
          <span>Favorites</span>
        </button>

        <button
          className="mobile-nav-tab"
          onClick={() => setActiveModal('settings')}
          type="button"
          aria-label="Menu"
        >
          <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
            <circle cx="12" cy="12" r="3"></circle>
            <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z"></path>
          </svg>
          <span>Menu</span>
        </button>
      </nav>

      {/* Custom Right-Click Context Menu / Mobile Action Sheet */}
      <ContextMenu 
        x={contextMenu.x}
        y={contextMenu.y}
        visible={contextMenu.visible}
        type={contextMenu.type}
        data={contextMenu.data}
        onClose={() => setContextMenu({ ...contextMenu, visible: false })}
        onAction={handleContextMenuAction}
      />

      {/* Modals Management Layer */}
      <Modals 
        activeModal={activeModal}
        onClose={() => setActiveModal(null)}
        sections={sections}
        onAddSection={activeSectionIdx === null && activeModal === 'settings' ? handleSettingsNav : handleAddSection}
        onAddButton={handleAddButton}
        onEditButton={handleEditButton}
        activeSectionIdx={activeSectionIdx}
        activeButtonCoords={activeButtonCoords}
        onReorderSections={handleReorderSections}
        onImportData={handleImportData}
        onClearAll={handleClearAll}
        onClearUsage={isLihim ? null : handleClearUsage}
        onOpenTrash={() => setActiveModal('trash')}
        history={history}
        keepDrafts={!isLihim}
        user={user}
        onLogout={handleLogout}
      />

      {/* Dynamic Variable Template Modal (COPY-4) */}
      <TemplateModal
        isOpen={!!templatePrompt}
        onClose={() => setTemplatePrompt(null)}
        templateData={templatePrompt}
        remember={!isLihim}
        onConfirm={handleConfirmTemplate}
      />

      {/* Floating Snackbar Toast */}
      <div className={`toast ${toast.visible ? 'show' : ''} ${toast.isError ? 'error' : ''}`}>
        {toast.message}
      </div>
    </div>
  );
}

export default App;
