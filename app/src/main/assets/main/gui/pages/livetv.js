import { sourceManager } from '../../logic/livetv/core/source-manager.js';
import { LiveStreamEngine } from '../../logic/livetv/core/live-stream-engine.js';
import { Router } from '../js/router.js';
import { SpatialNav } from '../js/spatial-nav.js';
import { EpgManager } from '../../logic/livetv/epg-manager.js';
import { getNamespacedKey } from '../../logic/account-helper.js';
import { PersistentStorage } from '../../logic/persistent-storage.js';
import { escapeHtml, isSafeMediaUrl } from '../js/utils/sanitize.js';
import { UrlSecurityPolicy } from '../js/utils/url-security-policy.js';
import I18n from '../js/i18n.js';

/**
 * Loads merged global and user-specific application settings from localStorage.
 * 
 * @returns {object} Combined settings object.
 */
function loadMergedSettings() {
    try {
        const globalSaved = PersistentStorage.getItem('ivids-settings');
        const globalSettings = globalSaved ? JSON.parse(globalSaved) : {};

        const userKey = getNamespacedKey('settings');
        const userSaved = PersistentStorage.getItem(userKey);
        const userSettings = userSaved ? JSON.parse(userSaved) : {};

        return { ...globalSettings, ...userSettings };
    } catch (e) {
        console.error('LiveTV: Error loading settings:', e);
        return {};
    }
}

let allChannels = [];
let filteredChannels = [];
let searchQuery = '';
let selectedChannel = null;
let activeCategoryKey = 'all';
let previewEngine = null;
let previewTimeout = null;
let searchDebounceTimer = null;
let categoryFocusTimer = null;
let progressiveRenderTimer = null;
let detailUiDebounceTimer = null;
let activeSourceLoadId = 0;
let activeRestoreRouter = null;
let detailRequestId = 0;
let isPageActive = false;
let activeProgressCallback = null;
let pendingRestoreChannel = null;
let pendingRestoreIndex = -1;

// An explicit channel ID survives a refreshed endpoint. Prefer the exact variant
// if two sources supplied the same ID; do not jump to an unrelated stream.
function findChannelIndex(channels, channel) {
    if (!channel) return -1;
    let firstMatch = -1;
    for (let i = 0; i < channels.length; i++) {
        const candidate = channels[i];
        if (candidate === channel) return i;
        if (channel.id ? candidate.id !== channel.id : candidate.url !== channel.url) continue;
        if (candidate.url === channel.url) return i;
        if (firstMatch < 0) firstMatch = i;
    }
    return firstMatch;
}

function sameSelection(a, b) {
    return Boolean(a && b && (a === b || (a.id === b.id && a.url === b.url)));
}
let guideAccountKey = null;

/**
 * Detects Android TV / mobile or low-memory devices where auto-starting HLS preview streams on hover causes decoder crashes.
 * @returns {boolean} True when running on Android or a low-memory device.
 */
function isLowRamAndroidDevice() {
    try {
        if (window.AndroidSettings && typeof window.AndroidSettings.isTV === 'function') {
            return true;
        }
        if (typeof navigator !== 'undefined') {
            if (/Android/i.test(navigator.userAgent || '')) return true;
            if (typeof navigator.deviceMemory === 'number' && navigator.deviceMemory <= 2) return true;
        }
    } catch (e) {
        // Ignore detection errors
    }
    return false;
}
let channelWindow = null;
let rowPitch = 0;
let channelRows = new Map();
let windowStartIndex = 0;
let windowEndIndex = 0;
let rowGap = 0;
let windowResizeObserver = null;
let observedChannelRow = null;
let renderedFilterKey = '';
let selectedRow = null;
let playingPreviewChannel = null;

function clearPreviewPlayingState() {
    playingPreviewChannel = null;
    selectedRow?.removeAttribute('aria-current');
}
let scrollRafPending = false;
const failedLogoUrls = new Set();
const rowMetaMap = new WeakMap();

/**
 * Returns the maximum live channel row nodes retained inside #channels-list.
 *
 * @returns {number} Maximum rendered DOM nodes ceiling.
 */
function getMaxRenderedNodes() {
    return isLowRamAndroidDevice() ? 48 : 90;
}

/**
 * Priority countries displayed near the top of the vertical Categories / Countries list.
 * Uses strict exact country keys ('country:belgium', etc.) backed by SourceManager's O(1) categoryIndex.
 */
const PRIORITY_COUNTRIES = [
    { key: 'country:netherlands', i18nKey: 'livetv.countryNetherlands' },
    { key: 'country:belgium', i18nKey: 'livetv.countryBelgium' },
    { key: 'country:france', i18nKey: 'livetv.countryFrance' },
    { key: 'country:spain', i18nKey: 'livetv.countrySpain' },
    { key: 'country:germany', i18nKey: 'livetv.countryGermany' },
    { key: 'country:portugal', i18nKey: 'livetv.countryPortugal' },
    { key: 'country:italy', i18nKey: 'livetv.countryItaly' },
    { key: 'country:united kingdom', i18nKey: 'livetv.countryUk' },
    { key: 'country:united states', i18nKey: 'livetv.countryUs' }
];

