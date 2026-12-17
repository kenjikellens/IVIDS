# IVIDS visual polish

Only the main IVIDS app is in scope. Prioritize appearance on desktop and TV, then adapt the portrait and compact touch layouts. The user highlighted excessive PC sizing and an expanded menu covering the title on a 2557×1220 screen with one recently watched item.

- [x] Locate the shared GUI, design rules and existing mobile findings.
- [x] Inspect desktop and TV screens at 1280×720 and 1920×1080 with catalog data. Reproduce the expanded sidebar obscuring selected pages and the empty banner on a failed request.
- [x] Cap PC sizes separately from TV sizing, fit the open menu beside the content and verify the user's wide desktop case at multiple display scales. Use compact horizontal cards for watch history.
- [x] Restore neutral dark gray and black surfaces and user-selected accents. Focus on density and layout.
- [x] Refine the browse header, artwork, visual hierarchy, navigation and shared controls on desktop and TV.
- [x] Review desktop and TV visuals, including D-pad navigation.
- [x] Adapt the mobile presentation and check touch layouts.
- [x] Verify routes, localized labels, unavailable artwork, responsive sizing and code quality.

## Result

- [x] Simplify the mobile browse banner in both orientations. Omit the position counter, pause toggle, arrows and media type. Keep horizontal swipes, year, rating and Play. Desktop and TV retain the controls.

The PC sidebar uses 56 px when collapsed and 172 px when expanded at default scale. PC poster widths are capped at 126 px. The TV mode keeps larger type, controls and cards. Mobile uses separate touch layouts for portrait and landscape. Surface colors remain neutral and accents come from the existing settings.

The existing components needed five layout modifiers.

- `.title-hero--compact` limits rotating titles to two lines while preserving full titles on the details page.
- `.btn-group--carousel` groups the counter and navigation without covering the primary action.
- `.row--compact` reserves less space for watch history than a full poster row.
- `.card--inline` puts a thumbnail and text side by side in that row.
- `.card__title--fallback` wraps the title when poster artwork fails to load.

Validated in Chromium using ten screen sizes, six UI scales from 80% to 200%, keyboard navigation, emulated touch, alternate accents, Dutch and English labels, image failures and a retry after a failed catalog request. Checked translation keys across 37 language files, JavaScript syntax and Git whitespace. Device tests and release builds were outside this check.

## Implementation plan

Keep the router, existing component classes, theme colors, translations, native integrations and playback flow. Let the existing view controllers own content and interaction. Keep each viewport's presentation in its own shared stylesheet.

```mermaid
sequenceDiagram
    participant R as Router
    participant B as Browse
    participant H as HeroSlider
    participant C as CategoryRenderer
    participant N as SpatialNav
    R->>B: init(route)
    B->>C: renderRows(container, categories)
    B->>H: new HeroSlider(items, config)
    H->>H: render(currentIndex)
    R->>N: Focus visible controls
    N->>R: Activate selected item
```
