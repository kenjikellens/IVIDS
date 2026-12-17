import { sourceManager } from '../../logic/livetv/core/source-manager.js';
import { LiveStreamEngine } from '../../logic/livetv/core/live-stream-engine.js';
import { Router } from '../js/router.js';
import { SpatialNav } from '../js/spatial-nav.js';
import { EpgManager } from '../../logic/livetv/epg-manager.js';
import { getNamespacedKey } from '../../logic/account-helper.js';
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
        const globalSaved = localStorage.getItem('ivids-settings');
        const globalSettings = globalSaved ? JSON.parse(globalSaved) : {};

        const userKey = getNamespacedKey('settings');
        const userSaved = localStorage.getItem(userKey);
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
let liveTvPageBackHandler = null;
let detailRequestId = 0;
let isPageActive = false;
let activeProgressCallback = null;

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
let renderedCount = 0;
let windowStartIndex = 0;
let isAdjustingChannelWindow = false;
let scrollRafPending = false;
const failedLogoUrls = new Set();
const rowMetaMap = new WeakMap();

/**
 * Returns the virtualized DOM batch size tuned to device memory constraints.
 *
 * @returns {number} Number of channel rows appended per chunk.
 */
function getChunkSize() {
    return isLowRamAndroidDevice() ? 20 : 30;
}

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
 * Resolves O(1) D-pad focus transitions between Live TV columns without SpatialNav geometry scans.
 *
 * @param {HTMLElement} current - Currently focused element.
 * @param {string} direction - Navigation direction ('up', 'down', 'left', 'right').
 * @returns {HTMLElement|null} Next focus target or null to fall back cleanly.
 */
function findNextLiveTvFocus(current, direction) {
    if (!current || document.querySelector('.modal.is-open, .modal.active, .modal.show')) {
        return null;
    }

    const catRow = current.closest('#categories-list .category-list-item');
    if (catRow) {
        if (direction === 'up' || direction === 'down') {
            const sib = direction === 'down' ? catRow.nextElementSibling : catRow.previousElementSibling;
            return (sib && sib.classList.contains('focusable')) ? sib : null;
        }
        if (direction === 'right') {
            return document.querySelector('#channels-list .channel-list-item.focusable')
                || document.getElementById('search-input');
        }
        if (direction === 'left') {
            return document.querySelector('#sidebar-container .nav-item.is-active.focusable, #sidebar-container .nav-item.active.focusable')
                || document.querySelector('#sidebar-container .focusable');
        }
        return null;
    }

    const chanRow = current.closest('#channels-list .channel-list-item');
    if (chanRow) {
        if (direction === 'down') {
            const nextSib = chanRow.nextElementSibling;
            return (nextSib && nextSib.classList.contains('focusable')) ? nextSib : null;
        }
        if (direction === 'up') {
            const prevSib = chanRow.previousElementSibling;
            if (prevSib && prevSib.classList.contains('focusable')) return prevSib;
            return document.getElementById('search-input');
        }
        if (direction === 'left') {
            return document.querySelector('#categories-list .category-list-item.is-selected.focusable')
                || document.querySelector('#categories-list .category-list-item.focusable');
        }
        if (direction === 'right') {
            return document.getElementById('livetv-preview-card');
        }
        return null;
    }

    if (current.id === 'search-input') {
        if (direction === 'down') {
            return document.querySelector('#channels-list .channel-list-item.focusable')
                || document.getElementById('livetv-open-settings-btn');
        }
        if (direction === 'left') {
            return document.querySelector('#categories-list .category-list-item.is-selected.focusable')
                || document.querySelector('#categories-list .category-list-item.focusable');
        }
        if (direction === 'right') {
            const clearBtn = document.getElementById('search-clear');
            if (clearBtn && !clearBtn.classList.contains('hidden')) return clearBtn;
            return document.getElementById('livetv-preview-card');
        }
    }

    if (current.id === 'livetv-preview-card' && direction === 'left') {
        return document.querySelector('#channels-list .channel-list-item.focusable')
            || document.getElementById('search-input');
    }

    return null;
}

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
        const prevCount = filteredChannels.length;
        updateFilteredChannelsArray();
        if (filteredChannels.length !== prevCount) {
            const listEl = document.getElementById('channels-list');
            if (listEl && listEl.children.length === 0) {
                filterAndRenderChannels(false);
            } else {
                const empty = document.getElementById('no-channels-message');
                if (empty) empty.classList.add('hidden');
            }
        }
    });
}

