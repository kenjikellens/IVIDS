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
- [x] Continue from the existing EPG changes: cache bounded per-guide indices and cap/cancel guide downloads.
- [x] Resolve stale D-pad preview, delayed Back focus, updated/removed channels and incorrect virtual row spacing.
- [x] Check real offline HLS decode/stop separately from request-count fixtures (1k/10k/50k channels).
- [x] Fix the collapsed mobile list and verify the actual row pitch across five viewport sizes and three UI scales.
- [x] Convert packaged channel health to opaque IDs across the scanner, devserver and shared app; no live endpoints contacted.
- [ ] Physical Android TV frame timing, remote/input, memory, native/network cleanup and real permitted playback.
- [ ] Production Firebase policy and historical-secret decisions by owner, installed package/updater checks, physical visual QA.

## Mobile Settings navigation

- [x] Make Language, Response Delay, Adult Content, Data Saver, Live TV Playlists and App Info directly accessible from the mobile Settings page.
- [x] Keep Appearance, Playback Sources and Updates grouped, while retaining the existing desktop/TV settings sections and localized labels.
- [x] Verify all nine menu entries, three submenus, four direct dialogs (including Back), two toggles, and desktop restoration in Electron at 390 × 844.

See [Live TV verification and remaining release gates](docs/livetv-verificatie.md) for precise scope and repeatable commands.

- [x] Unify all nine mobile entries as full-width disclosure buttons, put Adult Content and Data Saver behind On/Off selection dialogs, and verify equal row sizes, submenu navigation, both choices and desktop display in Electron.

- [x] Remove the mobile playlist thumbnail outline on programmatic/touch focus and verify keyboard/desktop focus remains visible in Electron.

## Mobile Settings and Playlists polish

- [x] Align the language, On/Off, delay, color and update pickers with the full-width mobile Settings directory, keeping the selected checkmark and keyboard focus.
- [x] Present playlist options as a bottom sheet on mobile, unify playlist dialog spacing and cancel behavior, and improve playlist covers and empty states.
- [x] Verify picker geometry and Back navigation, the playlist create/cancel/rename/delete workflow, and desktop options behavior in Electron at 390 × 844 and 320 × 640 (including increased UI scale).

## Mobile You tab

- [x] Present the mobile Playlists route as You with profile actions, Recently Watched, custom playlists and Settings access; retain distinct desktop Account and Playlists routes.
- [x] Localize the You navigation label in 37 languages and retain the existing playlist links, detail routes and per-account storage isolation.
- [x] Verify guest and locally simulated signed-in account states, account-specific playlists, sign-out, login/registration entry routes, Settings and Playlist Details Back, translation and desktop restoration in Electron.

- [x] Simplify the mobile You guest profile into a centered Guest Mode label and a single Sign In button, with registration available on the sign-in screen; verify signed-in and desktop account behavior.

## Firebase account setup

- [x] Confirm the current IVIDS Realtime Database belongs to the existing Firebase project and that its data root is empty; the project uses Spark.
- [x] Enable Email/Password authentication and set the project's public-facing app name to IVIDS.
- [x] Prepare owner-only rules for users/UID and simulate owner reads/writes, restricted anonymous reads and another user's reads/writes in Firebase Rules Playground.
- [x] Publish the owner-only Realtime Database rules after explicit approval. Firebase confirmed publication; an actual unauthenticated GET returned HTTP 401 on a fictitious account path.
- [x] Replace the custom PIN client with official Firebase email/password authentication, owner-scoped HTTPS requests, refresh sessions, verification and reset email requests. Validate an invalid test token against the actual auth endpoint and exercise account/session and mobile login flows using offline fixtures.
- [ ] Verify real registration/login with an authorized test account, and implement conflict-safe automatic synchronization of playlists, history and selected personal settings.

- [x] Correct Android Enter vs desktop B key handling, preserve editable input on repeated focus, and verify password typing on desktop/mobile and remote Enter behavior in Electron.

- [x] Separate physical Backspace from dedicated remote Back globally, restore readonly or temporarily unfocused text editing, retain native delete/caret/selection/IME handling, and verify login, search, playlist modal, all native text input types, textarea, contenteditable, and mobile/remote Back in Electron.

- [x] Add a dedicated password recovery route shared by mobile, desktop and TV, with contextual Back and remote focus navigation; verify the reset form and email request in isolated Electron fixtures.
- [x] Show Firebase verification status and allow manually resending verification email from Account and mobile You, with a cooldown and refresh after returning to the app; validate unverified and verified states using mocked Firebase and Electron fixtures.
- [x] Display the registered address in Account/You and include the actual recipient in verification and conditional password-recovery confirmation messages. Update and validate the three messages in all 37 locales; verify address display in three isolated Electron fixtures.

## Android APK signing

- [x] Repair the unsigned v0.6.6 APK using the original IVIDS release keystore and verify the same signing certificate as the previous published APK.
- [x] Persist signing credentials in ignored local keystore.properties, enforce the published certificate for debug and release builds, and select only the signed release APK in build.bat.
- [x] Verify Gradle signingReport for both debug and release against the original certificate and verify the repaired APK with apksigner and zipalign.
- [ ] Verify installation on a connected Android device (none connected).

## Mobile navigation and updater design

- [x] Remove the shared mobile top header, brand and global shortcuts, and reclaim its viewport space.
- [x] Place Settings in the mobile You profile and restore in-page Back controls for Settings, Login and Details.
- [x] Verify the mobile shell and desktop view in the Electron fixture, including Settings, Login and Playlist Details Back navigation.
- [x] Document the proposed unified in-app updater view in `docs/updater-in-app-plan.md`.
- [x] Implement the shared in-app updater view for Settings, automatic notifications, and developer release selection. Keep downloads and permission state independent of the visible screen.
- [x] Display localized package-verification, downgrade and installer errors in all 37 supported languages; preserve the original Android signing checks and verify Windows branch downloads against the pinned Git LFS digest.
- [x] Verify mobile and desktop navigation, release notes, progress after Back, permission retry, update check results and developer selection in the isolated Electron fixture. Compile the native Android updater Java sources.
- [ ] Verify a real update installation on Android and Windows after generating the next distributable build.

## Live TV source refresh

- [x] Fetch and validate all 44 existing public M3U feeds and compare 12,687 unique stream URLs with historical health IDs (5,922 previously working, 1,104 previously broken, 5,661 without a match).
- [x] Verify additional public M3U sources and integrate FreeCastHub Public Broadcasters and IPTV-org International. Defer the full international catalog on low-memory devices and invalidate old catalog snapshots.
- [x] Detect video streams in 8 of 10 representative public-channel probes with ffprobe. The remaining two were inconclusive; all eight detected streams already had working status IDs.
- [x] Repair the scanner's obsolete source path; recheck previously broken streams when requested and preserve status on inconclusive probes. Verify scanner, channel health, and EPG tests.
- [x] Correct virtual channel row spacing when compact viewport CSS changes; the full desktop playback and navigation fixture passed for 1,000, 10,000 and 50,000 synthetic channels. Live TV remains hidden in the mobile navigation.
- [ ] Full current stream-by-stream playback verification on the target network and physical TV remains outstanding.
