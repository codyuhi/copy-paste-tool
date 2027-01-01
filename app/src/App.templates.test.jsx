import React from 'react';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import App from './App';

const btn = (buttonName, pasteValue) => ({ id: buttonName, buttonName, pasteValue });
const user = { id: 'u1', username: 'boss', isAdmin: true };

function mockServer(buttons, lihimButtons = []) {
  const library = (sectionName, sectionButtons) => ({ revision: 1, sections: [{ id: sectionName, sectionName, sectionButtons }], favorites: [] });
  global.fetch = vi.fn(async (url, opts = {}) => {
    let body = url === '/api/auth/me' ? { user } : url === '/api/lihim/data' ? library('Hidden', lihimButtons) : library('Work', buttons);
    if (opts.method === 'PUT') body = { revision: 2, ...JSON.parse(opts.body) };
    return new Response(JSON.stringify(body), { status: 200 });
  });
}
const copied = () => navigator.clipboard.writeText.mock.calls.map((c) => c[0]);

describe('Placeholders', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    localStorage.setItem('cpt_token', 'tok');
    localStorage.setItem('cpt_user', JSON.stringify(user));
    navigator.clipboard.writeText.mockClear();
  });
  afterEach(() => vi.restoreAllMocks());

  it('copies without a prompt when nothing has to be entered', async () => {
    mockServer([btn('Log', '{{date}} {{snippet:Sig}}'), btn('Sig', 'Ana')]);
    render(<App />);
    fireEvent.click(await screen.findByText('Log'));
    await waitFor(() => expect(copied()).toHaveLength(1));
    expect(copied()[0]).toMatch(/^\d{4}-\d\d-\d\d Ana$/);
    expect(screen.queryByText('Fill Template')).not.toBeInTheDocument();
  });

  it('prefills defaults and remembered values, and offers choices', async () => {
    localStorage.setItem('cpt_template_vars', JSON.stringify({ app: 'web', env: 'prod' }));
    mockServer([btn('Deploy', '{{app}} {{env=dev|prod}} {{ns=default}}')]);
    render(<App />);
    fireEvent.click(await screen.findByText('Deploy'));
    expect((await screen.findByLabelText(/^App/)).value).toBe('web');
    expect(screen.getByLabelText(/^Ns/).value).toBe('default');
    const env = screen.getByLabelText(/^Env/);
    expect(env.tagName).toBe('SELECT');
    expect(env.value).toBe('dev');
    fireEvent.change(env, { target: { value: 'prod' } });
    fireEvent.click(screen.getByText('Copy to Clipboard'));
    await waitFor(() => expect(copied()).toEqual(['web prod default']));
  });

  it('explains a broken reference and copies nothing', async () => {
    mockServer([btn('Loop', '{{snippet:Loop}}'), btn('Gone', '{{snippet:Nope}}')]);
    render(<App />);
    fireEvent.click(await screen.findByText('Loop'));
    await screen.findByText(/"Loop" includes itself/);
    fireEvent.click(screen.getByText('Gone'));
    await screen.findByText(/There is no snippet named "Nope"/);
    expect(copied()).toEqual([]);
  });

  it('stores nothing that is entered in the lihim view', async () => {
    mockServer([btn('Open', '{{snippet:Key}}')], [btn('Key', '{{pin}}')]);
    render(<App />);
    await screen.findByText('Open');
    for (let i = 0; i < 5; i++) fireEvent.click(screen.getByTestId('brand-title'));
    fireEvent.click(await screen.findByText('Key'));
    fireEvent.change(await screen.findByLabelText(/^Pin/), { target: { value: 'quiet-1' } });
    fireEvent.click(screen.getByText('Copy to Clipboard'));
    await waitFor(() => expect(copied()).toEqual(['quiet-1']));

    fireEvent.click(screen.getByText('Add Button'));
    fireEvent.change(screen.getByLabelText('Paste Value'), { target: { value: 'quiet-2' } });
    const stored = vi.spyOn(Object.getPrototypeOf(sessionStorage), 'setItem');
    fireEvent.click(screen.getByLabelText('Exit Lihim'));
    await screen.findByText('Open');
    fireEvent.click(screen.getByText('Add Button'));
    expect(screen.getByLabelText('Paste Value').value).toBe('');
    expect(stored.mock.calls.flat().join()).not.toContain('quiet');
    const session = Object.keys(sessionStorage).map((k) => sessionStorage.getItem(k)).join();
    expect(localStorageText() + session).not.toContain('quiet');

    // Snippets of the lihim view can't be inserted from the regular one.
    fireEvent.click(screen.getByText('Open'));
    await screen.findByText(/There is no snippet named "Key"/);
  });
});
