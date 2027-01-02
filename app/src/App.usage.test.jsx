import React from 'react';
import { render, screen, fireEvent, waitFor, cleanup, within } from '@testing-library/react';
import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import App from './App';
import { recentSnippets, mostUsedSnippets, searchSections } from './utils/usage';

const btn = (id, pasteValue = `text ${id}`) => ({ id, buttonName: id, pasteValue });
const user = { id: 'u1', username: 'boss', isAdmin: true };

// Keeps usage like the real server: one total per device, and an epoch.
function mockServer(buttons, { favorites = [], lihim = [] } = {}) {
  const server = { epoch: 0, devices: {}, uploads: [], offline: false, library: { revision: 1, sections: [{ id: 's', sectionName: 'Work', sectionButtons: buttons }], favorites } };
  const totals = () => {
    const sum = {};
    for (const items of Object.values(server.devices)) {
      for (const { snippetId, count, lastCopiedAt } of items) {
        sum[snippetId] ??= { snippetId, count: 0, lastCopiedAt: 0 };
        sum[snippetId].count += count;
        sum[snippetId].lastCopiedAt = Math.max(sum[snippetId].lastCopiedAt, lastCopiedAt);
      }
    }
    return { epoch: server.epoch, items: Object.values(sum) };
  };
  server.clear = () => Object.assign(server, { epoch: server.epoch + 1, devices: {} });
  global.fetch = vi.fn(async (url, opts = {}) => {
    if (server.offline) throw new TypeError('offline');
    let body = {};
    if (url === '/api/auth/me') body = { user };
    if (url === '/api/lihim/data') body = { sections: [{ id: 'l', sectionName: 'Hidden', sectionButtons: lihim }], favorites: [] };
    if (url === '/api/data') {
      if (opts.method === 'PUT') Object.assign(server.library, JSON.parse(opts.body), { revision: server.library.revision + 1 });
      body = server.library;
    }
    if (url === '/api/usage' && opts.method === 'DELETE') {
      server.clear();
      body = totals();
    } else if (url === '/api/usage') {
      const sent = JSON.parse(opts.body);
      server.uploads.push(sent);
      if (sent.epoch === null || sent.epoch === server.epoch) server.devices[sent.deviceId] = sent.items;
      body = totals();
    }
    return new Response(JSON.stringify(body), { status: 200 });
  });
  return server;
}

const pane = () => within(document.querySelector('.app-favorites'));
const openTab = (name) => fireEvent.click(pane().getByRole('tab', { name }));
const listed = () => [...document.querySelectorAll('.usage-item')].map((e) => e.textContent.replace(/text .*/, ''));
const card = (name) => [...document.querySelectorAll('.copy-btn')].find((e) => e.textContent.startsWith(name));
const copies = async (n) => waitFor(() => expect(navigator.clipboard.writeText).toHaveBeenCalledTimes(n));
const focus = () => window.dispatchEvent(new Event('focus'));

