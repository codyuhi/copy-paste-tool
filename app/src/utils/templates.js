/**
 * Snippet placeholders. Android has the same parser (domain/TemplateHelper.kt), and
 * both run the cases in testdata/template-cases.json.
 *
 *   {{name}}            asks for a value
 *   {{name=default}}    asks, prefilled
 *   {{env=dev|prod}}    offers choices, the first one preselected
 *   {{date}} {{time}}   filled in when copying
 *   {{snippet:Name}}    inserts another snippet
 */
const TOKEN = /\{\{\s*(?:snippet:([^{}\n]*[^{}\s])|([a-zA-Z0-9_.-]+)\s*(?:=([^{}\n]*))?)\s*\}\}/g;
const MAX_INCLUDES = 1000;
const TEMPLATE_MEMORY_KEY = 'cpt_template_vars';

const pad = (n) => String(n).padStart(2, '0');
const BUILT_IN = {
  date: (now) => `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`,
  time: (now) => `${pad(now.getHours())}:${pad(now.getMinutes())}`
};

/** Whether copying the text involves more than the text itself. */
export const hasPlaceholders = (text) => (text || '').search(TOKEN) !== -1;

/**
 * Parses a snippet and the snippets it includes.
 * @param {{buttonName: string, pasteValue: string}[]} snippets where {{snippet:Name}} looks
 * @returns {{parts: object[], fields: {name: string, default: ?string, choices: string[]}[]}}
 * @throws {Error} with a message for the user when an included snippet can't be inserted
 */
export function parseTemplate(text, snippets = []) {
  const parts = [];
  const fields = new Map();
  let includes = 0;

  const addField = (name, spec) => {
    if (!fields.has(name)) fields.set(name, { name, default: null, choices: [] });
    const field = fields.get(name);
    if (spec === undefined || field.default !== null) return;
    const choices = [...new Set(spec.split('|').map((c) => c.trim()).filter(Boolean))];
    field.default = choices[0] ?? '';
    if (choices.length > 1) field.choices = choices;
  };

  const parse = (source, open) => {
    let end = 0;
    for (const match of (source || '').matchAll(TOKEN)) {
      const [raw, included, name, spec] = match;
      parts.push({ text: source.slice(end, match.index) });
      end = match.index + raw.length;
      if (included !== undefined) {
        const wanted = included.trim();
        const snippet = snippets.find((s) => s.buttonName === wanted);
        if (!snippet) throw new Error(`There is no snippet named "${wanted}".`);
        if (open.includes(snippet)) throw new Error(`"${wanted}" includes itself.`);
        if (++includes > MAX_INCLUDES) throw new Error('Too many nested snippets.');
        parse(snippet.pasteValue, [...open, snippet]);
      } else if (spec === undefined && Object.hasOwn(BUILT_IN, name)) {
        parts.push({ builtIn: name });
      } else {
        addField(name, spec);
        parts.push({ field: name, raw });
      }
    }
    parts.push({ text: (source || '').slice(end) });
  };

  parse(text, []);
  return { parts, fields: [...fields.values()] };
}

/** The text to copy. A field without a value or default stays visible as written. */
export function renderTemplate({ parts, fields }, values = {}, now = new Date()) {
  const defaults = new Map(fields.map((f) => [f.name, f.default]));
  return parts
    .map((part) => {
      if (part.builtIn) return BUILT_IN[part.builtIn](now);
      if (!part.field) return part.text;
      const fallback = defaults.get(part.field);
      const value = Object.hasOwn(values, part.field) ? values[part.field] : fallback;
      return value || (fallback === null ? part.raw : '');
    })
    .join('');
}

/**
 * Retrieves the stored variable memory from localStorage.
 */
export function getTemplateMemory() {
  try {
    const raw = localStorage.getItem(TEMPLATE_MEMORY_KEY);
    return raw ? JSON.parse(raw) : {};
  } catch (e) {
    console.warn('Failed to parse template memory:', e);
    return {};
  }
}

/**
 * Updates stored variable memory in localStorage.
 */
export function saveTemplateMemory(newValues = {}) {
  try {
    const current = getTemplateMemory();
    const updated = { ...current, ...newValues };
    localStorage.setItem(TEMPLATE_MEMORY_KEY, JSON.stringify(updated));
    return updated;
  } catch (e) {
    console.warn('Failed to save template memory:', e);
    return newValues;
  }
}

/**
 * Formats a variable name for clean UI label presentation.
 * e.g. 'customer_name' -> 'Customer Name', 'ticket-id' -> 'Ticket Id'
 */
export function formatVariableLabel(varName) {
  if (!varName) return '';
  return varName
    .replace(/[_-]+/g, ' ')
    .replace(/\b\w/g, (char) => char.toUpperCase());
}
