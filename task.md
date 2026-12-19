# IVIDS visual polish

Only the main IVIDS app is in scope. Prioritize appearance on desktop and TV, then adapt the portrait and compact touch layouts. The user highlighted excessive PC sizing and an expanded menu covering the title on a 2557×1220 screen with one recently watched item.

- [x] Locate the shared GUI, design rules and existing mobile findings.
- [x] Inspect desktop and TV screens at 1280×720 and 1920×1080 with catalog data. Reproduce the expanded sidebar obscuring selected pages and the empty banner on a failed request.
- [x] Cap PC sizes separately from TV sizing, fit the open menu beside the content and verify the user's wide desktop case at multiple display scales.
- [x] Restore neutral dark gray and black surfaces and user-selected accents. Focus on density and layout.
- [x] Refine the browse header, artwork, visual hierarchy, navigation and shared controls on desktop and TV.
- [x] Review desktop and TV visuals, including D-pad navigation.
- [x] Adapt the mobile presentation and check touch layouts.
- [x] Verify routes, localized labels, unavailable artwork, responsive sizing and code quality.

## Result

- [x] Simplify the mobile browse banner in both orientations. Omit the position counter, pause toggle, arrows and media type. Keep horizontal swipes, year, rating and Play. Desktop and TV retain the controls.
- [x] Remove the media type label and icon from the desktop and TV browse heroes. Keep the year and rating when available.
- [x] Restore the desktop and TV sidebar's 250 ms opening and closing transition and move the fixed Details back button in sync with it.
- [x] Use the same poster cards and row spacing for Recently Watched as the other browse categories.

The PC sidebar uses 56 px when collapsed and 172 px when expanded at default scale. PC poster widths are capped at 126 px. The TV mode keeps larger type, controls and cards. Mobile uses separate touch layouts for portrait and landscape. Surface colors remain neutral and accents come from the existing settings.

The existing components use three layout modifiers.

- `.title-hero--compact` limits rotating titles to two lines while preserving full titles on the details page.
- `.btn-group--carousel` groups the counter and navigation without covering the primary action.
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

## Live TV and playback reliability

- [x] Cancel stale channel and playback attempts, and keep downloads within their deadlines.
- [x] Limit metadata, manifest, and subtitle processing before using provider data.
- [x] Share one HLS decoder load, allow retry after failure, and redact stream credentials from URL diagnostics.
- [x] Verify playback and guide failure paths with local fixtures.
- [x] Improve proxy diagnostics and handle upstream HTTP 429 using the Retry-After header and a bounded retry delay.
- [x] Improve the player settings list, selected states, focus behavior, and track/source choices.
- [x] Show each resolved HTTP and Debrid stream as its own numbered server option.
- [x] Review updater routes and restrict the developer release selector to real, compatible installer assets.

Verified the PC proxy changes with mocked responses. Activation of the updated Python handler requires restarting the development server.

Verified VOD source/probe deadlines, interruption, native autoplay recovery, HLS fallback selection, rate-limit cooldown, and async settings selection with local JavaScript fixtures. The settings panel uses existing option-list styling and refreshes available tracks and selection while retaining focus. Device rendering and third-party media playback remain to be checked by the user.

## Live TV, spatial navigation, styling and security audit

- [x] Review the main IVIDS app, including its shared GUI, route history, player, provider requests, proxies, native bridges and dependency versions.
- [x] Record findings, priorities, architecture and verification targets in the [IVIDS upgrade plan](https://chatgpt.com/space/page_efdbd038aad881918567e9b18d986943).
- [x] Confirm the desired preview behavior when rapidly navigating the channel guide: automatically start the final channel preview after a short pause. Cancel pending previews when focus moves or fullscreen playback starts.
- [x] Remove the hero position counter, previous/next arrows, and pause button from the shared browse banner. Keep the primary Play action, autoplay and touch swipes.
- [ ] Implement the approved security, channel selection, cancellation, virtualization and Back/focus changes.
- [ ] Measure input latency, DOM bounds and playback resource cleanup with large synthetic channel lists on desktop and Android TV.
- [ ] Verify runtime dependencies, trusted provider/update boundaries, responsive layouts and device playback before release.

The audit identifies potential stale stream/EPG callbacks, an unstable channel index during provider refresh, virtual-list growth, unreliable Back and focus restoration, unsafe native trust boundaries and updater validation, and unsupported Electron dependencies. The findings are based on source inspection. Actual device performance and production Firebase permissions have not been verified.