describe('Usage', () => {
  beforeEach(() => {
    localStorage.clear();
    localStorage.setItem('cpt_token', 'tok');
    localStorage.setItem('cpt_user', JSON.stringify(user));
    navigator.clipboard.writeText.mockClear();
  });
  afterEach(() => vi.restoreAllMocks());

  it('counts every way of copying, without contacting the server', async () => {
    const server = mockServer([btn('A'), btn('B'), btn('T', '{{x}}')], { favorites: [{ snippetId: 'B', buttonName: 'B', pasteValue: 'text B' }] });
    render(<App />);
    await screen.findByText('A');
    await waitFor(() => expect(server.uploads).toHaveLength(1));
    const requests = fetch.mock.calls.length;

    fireEvent.click(card('A'));
    await copies(1);
    fireEvent.keyDown(window, { key: '1' }); // favorite B
    await copies(2);
    fireEvent.click(document.querySelector('.fav-item')); // favorite B
    await copies(3);
    const search = screen.getByPlaceholderText('Search buttons or paste values...');
    search.focus();
    fireEvent.change(search, { target: { value: 'text B' } });
    fireEvent.keyDown(search, { key: 'Enter' }); // first result: B
    await copies(4);
    fireEvent.change(search, { target: { value: '' } });
    fireEvent.click(card('T'));
    fireEvent.change(await screen.findByLabelText(/^X/), { target: { value: '1' } });
    fireEvent.click(screen.getByText('Copy to Clipboard'));
    await copies(5);
    fireEvent.click(card('T'));
    fireEvent.click(await screen.findByText('Cancel')); // not a copy

    openTab('Most used');
    await waitFor(() => expect(listed()).toEqual(['B3×', 'T{…}1×{{x}}', 'A1×']));
    openTab('Recent');
    expect(listed()).toEqual(['T{…}{{x}}', 'B', 'A']);
    fireEvent.click(document.querySelectorAll('.usage-item')[2]); // A, from the list itself
    await copies(6);
    await waitFor(() => expect(listed()[0]).toBe('A'));
    expect(fetch.mock.calls.length).toBe(requests);

    focus();
    await waitFor(() => expect(server.uploads).toHaveLength(2));
    expect(Object.fromEntries(server.uploads[1].items.map((i) => [i.snippetId, i.count]))).toEqual({ A: 2, B: 3, T: 1 });
  });

  it('adds other devices, keeps offline copies, and survives renames but not deletes', async () => {
    const server = mockServer([btn('A'), btn('B')]);
    server.devices.phone = [{ snippetId: 'B', count: 4, lastCopiedAt: 1000 }, { snippetId: 'gone', count: 9, lastCopiedAt: 2000 }];
    render(<App />);
    await screen.findByText('A');
    openTab('Most used');
    await waitFor(() => expect(listed()).toEqual(['B4×']));
    server.offline = true;
    fireEvent.click(card('B'));
    await waitFor(() => expect(listed()).toEqual(['B5×']));
    cleanup();

    server.offline = false;
    server.library.sections[0].sectionButtons[1].buttonName = 'Renamed';
    render(<App />);
    openTab('Most used');
    await waitFor(() => expect(listed()).toEqual(['Renamed5×']));
    await waitFor(() => expect(server.uploads.at(-1).items).toHaveLength(1));
    focus(); // repeating an upload must not count twice
    await waitFor(() => expect(server.uploads.length).toBeGreaterThan(2));
    expect(listed()).toEqual(['Renamed5×']);

    server.library.sections[0].sectionButtons.pop();
    server.library.revision += 1;
    focus();
    await waitFor(() => expect(listed()).toEqual([]));
  });

  it('offers the snippet menu in the lists', async () => {
    const server = mockServer([btn('A'), btn('B')]);
    render(<App />);
    await screen.findByText('B');
    openTab('Recent');
    fireEvent.click(card('B'));
    await waitFor(() => expect(listed()).toEqual(['B']));
    fireEvent.contextMenu(document.querySelector('.usage-item'));
    fireEvent.click(screen.getByText('Edit'));
    fireEvent.change(screen.getByLabelText('Button Name'), { target: { value: 'B2' } });
    fireEvent.click(screen.getByText('Save Changes'));
    await waitFor(() => expect(listed()).toEqual(['B2']));
    await waitFor(() => expect(server.library.sections[0].sectionButtons.map((b) => b.buttonName)).toEqual(['A', 'B2']));
  });

  it('clears usage here and notices when another device cleared it', async () => {
    const server = mockServer([btn('A')]);
    render(<App />);
    await screen.findByText('A');
    openTab('Most used');
    fireEvent.click(card('A'));
    await waitFor(() => expect(listed()).toEqual(['A1×']));
    fireEvent.click(screen.getByLabelText('Open Settings Menu'));
    fireEvent.click(screen.getByText('Clear Usage Data'));
    await waitFor(() => expect(listed()).toEqual([]));
    expect(server.epoch).toBe(1);

    fireEvent.click(card('A'));
    await waitFor(() => expect(listed()).toEqual(['A1×']));
    server.clear();
    focus();
    await waitFor(() => expect(listed()).toEqual([]));
    expect(server.devices).toEqual({});
  });

  it('keeps usage when clearing fails', async () => {
    const server = mockServer([btn('A')]);
    render(<App />);
    await screen.findByText('A');
    openTab('Most used');
    fireEvent.click(card('A'));
    await waitFor(() => expect(listed()).toEqual(['A1×']));
    server.offline = true;
    fireEvent.click(screen.getByLabelText('Open Settings Menu'));
    fireEvent.click(screen.getByText('Clear Usage Data'));
    await screen.findByText(/Usage data was not cleared/);
    expect(listed()).toEqual(['A1×']);
  });

  it('records nothing in the lihim view', async () => {
    const server = mockServer([btn('A')], { lihim: [btn('quiet')] });
    render(<App />);
    await screen.findByText('A');
    for (let i = 0; i < 5; i++) fireEvent.click(screen.getByTestId('brand-title'));
    fireEvent.click(await screen.findByText('quiet'));
    await copies(1);
    expect(screen.queryByRole('tab')).not.toBeInTheDocument();
    fireEvent.click(screen.getByLabelText('Exit Lihim'));
    openTab('Recent');
    expect(listed()).toEqual([]);
    const before = server.uploads.length;
    focus();
    await waitFor(() => expect(server.uploads.length).toBeGreaterThan(before));
    expect(JSON.stringify(server.uploads) + localStorageText()).not.toContain('quiet');
  });
});

describe('ranking', () => {
  const sections = [
    { id: '1', sectionName: 'One', sectionButtons: [btn('log a'), btn('x', 'log'), btn('log b')] },
    { id: '2', sectionName: 'Two', sectionButtons: [btn('log c')] },
    { id: '3', sectionName: 'Logs', sectionButtons: [btn('other', 'z')] }
  ];
  const usage = new Map([['log b', { count: 2, last: 5 }], ['x', { count: 9, last: 1 }], ['log c', { count: 2, last: 7 }]]);
  const names = (query) => searchSections(sections, query, usage).map((s) => s.matchedButtons.map((b) => b.id));

  it('orders equal matches by usage and prefers matches in the name', () => {
    expect(names('log')).toEqual([['log c'], ['log b', 'log a', 'x'], ['other']]);
  });
  it('changes nothing without a query', () => {
    expect(names(' ')).toEqual([['log a', 'x', 'log b'], ['log c'], ['other']]);
  });
  it('limits both lists to 10', () => {
    const many = [{ sectionButtons: Array.from({ length: 12 }, (_, i) => btn(`b${i}`)) }];
    const all = new Map(many[0].sectionButtons.map((b, i) => [b.id, { count: 20 - i, last: i }]));
    expect(mostUsedSnippets(many, all).map((b) => b.id).slice(0, 2)).toEqual(['b0', 'b1']);
    expect(recentSnippets(many, all).map((b) => b.id)).toHaveLength(10);
    expect(recentSnippets(many, all)[0].id).toBe('b11');
  });
});
