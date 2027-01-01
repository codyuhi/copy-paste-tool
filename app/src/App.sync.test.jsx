import React from 'react';
import { render, screen, fireEvent, waitFor, within, cleanup } from '@testing-library/react';
import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import App from './App';

const btn = (id, pasteValue = id) => ({ id, buttonName: id, pasteValue });
const favorite = (id, sectionId, buttonId) => ({ snippetId: id, buttonName: id, pasteValue: id, sectionId, buttonId });

// A server that stores what it is sent. `onPut` can change or delay a save.
function mockServer(initial) {
  const server = { revision: 5, sections: [], favorites: [], ...initial, puts: [], offline: false, onPut: null };
  const reply = (body) => new Response(JSON.stringify(body), { status: 200 });
  const state = () => ({ revision: server.revision, sections: server.sections, favorites: server.favorites });
  global.fetch = vi.fn(async (url, opts = {}) => {
    if (server.offline) throw new TypeError('offline');
    if (url === '/api/auth/me') return reply({ user: { id: 'u1', username: 'cody' } });
    if (url === '/api/auth/login') return reply({ token: 'tok', user: { id: 'u1', username: 'cody' } });
    if (url !== '/api/data') return reply({});
    if (opts.method === 'PUT') {
      const body = JSON.parse(opts.body);
      server.puts.push(body);
      Object.assign(server, { revision: server.revision + 1, sections: body.sections, favorites: body.favorites });
      const response = state();
      await server.onPut?.(server.puts.length);
      return reply(response);
    }
    return reply(state());
  });
  return server;
}

const addSection = (name) => {
  fireEvent.click(screen.getByText('Create Section'));
  fireEvent.change(screen.getByLabelText('Section Name'), { target: { value: name } });
  fireEvent.click(screen.getByText('Submit'));
};
const names = (body) => body.sections.map((s) => s.sectionName);

describe('Sync', () => {
  beforeEach(() => {
    localStorage.clear();
    localStorage.setItem('cpt_token', 'tok');
    localStorage.setItem('cpt_user', JSON.stringify({ id: 'u1', username: 'cody' }));
  });
  afterEach(() => vi.restoreAllMocks());

  it('saves an edit together with the version it is based on, and uploads nothing otherwise', async () => {
    const server = mockServer({ sections: [{ id: 's1', sectionName: 'One', sectionButtons: [] }] });
    render(<App />);
    await screen.findByRole('heading', { name: 'One' });
    window.dispatchEvent(new Event('focus'));
    await new Promise((r) => setTimeout(r, 20));
    expect(server.puts).toHaveLength(0);

    addSection('Two');
    await waitFor(() => expect(server.puts).toHaveLength(1));
    expect(server.puts[0].baseRevision).toBe(5);
    expect(names(server.puts[0].base)).toEqual(['One']);
    expect(names(server.puts[0])).toEqual(['One', 'Two']);
  });

  it('keeps an offline edit across a reload and sends it later', async () => {
    const server = mockServer({ sections: [{ id: 's1', sectionName: 'One', sectionButtons: [] }] });
    render(<App />);
    await screen.findByRole('heading', { name: 'One' });
    server.offline = true;
    addSection('Offline');
    await screen.findByTitle('Cloud Sync Status');
    cleanup();

    server.offline = false;
    render(<App />);
    await waitFor(() => expect(server.puts).toHaveLength(1));
    expect(names(server.puts[0])).toEqual(['One', 'Offline']);
    expect(server.puts[0].baseRevision).toBe(5);
  });

  it('keeps an unsent edit when the same user has to sign in again', async () => {
    const server = mockServer({ sections: [{ id: 's1', sectionName: 'One', sectionButtons: [] }] });
    render(<App />);
    await screen.findByRole('heading', { name: 'One' });
    server.offline = true;
    addSection('Offline');
    cleanup();
    localStorage.removeItem('cpt_token');
    localStorage.removeItem('cpt_user');

    server.offline = false;
    render(<App />);
    fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'cody' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'password123' } });
    fireEvent.submit(screen.getByLabelText('Username').closest('form'));
    await waitFor(() => expect(server.puts).toHaveLength(1));
    expect(names(server.puts[0])).toEqual(['One', 'Offline']);
  });

  it('sends an edit made while another save is still running', async () => {
    const server = mockServer({ sections: [{ id: 's1', sectionName: 'One', sectionButtons: [] }] });
    let release;
    server.onPut = (n) => (n === 1 ? new Promise((r) => { release = r; }) : null);
    render(<App />);
    await screen.findByRole('heading', { name: 'One' });
    addSection('Two');
    await waitFor(() => expect(release).toBeTypeOf('function'));
    addSection('Three');
    release();
    await waitFor(() => expect(server.puts).toHaveLength(2));
    expect(names(server.puts[1])).toEqual(['One', 'Two', 'Three']);
    // Based on what the first save sent, so the server can tell the two apart.
    expect(names(server.puts[1].base)).toEqual(['One', 'Two']);
    await screen.findByRole('heading', { name: 'Three' });
  });

  it('never changes the wrong favorite, even if its stored position is wrong', async () => {
    const server = mockServer({
      sections: [{ id: 's1', sectionName: 'One', sectionButtons: [btn('first'), btn('second')] }],
      favorites: [favorite('second', 0, 0)]
    });
    render(<App />);
    await screen.findByRole('heading', { name: 'One' });

    fireEvent.click(screen.getByLabelText('Options for first'));
    fireEvent.click(await screen.findByText(/^Edit/));
    fireEvent.change(screen.getByLabelText('Button Name'), { target: { value: 'renamed' } });
    fireEvent.submit(screen.getByLabelText('Button Name').closest('form'));
    await waitFor(() => expect(server.puts).toHaveLength(1));
    expect(server.puts[0].favorites).toEqual([favorite('second', 0, 1)]);

    fireEvent.click(screen.getByLabelText('Options for renamed'));
    fireEvent.click(await screen.findByText(/^Delete(?! Section)/));
    await waitFor(() => expect(server.puts).toHaveLength(2));
    expect(server.puts[1].favorites).toEqual([favorite('second', 0, 0)]);
    expect(within(document.querySelector('.app-favorites')).getByText('second', { selector: '.fav-item-name' })).toBeInTheDocument();
  });
});
