import React, { useCallback, useEffect, useRef, useState } from 'react';

const itemTitle = (item) => (item.kind === 'section' ? item.sectionName : item.snippets[0].buttonName);
const formatTime = (time) => new Date(time).toLocaleString([], { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });

/**
 * Trash items or earlier versions, each of which can be restored or permanently
 * deleted. The items are kept in this component only, never in localStorage.
 */
const HistoryList = ({ note, emptyText, load, onRestore, onDelete, onEmpty }) => {
  const [items, setItems] = useState(null); // null while loading
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const loadRef = useRef(load);
  loadRef.current = load;
  const mountedRef = useRef(true);

  const reload = useCallback(async () => {
    try {
      const next = await loadRef.current();
      if (mountedRef.current) setItems(next);
    } catch (err) {
      console.warn('Could not load history:', err);
      if (mountedRef.current) setError('Could not reach the server. Try again when you are online.');
    }
  }, []);

  useEffect(() => {
    mountedRef.current = true;
    reload();
    return () => {
      mountedRef.current = false;
    };
  }, [reload]);

  const run = async (action) => {
    setBusy(true);
    setError('');
    let failure = '';
    try {
      await action();
    } catch (err) {
      failure = err instanceof TypeError ? 'Could not reach the server. Nothing was changed.' : err.message;
    }
    await reload();
    if (!mountedRef.current) return;
    if (failure) setError(failure);
    setBusy(false);
  };

  const remove = (item) => {
    if (confirm(`Permanently delete "${itemTitle(item)}"? This cannot be undone.`)) run(() => onDelete(item));
  };
  const empty = () => {
    if (confirm('Permanently delete everything in Trash? This cannot be undone.')) run(onEmpty);
  };

  return (
    <div className="history">
      <p className="history-note">{note}</p>
      {error && (
        <div className="history-error" role="alert">
          <span>{error}</span>
          <button type="button" className="btn btn-cancel" disabled={busy} onClick={() => run(async () => {})}>Retry</button>
        </div>
      )}
      {!items && !error && <p className="history-note">Loading...</p>}
      {items?.length === 0 && <p className="history-empty">{emptyText}</p>}
      {items?.length > 0 && (
        <ul className="history-list">
          {items.map((item) => (
            <li key={item.id} className="history-item">
              <div className="history-head">
                <span className="history-title">{itemTitle(item)}</span>
                <span className="history-expiry">Expires {formatTime(item.expiresAt)}</span>
              </div>
              <div className="history-meta">
                {item.kind === 'section' && `Section, ${item.snippets.length} ${item.snippets.length === 1 ? 'button' : 'buttons'}. Deleted `}
                {item.kind === 'snippet' && `From ${item.sectionName}. Deleted `}
                {item.kind === 'version' && 'Replaced '}
                {formatTime(item.createdAt)}
              </div>
              <pre className="history-value">
                {item.kind === 'section' ? item.snippets.map((s) => s.buttonName).join('\n') : item.snippets[0].pasteValue}
              </pre>
              <div className="history-actions">
                <button type="button" className="btn btn-cancel danger-text" disabled={busy} onClick={() => remove(item)}>
                  Delete Forever
                </button>
                <button type="button" className="btn btn-primary" disabled={busy} onClick={() => run(() => onRestore(item))}>
                  Restore
                </button>
              </div>
            </li>
          ))}
        </ul>
      )}
      {onEmpty && items?.length > 0 && (
        <button type="button" className="btn btn-danger" disabled={busy} onClick={empty}>Empty Trash</button>
      )}
    </div>
  );
};

export default HistoryList;
