import React from 'react';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import App from './App';

const item = (id, over = {}) => ({
  id,
  kind: 'snippet',
  sectionName: 'Work',
  snippets: [{ id: 's-' + id, buttonName: id, pasteValue: 'value of ' + id }],
  createdAt: new Date(2027, 0, 1, 9, 30).toISOString(),
  expiresAt: new Date(2027, 0, 8, 9, 30).toISOString(),
  ...over
});

// Requests are logged as "METHOD /path". Restoring adds the item to the library.
function mockServer({ prefix = '', trash = [], versions = [] } = {}) {
  const server = { log: [], offline: false, trash, versions, revision: 1 };
  const libraries = {
    '/api': [{ id: 'w', sectionName: 'Work', sectionButtons: [{ id: 'hi', buttonName: 'Hi', pasteValue: 'new text' }] }],
    '/api/lihim': [{ id: 'h', sectionName: 'Hidden', sectionButtons: [{ id: 'hh', buttonName: 'Secret', pasteValue: 'x' }] }]
  };
  const own = `/api${prefix}`;
  const reply = (body, status = 200) => new Response(JSON.stringify(body), { status });
  global.fetch = vi.fn(async (url, opts = {}) => {
    const method = opts.method || 'GET';
    server.log.push(`${method} ${url}`);
    if (server.offline) throw new TypeError('offline');
    if (url === '/api/auth/me') return reply({ user: { id: 'u1', username: 'boss', isAdmin: true } });
    const base = url.replace(/\/data$/, '');
    if (libraries[base]) {
      if (method === 'PUT') {
        libraries[base] = JSON.parse(opts.body).sections;
        server.revision++;
      }
      return reply({ sections: libraries[base], favorites: [], revision: server.revision });
    }
    if (url === `${own}/trash`) {
      if (method === 'DELETE') server.trash = [];
      return reply({ items: server.trash });
    }
    if (url.endsWith('/versions')) return reply({ items: server.versions });
    const [, id, restore] = url.match(/\/history\/([^/]+)(\/restore)?$/) || [];
    const found = [...server.trash, ...server.versions].find((i) => i.id === id);
    if (!found) return reply({ error: 'This item has expired or was already removed' }, 404);
    server.trash = server.trash.filter((i) => i.id !== id);
    if (restore) {
      libraries[own] = [{ ...libraries[own][0], sectionButtons: [...libraries[own][0].sectionButtons, ...found.snippets] }];
      server.revision++;
    }
    return reply({ success: true });
  });
  return server;
}

const openTrash = () => {
  fireEvent.click(screen.getByLabelText('Open Settings Menu'));
  fireEvent.click(screen.getByText('Open Trash'));
};
const dialog = () => within(screen.getByRole('dialog'));

describe('Trash and history', () => {
  beforeEach(() => {
    localStorage.clear();
    localStorage.setItem('cpt_token', 'tok');
    localStorage.setItem('cpt_user', JSON.stringify({ id: 'u1', username: 'boss', isAdmin: true }));
    window.confirm = vi.fn(() => true);
  });
  afterEach(() => vi.restoreAllMocks());

  it('shows when items expire and restores one into the library', async () => {
    const server = mockServer({ trash: [item('Old')] });
    render(<App />);
    await screen.findByRole('heading', { name: 'Work' });
    openTrash();
    await dialog().findByText('value of Old');
    expect(dialog().getByText(/^Expires Jan 8.*9:30/)).toBeInTheDocument();
    fireEvent.click(dialog().getByText('Restore'));
    await dialog().findByText('Trash is empty.');
    expect(server.log).toContain('POST /api/history/Old/restore');
    await waitFor(() => expect(localStorageText()).toContain('value of Old'));
  });

  it('asks before permanently deleting one item or everything', async () => {
    const server = mockServer({ trash: [item('A'), item('B'), item('C')] });
    render(<App />);
    await screen.findByRole('heading', { name: 'Work' });
    openTrash();
    await dialog().findByText('value of A');

    window.confirm.mockReturnValueOnce(false);
    fireEvent.click(dialog().getAllByText('Delete Forever')[0]);
    expect(server.log.some((l) => l.startsWith('DELETE'))).toBe(false);

    fireEvent.click(dialog().getAllByText('Delete Forever')[0]);
    await waitFor(() => expect(dialog().queryByText('value of A')).not.toBeInTheDocument());
    await waitFor(() => expect(dialog().getByText('Empty Trash')).toBeEnabled());

    window.confirm.mockReturnValueOnce(false);
    fireEvent.click(dialog().getByText('Empty Trash'));
    expect(server.log).not.toContain('DELETE /api/trash');
    fireEvent.click(dialog().getByText('Empty Trash'));
    await dialog().findByText('Trash is empty.');
    expect(server.log).toContain('DELETE /api/trash');
  });

  it('opens earlier versions from the snippet menu', async () => {
    const server = mockServer({ versions: [item('v1', { kind: 'version', snippets: [{ id: 'hi', buttonName: 'Hi', pasteValue: 'old text' }] })] });
    render(<App />);
    await screen.findByRole('heading', { name: 'Work' });
    fireEvent.contextMenu(screen.getByText('Hi'));
    fireEvent.click(screen.getByText('History'));
    await dialog().findByText('old text');
    expect(server.log).toContain('GET /api/snippets/hi/versions');
    fireEvent.click(dialog().getByText('Restore'));
    await waitFor(() => expect(server.log).toContain('POST /api/history/v1/restore'));
  });

  it('explains that it needs the server when offline, and can retry', async () => {
    const server = mockServer({ trash: [item('Old')] });
    render(<App />);
    await screen.findByRole('heading', { name: 'Work' });
    server.offline = true;
    openTrash();
    await dialog().findByText(/Could not reach the server/);
    server.offline = false;
    fireEvent.click(dialog().getByText('Retry'));
    await dialog().findByText('value of Old');
  });

  it('keeps lihim trash in the lihim view and out of localStorage', async () => {
    const server = mockServer({ prefix: '/lihim', trash: [item('Quiet', { sectionName: 'Hidden' })] });
    render(<App />);
    await screen.findByRole('heading', { name: 'Work' });
    for (let i = 0; i < 5; i++) fireEvent.click(screen.getByTestId('brand-title'));
    await screen.findByRole('heading', { name: 'Hidden' });
    openTrash();
    await dialog().findByText('value of Quiet');
    fireEvent.click(dialog().getByText('Restore'));
    await dialog().findByText('Trash is empty.');
    await screen.findByText('Quiet');
    expect(server.log).toContain('POST /api/lihim/history/Quiet/restore');
    expect(server.log.some((l) => l.includes('/api/trash') || l.includes('/api/history'))).toBe(false);
    expect(localStorageText()).not.toContain('Quiet');
  });
});
