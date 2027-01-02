import React, { useState } from 'react';
import { hasPlaceholders } from '../utils/templates';

const TABS = [
  ['favorites', 'Favorites'],
  ['recent', 'Recent'],
  ['most-used', 'Most used']
];

const UsageList = ({ snippets, usage, showCount, onCopy, onContextMenu }) => {
  if (snippets.length === 0) {
    return <div className="favorites-empty">Snippets you copy will show up here.</div>;
  }
  return (
    <div className="favorites-list">
      {snippets.map((snippet) => (
        <button
          key={snippet.id}
          className="fav-item usage-item"
          onClick={() => onCopy(snippet)}
          onContextMenu={(e) => onContextMenu(e, 'button', { id: snippet.id })}
          title={snippet.pasteValue}
        >
          <div className="usage-item-head">
            <span className="fav-item-name">{snippet.buttonName}</span>
            {hasPlaceholders(snippet.pasteValue) && (
              <span className="template-indicator-pill" title="Dynamic template placeholder">{`{…}`}</span>
            )}
            {showCount && <span className="usage-count" title="Times copied">{usage.get(snippet.id).count}×</span>}
          </div>
          <div className="fav-item-preview">{snippet.pasteValue}</div>
        </button>
      ))}
    </div>
  );
};

const FavoritesPane = ({
  favorites, recent, mostUsed, usage, showUsage, onCopy, onContextMenu, onRemoveFavorite, isAltPressed
}) => {
  const [tab, setTab] = useState('favorites');
  return (
    <aside className="app-favorites">
      <div className="favorites-header-row">
        <div className="favorites-title">Favorites Pane</div>
        {favorites.length > 0 && (
          <span className="favorites-count-badge">{favorites.length}</span>
        )}
      </div>
      
      <hr style={{ borderColor: 'var(--border-color)', borderStyle: 'solid', borderWidth: '0.5px 0 0 0', margin: '0' }} />

      {showUsage && (
        <div className="pane-tabs" role="tablist" aria-label="Quick access">
          {TABS.map(([id, label]) => (
            <button key={id} type="button" role="tab" aria-selected={tab === id} className="pane-tab" onClick={() => setTab(id)}>
              {label}
            </button>
          ))}
        </div>
      )}

      {tab !== 'favorites' ? (
        <UsageList
          snippets={tab === 'recent' ? recent : mostUsed}
          usage={usage}
          showCount={tab === 'most-used'}
          onCopy={onCopy}
          onContextMenu={onContextMenu}
        />
      ) : favorites.length === 0 ? (
        <div className="favorites-empty">
          <svg xmlns="http://www.w3.org/2000/svg" width="36" height="36" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.5" style={{ opacity: 0.4, margin: '0 auto 12px' }}>
            <polygon points="12 2 15.09 8.26 22 9.27 17 14.14 18.18 21.02 12 17.77 5.82 21.02 7 14.14 2 9.27 8.91 8.26 12 2"></polygon>
          </svg>
          <div style={{ fontWeight: 600, marginBottom: '6px' }}>No Favorites Added Yet</div>
          <span style={{ fontSize: '12px', opacity: 0.75, lineHeight: 1.5 }}>
            Tap the options menu (⋯) or right-click any snippet in the main panel to add it here for 1-tap access.
          </span>
        </div>
      ) : (
        <div className="favorites-list">
          {favorites.map((fav, idx) => {
            const isTemplated = hasPlaceholders(fav.pasteValue);
            return (
              <div key={fav.snippetId} className="fav-item-row">
                <button
                  className="fav-item"
                  onClick={() => onCopy(fav)}
                  onContextMenu={(e) => onContextMenu(e, 'favorite', fav.snippetId)}
                  title={fav.pasteValue}
                >
                  <div className="fav-item-name" style={{ display: 'flex', alignItems: 'center', gap: '6px' }}>
                    {idx < 9 ? (
                      <span 
                        className={`hotkey-badge ${isAltPressed ? 'alt-active' : ''}`}
                        title={`Quick-copy shortcut: ${idx + 1}`}
                      >
                        {idx + 1}
                      </span>
                    ) : (
                      <svg xmlns="http://www.w3.org/2000/svg" width="13" height="13" viewBox="0 0 24 24" fill="var(--warning-color)" stroke="#eab308" strokeWidth="2" style={{ flexShrink: 0 }}>
                        <polygon points="12 2 15.09 8.26 22 9.27 17 14.14 18.18 21.02 12 17.77 5.82 21.02 7 14.14 2 9.27 8.91 8.26 12 2"></polygon>
                      </svg>
                    )}
                    {fav.buttonName}
                    {isTemplated && (
                      <span className="template-indicator-pill" title="Dynamic template placeholder">{`{…}`}</span>
                    )}
                  </div>
                  <div className="fav-item-preview">{fav.pasteValue}</div>
                </button>
                <button
                  type="button"
                  className="fav-item-remove-btn"
                  onClick={(e) => {
                    e.stopPropagation();
                    if (onRemoveFavorite) {
                      onRemoveFavorite(fav.snippetId);
                    } else {
                      onContextMenu(e, 'favorite', fav.snippetId);
                    }
                  }}
                  aria-label={`Remove ${fav.buttonName} from favorites`}
                  title="Remove favorite"
                >
                  <svg xmlns="http://www.w3.org/2000/svg" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round">
                    <line x1="18" y1="6" x2="6" y2="18"></line>
                    <line x1="6" y1="6" x2="18" y2="18"></line>
                  </svg>
                </button>
              </div>
            );
          })}
        </div>
      )}
    </aside>
  );
};

export default FavoritesPane;
