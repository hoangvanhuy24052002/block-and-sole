/**
 * Block & Sole logo geometry: an original wordmark drawn on a square grid (the "block grid").
 * Letters are 4 cells wide and 5 tall; the ampersand is replaced by a single curb-yellow block.
 * The React components and the static SVG files in public/brand are both generated from this.
 */

export interface Cell {
  x: number;
  y: number;
  w: number;
  h: number;
  accent?: boolean;
}

// Each glyph is 5 rows of 4 characters: '#' is filled.
const GLYPHS: Record<string, string[]> = {
  B: ['###.', '#..#', '###.', '#..#', '###.'],
  L: ['#...', '#...', '#...', '#...', '####'],
  O: ['####', '#..#', '#..#', '#..#', '####'],
  C: ['####', '#...', '#...', '#...', '####'],
  K: ['#..#', '#.#.', '##..', '#.#.', '#..#'],
  S: ['####', '#...', '####', '...#', '####'],
  E: ['####', '#...', '###.', '#...', '####'],
};

/** Merges filled cells of each row into horizontal runs so the SVG has no hairline seams. */
function glyphRuns(rows: string[], offsetX: number): Cell[] {
  const cells: Cell[] = [];
  rows.forEach((row, y) => {
    let start = -1;
    for (let x = 0; x <= row.length; x++) {
      const filled = row[x] === '#';
      if (filled && start < 0) start = x;
      if (!filled && start >= 0) {
        cells.push({ x: offsetX + start, y, w: x - start, h: 1 });
        start = -1;
      }
    }
  });
  return cells;
}

function word(text: string, offsetX: number): { cells: Cell[]; width: number } {
  const cells: Cell[] = [];
  let x = offsetX;
  [...text].forEach((letter, i) => {
    const glyph = GLYPHS[letter];
    if (!glyph) throw new Error(`No glyph for ${letter}`);
    cells.push(...glyphRuns(glyph, x));
    x += 4 + (i < text.length - 1 ? 1 : 0);
  });
  return { cells, width: x - offsetX };
}

function buildWordmark() {
  const block = word('BLOCK', 0);
  const ampX = block.width + 1;
  const amp: Cell = { x: ampX, y: 1, w: 3, h: 3, accent: true };
  const sole = word('SOLE', ampX + 3 + 1);
  return {
    width: ampX + 3 + 1 + sole.width,
    height: 5,
    cells: [...block.cells, amp, ...sole.cells],
  };
}

export const WORDMARK = buildWordmark();

/** The square mark: a 3 x 3 city grid with one block lit, like a selected size. */
export const MARK = {
  size: 11,
  cells: [0, 4, 8].flatMap((y) =>
    [0, 4, 8].map((x): Cell => ({ x, y, w: 3, h: 3, accent: x === 8 && y === 0 })),
  ),
};

export const BRAND_COLOURS = {
  ink: '#111214',
  charcoal: '#24272B',
  paper: '#FFFFFF',
  curb: '#FFC400',
} as const;

export type LogoTone = 'dark' | 'light';

/** Builds a standalone SVG string. `tone` is the colour of the letters: dark on light backgrounds. */
export function toSvg(
  shape: { cells: Cell[]; width: number; height: number },
  tone: LogoTone,
  title: string,
  background?: string,
): string {
  const unit = 10;
  const pad = background ? unit * 2 : 0;
  const w = shape.width * unit + pad * 2;
  const h = shape.height * unit + pad * 2;
  const fill = tone === 'dark' ? BRAND_COLOURS.ink : BRAND_COLOURS.paper;
  const rects = shape.cells
    .map(
      (c) =>
        `<rect x="${c.x * unit + pad}" y="${c.y * unit + pad}" width="${c.w * unit}" height="${c.h * unit}" fill="${c.accent ? BRAND_COLOURS.curb : fill}"/>`,
    )
    .join('');
  const bg = background ? `<rect width="${w}" height="${h}" rx="${unit * 1.5}" fill="${background}"/>` : '';
  const safeTitle = title.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/"/g, '&quot;');
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${w} ${h}" width="${w}" height="${h}" shape-rendering="crispEdges" role="img" aria-label="${safeTitle}"><title>${safeTitle}</title>${bg}${rects}</svg>\n`;
}