const ALLOWED_GENRES = [
    { key: 'genre:news', i18nKey: 'livetv.catNews' },
    { key: 'genre:movies', i18nKey: 'livetv.catMovies' },
    { key: 'genre:entertainment', i18nKey: 'livetv.catEntertainment' },
    { key: 'genre:music', i18nKey: 'livetv.catMusic' },
    { key: 'genre:kids', i18nKey: 'livetv.catKids' },
    { key: 'genre:documentary', i18nKey: 'livetv.catDocumentary' },
    { key: 'genre:general', i18nKey: 'livetv.catGeneral' },
    { key: 'genre:series', i18nKey: 'livetv.catSeries' },
    { key: 'genre:comedy', i18nKey: 'livetv.catComedy' },
    { key: 'genre:lifestyle', i18nKey: 'livetv.catLifestyle' },
    { key: 'genre:culture', i18nKey: 'livetv.catCulture' },
    { key: 'genre:education', i18nKey: 'livetv.catEducation' },
    { key: 'genre:science', i18nKey: 'livetv.catScience' }
];

/**
 * Extracts and formats the primary category label from a compound group string.
 * Splits semicolon-delimited or pipe-delimited category tags (e.g. 'Sports;Voetbal;Canal+')
 * and returns the first clean, human-readable segment (e.g. 'Sports').
 *
 * @param {string|null|undefined} groupStr - Raw compound group or category string.
 * @returns {string} Clean single primary category name, or localized Live TV label if unassigned.
 */
export function formatPrimaryCategory(groupStr) {
    const fallbackLabel = I18n.t('livetv.title');
    if (!groupStr || typeof groupStr !== 'string') return fallbackLabel;
    const segments = groupStr.split(/[;|]/).map(s => s.trim()).filter(Boolean);
    return segments.length > 0 ? segments[0] : fallbackLabel;
}
window.formatPrimaryCategory = formatPrimaryCategory;

/**
 * Triggers background loading of deferred global/language playlists on low-RAM devices
 * when opening a genre category or performing a channel search.
 */
function triggerDeferredLoad() {
    if (!sourceManager.hasDeferredProviders()) return;
    const loadToken = activeSourceLoadId;
    sourceManager.loadDeferredProviders((updatedChannels) => {
        if (!isPageActive || loadToken !== activeSourceLoadId) return;
        allChannels = updatedChannels;
        renderCategoriesList();
        filterAndRenderChannels(false);
    });
}

/**
 * Initializes the three-column Live TV page, restores its guide state and starts progressive IPTV loading.
 * 
 * @param {object} params - Routing parameters.
 */
export async function init(params) {
    await I18n.init();
    I18n.applyTranslations();
    console.log('Live TV List UI initializing...');

    isPageActive = true;
    window.liveTvGetAdjacentChannelRow = getAdjacentChannelRow;
    window.liveTvPreferredChannelRow = getPreferredChannelRow;
    guideAccountKey = getNamespacedKey('settings');
    sourceManager.configureForAccount(loadMergedSettings(), guideAccountKey);
    const savedGuide = Router.currentPage === 'tv-player' && window.liveTvState?.guideState?.accountKey === guideAccountKey
        ? window.liveTvState.guideState : null;
    searchQuery = savedGuide?.searchQuery || '';
    activeCategoryKey = savedGuide?.categoryKey || 'all';
    pendingRestoreIndex = savedGuide ? (window.liveTvState.lastPlayedIndex ?? window.liveTvState.currentIndex) : -1;
    pendingRestoreChannel = savedGuide ? window.liveTvState.channels?.[pendingRestoreIndex] : null;
    selectedChannel = null;
    cleanupPreview();
    initPreviewEngine();

    /**
     * Tears down all timers, EPG buffers, and subscribers when Router unmounts the guide.
     */
    const restoreRouter = () => {
        isPageActive = false;
        activeSourceLoadId++;
        if (activeProgressCallback) {
            sourceManager.unsubscribeProgress(activeProgressCallback);
            activeProgressCallback = null;
        }
        [categoryFocusTimer, progressiveRenderTimer, detailUiDebounceTimer, searchDebounceTimer, previewTimeout].forEach(t => {
            if (t) clearTimeout(t);
        });
        categoryFocusTimer = null;
        progressiveRenderTimer = null;
        detailUiDebounceTimer = null;
        searchDebounceTimer = null;
        previewTimeout = null;
        scrollRafPending = false;
        windowResizeObserver?.disconnect();
        windowResizeObserver = null;
        observedChannelRow = null;
        channelRows.clear();
        channelWindow = null;
        rowPitch = 0;
        renderedFilterKey = '';
        selectedRow = null;
        delete window.liveTvGetAdjacentChannelRow;
        delete window.liveTvPreferredChannelRow;
        activeRestoreRouter = null;
        SpatialNav.setPageLogic(null);
        EpgManager.clearGuideCache();
    };
    activeRestoreRouter = restoreRouter;

    const searchInput = document.getElementById('search-input');
    if (searchInput) {
        searchInput.value = searchQuery;
    }
    const clearBtn = document.getElementById('search-clear');
    if (clearBtn) {
        clearBtn.classList.toggle('hidden', !searchQuery);
    }

    if (window.i18n) window.i18n.applyTranslations();

    setupEventListeners();

    const loadToken = ++activeSourceLoadId;
    if (sourceManager.cachedChannels.length > 0) {
        allChannels = sourceManager.cachedChannels;
        console.log(`[LiveTV] Instant render from memory cache: ${allChannels.length} channels (complete: ${sourceManager.isCacheComplete})`);
        renderCategoriesList();
        filterAndRenderChannels(true);
        if (!document.querySelector('.focused')) SpatialNav.focusFirst();
        if (sourceManager.hasFreshCache()) {
            return;
        }
    } else {
        renderLoadingSkeletons();
    }

    loadAllSources(loadToken).then(() => {
        if (loadToken === activeSourceLoadId && Router.currentPage === 'livetv' && !document.querySelector('.focused')) {
            SpatialNav.focusFirst();
        }
    }).catch(err => {
        console.error('[LiveTV] Error in background source loading:', err);
    });

    if (!document.querySelector('.focused')) SpatialNav.focusFirst();
}

