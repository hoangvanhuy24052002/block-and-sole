import { BRAND_COLOURS, MARK, WORDMARK, type Cell, type LogoTone } from './geometry';

interface ShapeProps {
  cells: Cell[];
  width: number;
  height: number;
  tone: LogoTone;
  label: string | undefined;
  className: string | undefined;
}

function GridShape({ cells, width, height, tone, label, className }: ShapeProps) {
  const fill = tone === 'dark' ? BRAND_COLOURS.ink : BRAND_COLOURS.paper;
  return (
    <svg
      viewBox={`0 0 ${width} ${height}`}
      className={className}
      shapeRendering="crispEdges"
      role={label ? 'img' : undefined}
      aria-label={label}
      aria-hidden={label ? undefined : true}
      focusable="false"
    >
      {cells.map((c) => (
        <rect key={`${c.x}-${c.y}`} x={c.x} y={c.y} width={c.w} height={c.h} fill={c.accent ? BRAND_COLOURS.curb : fill} />
      ))}
    </svg>
  );
}

interface LogoProps {
  /** Colour of the letters: `light` on dark backgrounds, `dark` on light ones. */
  tone?: LogoTone;
  /** Accessible name. Omit when a surrounding link already names it. */
  label?: string;
  className?: string;
}

export function Wordmark({ tone = 'dark', label, className }: LogoProps) {
  return <GridShape {...WORDMARK} tone={tone} label={label} className={className} />;
}

export function LogoMark({ tone = 'dark', label, className }: LogoProps) {
  return <GridShape cells={MARK.cells} width={MARK.size} height={MARK.size} tone={tone} label={label} className={className} />;
}
