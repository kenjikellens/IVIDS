/** Fixed, local selectors for the mobile settings categories that already exist in the web UI. */
const TARGETS = new Map([
    ['language', '[data-settings-modal="language-modal"]'],
    ['appearance', '[data-category-section="appearance-settings-section"]'],
    ['responseDelay', '[data-settings-modal="delay-action-modal"]'],
    ['adultContent', '[data-settings-modal="adult-content-modal"]'],
    ['dataSaver', '[data-settings-modal="data-saver-modal"]'],
    ['playbackSources', '[data-category-section="player-settings-section"]'],
    ['liveTvPlaylists', '[data-settings-modal="m3u-modal"]'],
    ['updates', '[data-category-section="updates-info-settings-section"]'],
    ['appInfo', '[data-settings-modal="app-info-modal"]']
]);

/** Resolves recognized route IDs only, never free-form selectors or external destinations. */
export function catalogSettingsSelector(target) {
    return typeof target === 'string' ? TARGETS.get(target) ?? null : null;
}