/**
 * Tears down the active Live TV preview stream and page state when navigating away.
 */
export function destroy() {
    destroyPreviewEngine();
    if (activeRestoreRouter) {
        activeRestoreRouter();
    }
}

/**
 * Instantiates the unified LiveStreamEngine bound to #livetv-preview-video and toggles
 * loading spinner or unavailable error text without middle overlay buttons.
 */
function initPreviewEngine() {
    const video = document.getElementById('livetv-preview-video');
    const loader = document.getElementById('preview-video-loading');
    const previewCard = document.getElementById('livetv-preview-card');
    const offlineMsg = document.getElementById('preview-offline-message');
    if (!video) return;

    if (previewEngine) {
        previewEngine.destroy();
    }

    previewEngine = new LiveStreamEngine(video, {
        isPreview: true,
        onLoading: () => {
            if (previewCard) previewCard.classList.remove('is-playing');
            if (offlineMsg) offlineMsg.classList.add('hidden');
            if (loader) loader.classList.remove('hidden');
        },
        onPlaying: channel => {
            if (!sameSelection(selectedChannel, channel)) return;
            playingPreviewChannel = channel;
            selectedRow?.setAttribute('aria-current', 'true');
            if (loader) loader.classList.add('hidden');
            if (offlineMsg) offlineMsg.classList.add('hidden');
            if (previewCard) previewCard.classList.add('is-playing');
        },
        onOffline: (channel, reason) => {
            if (!sameSelection(selectedChannel, channel)) return;
            clearPreviewPlayingState();
            console.warn(`[LiveTV] Preview offline for "${channel?.name || 'unknown'}": ${reason || 'unavailable'} (${UrlSecurityPolicy.redactUrlSecrets(channel?.url || '')})`);
            if (loader) loader.classList.add('hidden');
            if (previewCard) previewCard.classList.remove('is-playing');
            if (offlineMsg) {
                offlineMsg.textContent = I18n.t('livetv.previewUnavailable');
                offlineMsg.classList.remove('hidden');
            }
        }
    });
}

/**
 * Renders channel and category skeleton placeholders in the UI to indicate loading progress.
 */
function renderLoadingSkeletons() {
    const catList = document.getElementById('categories-list');
    if (catList && catList.children.length === 0) {
        catList.innerHTML = '';
        for (let i = 0; i < 8; i++) {
            const skel = document.createElement('div');
            skel.className = 'category-list-item card is-skeleton';
            skel.innerHTML = `<div class="skeleton-text skeleton-name"></div>`;
            catList.appendChild(skel);
        }
    }

    const list = document.getElementById('channels-list');
    if (list) {
        list.innerHTML = '';
        for (let i = 0; i < 8; i++) {
            const skeleton = document.createElement('div');
            skeleton.className = 'channel-list-item channel-card card is-skeleton';
            skeleton.innerHTML = `
                <div class="channel-card__logo-wrap channel-list-logo-container">
                    <div class="skeleton-logo-placeholder"></div>
                </div>
                <div class="channel-card__meta channel-list-meta-container">
                    <div class="skeleton-text skeleton-name"></div>
                </div>
            `;
            list.appendChild(skeleton);
        }
    }
}

/**
 * Builds and renders the vertical Categories & Countries list (#categories-list) on the left column
 * using O(1) pre-indexed category buckets from SourceManager.
 */
function renderCategoriesList() {
    const container = document.getElementById('categories-list');
    if (!container) return;

    const currentFocused = document.querySelector('#categories-list .focused');
    const focusedKey = currentFocused ? currentFocused.dataset.categoryKey : null;
    const prevScrollTop = container.scrollTop;

    const items = [];

    // 1. All Channels
    items.push({
        key: 'all',
        label: I18n.t('livetv.allChannels'),
        count: allChannels.length
    });

    // 2. Sports
    const sportsChannels = sourceManager.getChannelsByCategory('sports');
    items.push({
        key: 'sports',
        label: I18n.t('livetv.catSports'),
        count: sportsChannels.length
    });

    // 3. Priority Countries (Strict exact country buckets — no substring matching!)
    PRIORITY_COUNTRIES.forEach(country => {
        const count = sourceManager.getChannelsByCategory(country.key).length;
        if (count > 0) {
            items.push({
                key: country.key,
                label: I18n.t(country.i18nKey),
                count
            });
        }
    });

    // 4. Allowed Genres
    ALLOWED_GENRES.forEach(genre => {
        const count = sourceManager.getChannelsByCategory(genre.key).length;
        if (count > 0) {
            items.push({
                key: genre.key,
                label: I18n.t(genre.i18nKey),
                count
            });
        }
    });

    // Fast path: update category counts in-place if the visible category keys are unchanged
    const existingRows = Array.from(container.children);
    if (
        existingRows.length === items.length &&
        existingRows.every((el, idx) => el.dataset.categoryKey === items[idx].key)
    ) {
        existingRows.forEach((el, idx) => {
            const countEl = el.querySelector('.category-list-count');
            const nextCount = String(Number(items[idx].count) || 0);
            if (countEl && countEl.textContent !== nextCount) {
                countEl.textContent = nextCount;
            }
            const isActive = items[idx].key === activeCategoryKey;
            el.classList.toggle('active', isActive);
            el.classList.toggle('is-selected', isActive);
        });
        return;
    }

    const fragment = document.createDocumentFragment();
    let refocusEl = null;

    items.forEach(cat => {
        const isActive = cat.key === activeCategoryKey;
        const row = document.createElement('div');
        row.className = `category-list-item card card--interactive focusable universal-onclick ${isActive ? 'active is-selected' : ''}`;
        row.tabIndex = 0;
        row.dataset.categoryKey = cat.key;
        row.innerHTML = `
            <span class="category-list-name">${escapeHtml(cat.label)}</span>
            <span class="category-list-count">${Number(cat.count) || 0}</span>
        `;

        const activateCategory = (moveFocusToChannels = false) => {
            if (cat.key.startsWith('genre:')) {
                triggerDeferredLoad();
            }
            if (activeCategoryKey !== cat.key) {
                activeCategoryKey = cat.key;
                container.querySelectorAll('.category-list-item').forEach(el => {
                    const match = el.dataset.categoryKey === activeCategoryKey;
                    el.classList.toggle('active', match);
                    el.classList.toggle('is-selected', match);
                });
                filterAndRenderChannels(false);
            }
            if (moveFocusToChannels) {
                const firstChan = document.querySelector('#channels-list .channel-list-item.focusable');
                if (firstChan) {
                    SpatialNav.setFocus(firstChan);
                }
            }
        };

        row.onfocus = () => {
            if (categoryFocusTimer) clearTimeout(categoryFocusTimer);
            categoryFocusTimer = setTimeout(() => {
                activateCategory(false);
            }, 120);
        };

        row.onclick = () => {
            if (categoryFocusTimer) clearTimeout(categoryFocusTimer);
            activateCategory(true);
        };

        fragment.appendChild(row);

        if (focusedKey && cat.key === focusedKey) {
            refocusEl = row;
        }
    });

    container.innerHTML = '';
    container.appendChild(fragment);
    container.scrollTop = prevScrollTop;

    if (refocusEl) {
        refocusEl.classList.add('focused');
        refocusEl.focus({ preventScroll: true });
    }
}

