import { describe, expect, it } from 'vitest';
import en from './en.json';
import fr from './fr.json';

type Tree = { [key: string]: string | Tree };

function leaves(tree: Tree, prefix = ''): Map<string, string> {
  const out = new Map<string, string>();
  for (const [key, value] of Object.entries(tree)) {
    const path = prefix ? `${prefix}.${key}` : key;
    if (typeof value === 'string') out.set(path, value);
    else for (const [p, v] of leaves(value, path)) out.set(p, v);
  }
  return out;
}

const placeholders = (text: string) => (text.match(/{{\w+}}/g) ?? []).sort().join(',');

describe('French strings (D110)', () => {
  const english = leaves(en as Tree);
  const french = leaves(fr as Tree);

  it('has every English key and nothing more', () => {
    expect([...french.keys()].sort()).toEqual([...english.keys()].sort());
  });

  it('keeps the same placeholders in every string', () => {
    const wrong = [...english].filter(([key, text]) => placeholders(text) !== placeholders(french.get(key) ?? ''));
    expect(wrong.map(([key]) => key)).toEqual([]);
  });
});