/**
 * Initializes the 3-column Live TV page, resetting state variables, initializing the unified
 * LiveStreamEngine on PC only, registering O(1) spatial navigation, and starting progressive IPTV loading.
 * 
 * @param {object} params - Routing parameters.
 */
export async function init(params) {
    await I18n.init();
    I18n.applyTranslations();
    console.log('Live TV List UI initializing...');

    isPageActive = true;
    searchQuery = '';
    activeCategoryKey = 'all';
    selectedChannel = null;
    cleanupPreview();
    initPreviewEngine();

    const originalLoadPage = Router.loadPage;
    const originalGoBack = Router.goBack;

    /**
     * Restores the original Router methods and tears down all timers, EPG buffers, and subscribers.
     */
    const restoreRouter = () => {
        isPageActive = false;
        activeSourceLoadId++;
        Router.loadPage = originalLoadPage;
        Router.goBack = originalGoBack;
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
        activeRestoreRouter = null;
        SpatialNav.setPageLogic(null);
        EpgManager.clearGuideCache();
        if (liveTvPageBackHandler) {
            SpatialNav.popBackHandler(liveTvPageBackHandler);
            liveTvPageBackHandler = null;
        }
    };
    activeRestoreRouter = restoreRouter;

    SpatialNav.setPageLogic({ findNext: findNextLiveTvFocus });

    /**
     * Wraps Router.loadPage to cleanup the preview player before navigating.
     */
    Router.loadPage = async function(pageName, paramsArg, addToHistory, targetFocus, isBackTransition) {
        destroyPreviewEngine();
        restoreRouter();
        return originalLoadPage.call(Router, pageName, paramsArg, addToHistory, targetFocus, isBackTransition);
    };

    /**
     * Wraps Router.goBack to cleanup the preview player before navigating back.
     */
    Router.goBack = function(fallbackPage, fallbackParams) {
        destroyPreviewEngine();
        restoreRouter();
        return originalGoBack.call(Router, fallbackPage, fallbackParams);
    };

    const searchInput = document.getElementById('search-input');
    if (searchInput) {
        searchInput.value = '';
    }
    const clearBtn = document.getElementById('search-clear');
    if (clearBtn) {
        clearBtn.classList.add('hidden');
    }

    if (window.i18n) window.i18n.applyTranslations();

    setupEventListeners();

    const loadToken = ++activeSourceLoadId;
    if (sourceManager.cachedChannels.length > 0) {
        allChannels = sourceManager.cachedChannels;
        console.log(`[LiveTV] Instant render from memory cache: ${allChannels.length} channels (complete: ${sourceManager.isCacheComplete})`);
        renderCategoriesList();
        filterAndRenderChannels(true);
        SpatialNav.focusFirst();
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

    SpatialNav.focusFirst();
}

/**
 * Tears down the active Live TV preview stream and restores Router hooks when navigating away.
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
        onPlaying: () => {
            if (loader) loader.classList.add('hidden');
            if (offlineMsg) offlineMsg.classList.add('hidden');
            if (previewCard) previewCard.classList.add('is-playing');
        },
        onOffline: (channel, reason) => {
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

        const settings = loadMergedSettings();
        if (!sourceManager._inFlightPromise) {
            sourceManager.registerDefaultProviders(settings);
        }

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
                    updateFilteredChannelsArray();
                    const container = document.getElementById('channels-list');
                    const hasSkeletons = Boolean(container && container.querySelector('.is-skeleton'));
                    if (container && (container.children.length === 0 || hasSkeletons)) {
                        filterAndRenderChannels(false);
                    } else if (renderedCount < getChunkSize() && filteredChannels.length > renderedCount) {
                        renderNextChunk();
                    }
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
        filteredChannels = baseBucket;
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
    updateFilteredChannelsArray();

    const container = document.getElementById('channels-list');
    const prevScrollTop = container ? container.scrollTop : 0;
    const focusedChanEl = document.querySelector('#channels-list .focused');
    const focusedChanUrl = focusedChanEl ? focusedChanEl.dataset.url : null;

    windowStartIndex = 0;
    renderedCount = 0;
    if (container) {
        container.innerHTML = '';
        container.scrollTop = 0;
    }

    const empty = document.getElementById('no-channels-message');
    if (filteredChannels.length === 0) {
        if (empty) empty.classList.remove('hidden');
    } else {
        if (empty) empty.classList.add('hidden');
        renderNextChunk(focusedChanUrl);

        if (container && focusedChanUrl) {
            container.scrollTop = prevScrollTop;
        }

        if (resetFocus && !document.querySelector('.focused')) {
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
        if (!isPageActive || reqId !== detailRequestId || !selectedChannel || selectedChannel.url !== channel.url) return;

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

        if (previewEngine) {
            previewEngine.stop();
        }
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
        if (!isPageActive || reqId !== detailRequestId || !selectedChannel || selectedChannel.url !== channel.url) return;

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

        if (!isPageActive || reqId !== detailRequestId || !selectedChannel || selectedChannel.url !== channel.url) return;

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
    const index = filteredChannels.findIndex(c => c.url === channel.url);
    window.liveTvState = {
        channels: filteredChannels,
        currentIndex: index >= 0 ? index : 0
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

    if (!liveTvPageBackHandler) {
        liveTvPageBackHandler = () => {
            if (SpatialNav.currentPageLogic && typeof SpatialNav.currentPageLogic.handleBack === 'function') {
                return SpatialNav.currentPageLogic.handleBack();
            }
            return false;
        };
        SpatialNav.pushBackHandler(liveTvPageBackHandler);
    }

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
            if (isAdjustingChannelWindow || scrollRafPending) return;
            scrollRafPending = true;
            requestAnimationFrame(() => {
                scrollRafPending = false;
                if (isAdjustingChannelWindow) return;
                if (listColumn.scrollTop + listColumn.clientHeight >= listColumn.scrollHeight - 300) {
                    renderNextChunk();
                } else if (windowStartIndex > 0 && listColumn.scrollTop <= 250) {
                    renderPrevChunk();
                }
            });
        };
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
        channelsListEl.onfocusin = (e) => {
            const row = e.target.closest('.channel-list-item');
            const meta = row ? rowMetaMap.get(row) : null;
            if (!meta) return;
            if (!selectedChannel || selectedChannel.url !== meta.channel.url) {
                showChannelDetail(meta.channel);
            }
            if (meta.index >= renderedCount - 5) {
                renderNextChunk();
            } else if (meta.index <= windowStartIndex + 3 && windowStartIndex > 0) {
                renderPrevChunk();
            }
        };
        channelsListEl.onmouseover = (e) => {
            const row = e.target.closest('.channel-list-item');
            if (!row) return;
            if (e.relatedTarget && row.contains(e.relatedTarget)) return;
            const meta = rowMetaMap.get(row);
            if (meta && meta.channel && (!selectedChannel || selectedChannel.url !== meta.channel.url)) {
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
 * @param {string|null} focusedUrl - URL to match for focus restoration.
 * @returns {{ item: HTMLElement, isFocusedTarget: boolean }} Constructed row element and focus match flag.
 */
function createChannelRow(channel, index, focusedUrl) {
    const item = getChannelRowPrototype().cloneNode(true);
    item.dataset.url = channel.url;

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

    return { item, isFocusedTarget: focusedUrl === channel.url };
}

/**
 * Releases remote image references on trimmed channel rows so Android WebView frees GPU textures immediately.
 *
 * @param {HTMLElement} row - Channel row DOM element being removed.
 */
function releaseRowMedia(row) {
    const img = row.querySelector('img');
    if (img) {
        img.onerror = null;
        img.removeAttribute('src');
    }
    row.remove();
}

/**
 * Prepends the previous batch of channel rows when scrolling or navigating upward while
 * enforcing getMaxRenderedNodes() by trimming off-screen bottom rows.
 */
function renderPrevChunk() {
    if (windowStartIndex <= 0) return;

    const container = document.getElementById('channels-list');
    if (!container) return;

    const chunkSize = getChunkSize();
    const maxNodes = getMaxRenderedNodes();
    const newStart = Math.max(0, windowStartIndex - chunkSize);
    const fragment = document.createDocumentFragment();
    for (let i = newStart; i < windowStartIndex; i++) {
        const { item } = createChannelRow(filteredChannels[i], i, null);
        fragment.appendChild(item);
    }

    isAdjustingChannelWindow = true;
    const prevScrollHeight = container.scrollHeight;
    container.prepend(fragment);
    const addedHeight = container.scrollHeight - prevScrollHeight;
    if (addedHeight > 0) {
        container.scrollTop += addedHeight;
    }
    windowStartIndex = newStart;

    while (container.children.length > maxNodes && container.lastElementChild && !container.lastElementChild.classList.contains('focused')) {
        releaseRowMedia(container.lastElementChild);
        renderedCount = Math.max(windowStartIndex, renderedCount - 1);
    }
    isAdjustingChannelWindow = false;
}

/**
 * Renders the next batch of clean channel rows in #channels-list while keeping total
 * rendered DOM nodes bounded to getMaxRenderedNodes() without layout thrashing.
 *
 * @param {string|null} [preserveFocusedUrl=null] - Optional URL of the channel that should retain focus after re-render.
 */
function renderNextChunk(preserveFocusedUrl = null) {
    if (renderedCount >= filteredChannels.length) return;

    const container = document.getElementById('channels-list');
    if (!container) return;

    const currentFocused = document.querySelector('#channels-list .focused');
    const focusedUrl = preserveFocusedUrl || (currentFocused && currentFocused.dataset.url);

    const chunkSize = getChunkSize();
    const maxNodes = getMaxRenderedNodes();
    const start = renderedCount;
    const end = Math.min(start + chunkSize, filteredChannels.length);

    const fragment = document.createDocumentFragment();
    let refocusTarget = null;

    for (let i = start; i < end; i++) {
        const { item, isFocusedTarget } = createChannelRow(filteredChannels[i], i, focusedUrl);
        fragment.appendChild(item);
        if (isFocusedTarget) {
            refocusTarget = item;
        }
    }

    container.appendChild(fragment);

    if (refocusTarget) {
        refocusTarget.classList.add('focused');
        refocusTarget.focus({ preventScroll: true });
    } else if (start === 0 && filteredChannels.length > 0 && !selectedChannel) {
        showChannelDetail(filteredChannels[0]);
    }

    renderedCount = end;

    if (container.children.length > maxNodes) {
        const excess = container.children.length - maxNodes;
        const toRemove = [];
        let removedHeight = 0;

        // Batch DOM height reads before removing nodes to avoid interleaved synchronous reflows
        let node = container.firstElementChild;
        for (let i = 0; i < excess && node && !node.classList.contains('focused'); i++) {
            toRemove.push(node);
            removedHeight += node.offsetHeight;
            node = node.nextElementSibling;
        }

        if (toRemove.length > 0) {
            isAdjustingChannelWindow = true;
            for (let i = 0; i < toRemove.length; i++) {
                releaseRowMedia(toRemove[i]);
                windowStartIndex++;
            }
            if (removedHeight > 0) {
                container.scrollTop = Math.max(0, container.scrollTop - removedHeight);
            }
            isAdjustingChannelWindow = false;
        }
    }
}