/**
 * Asynchronously loads M3U channel lists from all registered providers progressively.
 * Synchronizes UI updates strictly against the active page loadToken and clears stale rows when empty.
 *
 * @param {number} [loadToken=activeSourceLoadId] - Active page mount token preventing stale async renders.
 */
async function loadAllSources(loadToken = activeSourceLoadId) {
    const empty = document.getElementById('no-channels-message');

    try {
        if (empty) empty.classList.add('hidden');

        let initialRenderDone = sourceManager.cachedChannels.length > 0;
        const onProgressUpdate = (progressChannels) => {
            if (!isPageActive || loadToken !== activeSourceLoadId) return;
            if (!Array.isArray(progressChannels) || progressChannels.length === 0) return;

            allChannels = progressChannels;
            if (!initialRenderDone && allChannels.length > 0) {
                initialRenderDone = true;
                console.log(`[LiveTV] First progressive batch rendered: ${allChannels.length} channels`);
                renderCategoriesList();
                const currentFocused = document.querySelector('.focused');
                filterAndRenderChannels(!currentFocused);
            } else if (initialRenderDone && !progressiveRenderTimer) {
                progressiveRenderTimer = setTimeout(() => {
                    progressiveRenderTimer = null;
                    if (!isPageActive || loadToken !== activeSourceLoadId) return;
                    renderCategoriesList();
                    filterAndRenderChannels(false);
                }, 400);
            }
        };
        activeProgressCallback = onProgressUpdate;
        let loadedChannels;
        try {
            loadedChannels = await sourceManager.loadAllChannels(null, false, onProgressUpdate);
        } finally {
            sourceManager.unsubscribeProgress(onProgressUpdate);
            if (activeProgressCallback === onProgressUpdate) {
                activeProgressCallback = null;
            }
        }
        if (!isPageActive || loadToken !== activeSourceLoadId) return;
        allChannels = loadedChannels;

        if (progressiveRenderTimer) {
            clearTimeout(progressiveRenderTimer);
            progressiveRenderTimer = null;
        }
        console.log(`[LiveTV] Source load complete: ${allChannels.length} total channels, ${sourceManager.categoryIndex.size} categories.`);
        renderCategoriesList();
        const currentFocused = document.querySelector('.focused');
        filterAndRenderChannels(!currentFocused && allChannels.length > 0);
        if (allChannels.length === 0) {
            console.warn('[LiveTV] No channels resolved across enabled providers; displaying empty state.');
        }
    } catch (error) {
        console.error('[LiveTV] Error loading sources:', error);
        if (isPageActive && loadToken === activeSourceLoadId) {
            allChannels = [];
            renderCategoriesList();
            filterAndRenderChannels(false);
        }
    }
}

/**
 * Updates the filteredChannels array in O(1) using SourceManager's categoryIndex when no search query is active,
 * or filters the selected bucket by searchQuery. Never hides channels based on offline statusCache.
 */
function updateFilteredChannelsArray() {
    const baseBucket = sourceManager.getChannelsByCategory(activeCategoryKey);
    const q = searchQuery.toLowerCase().trim();
    if (!q) {
        filteredChannels = baseBucket.slice();
        return;
    }

    filteredChannels = baseBucket.filter(c => {
        const matchesName = (c.searchNameLower || (c.name ? c.name.toLowerCase() : '')).includes(q);
        const grpLower = c.searchGroupLower !== undefined ? c.searchGroupLower : (c.group ? c.group.toLowerCase() : '');
        return matchesName || grpLower.includes(q);
    });
}

/**
 * Filters `allChannels` by activeCategoryKey and searchQuery, then renders the first chunk of channels.
 * Preserves the scroll position and focus if a channel row is already focused.
 * 
 * @param {boolean} [resetFocus=false] - Whether to reset SpatialNav focus after rendering.
 */
