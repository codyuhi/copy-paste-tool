// API client for authentication and persistent cloud synchronization

const API_BASE = '/api';

export const getAuthToken = () => {
  try {
    return localStorage.getItem('cpt_token');
  } catch {
    return null;
  }
};

export const setAuthToken = (token) => {
  try {
    if (token) {
      localStorage.setItem('cpt_token', token);
    } else {
      localStorage.removeItem('cpt_token');
    }
  } catch (err) {
    console.error('Failed to set auth token:', err);
  }
};

export const getStoredUser = () => {
  try {
    const raw = localStorage.getItem('cpt_user');
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
};

export const setStoredUser = (user) => {
  try {
    if (user) {
      localStorage.setItem('cpt_user', JSON.stringify(user));
    } else {
      localStorage.removeItem('cpt_user');
    }
  } catch (err) {
    console.error('Failed to store user:', err);
  }
};

export const clearAuth = () => {
  setAuthToken(null);
  setStoredUser(null);
};

const authHeaders = () => {
  const token = getAuthToken();
  const headers = { 'Content-Type': 'application/json' };
  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }
  return headers;
};

export const apiRegister = async ({ username, password, initialSections = [], initialFavorites = [] }) => {
  const res = await fetch(`${API_BASE}/auth/register`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      username,
      password,
      initialSections,
      initialFavorites
    })
  });

  const data = await res.json();
  if (!res.ok) {
    throw new Error(data.error || 'Failed to create account');
  }

  setAuthToken(data.token);
  setStoredUser(data.user);
  return data;
};

export const apiLogin = async ({ username, password }) => {
  const res = await fetch(`${API_BASE}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, password })
  });

  const data = await res.json();
  if (!res.ok) {
    throw new Error(data.error || 'Invalid credentials');
  }

  setAuthToken(data.token);
  setStoredUser(data.user);
  return data;
};

export const apiLogout = async () => {
  try {
    await fetch(`${API_BASE}/auth/logout`, {
      method: 'POST',
      headers: authHeaders()
    });
  } catch {
    // Ignore network error on logout
  } finally {
    clearAuth();
  }
};

export const apiGetMe = async () => {
  const token = getAuthToken();
  if (!token) return null;

  const res = await fetch(`${API_BASE}/auth/me`, {
    headers: authHeaders()
  });

  if (!res.ok) {
    // A 401, or the API's own JSON 404 for a deleted account, ends the session.
    const isJson = (res.headers.get('Content-Type') || '').includes('application/json');
    if (res.status === 401 || (res.status === 404 && isJson)) {
      clearAuth();
      return null;
    }
    throw new Error('Could not reach the server');
  }

  const data = await res.json();
  setStoredUser(data.user);
  return data.user;
};

export const apiFetchUserData = async () => {
  const res = await fetch(`${API_BASE}/data`, {
    headers: authHeaders()
  });

  if (!res.ok) {
    if (res.status === 401) {
      clearAuth();
    }
    throw new Error('Failed to fetch user data');
  }

  return await res.json();
};

// Sends the full library plus what it is based on; returns the merged result.
export const apiSaveUserData = async (payload) => {
  const token = getAuthToken();
  if (!token) return null;

  const res = await fetch(`${API_BASE}/data`, {
    method: 'PUT',
    headers: authHeaders(),
    body: JSON.stringify(payload)
  });

  if (!res.ok) {
    if (res.status === 401) {
      clearAuth();
    }
    throw new Error('Failed to save data to server');
  }

  return await res.json();
};

// Lihim (private, encrypted-at-rest) snippets. Admin only; every refusal is a
// 404, which is reported as null. Lihim data is never written to localStorage.
export const apiFetchLihimData = async () => {
  if (!getAuthToken()) return null;
  const res = await fetch(`${API_BASE}/lihim/data`, {
    headers: authHeaders(),
    cache: 'no-store'
  });
  if (res.status === 404) return null;
  if (!res.ok) {
    throw new Error('Failed to fetch data');
  }
  return await res.json();
};

export const apiSaveLihimData = async (sections, favorites) => {
  if (!getAuthToken()) throw new Error('Not signed in');
  const res = await fetch(`${API_BASE}/lihim/data`, {
    method: 'PUT',
    headers: authHeaders(),
    body: JSON.stringify({ sections, favorites })
  });
  if (!res.ok) {
    throw new Error('Failed to save data to server');
  }
  return await res.json();
};

// Trash and earlier versions. Items expire on the server, so there is no local copy.
const historyRequest = async (lihim, method, path) => {
  const res = await fetch(`${API_BASE}${lihim ? '/lihim' : ''}${path}`, {
    method,
    headers: authHeaders(),
    cache: 'no-store'
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(body.error || 'The server could not be reached.');
  return body;
};

export const apiFetchTrash = async (lihim) => (await historyRequest(lihim, 'GET', '/trash')).items;
export const apiFetchVersions = async (lihim, snippetId) =>
  (await historyRequest(lihim, 'GET', `/snippets/${encodeURIComponent(snippetId)}/versions`)).items;
export const apiRestoreItem = (lihim, id) => historyRequest(lihim, 'POST', `/history/${id}/restore`);
export const apiDeleteItem = (lihim, id) => historyRequest(lihim, 'DELETE', `/history/${id}`);
export const apiEmptyTrash = (lihim) => historyRequest(lihim, 'DELETE', '/trash');

// Copy counts (see usage.js).
const usageRequest = async (method, body) => {
  const res = await fetch(`${API_BASE}/usage`, { method, headers: authHeaders(), body: body && JSON.stringify(body) });
  if (!res.ok) throw new Error('The server could not be reached.');
  return await res.json();
};

export const apiSendUsage = (payload) => usageRequest('PUT', payload);
export const apiClearUsage = () => usageRequest('DELETE');
