import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { apiGetMe, getAuthToken } from './api';

const reply = (status, body = '{}', type = 'application/json') => async () =>
  new Response(body, { status, headers: { 'Content-Type': type } });

beforeEach(() => localStorage.setItem('cpt_token', 'tok'));
afterEach(() => {
  localStorage.clear();
  vi.unstubAllGlobals();
});

it.each([
  ['a rejected token', reply(401)],
  ['a deleted account', reply(404, '{"error":"User not found"}')],
])('signs out after %s', async (_, answer) => {
  vi.stubGlobal('fetch', answer);
  expect(await apiGetMe()).toBeNull();
  expect(getAuthToken()).toBeNull();
});

it.each([
  ['a server error', reply(502)],
  ['a missing route', reply(404, '404 page not found', 'text/plain')],
  ['a waking page', reply(200, '<html></html>', 'text/html')],
  ['a lost connection', async () => { throw new TypeError('Failed to fetch'); }],
])('stays signed in after %s', async (_, answer) => {
  vi.stubGlobal('fetch', answer);
  await expect(apiGetMe()).rejects.toThrow();
  expect(getAuthToken()).toBe('tok');
});