function filterAndRenderChannels(resetFocus = false) {
    const container = document.getElementById('channels-list');
    if (!container) return;
    const oldFocus = container.querySelector('.focused');
    const oldMeta = oldFocus ? rowMetaMap.get(oldFocus) : null;
    const filterKey = activeCategoryKey + '\n' + searchQuery;
    const sameFilter = renderedFilterKey === filterKey;
    renderedFilterKey = filterKey;
    const oldScrollIndex = rowPitch ? Math.floor(container.scrollTop / rowPitch) : 0;
    const oldVisibleCount = rowPitch ? Math.ceil(container.clientHeight / rowPitch) : 0;
    const focusWasVisible = oldMeta && oldMeta.index >= oldScrollIndex && oldMeta.index <= oldScrollIndex + oldVisibleCount;
    const preservedChannel = pendingRestoreChannel || (sameFilter ? (focusWasVisible ? oldMeta.channel : filteredChannels[oldScrollIndex] || selectedChannel) : null);
    updateFilteredChannelsArray();
    const matchedIndex = findChannelIndex(filteredChannels, preservedChannel);
    const restoreNearest = pendingRestoreIndex >= 0 && matchedIndex < 0 && sourceManager.isCacheComplete && filteredChannels.length > 0;
    const fallbackIndex = restoreNearest ? pendingRestoreIndex : (sameFilter ? oldScrollIndex : 0);
    const anchorIndex = matchedIndex >= 0 ? matchedIndex : Math.min(fallbackIndex, Math.max(0, filteredChannels.length - 1));
    const shouldRestore = Boolean(focusWasVisible || restoreNearest || (pendingRestoreChannel && matchedIndex >= 0));
    const keepExistingRows = sameFilter && !pendingRestoreChannel && channelWindow?.isConnected && anchorIndex === (focusWasVisible ? oldMeta.index : oldScrollIndex)
        && [...channelRows].every(([index, row]) => rowMetaMap.get(row)?.channel === filteredChannels[index]);
    if (restoreNearest || (pendingRestoreChannel && matchedIndex >= 0)) { pendingRestoreChannel = null; pendingRestoreIndex = -1; }
    if (keepExistingRows && filteredChannels.length > 0) {
        renderChannelWindow(oldScrollIndex);
        return;
    }
    if (observedChannelRow) windowResizeObserver?.unobserve(observedChannelRow);
    observedChannelRow = null;
    channelRows.clear();
    channelWindow = null;
    selectedRow = null;
    rowPitch = 0;
    container.replaceChildren();

    const empty = document.getElementById('no-channels-message');
    if (filteredChannels.length === 0) {
        if (empty) empty.classList.remove('hidden');
        selectedChannel = null;
        const previewTitle = document.getElementById('preview-channel-name');
        if (previewTitle) {
            previewTitle.dataset.i18n = 'livetv.selectChannel';
            previewTitle.textContent = I18n.t('livetv.selectChannel');
        }
        cleanupPreview();
        previewEngine?.stop();
    } else {
        if (empty) empty.classList.add('hidden');
        renderChannelWindow(anchorIndex, shouldRestore ? true : 'start');
        const channel = filteredChannels[anchorIndex];
        if (!sameSelection(selectedChannel, channel)) showChannelDetail(channel);
        if (shouldRestore) SpatialNav.setFocus(channelRows.get(anchorIndex));
        else if (resetFocus && !document.querySelector('.focused')) {
            SpatialNav.focusFirst();
        }
    }
}

/**
 * Updates the right-hand preview column with the selected channel's EPG details and stream preview.
 * Mutates #hero-active-content, EPG progress controls, upcoming shows list, and previewEngine state.
 *
 * @param {object} channel - The selected channel object to preview.
 */
