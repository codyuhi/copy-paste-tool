import '@testing-library/jest-dom';
import { vi } from 'vitest';

// Explicit mock for localStorage to prevent issues in Node environments
const localStorageMock = (() => {
  let store = {};
  return {
    getItem: (key) => store[key] || null,
    setItem: (key, value) => {
      store[key] = String(value);
    },
    removeItem: (key) => {
      delete store[key];
    },
    clear: () => {
      store = {};
    },
    key: (index) => Object.keys(store)[index] || null,
    get length() {
      return Object.keys(store).length;
    }
  };
})();

// Everything in localStorage as text. Spreading the mock would only show its length.
globalThis.localStorageText = () =>
  Array.from({ length: localStorage.length }, (_, i) => `${localStorage.key(i)}=${localStorage.getItem(localStorage.key(i))}`).join('\n');

Object.defineProperty(globalThis, 'localStorage', {
  value: localStorageMock,
  writable: true
});

// Mock navigator.clipboard API
Object.defineProperty(navigator, 'clipboard', {
  value: {
    writeText: vi.fn().mockImplementation(() => Promise.resolve()),
  },
  writable: true,
});

// Mock window.confirm
window.confirm = vi.fn().mockImplementation(() => true);

// Mock window.alert
window.alert = vi.fn();
