import { sourceManager } from '../../logic/livetv/core/source-manager.js';
import { DesktopLiveFallback } from '../../logic/desktop-live-fallback.js';
import { Toast } from '../js/toast.js';
import { LiveStreamEngine } from '../../logic/livetv/core/live-stream-engine.js';
import { Router } from '../js/router.js';
import { SpatialNav } from '../js/spatial-nav.js';
import { EpgManager } from '../../logic/livetv/epg-manager.js';
import { getActiveAccountId, getNamespacedKey } from '../../logic/account-helper.js';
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

/** Exports the actual configured provider result for the hosted desktop Kotlin guide. */
export async function captureDesktopLiveGuide() {
    const owner = getActiveAccountId();
    const accountKey = getNamespacedKey('settings');
    sourceManager.configureForAccount(loadMergedSettings(), accountKey);
    const rows = await sourceManager.loadAllChannels();
    if (owner !== getActiveAccountId() || accountKey !== getNamespacedKey('settings')) return null;
    let favorites = [];
    try {
        const saved = JSON.parse(PersistentStorage.getItem(getNamespacedKey('livetv-favorites')) || '[]');
        if (Array.isArray(saved)) favorites = saved;
    } catch { /* An invalid saved list must not affect channel loading. */ }
    const channels = rows.filter(channel => channel.url?.trim()).map(serializeCanonicalChannel);
    return channels.length ? { profileId: owner, channels, favorites } : null;
}