async function showChannelDetail(channel) {
    const isInitialSelection = !selectedChannel;
    selectedChannel = channel;
    const reqId = ++detailRequestId;
    EpgManager.cancelPendingGuideRequests();
    previewEngine?.stop();
    clearPreviewPlayingState();
    selectedRow?.classList.remove('is-selected');
    selectedRow = [...channelRows.values()].find(row => sameSelection(rowMetaMap.get(row)?.channel, channel)) || null;
    selectedRow?.classList.add('is-selected');
    const previewTitle = document.getElementById('preview-channel-name');
    if (previewTitle) {
        previewTitle.removeAttribute('data-i18n'); // Never overwrite an active channel on route translation.
        previewTitle.textContent = channel.name || '';
    }
    const previewTarget = document.getElementById('livetv-preview-card');
    if (previewTarget) previewTarget.onclick = () => playChannel(selectedChannel);

    if (detailUiDebounceTimer) {
        clearTimeout(detailUiDebounceTimer);
        detailUiDebounceTimer = null;
    }
    if (previewTimeout) {
        clearTimeout(previewTimeout);
        previewTimeout = null;
    }

    const epgContainer = document.getElementById('hero-epg-container');
    const epgTitleEl = document.getElementById('hero-epg-title');
    const epgTimeEl = document.getElementById('hero-epg-time');
    const epgProgressWrap = document.getElementById('hero-epg-progress-wrap');
    const epgProgressEl = document.getElementById('hero-epg-progress');
    const upcomingSection = document.getElementById('details-upcoming-section');
    const upcomingListEl = document.getElementById('upcoming-programs-list');
    const noEpgText = I18n.t('livetv.noEpgInfo');

    const applyPreviewMeta = () => {
        if (!isPageActive || reqId !== detailRequestId || !sameSelection(selectedChannel, channel)) return;

        const content = document.getElementById('hero-active-content');
        if (content) content.classList.remove('hidden');

        const previewCard = document.getElementById('livetv-preview-card');
        if (previewCard) {
            previewCard.classList.remove('is-playing');
            previewCard.onclick = () => playChannel(channel);
        }

        const previewChannelName = document.getElementById('preview-channel-name');
        if (previewChannelName) {
            previewChannelName.textContent = channel.name || '';
        }

        const offlineMsg = document.getElementById('preview-offline-message');
        if (offlineMsg) {
            offlineMsg.classList.add('hidden');
        }

        if (epgContainer) {
            epgContainer.classList.remove('hidden');
            if (epgTitleEl) epgTitleEl.textContent = noEpgText;
            if (epgTimeEl) {
                epgTimeEl.textContent = '';
                epgTimeEl.classList.add('hidden');
            }
            if (epgProgressWrap) epgProgressWrap.classList.add('hidden');
            if (epgProgressEl) epgProgressEl.style.width = '0%';
        }
        if (upcomingSection) upcomingSection.classList.add('hidden');
        if (upcomingListEl) upcomingListEl.innerHTML = '';

    };

    if (isInitialSelection) {
        applyPreviewMeta();
    } else {
        detailUiDebounceTimer = setTimeout(() => {
            detailUiDebounceTimer = null;
            applyPreviewMeta();
        }, 70);
    }

    const previewDelayMs = isInitialSelection ? 500 : 1000;

    previewTimeout = setTimeout(async () => {
        if (!isPageActive || reqId !== detailRequestId || !sameSelection(selectedChannel, channel)) return;

        if (!previewEngine) {
            initPreviewEngine();
        }
        if (previewEngine) {
            previewEngine.loadChannel(channel);
        }

        const { current: epg, upcoming: upcomingShows } = await EpgManager.getChannelEpgBundle(
            channel.name,
            channel.group,
            channel.tvgId,
            3
        );

        if (!isPageActive || reqId !== detailRequestId || !sameSelection(selectedChannel, channel)) return;

        if (epgContainer) {
            if (epg && epg.hasData) {
                if (epgTitleEl) epgTitleEl.textContent = epg.title || noEpgText;
                if (epgTimeEl) {
                    epgTimeEl.textContent = `${epg.start} – ${epg.end}`;
                    epgTimeEl.classList.remove('hidden');
                }
                if (epgProgressWrap) epgProgressWrap.classList.remove('hidden');
                if (epgProgressEl) epgProgressEl.style.width = `${epg.progress}%`;
            } else {
                if (epgTitleEl) epgTitleEl.textContent = noEpgText;
                if (epgTimeEl) {
                    epgTimeEl.textContent = '';
                    epgTimeEl.classList.add('hidden');
                }
                if (epgProgressWrap) epgProgressWrap.classList.add('hidden');
                if (epgProgressEl) epgProgressEl.style.width = '0%';
            }
        }

        if (upcomingListEl && upcomingSection) {
            upcomingListEl.innerHTML = '';
            if (upcomingShows.length === 0) {
                upcomingSection.classList.add('hidden');
            } else {
                upcomingSection.classList.remove('hidden');
                upcomingShows.forEach(show => {
                    const row = document.createElement('div');
                    row.className = 'upcoming-program-row';
                    row.innerHTML = `
                        <span class="upcoming-program-time">${escapeHtml(show.start)} – ${escapeHtml(show.end)}</span>
                        <span class="upcoming-program-title">${escapeHtml(show.title)}</span>
                    `;
                    upcomingListEl.appendChild(row);
                });
            }
        }
    }, previewDelayMs);
}

/**
 * Stops active preview playback, resets the preview card playing state, and hides the loading spinner.
 */
function cleanupPreview() {
    clearPreviewPlayingState();
    detailRequestId++;
    EpgManager.cancelPendingGuideRequests();
    if (detailUiDebounceTimer) {
        clearTimeout(detailUiDebounceTimer);
        detailUiDebounceTimer = null;
    }
    if (previewTimeout) {
        clearTimeout(previewTimeout);
        previewTimeout = null;
    }
    if (previewEngine) {
        previewEngine.stop();
    }
    const previewCard = document.getElementById('livetv-preview-card');
    if (previewCard) {
        previewCard.classList.remove('is-playing');
    }
    const loader = document.getElementById('preview-video-loading');
    if (loader) {
        loader.classList.add('hidden');
    }
    const offlineMsg = document.getElementById('preview-offline-message');
    if (offlineMsg) {
        offlineMsg.classList.add('hidden');
    }
}

/**
 * Completely destroys the preview LiveStreamEngine instance when navigating away from the page.
 */
function destroyPreviewEngine() {
    cleanupPreview();
    if (previewEngine) {
        previewEngine.destroy();
        previewEngine = null;
    }
}

/**
 * Records the channel zapping index state variables and routes the app to the fullscreen TV player.
 * 
 * @param {object} channel - Target channel item.
 */
function playChannel(channel) {
    if (!channel || !channel.url) return;
    const index = findChannelIndex(filteredChannels, channel);
    window.liveTvState = {
        channels: Object.freeze(filteredChannels.slice()),
        currentIndex: index >= 0 ? index : 0,
        guideState: { accountKey: guideAccountKey, categoryKey: activeCategoryKey, searchQuery }
    };

    destroyPreviewEngine();
    Router.loadPage('tv-player', {
        url: channel.url,
        title: channel.name,
        logo: channel.logo || '',
        group: formatPrimaryCategory(channel.group),
        tvgId: channel.tvgId,
        headers: channel.headers
    });
}

/**
 * Hooks up event listeners for search input, clear button, scroll pagination, and spatial nav.
 */
