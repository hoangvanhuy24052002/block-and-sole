# Design system

Live reference: http://localhost:5173/design-system (development builds). Tokens: `frontend/src/styles/index.css`. Components: `frontend/src/components/ui`.

**Mood:** shopping pages quiet, campaign pages loud, admin practical. One type family, one palette, one spacing scale.

## Colour

| Token | Hex | Use |
|---|---|---|
| `ink` | #111214 | Headings, text, primary buttons |
| `charcoal` | #24272B | Header, navigation, footer |
| `paper` | #FFFFFF | Main background |
| `offwhite` | #F4F4F1 | Product image background, alternate sections |
| `line` | #D9DAD5 | Borders and dividers |
| `curb` | #FFC400 | Accent: selected states, highlights. **Always with ink text** |
| `brick` | #B3391F | Sale prices, errors |
| `moss` | #2F6B4F | In stock, success |
| `steel` | #5C6066 | Secondary text (derived; 6.3:1 on paper) |
| `curb-soft`, `brick-soft`, `moss-soft` | | Soft tints for admin KPI cards and badges, always with a label |

Tailwind's default palette is removed, so off-brand colours cannot creep in. Contrast: body and secondary text meet WCAG AA (4.5:1). `mist` (#8A8E93) is for placeholders and decoration only, never for content.

## Type
- **Archivo Variable** (weight 100–900, width 62–125%) for headings. `h1–h4` use 800 weight and 112% width. `.font-wide` (125%, 900, uppercase) is for campaigns and the slogan.
- **Public Sans Variable** for body and UI.
- Both are self-hosted (`@fontsource-variable/*`, bundled by Vite).
- Scale: xs 12 · sm 14 · base 16 · lg 18 · xl 22 · 2xl 28 · 3xl 36 · display clamp(44 → 120).
- Sentence case everywhere except campaigns.

## Spacing and shape
- 4px base (Tailwind's spacing scale). Page gutters are 16px on phones and 32px from `sm`. Content max width is 1440px (`max-w-[90rem]`).
- Radius: `rounded-control` 4px (buttons, inputs), `rounded-card` 8px (cards, dialogs), 0 for block-grid tiles.
- Thin `line` borders instead of shadows. `shadow-pop` is used only for floating menus and toasts. No gradients or glass effects.

## Signature: the block grid
Square tiles echoing a city street map. It appears in:
- the **logo** (wordmark drawn on a cell grid, curb block for "&"; 3×3 mark),
- the **size picker** (`SizeGrid`: selected size fills curb; sold-out sizes pale, struck through, still selectable for "Email me when it's back"),
- the hero artwork, and later category tiles and rewards progress.

## Components

| Component | Notes |
|---|---|
| `Button` | primary, secondary, accent, ghost, danger, inverse; sm/md/lg; `loading` blocks clicks and sets `aria-busy` |
| `IconButton` | 44px hit area; `label` required |
| `buttonClasses()` | Button look for links |
| `TextField`, `SelectField`, `Checkbox` | Label always visible; hint and error linked by `aria-describedby`; error has `role="alert"`; consent boxes never pre-ticked |
| `Badge` | Always text, never colour alone |
| `Card` | Border card; pass `bg-*` to tint |
| `Dialog` | Native `<dialog>`: `modal` or right `drawer`; focus trap, Escape, focus return |
| `DropdownMenu` | Menu button: arrows, Home/End, Escape, `menuitemradio` for current choice |
| `toast` / `Toaster` | Polite region for info and success, assertive for errors; errors stay until dismissed |
| `Skeleton`, `EmptyState`, `ErrorState` | Every screen's loading, empty and error states; `ErrorState` shows the request ID |
| `SizeGrid` | Block-grid size picker (radio group) |
| `Wordmark`, `LogoMark` | `tone="dark"` on light backgrounds, `light` on dark |

## Motion
Short (150–200 ms) with `ease-snap`. Used for toasts, dialogs, header collapse and later the card hover image. All animation is reduced to near zero under `prefers-reduced-motion`.

## Accessibility baseline
Skip link, visible 2px focus ring (curb on dark surfaces), labelled fields, announced errors and toasts, keyboard-operable menus and dialogs, touch targets of at least 44px for icon buttons.

## Logo files
`frontend/public/brand/`: `wordmark-dark.svg`, `wordmark-light.svg`, `mark-dark.svg`, `mark-light.svg`; favicon `frontend/public/favicon.svg`. Regenerate with `npm run brand`.