/** Shared transfer shape; both Kotlin guides use the same normalized source result. */
function serializeCanonicalChannel(channel) {
    return {
        id: channel.id, name: channel.name, url: channel.url, logo: channel.logo,
        group: channel.group, groupTags: channel.groupTags, tvgId: channel.tvgId,
        headers: channel.headers, fallbackUrls: channel.fallbackUrls, isSports: channel.isSports,
        country: channel.country, countries: Array.from(channel.countries || [])
    };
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
let desktopFallback = null;
let desktopFallbackTimer = null;
let fallbackManualCleanup = null;

/** A retired route/filter/owner may never open the native request's web player. */
function scheduleDesktopFallback() {
    if (!desktopFallback?.hasTime() || desktopFallbackTimer !== null) return;
    const request = desktopFallback;
    desktopFallbackTimer = setTimeout(async () => {
        desktopFallbackTimer = null;
        if (desktopFallback !== request || !request.hasTime() || !isPageActive) return;
        const intent = request.intent;
        const current = () => isPageActive && desktopFallback === request &&
            getActiveAccountId() === intent.owner && guideAccountKey === getNamespacedKey('settings') &&
            searchQuery === intent.search && activeCategoryKey === intent.category;
        if (!current()) { request.cancel(); return; }
        if (Router.isLoading || Router.currentPage !== 'livetv') {
            if (request.hasTime()) scheduleDesktopFallback();
            else request.cancel();
            return;
        }
        const rows = filteredChannels;
        const result = await request.match(rows, sourceManager.isCacheComplete && !sourceManager.hasDeferredProviders(),
            () => current() && Router.currentPage === 'livetv' && !Router.isLoading && filteredChannels === rows);
        if (!current() || Router.currentPage !== 'livetv' || Router.isLoading) { request.cancel(); return; }
        if (result.state === 'matched') {
            if (filteredChannels !== rows) { request.discardMatched(result.row); scheduleDesktopFallback(); return; }
            const index = rows.indexOf(result.row);
            if (index < 0 || !request.claimMatched(result.row, () => current() && Router.currentPage === 'livetv' && !Router.isLoading && filteredChannels === rows)) return;
            if (categoryFocusTimer !== null) clearTimeout(categoryFocusTimer);
            categoryFocusTimer = null;
            renderChannelWindow(index, true);
            SpatialNav.setFocus(channelRows.get(index));
            playChannel(result.row, rows, activeCategoryKey, searchQuery, true);
        } else if (result.state === 'missing' || !request.hasTime()) {
            request.cancel();
            Toast.show(I18n.t('livetv.streamOffline'), {type: 'warning'});
        } else {
            if (sourceManager.hasDeferredProviders()) triggerDeferredLoad();
            scheduleDesktopFallback();
        }
    }, 250);
}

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
        window.kotlinLiveGuide?.changed();
        if (window.kotlinLiveGuide?.suspended) return;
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
    const settings = loadMergedSettings();
    sourceManager.configureForAccount(settings, guideAccountKey);
    const savedGuide = Router.currentPage === 'tv-player' && window.liveTvState?.guideState?.accountKey === guideAccountKey
        ? window.liveTvState.guideState : null;
    const fallbackIntent = Router._desktopLiveFallback;
    Router._desktopLiveFallback = null;
    desktopFallback = new DesktopLiveFallback(fallbackIntent, getActiveAccountId());
    searchQuery = desktopFallback.intent?.search ?? savedGuide?.searchQuery ?? '';
    activeCategoryKey = desktopFallback.intent?.category ?? (savedGuide?.categoryKey === 'favorites' && !savedGuide.native ? 'all' : savedGuide?.categoryKey || 'all');
    pendingRestoreIndex = savedGuide ? (window.liveTvState.lastPlayedIndex ?? window.liveTvState.currentIndex) : -1;
    pendingRestoreChannel = savedGuide ? window.liveTvState.channels?.[pendingRestoreIndex] : null;
    // Kotlin presents the canonical web provider catalogue, including configured sources.
    const nativePublic = false;
    window.kotlinLiveGuide = createKotlinGuideAdapter(savedGuide, nativePublic);
    selectedChannel = null;
    cleanupPreview();
    initPreviewEngine();

    /**
     * Tears down all timers, EPG buffers, and subscribers when Router unmounts the guide.
     */
    const restoreRouter = () => {
        isPageActive = false;
        activeSourceLoadId++;
        desktopFallback?.cancel();
        desktopFallback = null;
        if (desktopFallbackTimer !== null) clearTimeout(desktopFallbackTimer);
        desktopFallbackTimer = null;
        fallbackManualCleanup?.();
        fallbackManualCleanup = null;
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
        window.AndroidSettings?.closeLiveGuide?.();
        delete window.kotlinLiveGuide;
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
    const cancelManual = event => desktopFallback?.cancelFromInput(event);
    if (desktopFallback.intent) {
        const manualEvents = ['keydown','pointerdown','click','input'];
        manualEvents.forEach(type => document.addEventListener(type, cancelManual, true));
        fallbackManualCleanup = () => manualEvents.forEach(type => document.removeEventListener(type, cancelManual, true));
    }

    const loadToken = ++activeSourceLoadId;
    allChannels = sourceManager.cachedChannels;
    if (sourceManager.cachedChannels.length > 0) {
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

    if (!nativePublic) startLegacySources(loadToken);
    scheduleDesktopFallback();

    if (!document.querySelector('.focused')) SpatialNav.focusFirst();
}

/** Starts the existing provider pipeline once the current route has chosen the web-backed source path. */
function startLegacySources(loadToken) {
    loadAllSources(loadToken).then(() => {
        if (loadToken === activeSourceLoadId && Router.currentPage === 'livetv' && !document.querySelector('.focused')) {
            SpatialNav.focusFirst();
        }
    }).catch(err => {
        console.error('[LiveTV] Error in background source loading:', err);
    });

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

        const visit = activeSourceLoadId;
        const activateCategory = (moveFocusToChannels = false) => {
            // Focus restoration/refocus after a provider batch is not an explicit user category change.
            // Recheck the live row and pending native intent when the delayed focus actually executes.
            if (!isPageActive || visit !== activeSourceLoadId || !row.isConnected ||
                (desktopFallback && !desktopFallback.allowsCategoryActivation(cat.key))) return;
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
            categoryFocusTimer = null;
            // Do not queue a mismatched automatic focus that could fire after a real user cancels the intent.
            if (desktopFallback && !desktopFallback.allowsCategoryActivation(cat.key)) return;
            categoryFocusTimer = setTimeout(() => {
                categoryFocusTimer = null;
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
        /** Publishes the first playable batch while the remaining providers load. */
        const onProgressUpdate = (progressChannels) => {
            if (!isPageActive || loadToken !== activeSourceLoadId) return;
            if (!Array.isArray(progressChannels) || progressChannels.length === 0) return;

            allChannels = progressChannels;
            if (!initialRenderDone && allChannels.length > 0) {
                initialRenderDone = true;
                window.kotlinLiveGuide?.changed();
                console.log(`[LiveTV] First progressive batch rendered: ${allChannels.length} channels`);
                renderCategoriesList();
                const currentFocused = document.querySelector('.focused');
                filterAndRenderChannels(!currentFocused);
            } else if (initialRenderDone && !progressiveRenderTimer) {
                progressiveRenderTimer = setTimeout(() => {
                    progressiveRenderTimer = null;
                    if (!isPageActive || loadToken !== activeSourceLoadId || window.kotlinLiveGuide?.suspended) return;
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
        window.kotlinLiveGuide?.changed();

        if (progressiveRenderTimer) {
            clearTimeout(progressiveRenderTimer);
            progressiveRenderTimer = null;
        }
        console.log(`[LiveTV] Source load complete: ${allChannels.length} total channels, ${sourceManager.categoryIndex.size} categories.`);
        if (window.kotlinLiveGuide?.suspended) return;
        renderCategoriesList();
        const currentFocused = document.querySelector('.focused');
        filterAndRenderChannels(!currentFocused && allChannels.length > 0);
        if (allChannels.length === 0) {
            console.warn('[LiveTV] No channels resolved across enabled providers; displaying empty state.');
        }
    } catch (error) {
        console.error('[LiveTV] Error loading sources:', error);
        if (isPageActive && loadToken === activeSourceLoadId) {
            if (window.kotlinLiveGuide?.suspended) return;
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
    scheduleDesktopFallback();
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
    if (window.kotlinLiveGuide?.suspended) return;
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

/** Connects the active Android guide to the original Channel objects used for zapping. */
function createKotlinGuideAdapter(savedGuide, nativePublic = false) {
    let channels = [];
    let committed = '';
    let previous = null;
    let pending = null;
    let sequence = 0;
    let activated = false;
    let fallback = false;
    let programs = null;
    let programsResolved = false;
    let programIndex = -1;
    let programRequest = 0;
    let nativeRevision = null;
    const favoritesKey = getNamespacedKey('livetv-favorites');
    /** Rejects callbacks after route or account changes. */
    const active = () => isPageActive && window.kotlinLiveGuide === adapter && Router.currentPage === 'livetv'
        && guideAccountKey === getNamespacedKey('settings');

    /** Reads favorites only within the guide's already checked profile namespace. */
    const readFavorites = () => {
        try {
            const ids = JSON.parse(PersistentStorage.getItem(favoritesKey) || '[]');
            return Array.isArray(ids) ? ids : [];
        } catch { return []; }
    };

    /** Mirrors a validated favorite mutation to the existing profile store. */
    const writeFavorite = (id, enabled) => {
        const ids = new Set(readFavorites());
        if (enabled) ids.add(id);
        else ids.delete(id);
        PersistentStorage.setItem(favoritesKey, JSON.stringify([...ids]));
    };

    const adapter = {
        suspended: false,
        /** Starts native rendering after the router commits the page. */
        activate() {
            if (activated) return;
            activated = true;
            if (nativePublic && active()) {
                nativeRevision = activeSourceLoadId + ':native';
                window.AndroidSettings.openLiveGuide();
            } else this.changed();
        },
        /** Provides only display state for a Kotlin-owned curated catalog, not private provider credentials. */
        nativeSeed() {
            if (!active() || nativeRevision === null) return null;
            return JSON.stringify({
                revision: nativeRevision, profileId: getActiveAccountId(),
                categoryKey: activeCategoryKey, searchQuery, favorites: readFavorites(),
                accent: getComputedStyle(document.documentElement).getPropertyValue('--primary-color').trim()
            });
        },
        /** Accepts a curated result for the current route only and stops the web preview. */
        acceptNative(revision) {
            if (!active() || nativeRevision !== revision) return false;
            if (!this.suspended) cleanupPreview();
            this.suspended = true;
            return true;
        },
        /** Restarts legacy providers after a capability or first-load failure without overlapping loads. */
        fallbackNative(revision) {
            if (!active() || nativeRevision !== revision) return false;
            nativeRevision = null;
            this.suspended = false;
            startLegacySources(activeSourceLoadId);
            return true;
        },
        /** Notifies Android once a usable catalog is available. */
        changed() {
            if (activated && !fallback && active() && allChannels.length) {
                window.AndroidSettings?.openLiveGuide?.();
            }
        },
        /** Defers the larger Android lists until a search or genre actually needs them. */
        expand(revision) {
            if (active() && revision === committed && sourceManager.isCacheComplete) triggerDeferredLoad();
        },
        /** Freezes a row order for one transfer and retains the previously committed order. */
        snapshot() {
            if (!active()) return null;
            const rows = allChannels.filter(channel => channel.url?.trim());
            if (!rows.length) return null;
            const revision = activeSourceLoadId + ':' + (++sequence);
            pending = { revision, rows };
            const selected = savedGuide ? window.liveTvState?.channels?.[window.liveTvState.lastPlayedIndex
                ?? window.liveTvState.currentIndex] : selectedChannel;
            return JSON.stringify({
                profileId: getActiveAccountId(),
                revision,
                size: rows.length,
                selected: selected && { id: selected.id, url: selected.url },
                selectedIndex: savedGuide ? (window.liveTvState?.lastPlayedIndex ?? window.liveTvState?.currentIndex ?? 0) : 0,
                categoryKey: savedGuide?.categoryKey || activeCategoryKey,
                searchQuery, favorites: readFavorites(),
                accent: getComputedStyle(document.documentElement).getPropertyValue('--primary-color').trim()
            });
        },
        /** Reads a bounded page of the requested revision without changing playback indexes. */
        rows(revision, offset, count) {
            if (!active() || pending?.revision !== revision) return null;
            return JSON.stringify(pending.rows.slice(offset, offset + count).map(serializeCanonicalChannel));
        },
        /** Commits the exact row order accepted by Compose and stops the web preview. */
        suspend(revision) {
            if (!active() || pending?.revision !== revision) return false;
            previous = { revision: committed, channels };
            committed = revision;
            channels = pending.rows;
            pending = null;
            fallback = false;
            programRequest++;
            programs = null;
            this.suspended = true;
            cleanupPreview();
            return true;
        },
        /** Restores the web guide for the current route if native rendering fails. */
        resume(index) {
            if (!active()) return;
            fallback = true;
            pending = null;
            this.suspended = false;
            programRequest++;
            const channel = channels[index] || selectedChannel;
            pendingRestoreChannel = channel;
            filterAndRenderChannels();
        },
        /** Reflects an idempotent native favorite change in the current profile. */
        favorite(id, enabled) {
            if (!active() || !channels.some(channel => String(channel.id) === id)) return;
            writeFavorite(id, enabled);
        },
        /** Accepts a bounded native channel ID only from the current curated guide revision. */
        nativeFavorite(revision, id, enabled) {
            if (!active() || !this.suspended || nativeRevision !== revision || typeof id !== 'string' ||
                !/^[\w-]{1,128}$/.test(id)) return;
            writeFavorite(id, enabled);
        },
        /** Passes the filtered committed rows to the app's fullscreen player. */
        play(revision, index, indexes, category, query) {
            if (!active()) return;
            const rows = committed === revision ? channels : previous?.revision === revision ? previous.channels : null;
            if (!rows?.[index]) return;
            const playlist = indexes.map(i => rows[i]).filter(Boolean);
            if (!playlist.includes(rows[index])) return;
            playChannel(rows[index], playlist, category, query, true);
        },
        /** Rejects late EPG responses from an earlier selection. */
        async requestPrograms(revision, index) {
            const channel = channels[index];
            if (!active() || !channel || revision !== committed) return;
            await this.fetchPrograms(channel, index);
        },
        /** Retains legacy name-based EPG matching for Kotlin-owned rows when exact ID lookup misses. */
        async requestNativePrograms(revision, index, name, group, tvgId) {
            if (!active() || nativeRevision !== revision || !this.suspended || !Number.isInteger(index) || index < 0 ||
                ![name, group, tvgId].every(value => typeof value === 'string' && value.length <= 512)) return;
            await this.fetchPrograms({ name, group, tvgId }, index);
        },
        /** Loads EPG metadata only for the current live selection. */
        async fetchPrograms(channel, index) {
            const request = ++programRequest;
            programIndex = index;
            programs = null;
            programsResolved = false;
            try {
                const {current, upcoming, resolved} = await EpgManager.getChannelEpgBundle(
                    channel.name, channel.group, channel.tvgId, 3
                );
                if (!active() || request !== programRequest) return;
                const items = current?.hasData ? [current, ...upcoming] : upcoming;
                programsResolved = resolved === true;
                programs = JSON.stringify(items.map(item => ({
                    title: item.title, start: item.start, end: item.end,
                    progress: item.progress == null ? null : item.progress / 100
                })));
            } catch {
                if (request === programRequest) programs = '[]';
            }
        },
        /** Returns the program bundle only for the current EPG request. */
        programs(revision, index) {
            return active() && (revision === committed || revision === nativeRevision) && index === programIndex ? programs : null;
        },
        /** Native clients distinguish a resolved empty schedule from a transient failure. */
        programResult(revision, index) {
            const result = this.programs(revision, index);
            return result === null ? null : JSON.stringify({resolved: programsResolved, programs: JSON.parse(result)});
        },
        /** The native player's cancelled effect cannot leave the previous guide request running. */
        cancelPrograms(revision, index) {
            if (!active() || (revision !== committed && revision !== nativeRevision) || index !== programIndex) return;
            programRequest++;
            programIndex = -1;
            programs = null;
            programsResolved = false;
            EpgManager.cancelPendingGuideRequests();
        }
    };
    return adapter;
}

/**
 * Records the channel zapping index state variables and routes the app to the fullscreen TV player.
 * 
 * @param {object} channel - Target channel item.
 */
function playChannel(channel, channels = filteredChannels, category = activeCategoryKey, query = searchQuery, native = false) {
    if (!channel || !channel.url) return;
    desktopFallback?.cancel();
    const index = findChannelIndex(channels, channel);
    window.liveTvState = {
        channels: Object.freeze(channels.slice()),
        currentIndex: index >= 0 ? index : 0,
        guideState: { accountKey: guideAccountKey, categoryKey: category, searchQuery: query, native }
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