function setupEventListeners() {
    const searchInput = document.getElementById('search-input');
    const clearBtn = document.getElementById('search-clear');

    if (searchInput) {
        searchInput.oninput = (e) => {
            searchQuery = e.target.value;
            if (clearBtn) {
                clearBtn.classList.toggle('hidden', searchQuery.length === 0);
            }
            if (searchQuery.trim().length > 0) {
                triggerDeferredLoad();
            }
            if (searchDebounceTimer) clearTimeout(searchDebounceTimer);
            searchDebounceTimer = setTimeout(() => {
                filterAndRenderChannels(false);
            }, 250);
        };
    }

    if (clearBtn) {
        clearBtn.onclick = () => {
            if (searchInput) searchInput.value = '';
            searchQuery = '';
            clearBtn.classList.add('hidden');
            filterAndRenderChannels(false);
            if (searchInput) SpatialNav.setFocus(searchInput);
        };
    }

    const openSettingsBtn = document.getElementById('livetv-open-settings-btn');
    if (openSettingsBtn) {
        openSettingsBtn.onclick = () => {
            Router.loadPage('settings');
        };
    }

    const listColumn = document.getElementById('channels-list') || document.querySelector('.livetv-list-column');
    if (listColumn) {
        listColumn.onscroll = () => {
            if (scrollRafPending || !channelWindow) return;
            scrollRafPending = true;
            requestAnimationFrame(() => {
                scrollRafPending = false;
                if (!isPageActive || !listColumn.isConnected || !rowPitch) return;
                renderChannelWindow(Math.floor(listColumn.scrollTop / rowPitch));
            });
        };
        if ('ResizeObserver' in window) {
            windowResizeObserver = new ResizeObserver(() => {
                if (!isPageActive || !channelWindow || !rowPitch || !listColumn.clientHeight) return;
                const anchor = Math.floor(listColumn.scrollTop / rowPitch);
                const previousPitch = rowPitch;
                measureChannelRows(listColumn);
                if (previousPitch !== rowPitch) listColumn.scrollTop = anchor * rowPitch;
                renderChannelWindow(anchor, 'start');
            });
            windowResizeObserver.observe(listColumn);
        }
    }

    const channelsListEl = document.getElementById('channels-list');
    if (channelsListEl) {
        channelsListEl.onclick = (e) => {
            const row = e.target.closest('.channel-list-item');
            const meta = row ? rowMetaMap.get(row) : null;
            if (meta && meta.channel) {
                playChannel(meta.channel);
            }
        };
        const onRowFocus = e => {
            const row = e.target.closest('.channel-list-item');
            const meta = row ? rowMetaMap.get(row) : null;
            if (!meta) return;
            if (!sameSelection(selectedChannel, meta.channel)) {
                showChannelDetail(meta.channel);
            }
        };
        // Native keyboard and spatial remote cursor share the same deduplicated path.
        channelsListEl.onfocusin = onRowFocus;
        channelsListEl.addEventListener('ivids:spatialfocus', onRowFocus);
        channelsListEl.onmouseover = (e) => {
            const row = e.target.closest('.channel-list-item');
            if (!row) return;
            if (e.relatedTarget && row.contains(e.relatedTarget)) return;
            const meta = rowMetaMap.get(row);
            if (meta && meta.channel && (!sameSelection(selectedChannel, meta.channel))) {
                showChannelDetail(meta.channel);
            }
        };
    }
}

let CHANNEL_ROW_PROTOTYPE = null;

/**
 * Builds or returns a cached DOM prototype node for Live TV channel rows so chunk scrolling clones nodes instead of re-parsing HTML strings.
 * @returns {HTMLDivElement} Reusable channel row prototype element.
 */
function getChannelRowPrototype() {
    if (CHANNEL_ROW_PROTOTYPE) return CHANNEL_ROW_PROTOTYPE;
    const proto = document.createElement('div');
    proto.className = 'channel-list-item channel-card card card--interactive focusable universal-onclick';
    proto.tabIndex = 0;

    const logoWrap = document.createElement('div');
    logoWrap.className = 'channel-card__logo-wrap channel-list-logo-container';
    const img = document.createElement('img');
    img.className = 'channel-card__logo channel-list-logo';
    img.alt = '';
    img.loading = 'lazy';
    img.decoding = 'async';
    logoWrap.appendChild(img);

    const metaWrap = document.createElement('div');
    metaWrap.className = 'channel-card__meta channel-list-meta-container';
    const titleSpan = document.createElement('span');
    titleSpan.className = 'channel-card__title channel-list-name';
    metaWrap.appendChild(titleSpan);

    proto.append(logoWrap, metaWrap);
    CHANNEL_ROW_PROTOTYPE = proto;
    return proto;
}

/**
 * Builds an interactive channel row element bound to the bounded virtual window index.
 * Clones a pre-built prototype node to avoid repeated innerHTML parsing on Android TV.
 *
 * @param {object} channel - Channel object to render.
 * @param {number} index - Zero-based index within filteredChannels.
 * @returns {HTMLElement} Constructed row element.
 */
