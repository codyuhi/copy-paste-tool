import { describe, it, expect, beforeEach } from 'vitest';
import {
  hasPlaceholders,
  parseTemplate,
  renderTemplate,
  getTemplateMemory,
  saveTemplateMemory,
  formatVariableLabel
} from './templates';
import shared from '../../../testdata/template-cases.json';

describe('templates utility', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  describe('shared parser cases', () => {
    const [year, month, ...rest] = shared.now;
    const now = new Date(year, month - 1, ...rest);
    it.each(shared.cases.map((c) => [c.name, c]))('%s', (_name, c) => {
      const snippets = (c.snippets || []).map((s) => ({ buttonName: s.name, pasteValue: s.text }));
      expect(hasPlaceholders(c.text)).toBe(c.templated);
      if (c.error) {
        expect(() => parseTemplate(c.text, snippets)).toThrow(new Error(c.error));
        return;
      }
      const template = parseTemplate(c.text, snippets);
      expect(template.fields).toEqual(c.fields);
      expect(renderTemplate(template, c.values, now)).toBe(c.result);
    });
  });

  describe('getTemplateMemory and saveTemplateMemory', () => {
    it('persists and loads template memory in localStorage', () => {
      expect(getTemplateMemory()).toEqual({});
      saveTemplateMemory({ name: 'Cody', namespace: 'default' });
      expect(getTemplateMemory()).toEqual({ name: 'Cody', namespace: 'default' });
      saveTemplateMemory({ namespace: 'kube-system', cluster: 'minipc' });
      expect(getTemplateMemory()).toEqual({
        name: 'Cody',
        namespace: 'kube-system',
        cluster: 'minipc'
      });
    });
  });

  describe('formatVariableLabel', () => {
    it('formats snake_case and kebab-case into Title Case', () => {
      expect(formatVariableLabel('customer_name')).toBe('Customer Name');
      expect(formatVariableLabel('incident-id')).toBe('Incident Id');
      expect(formatVariableLabel('name')).toBe('Name');
    });
  });
});
