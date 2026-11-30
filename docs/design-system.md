# KESTREL interface direction

The dashboard is desktop-first, dark-first, and built for rapid investigation. It uses an original geometric falcon mark, compact typography, narrow status colors, and dense tables. The visual references in `UI.md` set quality expectations, not component copies.

## Tokens

| Token | Value | Use |
|---|---|---|
| `background` | `#0A111D` | App canvas |
| `surface` | `#111C2B` | Sidebar, panels |
| `surfaceRaised` | `#182638` | Hover and open detail |
| `border` | `#27374A` | Dividers |
| `text` | `#E8F0F6` | Primary text |
| `muted` | `#93A6B8` | Secondary text |
| `accent` | `#39D5E8` | Selection and primary action |
| `critical` | `#F87171` | Critical/error |
| `warning` | `#FBBF24` | Warning |
| `success` | `#4ADEA5` | Healthy/resolved |

Use a technical sans-serif with clear numeral shapes and a monospace face for IDs, timestamps, stack frames, and JSON. Base font size is 13–14 px in data views, with a 16 px minimum in form inputs on touch devices. Spacing follows a 4 px unit; tables use 36–40 px rows. Cards have modest 8 px corners and 1 px borders; avoid gradients and decorative shadows.

## Shell and navigation

A 220 px sidebar groups Overview, Application, Infrastructure, Operations, and Management as specified in `KESTREL.md`. The header contains organization/project selector, environment selector, date range, search, and account menu. Active scope remains visible on every page. Keyboard focus is clear; navigation works without pointer input. The sidebar collapses on smaller screens, while filters become a drawer.

## Reusable components

- `ScopeSelector`, `DateRangePicker`, `FilterBar`, `SavedQueryMenu`.
- `MetricTile` with value, unit, delta, and explanation; never color alone.
- `TimeSeriesChart`, `StatusDistribution`, `LatencyChart` with accessible data table alternatives.
- `DataTable` with sort, pagination, loading, empty, and error states.
- `SeverityBadge`, `StatusBadge`, `RelativeTime`, `CopyableId`.
- `LogRow`, `JsonTree`, `StackFrameList`, `TraceWaterfall`.
- `ActivityIndicator` with explicit live/paused/connection state.

## Page patterns

Overview shows bounded time-series charts and concise health summaries. Issues and Logs use a filter bar above a dense table; clicking a row opens a detail page with a stable URL. Issue detail places title, status, severity, assignment, and timeline first; stack trace and context follow. Log detail shows the message and correlation IDs before the structured JSON tree. Trace detail uses a time-aligned waterfall with keyboard-accessible span rows. Settings use forms with inline validation and explicit save feedback.

The 16 pages listed in `UI.md` are the complete design target. Each page becomes navigable when its backend slice passes acceptance tests. Before that, route links and controls are omitted from the product UI. A separate prototype can use labeled mock data for visual review.

## States and accessibility

Every data view has loading, empty, filtered-empty, unavailable, and permission-denied states. Streaming pauses when the user scrolls away from the latest event and provides a visible resume control. Charts announce units and date ranges. Color pairs meet WCAG AA contrast for text; severity combines color with label/icon. Tables support keyboard navigation and screen-reader headers. Reduced-motion preferences disable nonessential transitions.