function createChannelRow(channel, index) {
    const item = getChannelRowPrototype().cloneNode(true);
    item.dataset.channelId = channel.id;
    item.setAttribute('role', 'button');
    item.title = channel.name || '';
    if (sameSelection(selectedChannel, channel)) {
        item.classList.add('is-selected');
        selectedRow = item;
        if (sameSelection(playingPreviewChannel, channel)) item.setAttribute('aria-current', 'true');
    }

    const rawLogo = channel.logo;
    const useVectorOnly = isLowRamAndroidDevice();
    const iconUrl = (!useVectorOnly && isSafeMediaUrl(rawLogo) && !failedLogoUrls.has(rawLogo)) ? rawLogo : 'images/livetv.svg';

    const logoImg = item.firstElementChild?.firstElementChild;
    const nameSpan = item.lastElementChild?.firstElementChild;
    if (nameSpan) {
        nameSpan.textContent = channel.name || '';
    }
    if (logoImg) {
        logoImg.src = iconUrl;
        if (iconUrl !== 'images/livetv.svg') {
            logoImg.onerror = () => {
                logoImg.onerror = null;
                failedLogoUrls.add(rawLogo);
                logoImg.src = 'images/livetv.svg';
            };
        }
    }

    rowMetaMap.set(item, { channel, index });

    return item;
}

/**
 * Releases remote image references on trimmed channel rows so Android WebView frees GPU textures immediately.
 *
 * @param {HTMLElement} row - Channel row DOM element being removed.
 */
function releaseRowMedia(row) {
    if (selectedRow === row) selectedRow = null;
    const img = row.querySelector('img');
    if (img) {
        img.onerror = null;
        img.removeAttribute('src');
    }
    row.remove();
}

/**
 * Measures the actual row pitch so absolute positions follow each viewport's CSS.
 */
function measureChannelRows(container) {
    rowGap = parseFloat(getComputedStyle(container).rowGap) || 0;
    const row = channelRows.values().next().value || channelWindow?.firstElementChild;
    rowPitch = (row?.offsetHeight || (isLowRamAndroidDevice() ? 50 : 42)) + rowGap;
}

/**
 * Renders only the bounded window around the current scroll anchor.
 * The window represents the entire list height so scrollbar and focus never jump as rows recycle.
 */
function renderChannelWindow(anchorIndex, scrollToAnchor = false) {
    const container = document.getElementById('channels-list');
    const total = filteredChannels.length;
    if (!container || !total) return;

    if (!channelWindow || !channelWindow.isConnected) {
        channelWindow = document.createElement('div');
        channelWindow.className = 'channel-list-window';
        container.replaceChildren(channelWindow);
        const first = createChannelRow(filteredChannels[0], 0);
        channelWindow.appendChild(first);
        channelRows.set(0, first);
        measureChannelRows(container);
        windowStartIndex = 0;
        windowEndIndex = 0;
    }

    channelWindow.style.height = Math.max(0, total * rowPitch - rowGap) + 'px';
    const index = Math.max(0, Math.min(total - 1, anchorIndex));
    const visibleCount = Math.max(1, Math.ceil(container.clientHeight / rowPitch));
    const budget = Math.min(total, Math.max(visibleCount + 4, getMaxRenderedNodes()));
    if (scrollToAnchor) {
        container.scrollTop = Math.max(0, index * rowPitch - (scrollToAnchor === 'start' ? 0 : (container.clientHeight - rowPitch) / 2));
    }
    const firstVisible = Math.floor(container.scrollTop / rowPitch);
    const overscan = Math.max(2, Math.floor((budget - visibleCount) / 2));
    const start = Math.min(Math.max(0, firstVisible - overscan), Math.max(0, total - budget));
    const end = Math.min(total, start + budget);
    if (!scrollToAnchor && start === windowStartIndex && end === windowEndIndex) return;
    windowStartIndex = start;
    windowEndIndex = end;

    for (const [rowIndex, row] of channelRows) {
        if (rowIndex < start || rowIndex >= end) {
            channelRows.delete(rowIndex);
            releaseRowMedia(row);
        }
    }

    let nextRow = null;
    for (let rowIndex = end - 1; rowIndex >= start; rowIndex--) {
        let row = channelRows.get(rowIndex);
        if (!row) {
            row = createChannelRow(filteredChannels[rowIndex], rowIndex);
            channelRows.set(rowIndex, row);
            channelWindow.insertBefore(row, nextRow);
        }
        row.style.top = (rowIndex * rowPitch) + 'px';
        nextRow = row;
    }

    // The row height can change when mobile styles finish loading even if the list's dimensions stay fixed.
    const firstRow = channelWindow.firstElementChild;
    if (windowResizeObserver && observedChannelRow !== firstRow) {
        if (observedChannelRow) windowResizeObserver.unobserve(observedChannelRow);
        observedChannelRow = firstRow;
        if (firstRow) windowResizeObserver.observe(firstRow);
    }
}

/**
 * Materializes the adjacent logical channel before spatial focus crosses a virtual window boundary.
 */
export function getAdjacentChannelRow(current, direction) {
    const meta = rowMetaMap.get(current);
    if (!meta) return null;
    const index = meta.index + (direction === 'down' ? 1 : -1);
    if (index < 0 || index >= filteredChannels.length) return null;
    const container = document.getElementById('channels-list');
    if (!container) return null;
    const top = index * rowPitch;
    if (top < container.scrollTop || top + rowPitch > container.scrollTop + container.clientHeight || !channelRows.has(index)) {
        renderChannelWindow(index, true);
    }
    return channelRows.get(index) || null;
}

/** Prefers the selected visible row or the first row in the viewport after wheel/touch scrolling. */
function getPreferredChannelRow() {
    const container = document.getElementById('channels-list');
    if (!container || !rowPitch) return null;
    const first = Math.max(0, Math.floor(container.scrollTop / rowPitch));
    const visibleEnd = first + Math.ceil(container.clientHeight / rowPitch);
    const selectedIndex = selectedRow && rowMetaMap.get(selectedRow)?.index;
    if (selectedRow?.isConnected && selectedIndex >= first && selectedIndex <= visibleEnd) return selectedRow;
    return channelRows.get(first) || null;
}
