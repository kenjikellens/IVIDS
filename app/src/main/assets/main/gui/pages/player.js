import { Api } from '../../logic/api.js';
import { getActiveAccountId } from '../../logic/account-helper.js';
import { Router } from '../js/router.js';
import { addToRecentlyWatched } from '../../logic/recentlyWatched.js';
import { ErrorHandler } from '../js/error-handler.js';
import { SpatialNav } from '../js/spatial-nav.js';
import { VodStreamResolver } from '../../logic/vod/vod-stream-resolver.js';
import { DesktopVodEligibility, DesktopVodDirectReceipt } from '../../logic/vod/desktop-vod-eligibility.js';
import { proxyUrl } from '../js/utils/proxy.js';
import { StreamOptionsDrawer } from '../js/utils/stream-options-drawer.js';
import { HlsLoader } from '../js/hls-loader.js';
import { UrlSecurityPolicy } from '../js/utils/url-security-policy.js';
import { PlaybackDiagnostics } from '../../logic/vod/playback-diagnostics.js';

let activeHudController = null;
let playerBackHandler = null;

let activeHls = null;
let activePlaybackMode = 'native'; // 'native' | 'embed' | 'live' | 'trailer'
let activeRouteController = null;
let activePlaybackController = null;
let activeSubtitleController = null;
let activeSubtitleBlobUrl = null;
let activeManifestBlobUrl = null;
let cachedStremioSubtitles = [];
let activeExternalSubId = 'off';
let activeAudioTrackId = null;
let activeHlsQualityLevel = -1;

const MAX_PLAYLIST_BYTES = 2 * 1024 * 1024;
const MAX_SUBTITLE_BYTES = 2 * 1024 * 1024;

/**
 * Formats seconds as MM:SS or HH:MM:SS for the bottom timeline display.
 *
 * @param {number} seconds - Timestamp in seconds.
 * @returns {string} Formatted duration label.
 */
function formatTime(seconds) {
    if (!Number.isFinite(seconds) || seconds < 0) return '00:00';
    const totalSecs = Math.floor(seconds);
    const hrs = Math.floor(totalSecs / 3600);
    const mins = Math.floor((totalSecs % 3600) / 60);
    const secs = totalSecs % 60;
    const pad = (n) => (n < 10 ? `0${n}` : `${n}`);
    return hrs > 0 ? `${hrs}:${pad(mins)}:${pad(secs)}` : `${pad(mins)}:${pad(secs)}`;
}

/**
 * Translates an i18n key with a readable fallback string.
 *
 * @param {string} key - Dot-delimited i18n key.
 * @param {string} fallback - Fallback display label.
 * @returns {string} Localized or fallback text.
 */
function t(key, fallback) {
    const val = window.i18n?.t(key);
    return (val && val !== key) ? val : fallback;
}

/**
 * Syncs the Play / Pause button SVG icon visibility with playback state.
 *
 * @param {boolean} isPaused - True when media is paused.
 */
function syncPlayPauseIcons(isPaused) {
    const iconPause = document.getElementById('player-icon-pause');
    const iconPlay = document.getElementById('player-icon-play');
    if (!iconPause || !iconPlay) return;
    if (isPaused) {
        iconPause.classList.add('hidden');
        iconPlay.classList.remove('hidden');
    } else {
        iconPause.classList.remove('hidden');
        iconPlay.classList.add('hidden');
    }
}

/**
 * Cancels startup and releases the active decoder, media element, and Blob URLs.
 */
function teardownNativeMedia() {
    activePlaybackController?.abort();
    activePlaybackController = null;
    disableAllSubtitles();
    activeHlsQualityLevel = -1;

    if (activeHls) {
        try {
            activeHls.destroy();
        } catch (err) {
            console.warn('[IVIDS Player] Hls destroy notice:', err);
        }
        activeHls = null;
    }

    const videoEl = document.getElementById('native-video-player');
    if (videoEl) {
        videoEl.onloadedmetadata = null;
        videoEl.oncanplay = null;
        videoEl.onerror = null;
        videoEl.pause();
        videoEl.querySelectorAll('track').forEach(track => track.remove());
        videoEl.removeAttribute('src');
        videoEl.load();
        videoEl.classList.add('hidden');
        videoEl.style.display = 'none';
    }

    if (activeManifestBlobUrl) {
        try {
            URL.revokeObjectURL(activeManifestBlobUrl);
        } catch {
            // Ignore blob cleanup errors
        }
        activeManifestBlobUrl = null;
    }

    const progressBar = document.getElementById('player-progress-bar');
    const fill = document.getElementById('player-progress-fill');
    const curTime = document.getElementById('player-current-time');
    const durTime = document.getElementById('player-duration');
    if (fill) fill.style.width = '0%';
    if (progressBar) progressBar.setAttribute('aria-valuenow', '0');
    if (curTime) curTime.textContent = '00:00';
    if (durTime) durTime.textContent = '00:00';
}

/**
 * Synchronizes transport controls and updates progress for each attached media source.
 *
 * @param {HTMLVideoElement} videoEl - The native HTML5 video element.
 */
function bindNativeVideoListeners(videoEl) {
    if (!videoEl || videoEl.dataset.ividsBound === 'true') return;
    videoEl.dataset.ividsBound = 'true';

    videoEl.addEventListener('play', () => {
        syncPlayPauseIcons(false);
        if (typeof window.playerResetHudTimer === 'function') {
            window.playerResetHudTimer();
        }
    });

    videoEl.addEventListener('pause', () => {
        syncPlayPauseIcons(true);
        if (typeof window.playerShowHud === 'function') {
            window.playerShowHud(false);
        }
    });

    videoEl.addEventListener('ended', () => {
        syncPlayPauseIcons(true);
        if (typeof window.playerShowHud === 'function') {
            window.playerShowHud(true);
        }
    });

    const fill = document.getElementById('player-progress-fill');
    const progressBar = document.getElementById('player-progress-bar');
    const curTime = document.getElementById('player-current-time');
    const durTime = document.getElementById('player-duration');
    let lastFormattedSec = -1;
    let lastDuration = -1;
    let lastPct = -1;
    /** Render changed values only, including a new duration at the same playback position. */
    const syncProgress = () => {
        const curSec = Math.floor(videoEl.currentTime || 0);
        if (videoEl.duration > 0 && Number.isFinite(videoEl.duration) && fill) {
            const pct = Math.round(Math.max(0, Math.min(100, (videoEl.currentTime / videoEl.duration) * 100)) * 10) / 10;
            if (pct !== lastPct) {
                lastPct = pct;
                fill.style.width = `${pct}%`;
                if (progressBar) progressBar.setAttribute('aria-valuenow', String(Math.round(pct)));
            }
        }
        if (curSec !== lastFormattedSec) {
            lastFormattedSec = curSec;
            if (curTime) curTime.textContent = formatTime(videoEl.currentTime);
        }
        if (videoEl.duration !== lastDuration) {
            lastDuration = videoEl.duration;
            if (durTime) durTime.textContent = formatTime(videoEl.duration);
        }
    };

    videoEl.addEventListener('loadedmetadata', () => {
        lastFormattedSec = lastDuration = lastPct = -1;
        syncProgress();
    });
    videoEl.addEventListener('durationchange', syncProgress);
    videoEl.addEventListener('timeupdate', syncProgress);
    videoEl.addEventListener('seeked', syncProgress);
}

/**
 * Cleanly exits the player, tears down media decoders, restores layout chrome, and returns.
 *
 * @param {Object} params - Active player route parameters.
 */
function exitPlayer(params) {
    try {
        window.playerCleanups();
    } catch (e) {
        console.error('Error during player cleanups:', e);
    }
    try {
        const app = document.getElementById('app');
        if (app) app.classList.remove('fullscreen-layout');
        const header = document.getElementById('header');
        if (header) header.style.display = '';
    } catch (e) {
        console.error('Error restoring header layout:', e);
    }
    if (params && params.type === 'live') {
        Router.goBack('home');
    } else if (params) {
        const backType = params.type === 'trailer' ? params.mediaType : params.type;
        Router.goBack('details', { id: params.id, type: backType });
    } else {
        Router.loadPage('home');
    }
}

/**
 * Tears down active player listeners, HUD timers, and decoders on route exit.
 * Delegates to window.playerCleanups so Router lifecycle cleanup stays consistent.
 */
export function destroy() {
    if (typeof window.playerCleanups === 'function') {
        window.playerCleanups();
    }
}

/**
 * Releases all event listeners, decoders, subtitle blobs, and global player window hooks.
 */
window.playerCleanups = function() {
    activeRouteController?.abort();
    activeRouteController = null;
    document.getElementById('player-iframe')?.remove();
    if (activeHudController) {
        activeHudController.destroy();
        activeHudController = null;
    }
    if (playerBackHandler) {
        SpatialNav.popBackHandler(playerBackHandler);
        playerBackHandler = null;
    }

    try {
        teardownNativeMedia();
    } catch (e) {
        console.error('Error cleaning up native video:', e);
    }

    cachedStremioSubtitles = [];
    activeExternalSubId = 'off';
    activeAudioTrackId = null;
    activeHlsQualityLevel = -1;

    delete window.playerShowHud;
    delete window.playerHideHud;
    delete window.playerResetHudTimer;
    delete window.playerTogglePlayPause;
    delete window.playerSeek;
    delete window.playerSettingsBack;
    delete window.playerRefreshOptions;
    delete window.kotlinPlayer;
};

/**
 * Toggles Play/Pause directly on `#native-video-player`.
 */
function togglePlayPause() {
    const videoEl = document.getElementById('native-video-player');
    if (!videoEl || activePlaybackMode === 'embed') return;

    if (videoEl.paused) {
        videoEl.play().catch(e => console.warn('[IVIDS Player] Play error:', e));
        syncPlayPauseIcons(false);
    } else {
        videoEl.pause();
        syncPlayPauseIcons(true);
    }
}

/**
 * Seeks native playback forward or backward by `deltaSeconds` (-30, -10, +10, +30).
 *
 * @param {number} deltaSeconds - Signed seek delta in seconds.
 */
function seekBy(deltaSeconds) {
    const videoEl = document.getElementById('native-video-player');
    if (!videoEl || activePlaybackMode === 'embed') return;
    if (!(videoEl.currentSrc || videoEl.src || activeHls)) return;

    const target = Math.max(0, Math.min(videoEl.duration || Infinity, (videoEl.currentTime || 0) + deltaSeconds));
    videoEl.currentTime = target;
    if (typeof window.playerShowHud === 'function') {
        window.playerShowHud(false);
    }
}

/**
 * Parses HTTP media targets without accepting embedded credentials or arbitrary relative URLs.
 * The player may also reuse its own proxy URL for a validated HTTP target.
 */
function parseMediaUrl(rawUrl, allowProxy = false) {
    if (typeof rawUrl !== 'string' || !rawUrl.trim()) return null;
    try {
        const value = rawUrl.trim();
        const url = allowProxy && value.startsWith('/proxy?url=')
            ? new URL(value, window.location.href)
            : new URL(value);
        if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) return null;
        if (url.pathname === '/proxy' && (url.origin === window.location.origin || url.hostname === 'localhost' || url.hostname === '127.0.0.1')) {
            if (!allowProxy || !parseMediaUrl(url.searchParams.get('url'))) return null;
        }
        return url;
    } catch {
        return null;
    }
}

/** Reads a small text response with a byte limit, including any chunk already read during probing. */
async function readMediaText(response, maxBytes, reader = response.body?.getReader(), first = null) {
    const length = Number(response.headers.get('Content-Length'));
    if (length > maxBytes) throw new RangeError('Media response exceeded its byte limit');
    if (!reader) {
        if (!(length > 0)) throw new RangeError('Media response length is unavailable');
        const blob = await response.blob();
        if (blob.size > maxBytes) throw new RangeError('Media response exceeded its byte limit');
        return blob.text();
    }
    const decoder = new TextDecoder();
    let bytes = 0;
    let result = '';
    let chunk = first || await reader.read();
    while (!chunk.done) {
        bytes += chunk.value.byteLength;
        if (bytes > maxBytes) throw new RangeError('Media response exceeded its byte limit');
        result += decoder.decode(chunk.value, { stream: true });
        chunk = await reader.read();
    }
    return result + decoder.decode();
}

/** Downloads bounded text under both the caller's lifetime and a request deadline. */
async function fetchMediaText(url, maxBytes, signal) {
    if (signal.aborted) return null;
    const controller = new AbortController();
    const cancel = () => controller.abort();
    const timer = setTimeout(cancel, 10000);
    signal.addEventListener('abort', cancel, { once: true });
    try {
        const response = await fetch(url, { signal: controller.signal });
        return response.ok ? await readMediaText(response, maxBytes) : null;
    } finally {
        clearTimeout(timer);
        signal.removeEventListener('abort', cancel);
        controller.abort();
    }
}

/**
 * Fetches community subtitles from Stremio OpenSubtitles v3 in the background.
 *
 * @param {Object} mediaMeta - Media metadata with `imdbId`, `type`, `season`, `episode`.
 */
async function loadStremioSubtitles(mediaMeta, signal) {
    if (!mediaMeta?.imdbId) return;
    const stremioType = mediaMeta.type === 'tv' ? 'series' : 'movie';
    const idTuple = stremioType === 'series'
        ? `${mediaMeta.imdbId}:${mediaMeta.season || 1}:${mediaMeta.episode || 1}`
        : mediaMeta.imdbId;
    const url = `https://opensubtitles-v3.strem.io/subtitles/${encodeURIComponent(stremioType)}/${encodeURIComponent(idTuple)}.json`;

    try {
        const text = await fetchMediaText(proxyUrl(url), MAX_SUBTITLE_BYTES, signal);
        if (!text || signal.aborted) return;
        const data = JSON.parse(text);
        const raw = Array.isArray(data?.subtitles) ? data.subtitles : [];
        const preferredOrder = ['nld', 'dut', 'nl', 'eng', 'en', 'fra', 'deu', 'spa', 'por', 'ita', 'tur', 'ara'];
        const normalized = raw
            .filter(s => parseMediaUrl(s?.url) && (typeof s.lang === 'string' || s.lang == null))
            .sort((a, b) => {
                const aLang = String(a.lang || '').toLowerCase();
                const bLang = String(b.lang || '').toLowerCase();
                const ai = preferredOrder.indexOf(aLang);
                const bi = preferredOrder.indexOf(bLang);
                if (ai !== -1 && bi !== -1) return ai - bi;
                if (ai !== -1) return -1;
                if (bi !== -1) return 1;
                return aLang.localeCompare(bLang);
            });

        const langCounts = Object.create(null);
        cachedStremioSubtitles = normalized.filter(item => {
            const code = String(item.lang || 'und').toLowerCase();
            langCounts[code] = (langCounts[code] || 0) + 1;
            return langCounts[code] <= 3;
        }).slice(0, 24);
    } catch {
        if (!signal.aborted) console.warn('[IVIDS Player] Background subtitle lookup failed');
    }
}

/**
 * Converts SRT text to WebVTT markup for Chromium HTML5 `<track>` rendering.
 *
 * @param {string} rawText - Raw SRT/VTT text.
 * @returns {string} WebVTT formatted text.
 */
function convertSrtToVtt(rawText) {
    const clean = String(rawText || '').replace(/^\uFEFF/, '').replace(/\r+/g, '');
    if (clean.startsWith('WEBVTT')) return clean;
    const converted = clean.replace(/(\d{2}:\d{2}:\d{2}),(\d{3})/g, '$1.$2');
    return `WEBVTT\n\n${converted}`;
}

/**
 * Downloads an external Stremio `.srt` subtitle, converts it to WebVTT, and activates it.
 *
 * @param {Object} sub - Subtitle entry (`id`, `lang`, `url`).
 */
async function activateStremioSubtitle(sub) {
    const videoEl = document.getElementById('native-video-player');
    const subtitleUrl = parseMediaUrl(sub?.url);
    if (!videoEl || !subtitleUrl) return;
    activeSubtitleController?.abort();
    const controller = new AbortController();
    activeSubtitleController = controller;

    try {
        const text = await fetchMediaText(proxyUrl(subtitleUrl.href), MAX_SUBTITLE_BYTES, controller.signal);
        if (!text || controller.signal.aborted) return;
        const blobUrl = URL.createObjectURL(new Blob([convertSrtToVtt(text)], { type: 'text/vtt' }));
        activeSubtitleController = null;
        disableAllSubtitles();
        activeSubtitleBlobUrl = blobUrl;

        const trackEl = document.createElement('track');
        trackEl.kind = 'subtitles';
        trackEl.label = sub.lang ? sub.lang.toUpperCase() : 'Subtitle';
        trackEl.srclang = (sub.lang || 'en').slice(0, 2).toLowerCase();
        trackEl.src = blobUrl;
        trackEl.default = true;
        trackEl.dataset.stremioSub = 'true';
        videoEl.appendChild(trackEl);

        trackEl.track.mode = 'showing';

        activeExternalSubId = `stremio:${sub.id || sub.url}`;
    } catch {
        if (!controller.signal.aborted) console.warn('[IVIDS Player] Failed to load external subtitle');
    } finally {
        if (activeSubtitleController === controller) activeSubtitleController = null;
    }
}

/**
 * Cancels pending subtitle work, switches tracks off, and releases the previous external subtitle.
 */
function disableAllSubtitles() {
    activeSubtitleController?.abort();
    activeSubtitleController = null;
    const videoEl = document.getElementById('native-video-player');
    if (activeHls) activeHls.subtitleTrack = -1;
    if (videoEl) {
        Array.from(videoEl.textTracks || []).forEach(track => { track.mode = 'disabled'; });
        videoEl.querySelectorAll('track[data-stremio-sub="true"]').forEach(track => track.remove());
    }
    if (activeSubtitleBlobUrl) URL.revokeObjectURL(activeSubtitleBlobUrl);
    activeSubtitleBlobUrl = null;
    activeExternalSubId = 'off';
}

/**
 * Switches the overlay bottom visibility cleanly between Native VOD controls and Embed mode.
 *
 * @param {string} mode - 'native' | 'embed' | 'live' | 'trailer'.
 */
function setOverlayPlaybackMode(mode) {
    activePlaybackMode = mode;
    const overlay = document.getElementById('player-hud');
    const bottomControls = document.getElementById('vod-overlay-bottom');
    if (overlay) {
        overlay.classList.toggle('vod-embed-mode', mode === 'embed' || mode === 'trailer');
    }
    if (bottomControls) {
        bottomControls.classList.toggle('hidden', mode === 'embed' || mode === 'trailer');
    }
}

/**
 * Converts a fetched `.m3u8` playlist into a local Blob URL with absolute `/proxy?url=` origins
 * so Hls.js starts playback immediately without a duplicate redirect + manifest network round-trip.
 *
 * @param {string} m3u8Text - Rewritten M3U8 playlist string.
 * @returns {string} Revocable `blob:` URL pointing to the manifest.
 */
function createManifestBlobUrl(m3u8Text) {
    const originPrefix = (typeof window !== 'undefined' && window.location && window.location.origin && window.location.origin !== 'null')
        ? window.location.origin
        : 'http://localhost';
    const absolutized = m3u8Text
        .replace(/(^|\n)(\/proxy\?url=)/g, `$1${originPrefix}$2`)
        .replace(/URI="(\/proxy\?url=)/g, `URI="${originPrefix}$1`);
    if (activeManifestBlobUrl) {
        try { URL.revokeObjectURL(activeManifestBlobUrl); } catch {}
    }
    activeManifestBlobUrl = URL.createObjectURL(new Blob([absolutized], { type: 'application/vnd.apple.mpegurl' }));
    return activeManifestBlobUrl;
}

/**
 * Probes an extensionless media URL and optionally retains a bounded manifest from the app proxy.
 * Cancels reads of non-HLS bodies and stops pending work when the source changes.
 *
 * @param {string} url - Stream URL to probe and prepare.
 * @param {AbortSignal} signal - Lifetime of the active source.
 * @returns {Promise<{ok: boolean, isHls?: boolean, manifest?: string, status?: number}>} Prepared playback information.
 */
async function probeStreamFormat(url, signal) {
    if (signal.aborted) return { ok: false };
    if (/\.m3u8$/i.test(url.pathname)) return { ok: true, isHls: true };
    if (/\.(mp4|m4v|mkv|webm|avi|mov)$/i.test(url.pathname)) return { ok: true, isHls: false };

    const controller = new AbortController();
    const cancel = () => controller.abort();
    const timer = setTimeout(cancel, 7000);
    signal.addEventListener('abort', cancel, { once: true });
    try {
        const res = await fetch(url.href, { signal: controller.signal });
        if (!res.ok) return { ok: false, status: res.status, retryAfter: res.headers.get('Retry-After') };
        const finalUrl = res.headers.get('X-Final-Url') || res.url || '';
        if (/hostingersite\.com|\/premium\.mp4/i.test(finalUrl)) return { ok: false, status: 402 };

        const ct = (res.headers.get('Content-Type') || '').toLowerCase();
        const headerIsHls = ct.includes('mpegurl') || ct.includes('m3u') || /\.m3u8(?:[?#]|$)/i.test(finalUrl);
        if (ct.startsWith('text/html') && !headerIsHls) return { ok: false };
        const isProxy = url.pathname === '/proxy' && url.searchParams.has('url') && Boolean(res.headers.get('X-Final-Url'));
        const reader = res.body?.getReader();
        const first = headerIsHls ? null : await reader?.read();
        const prefix = first?.value ? new TextDecoder().decode(first.value.subarray(0, 256)).trimStart() : '';
        const isHls = headerIsHls || prefix.startsWith('#EXTM3U');
        if (!isHls || !isProxy) return { ok: true, isHls };

        const manifest = await readMediaText(res, MAX_PLAYLIST_BYTES, reader, first);
        if (!manifest.trimStart().startsWith('#EXTM3U')) return { ok: false };
        return { ok: true, isHls: true, manifest };
    } catch {
        return { ok: false };
    } finally {
        clearTimeout(timer);
        signal.removeEventListener('abort', cancel);
        controller.abort();
    }
}

/** Hides loading feedback and shows the existing Back and Settings recovery actions. */
function showPlaybackStatus(message = '') {
    const loadingOverlay = document.getElementById('player-loading-overlay');
    if (loadingOverlay) loadingOverlay.style.display = 'none';
    const statusPanel = document.getElementById('player-status-panel');
    if (!statusPanel) return;
    const statusTitle = document.getElementById('player-status-title');
    const statusMessage = document.getElementById('player-status-message');
    if (statusTitle) statusTitle.textContent = t('error.title', 'Error');
    if (statusMessage) statusMessage.textContent = message || t('player.statusMessage', 'The player provider did not respond.');
    statusPanel.classList.remove('hidden');
    statusPanel.style.display = 'flex';
    const back = document.getElementById('player-status-back');
    if (back) SpatialNav.setFocus(back);
}

/** Localized loading failure for an upstream request limit. */
function showRateLimitStatus(seconds) {
    const status = t('error.serverError', 'Server error ({status}): Failed to load content.').replace('{status}', '429');
    const message = t('login.errorRateLimit', 'Too many attempts. Try again in {seconds}s.');
    showPlaybackStatus(`${status} ${message.replace('{seconds}', String(Math.max(1, seconds)))}`);
}

/**
 * Starts native HTML5 / Hls.js playback for a direct Debrid or Direct HTTP stream URL.
 *
 * @param {string} streamUrl - Playable `.mp4`/`.m3u8`/redirect URL.
 * @param {Function} [onPlaybackFailed] - Failure fallback callback.
 */
async function startNativePlayback(streamUrl, onPlaybackFailed = null) {
    teardownNativeMedia();
    const controller = new AbortController();
    const { signal } = controller;
    activePlaybackController = controller;
    setOverlayPlaybackMode('native');

    const loadingOverlay = document.getElementById('player-loading-overlay');
    const statusPanel = document.getElementById('player-status-panel');
    if (statusPanel) {
        statusPanel.classList.add('hidden');
        statusPanel.style.display = 'none';
    }
    if (loadingOverlay) loadingOverlay.style.display = 'flex';

    document.getElementById('player-iframe')?.remove();

    const playbackUrl = parseMediaUrl(streamUrl, true);
    const videoEl = document.getElementById('native-video-player');
    /** Stop the failed decoder before requesting another provider or offering recovery actions. */
    const handleFatalFailure = (reason, status = null, retryAfter = null) => {
        if (signal.aborted) return;
        teardownNativeMedia();
        const remaining = status === 429
            ? PlaybackDiagnostics.recordRateLimit(playbackUrl, retryAfter)
            : 0;
        if (!remaining) PlaybackDiagnostics.reportFailure(playbackUrl, reason, status);
        if (onPlaybackFailed) {
            void onPlaybackFailed(status);
        } else if (remaining) {
            showRateLimitStatus(remaining);
        } else {
            showPlaybackStatus();
        }
    };
    if (!videoEl || !playbackUrl) {
        handleFatalFailure('Missing video element or invalid media URL');
        return;
    }
    const cooldown = PlaybackDiagnostics.getCooldown(playbackUrl);
    if (cooldown) {
        teardownNativeMedia();
        if (onPlaybackFailed) void onPlaybackFailed(429);
        else showRateLimitStatus(cooldown);
        return;
    }
    const loadTimer = setTimeout(() => handleFatalFailure('Startup timeout'), 12000);
    signal.addEventListener('abort', () => clearTimeout(loadTimer), { once: true });

    bindNativeVideoListeners(videoEl);
    videoEl.classList.remove('hidden');
    videoEl.style.display = 'block';
    syncPlayPauseIcons(true);

    try {
        const probe = await probeStreamFormat(playbackUrl, signal);
        if (signal.aborted) return;
        if (!probe.ok) {
            handleFatalFailure('Stream probe failed', probe.status ?? null, probe.retryAfter);
            return;
        }
        const Hls = probe.isHls ? await HlsLoader.ensureLoaded() : null;
        if (signal.aborted) return;
        const useHls = typeof Hls?.isSupported === 'function' && Hls.isSupported();
        if (probe.isHls && !useHls && !videoEl.canPlayType('application/vnd.apple.mpegurl')) {
            handleFatalFailure('HLS decoder unavailable');
            return;
        }

        videoEl.onloadedmetadata = () => {
            if (signal.aborted || videoEl.readyState < 1) return;
            window.playerRefreshOptions?.();
            videoEl.play()?.catch(error => {
                if (error?.name !== 'NotAllowedError' && error?.name !== 'AbortError') handleFatalFailure('Media playback could not start');
            });
        };
        videoEl.oncanplay = () => {
            if (signal.aborted || videoEl.readyState < 3) return;
            if (videoEl.videoWidth === 0) {
                handleFatalFailure('Unsupported or missing video track');
                return;
            }
            clearTimeout(loadTimer);
            videoEl.oncanplay = null;
            if (loadingOverlay) loadingOverlay.style.display = 'none';
            window.playerRefreshOptions?.();
        };
        videoEl.onerror = () => handleFatalFailure(videoEl.error ? `MEDIA_ERR_${videoEl.error.code}` : 'Video error');
        if (useHls) {
            activeHls = new Hls({
                enableWorker: true,
                backBufferLength: 30,
                maxBufferLength: 20,
                maxMaxBufferLength: 30,
                maxBufferSize: 30 * 1000 * 1000,
                capLevelToPlayerSize: true
            });
            activeHls.on(Hls.Events.ERROR, (_event, data) => {
                const status = Number(data?.response?.code) || null;
                if (status === 429 || data?.fatal) handleFatalFailure('HLS request failed', status);
            });
            for (const event of [Hls.Events.MANIFEST_PARSED, Hls.Events.AUDIO_TRACKS_UPDATED, Hls.Events.SUBTITLE_TRACKS_UPDATED].filter(Boolean)) {
                activeHls.on(event, () => { if (!signal.aborted) window.playerRefreshOptions?.(); });
            }
            activeHls.loadSource(probe.manifest ? createManifestBlobUrl(probe.manifest) : playbackUrl.href);
            activeHls.attachMedia(videoEl);
        } else {
            videoEl.src = playbackUrl.href;
        }
        window.playerShowHud?.(false);
    } catch {
        handleFatalFailure('Decoder initialization failed');
    }
}

/**
 * Loads an allowlisted embed player (or trailer URL) inside `#player-iframe` with no-referrer isolation.
 * Rejects non-HTTP(S), credentialed, or local-loopback embed targets before attaching them to the DOM.
 *
 * @param {string} url - Candidate embed player URL.
 * @returns {HTMLIFrameElement|null} Active iframe element or null when blocked by policy.
 */
function startEmbedPlayback(url) {
    teardownNativeMedia();
    document.getElementById('player-iframe')?.remove();
    setOverlayPlaybackMode('embed');

    const loadingOverlay = document.getElementById('player-loading-overlay');
    const statusPanel = document.getElementById('player-status-panel');
    if (statusPanel) {
        statusPanel.classList.add('hidden');
        statusPanel.style.display = 'none';
    }
    if (!UrlSecurityPolicy.isSafeEmbedUrl(url)) {
        console.warn('[IVIDS Player] Blocked invalid embed URL');
        showPlaybackStatus();
        return null;
    }
    const cooldown = PlaybackDiagnostics.getCooldown(url);
    if (cooldown) {
        showRateLimitStatus(cooldown);
        return null;
    }

    const container = document.getElementById('video-container');
    if (!container) {
        showPlaybackStatus();
        return null;
    }
    if (loadingOverlay) loadingOverlay.style.display = 'flex';

    const controller = new AbortController();
    const { signal } = controller;
    activePlaybackController = controller;
    const iframe = document.createElement('iframe');
    iframe.id = 'player-iframe';
    iframe.allow = 'autoplay; fullscreen; encrypted-media; picture-in-picture';
    iframe.setAttribute('sandbox', 'allow-scripts allow-same-origin allow-presentation');
    iframe.referrerPolicy = 'no-referrer';
    iframe.className = 'focusable';
    iframe.tabIndex = 0;
    iframe.style.position = 'absolute';
    iframe.style.top = '0';
    iframe.style.left = '0';
    iframe.style.width = '100vw';
    iframe.style.height = '100vh';
    iframe.style.border = 'none';
    iframe.style.background = '#000';
    iframe.style.zIndex = '1';
    iframe.style.display = 'block';
    const timer = setTimeout(() => {
        iframe.remove();
        controller.abort();
        showPlaybackStatus();
    }, 12000);
    signal.addEventListener('abort', () => clearTimeout(timer), { once: true });
    iframe.onload = () => {
        if (signal.aborted) return;
        clearTimeout(timer);
        if (loadingOverlay) loadingOverlay.style.display = 'none';
    };
    iframe.src = url;
    container.appendChild(iframe);
    return iframe;
}

/**
 * Manages player HUD visibility, auto-hide timeout, orientation-resize wakeups, timeline scrubbing,
 * transport button bindings, and surface tap toggling across native and embed playback modes.
 */
class PlayerHudController {
    /**
     * Constructs a HUD controller wired to player DOM elements, drawer state checks, and playback callbacks.
     *
     * @param {Object} opts - Element references and action callbacks.
     */
    constructor(opts) {
        this.overlay = opts.overlay;
        this.videoEl = opts.videoEl;
        this.settingsBtn = opts.settingsBtn;
        this.isSettingsOpen = opts.isSettingsOpen;
        this.closeSettings = opts.closeSettings;
        this.getPlaybackMode = opts.getPlaybackMode;
        this.hudTimeout = null;
        this._mouseMoveHandler = () => this.show(false);
        this._resizeHandler = () => this.show(false);
    }

    /**
     * Cancels any pending HUD auto-hide timer without changing overlay visibility.
     */
    clearTimer() {
        if (this.hudTimeout) {
            clearTimeout(this.hudTimeout);
            this.hudTimeout = null;
        }
    }

    /**
     * Schedules the 4-second auto-hide timer unless the settings drawer is open, paused, or running in embed mode.
     */
    resetTimer() {
        this.clearTimer();
        if (this.isSettingsOpen()) return;
        this.hudTimeout = setTimeout(() => {
            const isPausedNative = this.getPlaybackMode() === 'native' && this.videoEl && this.videoEl.paused;
            if (this.isSettingsOpen() || isPausedNative || this.getPlaybackMode() === 'embed') return;
            this.hide();
        }, 4000);
    }

    /**
     * Reveals `#player-hud`, optionally directs SpatialNav focus to Play/Pause or Settings, and restarts auto-hide.
     *
     * @param {boolean} [shouldFocus=false] - Focuses primary transport button when opened via remote key.
     */
    show(shouldFocus = false) {
        if (this.overlay) this.overlay.classList.add('show');
        if (shouldFocus) {
            const playPause = document.getElementById('play-pause-btn');
            const focusTarget = (playPause && !document.getElementById('vod-overlay-bottom')?.classList.contains('hidden'))
                ? playPause
                : this.settingsBtn?.hidden ? document.getElementById('player-back') : this.settingsBtn;
            if (focusTarget) SpatialNav.setFocus(focusTarget);
        }
        this.resetTimer();
    }

    /**
     * Hides `#player-hud` in native playback mode and blurs any child element holding focus.
     */
    hide() {
        if (this.isSettingsOpen() || this.getPlaybackMode() === 'embed') return;
        if (this.overlay) this.overlay.classList.remove('show');
        if (document.activeElement && this.overlay?.contains(document.activeElement)) {
            document.activeElement.blur();
        }
    }

    /**
     * Toggles overlay visibility or dismisses an open Stream Options drawer when tapping the video surface.
     */
    handleSurfaceTap() {
        if (this.isSettingsOpen()) {
            this.closeSettings(false);
            return;
        }
        if (this.getPlaybackMode() === 'embed') return;
        if (this.overlay && this.overlay.classList.contains('show')) this.hide();
        else this.show(false);
    }

    /**
     * Binds transport buttons, progress bar pointer scrubbing, surface tap toggles, and window mouse/resize wakeups.
     *
     * @param {Function} onSeek - Callback invoked with seek delta in seconds.
     * @param {Function} onTogglePlayPause - Callback invoked when Play/Pause is pressed.
     */
    bindControls(onSeek, onTogglePlayPause) {
        const bindTransport = (id, fn) => {
            const el = document.getElementById(id);
            if (!el) return;
            el.onclick = (e) => {
                e.stopPropagation();
                fn();
                this.resetTimer();
            };
        };
        bindTransport('player-rewind-30', () => onSeek(-30));
        bindTransport('player-rewind-10', () => onSeek(-10));
        bindTransport('play-pause-btn', () => onTogglePlayPause());
        bindTransport('player-forward-10', () => onSeek(10));
        bindTransport('player-forward-30', () => onSeek(30));

        const progressBar = document.getElementById('player-progress-bar');
        if (progressBar) {
            const scrubToX = (clientX) => {
                const rect = progressBar.getBoundingClientRect();
                if (!rect.width || !this.videoEl || !Number.isFinite(this.videoEl.duration) || this.videoEl.duration <= 0) return;
                const pos = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
                this.videoEl.currentTime = pos * this.videoEl.duration;
                const fill = document.getElementById('player-progress-fill');
                if (fill) fill.style.width = `${pos * 100}%`;
                progressBar.setAttribute('aria-valuenow', String(Math.round(pos * 100)));
            };
            let scrubbing = false;
            progressBar.onpointerdown = (e) => { e.stopPropagation(); scrubbing = true; scrubToX(e.clientX); };
            progressBar.onpointermove = (e) => { if (scrubbing) scrubToX(e.clientX); };
            progressBar.onpointerup = () => { scrubbing = false; };
            progressBar.onpointercancel = () => { scrubbing = false; };
            progressBar.onclick = (e) => { e.stopPropagation(); scrubToX(e.clientX); this.resetTimer(); };
        }

        if (this.videoEl) this.videoEl.onclick = () => this.handleSurfaceTap();
        if (this.overlay) {
            this.overlay.onclick = (e) => {
                if (e.target === this.overlay) this.handleSurfaceTap();
            };
        }
        window.addEventListener('mousemove', this._mouseMoveHandler);
        window.addEventListener('resize', this._resizeHandler);
    }

    /**
     * Releases HUD timers and global mousemove/resize listeners when tearing down the player view.
     */
    destroy() {
        this.clearTimer();
        window.removeEventListener('mousemove', this._mouseMoveHandler);
        window.removeEventListener('resize', this._resizeHandler);
    }
}

/**
 * Initializes the Live TV-matched VOD player with top-left Back, top-right Settings sidebar
 * (Quality, Subtitles, Audio, Server Settings), and minimal bottom transport controls.
 *
 * @param {Object} params - Route parameters containing `id`, `type`, `season`, `episode`, `title`.
 */
export async function init(params) {
    let routeSignal;
    try {
        if (!params || (!params.id && params.type !== 'live')) {
            Router.loadPage('home');
            return;
        }

        try {
            window.playerCleanups();
        } catch (e) {
            console.error('Error in initial cleanup:', e);
        }
        activeRouteController = new AbortController();
        routeSignal = activeRouteController.signal;
        activePlaybackMode = params.type === 'trailer' ? 'trailer' : 'native';

        const app = document.getElementById('app');
        if (app) app.classList.add('fullscreen-layout');
        const header = document.getElementById('header');
        if (header) header.style.display = 'none';

        playerBackHandler = () => {
            if (SpatialNav.currentPageLogic && typeof SpatialNav.currentPageLogic.handleBack === 'function') {
                if (SpatialNav.currentPageLogic.handleBack()) return true;
            }
            exitPlayer(params);
            return true;
        };
        SpatialNav.pushBackHandler(playerBackHandler);

        const overlay = document.getElementById('player-hud');
        const backBtn = document.getElementById('player-back');
        const settingsBtn = document.getElementById('player-settings');
        if (settingsBtn) settingsBtn.hidden = params.type === 'trailer';
        const settingsPanel = document.getElementById('player-settings-panel');
        const settingsBackBtn = document.getElementById('player-settings-back');
        const settingsTitleEl = document.getElementById('player-settings-title');
        const settingsOptionsEl = document.getElementById('player-settings-options');
        const videoEl = document.getElementById('native-video-player');

        let nextEpisodeTarget = null;
        let vodState = null;
        let settingsDrawer = null;
        let sourceRequest = 0;

        /** Reject work from an old route or a source choice superseded by the user. */
        const isCurrentSource = (request) => !routeSignal.aborted && request === sourceRequest;

        /** Stop the previous media and count this user action as the newest source request. */
        const beginSourceChange = () => {
            teardownNativeMedia();
            document.getElementById('player-iframe')?.remove();
            return ++sourceRequest;
        };

        /** Checks whether the Stream Options popup modal is open. */
        const isSettingsOpen = () => Boolean(settingsDrawer && settingsDrawer.isOpen());

        /** Closes the Stream Options popup modal cleanly. */
        const closeSettingsPanel = (restoreFocus = false) => settingsDrawer?.close(restoreFocus);

        activeHudController = new PlayerHudController({
            overlay,
            videoEl,
            settingsBtn,
            isSettingsOpen,
            closeSettings: closeSettingsPanel,
            getPlaybackMode: () => activePlaybackMode
        });

        const showOverlay = (shouldFocus = false) => activeHudController.show(shouldFocus);
        const hideOverlay = () => activeHudController.hide();
        const resetOverlayTimer = () => activeHudController.resetTimer();

        /** Steps up one level inside Stream Options or closes the modal if already at root. */
        const navigateSettingsBack = () => {
            if (!settingsDrawer) return false;
            const handled = settingsDrawer.navigateBack();
            if (handled) resetOverlayTimer();
            return handled;
        };

        /** Collects dynamic categories for Quality, Subtitles, Audio, Server Settings, and Next Episode. */
        const getSidebarCategories = () => {
            const categories = [];
            const nativeControlsAvailable = activePlaybackMode === 'native' || activePlaybackMode === 'live';

            // 1. Quality selector (strictly video resolutions, never raw server names)
            const qualityOpts = [];
            if (activeHls && Array.isArray(activeHls.levels) && activeHls.levels.length > 1) {
                qualityOpts.push({
                    value: 'hls-auto',
                    label: t('livetv.auto', 'Auto'),
                    isActive: activeHlsQualityLevel === -1,
                    onPick: () => {
                        activeHlsQualityLevel = -1;
                        if (activeHls) activeHls.currentLevel = -1;
                    }
                });
                const seenHeights = new Set();
                activeHls.levels.forEach((lvl, idx) => {
                    const label = lvl.height ? `${lvl.height}p` : `Level ${idx + 1}`;
                    if (seenHeights.has(label)) return;
                    seenHeights.add(label);
                    qualityOpts.push({
                        value: `hls-${idx}`,
                        label,
                        isActive: activeHlsQualityLevel === idx,
                        onPick: () => {
                            activeHlsQualityLevel = idx;
                            if (activeHls) activeHls.currentLevel = idx;
                        }
                    });
                });
            } else if (vodState && vodState.activeTierId !== 'embed_servers') {
                const tierRes = vodState.tierResults[vodState.activeTierId];
                const byRes = new Map();
                if (tierRes?.streams?.length) {
                    tierRes.streams.forEach((s, idx) => {
                        const match = `${s.label || ''} ${s.rawTitle || ''}`.match(/\b(2160p|4K|1080p|720p|480p|360p)\b/i);
                        if (!match) return;
                        const resLabel = match[1].toUpperCase() === '4K' ? '4K' : match[1].toLowerCase();
                        if (!byRes.has(resLabel) || idx === vodState.activeStreamIndex) {
                            if (idx === vodState.activeStreamIndex || !byRes.has(resLabel)) {
                                byRes.set(resLabel, { resLabel, idx });
                            }
                        }
                    });
                }
                if (byRes.size > 0) {
                    const order = ['4K', '2160p', '1080p', '720p', '480p', '360p'];
                    Array.from(byRes.values())
                        .sort((a, b) => order.indexOf(a.resLabel) - order.indexOf(b.resLabel))
                        .forEach(({ resLabel, idx }) => {
                            qualityOpts.push({
                                value: `res-${resLabel}`,
                                label: resLabel,
                                isActive: vodState.activeStreamIndex === idx,
                                onPick: () => vodState.handlers.onSelectDebridCandidate(vodState.activeTierId, idx)
                            });
                        });
                } else if (videoEl && videoEl.videoHeight > 0) {
                    qualityOpts.push({
                        value: 'native-res',
                        label: `${videoEl.videoHeight}p`,
                        isActive: true,
                        onPick: () => {}
                    });
                }
            }
            if (nativeControlsAvailable && qualityOpts.length > 0) {
                const activeQ = qualityOpts.find(o => o.isActive) || qualityOpts[0];
                categories.push({
                    key: 'quality',
                    label: t('livetv.quality', 'Quality'),
                    currentValue: activeQ.label,
                    options: qualityOpts
                });
            }

            // 2. Subtitles selector (Off + native/HLS + Stremio OpenSubtitles)
            const subOpts = [
                {
                    value: 'off',
                    label: t('livetv.off', 'Off'),
                    isActive: activeExternalSubId === 'off',
                    onPick: () => disableAllSubtitles()
                }
            ];
            if (activeHls && Array.isArray(activeHls.subtitleTracks)) {
                activeHls.subtitleTracks.forEach((tr, idx) => {
                    const val = `hls-sub-${idx}`;
                    subOpts.push({
                        value: val,
                        label: tr.name || tr.lang || `Subtitle ${idx + 1}`,
                        isActive: activeExternalSubId === val,
                        onPick: () => {
                            disableAllSubtitles();
                            if (activeHls) activeHls.subtitleTrack = idx;
                            activeExternalSubId = val;
                        }
                    });
                });
            }
            if (videoEl && videoEl.textTracks) {
                Array.from(videoEl.textTracks).forEach((tr, idx) => {
                    if ((tr.kind !== 'subtitles' && tr.kind !== 'captions') || tr === videoEl.querySelector('track[data-stremio-sub="true"]')?.track) return;
                    const val = `native-sub-${idx}`;
                    subOpts.push({
                        value: val,
                        label: tr.label || tr.language || `Track ${idx + 1}`,
                        isActive: tr.mode === 'showing' && activeExternalSubId !== 'off',
                        onPick: () => {
                            disableAllSubtitles();
                            tr.mode = 'showing';
                            activeExternalSubId = val;
                        }
                    });
                });
            }
            cachedStremioSubtitles.forEach((sub, idx) => {
                const subKey = `stremio:${sub.id || sub.url}`;
                subOpts.push({
                    value: subKey,
                    label: `${String(sub.lang || 'SUB').toUpperCase()} #${idx + 1}`,
                    isActive: activeExternalSubId === subKey,
                    onPick: () => activateStremioSubtitle(sub)
                });
            });
            const activeSub = subOpts.find(s => s.isActive) || subOpts[0];
            if (nativeControlsAvailable) {
                categories.push({
                    key: 'subtitle',
                    label: t('livetv.subtitles', 'Subtitles'),
                    currentValue: activeSub.label,
                    options: subOpts
                });
            }

            // 3. Audio tracks selector (when multi-audio available)
            const audioOpts = [];
            if (activeHls && Array.isArray(activeHls.audioTracks) && activeHls.audioTracks.length > 1) {
                activeHls.audioTracks.forEach((tr, idx) => {
                    audioOpts.push({
                        value: `hls-aud-${idx}`,
                        label: tr.name || tr.lang || `Audio ${idx + 1}`,
                        isActive: activeHls.audioTrack === idx,
                        onPick: () => {
                            if (activeHls) activeHls.audioTrack = idx;
                            activeAudioTrackId = `hls-aud-${idx}`;
                        }
                    });
                });
            } else if (videoEl && videoEl.audioTracks && videoEl.audioTracks.length > 1) {
                Array.from(videoEl.audioTracks).forEach((tr, idx) => {
                    audioOpts.push({
                        value: `nat-aud-${idx}`,
                        label: tr.label || tr.language || `Audio ${idx + 1}`,
                        isActive: Boolean(tr.enabled),
                        onPick: () => {
                            Array.from(videoEl.audioTracks).forEach((o, i) => { o.enabled = (i === idx); });
                            activeAudioTrackId = `nat-aud-${idx}`;
                        }
                    });
                });
            }
            if (nativeControlsAvailable && audioOpts.length > 0) {
                const activeAud = audioOpts.find(a => a.isActive) || audioOpts[0];
                categories.push({
                    key: 'audio',
                    label: t('livetv.audioTrack', 'Audio'),
                    currentValue: activeAud.label,
                    options: audioOpts
                });
            }

            // 4. Server Settings (Primary Debrid, Free Direct HTTP, and the 7 original Embed Servers)
            if (vodState && params.type !== 'trailer' && params.type !== 'live') {
                const serverOpts = [];
                const cleanServerLabel = (name) => String(name || '').replace(/\s*\([^)]*\)\s*/g, ' ').trim();
                const tierLabels = {
                    debrid_primary: cleanServerLabel(t('settings.tierDebridPrimary', 'Debrid')),
                    direct_http: cleanServerLabel(t('settings.tierDirectHttp', 'Direct HTTP'))
                };

                vodState.order.forEach(tierId => {
                    if (tierId === 'embed_servers') {
                        Api.SERVERS.forEach(srv => {
                            const isCur = vodState.activeTierId === 'embed_servers' && vodState.activeServerId === srv.id;
                            serverOpts.push({
                                value: `srv:${srv.id}`,
                                label: cleanServerLabel(srv.name),
                                isActive: isCur,
                                onPick: () => vodState.handlers.onSelectEmbedServer(srv.id)
                            });
                        });
                    } else {
                        const streams = vodState.tierResults[tierId]?.streams;
                        const tierLabel = tierLabels[tierId] || tierId;
                        if (Array.isArray(streams) && streams.length > 0) {
                            streams.forEach((stream, idx) => {
                                serverOpts.push({
                                    value: `tier:${tierId}:${idx}`,
                                    label: `${tierLabel} #${idx + 1}`,
                                    isActive: vodState.activeTierId === tierId && vodState.activeStreamIndex === idx,
                                    onPick: () => vodState.handlers.onSelectDebridCandidate(tierId, idx)
                                });
                            });
                            return;
                        }
                        serverOpts.push({
                            value: `tier:${tierId}`,
                            label: tierLabel,
                            isActive: vodState.activeTierId === tierId,
                            onPick: () => vodState.handlers.onTriggerDebridTier(tierId)
                        });
                    }
                });

                const activeSrv = serverOpts.find(s => s.isActive) || serverOpts[0];
                categories.unshift({
                    key: 'server',
                    label: t('player.selectServer', 'Server Settings'),
                    currentValue: activeSrv ? activeSrv.label : '',
                    options: serverOpts
                });
            }

            // 5. Optional Next Episode shortcut row
            if (nextEpisodeTarget) {
                categories.push({
                    key: 'next_episode',
                    label: t('player.nextEpisode', 'Next Episode'),
                    currentValue: `S${nextEpisodeTarget.season} E${nextEpisodeTarget.episode}`,
                    isDirectAction: true,
                    onPick: () => Router.loadPage('player', nextEpisodeTarget)
                });
            }

            return categories;
        };

        settingsDrawer = new StreamOptionsDrawer({
            panelEl: settingsPanel,
            titleEl: settingsTitleEl,
            optionsEl: settingsOptionsEl,
            backBtnEl: settingsBackBtn,
            anchorBtnEl: settingsBtn,
            getCategories: getSidebarCategories,
            getRootTitle: () => t('livetv.streamOptions', 'Stream Options'),
            useModalClass: true,
            itemBaseClass: 'setting-item',
            waitForPick: true,
            onOpen: () => {
                activeHudController.clearTimer();
                if (overlay) overlay.classList.add('show');
            },
            onClose: () => resetOverlayTimer(),
            onRender: (activeCategory) => {
                if (!settingsBackBtn) return;
                const label = activeCategory ? t('details.back', 'Back') : t('livetv.close', 'Close');
                settingsBackBtn.setAttribute('aria-label', label);
                settingsBackBtn.setAttribute('title', label);
            }
        });

        /** Re-renders Stream Options drawer when dynamic tracks or servers update. */
        const renderSettingsPanel = () => settingsDrawer.refresh();

        /** Toggles the Stream Options popup modal open/closed. */
        const toggleSettingsPanel = () => settingsDrawer.toggle();

        if (backBtn) {
            backBtn.onclick = (e) => {
                e.stopPropagation();
                exitPlayer(params);
            };
        }
        if (settingsBtn) {
            settingsBtn.onclick = (e) => {
                e.stopPropagation();
                toggleSettingsPanel();
            };
        }
        if (settingsBackBtn) {
            settingsBackBtn.onclick = (e) => {
                e.stopPropagation();
                navigateSettingsBack();
            };
        }
        if (settingsPanel) {
            settingsPanel.onclick = (e) => {
                if (e.target === settingsPanel) closeSettingsPanel(true);
                else e.stopPropagation();
            };
        }

        activeHudController.bindControls(seekBy, togglePlayPause);

        const statusBack = document.getElementById('player-status-back');
        if (statusBack) statusBack.onclick = (e) => { e.stopPropagation(); exitPlayer(params); };
        const statusSettings = document.getElementById('player-status-settings');
        if (statusSettings) {
            statusSettings.onclick = (e) => {
                e.stopPropagation();
                try { window.playerCleanups(); } catch {}
                Router.loadPage('settings');
            };
        }

        // Expose window hooks for spatialNavPlayer
        window.playerShowHud = showOverlay;
        window.playerHideHud = hideOverlay;
        window.playerResetHudTimer = resetOverlayTimer;
        window.playerTogglePlayPause = togglePlayPause;
        window.playerSeek = seekBy;
        window.playerSettingsBack = navigateSettingsBack;
        window.playerRefreshOptions = renderSettingsPanel;

        // Share the title request across the HUD, watch history, and source resolution.
        const metadataType = params.type === 'trailer' ? params.mediaType : params.type;
        const metadata = params.id && (metadataType === 'movie' || metadataType === 'tv')
            ? Api.getDetails(params.id, metadataType)
            : Promise.resolve(null);
        const titleEl = document.getElementById('player-title');
        if (titleEl) {
            if (params.title) {
                titleEl.textContent = params.title;
            } else {
                metadata.then(details => {
                    if (details && !routeSignal.aborted) {
                        const name = details.title || details.name || 'IVIDS Player';
                        const epInfo = (params.season && params.episode) ? ` - S${params.season} E${params.episode}` : '';
                        titleEl.textContent = `${name}${epInfo}`;
                    }
                }).catch(() => {});
            }
        }

        showOverlay(false);

        if (params.type === 'live') {
            startNativePlayback(params.url);
            activePlaybackMode = 'live';
            return;
        }

        const container = document.getElementById('video-container');
        if (!container) {
            ErrorHandler.show('Failed to load player. Video container missing.', () => Router.loadPage('home'));
            Router.loadPage('home');
            return;
        }
        container.style.position = 'fixed';
        container.style.inset = '0';
        container.style.width = '100vw';
        container.style.height = '100vh';
        container.style.background = '#000';

        if (params.type === 'trailer') {
            if (typeof params.ytKey !== 'string' || !/^[\w-]{11}$/.test(params.ytKey)) {
                showPlaybackStatus(t('error.contentLoadFailed', 'Failed to load content.'));
                return;
            }
            startEmbedPlayback(`https://www.youtube.com/embed/${params.ytKey}?autoplay=1&enablejsapi=1`);
            activePlaybackMode = 'trailer';
            return;
        }

        // Background recently-watched + next episode check
        metadata.then(details => {
            if (details && !routeSignal.aborted) {
                try {
                    addToRecentlyWatched({
                        ...details,
                        media_type: params.type,
                        season: params.season,
                        episode: params.episode
                    });
                } catch {}
            }
        }).catch(() => {});

        let nextLookup = Promise.resolve();
        if (params.type === 'tv' && /^\d+$/.test(String(params.season)) &&
            Number.isInteger(Number(params.episode)) && Number(params.episode) >= 1) {
            nextLookup = checkForNextEpisode(params.id, parseInt(params.season, 10), parseInt(params.episode, 10), metadata, routeSignal)
                .then(next => {
                    if (routeSignal.aborted) return;
                    nextEpisodeTarget = next;
                    renderSettingsPanel();
                });
        }

        const cleanLabel = (name) => String(name || '').replace(/\s*\([^)]*\)\s*/g, ' ').trim();
        const playerConfig = Api.getPlayerConfig();
        const configuredEmbedServer = Api.SERVERS.find(s => s.url === playerConfig.playerBaseUrl) || Api.SERVERS[0];

        const setLoadingSource = (sourceLabel) => {
            const el = document.getElementById('player-loading-source');
            if (!el) return;
            const cleaned = cleanLabel(sourceLabel);
            if (!cleaned) {
                el.textContent = '';
                el.classList.add('hidden');
                return;
            }
            const tpl = t('player.tryingVia', 'Trying via {source}...');
            el.textContent = tpl.replace('{source}', cleaned);
            el.classList.remove('hidden');
        };

        const tierDisplayName = (tierId) => {
            if (tierId === 'direct_http') return t('settings.tierDirectHttp', 'Direct HTTP');
            if (tierId === 'debrid_primary') return t('settings.tierDebridPrimary', 'Debrid');
            return configuredEmbedServer?.name || 'VidLink';
        };

        const loadingOverlay = document.getElementById('player-loading-overlay');
        if (loadingOverlay) loadingOverlay.style.display = 'flex';

        const originalVodOwner = window.ElectronAPI?.playVod ? getActiveAccountId() : null;
        const resolver = new VodStreamResolver();
        const plan = await resolver.resolveInitialPlayback(params, {
            details: metadata,
            signal: routeSignal,
            onTierAttempt: tierId => setLoadingSource(tierDisplayName(tierId))
        });
        if (!plan || routeSignal.aborted) return;

        if (plan.mediaMeta?.imdbId) {
            void loadStremioSubtitles(plan.mediaMeta, routeSignal).then(() => {
                if (!routeSignal.aborted) renderSettingsPanel();
            });
        }

        vodState = {
            resolver,
            mediaMeta: plan.mediaMeta,
            order: plan.order,
            tierResults: plan.tierResults,
            activeTierId: plan.active.tierId,
            activeStreamIndex: plan.active.kind === 'native' ? (plan.active.selectedStreamIndex || 0) : -1,
            activeServerId: plan.active.kind === 'embed' ? (configuredEmbedServer?.id || 'vidlink') : null,
            handlers: null
        };

        /** Switch to an embed source and supersede any older native candidate lookup. */
        const activateEmbedServer = (serverId) => {
            if (routeSignal.aborted) return;
            sourceRequest++;
            const srvObj = Api.SERVERS.find(s => s.id === serverId);
            setLoadingSource(srvObj?.name || serverId);
            vodState.activeTierId = 'embed_servers';
            vodState.activeStreamIndex = -1;
            vodState.activeServerId = serverId;
            startEmbedPlayback(Api.getVideoUrl(params.id, params.type, params.season, params.episode, serverId));
            renderSettingsPanel();
        };

        // Once the native decoder yields, the same source request remains with the working web decoder.
        let desktopWebRequest = null;
        /** Runs the direct HTTP queue in the packaged player while retaining the browser resolver. */
        const playDesktop = async (idx, request, manual) => {
            const nativeCurrent = () => isCurrentSource(request) && getActiveAccountId() === originalVodOwner;
            if (!nativeCurrent()) return true;
            const streams = vodState.tierResults.direct_http?.streams || [];
            const links = streams.map(item => item.rawUrl);
            const selected = streams[idx]?.rawUrl;
            // A mixed or unknown queue stays intact in the existing renderer decoder and resolver.
            if (!window.ElectronAPI?.playVod || desktopWebRequest === request) return false;
            if (!DesktopVodEligibility.allows(links, selected)) {
                desktopWebRequest = request;
                return false;
            }
            const index = links.indexOf(selected);
            await nextLookup;
            if (!nativeCurrent()) return true;
            if (typeof globalThis.crypto?.randomUUID !== 'function') { desktopWebRequest = request; return false; }
            const nativeRequestId = globalThis.crypto.randomUUID();
            const servers = Api.SERVERS.map(({ id, name }) => ({ id, name }));
            servers.sort((a, b) => Number(b.id === configuredEmbedServer?.id) - Number(a.id === configuredEmbedServer?.id));
            const payload = {
                requestId: nativeRequestId, title: titleEl?.textContent || 'IVIDS', sources: links, index, manual, servers,
                next: nextEpisodeTarget && { season: nextEpisodeTarget.season, episode: nextEpisodeTarget.episode },
                accent: getComputedStyle(document.documentElement).getPropertyValue('--primary-color').trim()
            };
            /** Fetches fresh links only for the current route and retains them in the browser's server list. */
            let cancellationSent = false;
            const cancel = () => {
                if (cancellationSent) return;
                cancellationSent = true;
                window.ElectronAPI.cancelVod(nativeRequestId);
            };
            const refresh = async () => {
                if (!nativeCurrent()) { cancel(); return []; }
                const fresh = await resolver.resolveTier('direct_http', vodState.mediaMeta, routeSignal);
                if (!nativeCurrent()) { cancel(); return []; }
                const known = new Set(streams.map(item => item.rawUrl));
                for (const candidate of fresh?.streams || []) {
                    if (candidate.rawUrl && !known.has(candidate.rawUrl)) {
                        streams.push(candidate);
                        known.add(candidate.rawUrl);
                    }
                }
                const candidates = (fresh?.streams || []).map(item => item.rawUrl);
                // Mixed refresh remains in the retained browser queue; exhausted native returns to it.
                return DesktopVodEligibility.allows(candidates, candidates[0]) ? candidates : [];
            };
            /** Cancels the player if navigation replaces this route while a lookup is pending. */
            routeSignal.addEventListener('abort', cancel, { once: true });
            // Account changes must stop only this native request, even with no refresh pending.
            const ownerWatch = setInterval(() => { if (!nativeCurrent()) cancel(); }, 500);
            try {
                if (!nativeCurrent()) return true;
                const result = await window.ElectronAPI.playVod(payload, refresh);
                if (!nativeCurrent()) return true;
                if (result?.action === 'direct-web') {
                    desktopWebRequest = request;
                    // Automatic native exhaustion continues through the ORIGINAL resolved browser candidate.
                    if (!result.digest) return false;
                    // A manual recovery must select the very same source, not a different server.
                    const matched = await DesktopVodDirectReceipt.find(streams, result.digest, nativeCurrent);
                    if (!nativeCurrent()) return true;
                    if (!matched || streams[matched.index] !== matched.stream || matched.stream.rawUrl !== matched.raw || !matched.stream.url) {
                        showPlaybackStatus(t('error.contentLoadFailed', 'Failed to load content.'));
                        return true;
                    }
                    const exact = matched.index;
                    vodState.activeTierId = 'direct_http';
                    vodState.activeStreamIndex = exact;
                    vodState.activeServerId = null;
                    setLoadingSource(`${tierDisplayName('direct_http')} #${exact + 1}`);
                    void startNativePlayback(matched.stream.url, status => reportManualFailure('direct_http', exact, request, status));
                    renderSettingsPanel();
                    return true;
                }
                if (result?.action === 'direct-web-rejected') {
                    desktopWebRequest = request;
                    showPlaybackStatus(t('error.contentLoadFailed', 'Failed to load content.'));
                    return true;
                }
                if (result?.action === 'web') activateEmbedServer(result.id);
                else if (result?.action === 'next' && nextEpisodeTarget) Router.loadPage('player', nextEpisodeTarget);
                else if (result?.action === 'back') exitPlayer(params);
                else { desktopWebRequest = request; return false; }
                return true;
            } catch {
                if (!nativeCurrent()) return true;
                desktopWebRequest = request;
                return false;
            } finally {
                clearInterval(ownerWatch);
                routeSignal.removeEventListener('abort', cancel);
            }
        };

        /** Keeps a failed manual choice selected and never starts another provider without user input. */
        const reportManualFailure = (tierId, idx, request, status = null) => {
            if (!isCurrentSource(request)) return;
            vodState.activeTierId = tierId;
            vodState.activeStreamIndex = idx;
            vodState.activeServerId = null;
            const message = status ? t('error.serverError', 'Server error ({status})').replace('{status}', String(status))
                : t('error.contentLoadFailed', 'Failed to load content.');
            showPlaybackStatus(message);
            settingsDrawer.showAttemptFailure('server', `tier:${tierId}:${idx}`, message);
        };

        /** Apply a native selection and capture its candidate index for a possible fallback. */
        const activateNativeSource = async (tierId, idx, url, request, firstIndex = idx, manual = false) => {
            vodState.activeTierId = tierId;
            vodState.activeStreamIndex = idx;
            vodState.activeServerId = null;
            if (tierId === 'direct_http') {
                setLoadingSource(`${tierDisplayName(tierId)} #${idx + 1}`);
                console.info(`[IVIDS Player] Direct HTTP attempt ${idx + 1}/${vodState.tierResults[tierId].streams.length}`);
                if (window.ElectronAPI?.playVod && await playDesktop(idx, request, manual)) return;
                if (!isCurrentSource(request)) return;
                if (window.AndroidSettings?.openPlayer && window.kotlinPlayer?.snapshot()) {
                    await nextLookup;
                    if (!isCurrentSource(request)) return;
                    window.kotlinPlayer.manual = manual;
                    window.AndroidSettings.openPlayer();
                    return;
                }
            }
            void startNativePlayback(url, status => manual ? reportManualFailure(tierId, idx, request, status)
                : advanceFallbackPlayback(tierId, idx, request, status, firstIndex));
            renderSettingsPanel();
        };

        /** Try the remaining candidates in order while the original source choice is current. */
        const advanceFallbackPlayback = async (fromTierId, failedIndex, request, previousStatus = null, firstIndex = failedIndex) => {
            if (!isCurrentSource(request)) return;
            if (loadingOverlay) loadingOverlay.style.display = 'flex';
            try {
                const tierRes = vodState.tierResults[fromTierId];
                const streams = tierRes?.streams || [];
                // A manual HTTP selection can start mid-list. Wrap once, stopping at that selection.
                const end = fromTierId === 'direct_http' ? streams.length + firstIndex : Math.min(streams.length, 6);
                const offset = failedIndex < firstIndex ? streams.length : 0;
                for (let next = failedIndex + offset + 1; next < end; next++) {
                    const idx = next % streams.length;
                    const candidate = streams[idx];
                    if (PlaybackDiagnostics.getCooldown(candidate.url) || (previousStatus === 429 && !candidate.url)) continue;
                    if (fromTierId !== 'direct_http') setLoadingSource(`${tierDisplayName(fromTierId)} #${idx + 1}`);
                    const url = await resolver.resolveCandidateUrl(candidate, fromTierId, routeSignal);
                    if (!isCurrentSource(request)) return;
                    if (url && !PlaybackDiagnostics.getCooldown(url)) {
                        activateNativeSource(fromTierId, idx, url, request, firstIndex);
                        return;
                    }
                }

                // The add-on can return a different set of links on a new lookup.
                // Continue while the provider supplies new candidates, stopping on repeats or rate limits.
                // Bound lookups if the add-on keeps issuing new signed URLs for the same streams.
                if (fromTierId === 'direct_http' && previousStatus !== 429 && (tierRes.refreshCount || 0) < 4) {
                    tierRes.refreshCount = (tierRes.refreshCount || 0) + 1;
                    const fresh = await resolver.resolveTier(fromTierId, vodState.mediaMeta, routeSignal);
                    if (!isCurrentSource(request)) return;
                    const known = new Set(streams.map(stream => stream.rawUrl || stream.url));
                    const extra = (fresh?.streams || []).filter(stream => !known.has(stream.rawUrl || stream.url));
                    const firstNew = streams.length;
                    streams.push(...extra);
                    const next = streams.findIndex((stream, index) =>
                        index >= firstNew && !PlaybackDiagnostics.getCooldown(stream.url)
                    );
                    if (next >= 0) {
                        activateNativeSource(fromTierId, next, streams[next].url, request, 0);
                        return;
                    }
                }

                if (fromTierId === 'direct_http') {
                    console.info(`[IVIDS Player] Direct HTTP finished: candidates=${streams.length}, lastStatus=${previousStatus ?? 'media error'}`);
                }
                const startTierPos = Math.max(0, vodState.order.indexOf(fromTierId) + 1);
                for (const tierId of vodState.order.slice(startTierPos)) {
                    setLoadingSource(tierDisplayName(tierId));
                    const cached = vodState.tierResults[tierId];
                    const tier = cached?.url ? cached : await resolver.resolveTier(tierId, vodState.mediaMeta, routeSignal);
                    if (!isCurrentSource(request)) return;
                    if (!tier) continue;
                    vodState.tierResults[tierId] = tier;
                    if (tier.kind === 'native' && tier.url && !PlaybackDiagnostics.getCooldown(tier.url)) {
                        activateNativeSource(tierId, tier.selectedStreamIndex || 0, tier.url, request);
                        return;
                    }
                    if (tier.kind === 'embed') break;
                }
                activateEmbedServer(configuredEmbedServer?.id || 'vidlink');
            } catch {
                if (isCurrentSource(request)) showPlaybackStatus();
            }
        };

        vodState.handlers = {
            /** Resolve a manual candidate and let newer source choices take priority. */
            onSelectDebridCandidate: async (tierId, idx) => {
                const candidate = vodState.tierResults[tierId]?.streams?.[idx];
                if (!candidate || routeSignal.aborted) return;
                const request = beginSourceChange();
                setLoadingSource(tierDisplayName(tierId));
                if (loadingOverlay) loadingOverlay.style.display = 'flex';
                try {
                    const cooldown = PlaybackDiagnostics.getCooldown(candidate.url);
                    if (cooldown) {
                        reportManualFailure(tierId, idx, request, 429);
                        return;
                    }
                    const url = await resolver.resolveCandidateUrl(candidate, tierId, routeSignal);
                    if (!isCurrentSource(request)) return;
                    if (url) {
                        const remaining = PlaybackDiagnostics.getCooldown(url);
                        if (remaining) {
                            reportManualFailure(tierId, idx, request, 429);
                            return;
                        }
                        activateNativeSource(tierId, idx, url, request, idx, true);
                    } else {
                        reportManualFailure(tierId, idx, request);
                    }
                } catch {
                    reportManualFailure(tierId, idx, request);
                }
            },
            /** Reuse a resolved tier or request a new one for the user's most recent choice. */
            onTriggerDebridTier: async (tierId) => {
                if (routeSignal.aborted) return;
                const request = beginSourceChange();
                setLoadingSource(tierDisplayName(tierId));
                if (loadingOverlay) loadingOverlay.style.display = 'flex';
                try {
                    const tier = vodState.tierResults[tierId]?.url
                        ? vodState.tierResults[tierId]
                        : await resolver.resolveTier(tierId, vodState.mediaMeta, routeSignal);
                    if (!isCurrentSource(request)) return;
                    if (tier?.url) {
                        const cooldown = PlaybackDiagnostics.getCooldown(tier.url);
                        if (cooldown) {
                            showRateLimitStatus(cooldown);
                            return;
                        }
                        vodState.tierResults[tierId] = tier;
                        activateNativeSource(tierId, tier.selectedStreamIndex || 0, tier.url, request);
                        return;
                    }
                } catch {
                    if (!isCurrentSource(request)) return;
                }
                showPlaybackStatus(t('error.contentLoadFailed', 'Failed to load content.'));
            },
            onSelectEmbedServer: (serverId) => activateEmbedServer(serverId)
        };

        // The Android player receives the active resolver queue through the trusted bridge.
        if (window.location.hostname === 'appassets.androidplatform.net') {
            const links = tier => (tier?.streams || []).map(item => item.rawUrl).filter(Boolean);
            let freshLinks = null;
            let freshAttempt = null;
            window.kotlinPlayer = {
                snapshot() {
                    if (routeSignal.aborted) return null;
                    const sources = links(vodState.tierResults.direct_http);
                    if (!sources.length && vodState.activeTierId !== 'embed_servers') return null;
                    return JSON.stringify({
                        title: titleEl?.textContent || 'IVIDS',
                        sources,
                        servers: Api.SERVERS.map(({ id, name }) => ({ id, name })),
                        current: vodState.activeServerId,
                        index: vodState.activeTierId === 'direct_http'
                            ? sources.indexOf(vodState.tierResults.direct_http.streams[vodState.activeStreamIndex]?.rawUrl) : -1,
                        manual: this.manual === true,
                        next: nextEpisodeTarget && { season: nextEpisodeTarget.season, episode: nextEpisodeTarget.episode },
                        accent: getComputedStyle(document.documentElement).getPropertyValue('--primary-color').trim()
                    });
                },
                suspend() {
                    sourceRequest++;
                    teardownNativeMedia();
                    document.getElementById('player-iframe')?.remove();
                },
                openServer(id) {
                    if (Api.SERVERS.some(server => server.id === id)) activateEmbedServer(id);
                },
                next() {
                    if (nextEpisodeTarget) Router.loadPage('player', nextEpisodeTarget);
                },
                /** Resolves links for one request identity, dropping any older asynchronous result. */
                refresh(attempt) {
                    if (!Number.isSafeInteger(attempt) || attempt < 1 || routeSignal.aborted) return;
                    freshAttempt = attempt;
                    freshLinks = null;
                    const request = sourceRequest;
                    void resolver.resolveTier('direct_http', vodState.mediaMeta, routeSignal)
                        .then(tier => {
                            if (isCurrentSource(request) && freshAttempt === attempt) freshLinks = links(tier);
                        }).catch(() => {
                            if (isCurrentSource(request) && freshAttempt === attempt) freshLinks = [];
                        });
                },
                /** Returns only the current route's correlated resolver response. */
                refreshed(attempt) {
                    return !routeSignal.aborted && freshAttempt === attempt && freshLinks ? JSON.stringify(freshLinks) : null;
                }
            };
        }

        if (plan.active.kind === 'native' && plan.active.url) {
            activateNativeSource(plan.active.tierId, plan.active.selectedStreamIndex || 0, plan.active.url, sourceRequest);
        } else {
            activateEmbedServer(configuredEmbedServer?.id || 'vidlink');
        }
    } catch {
        if (routeSignal?.aborted) return;
        console.error('[IVIDS Player] Player initialization failed');
        showPlaybackStatus(t('error.contentLoadFailed', 'Failed to load content.'));
    }
}

/**
 * Checks TMDB to see if a following episode or next season exists for the active TV series.
 *
 * @param {string} seriesId - TMDB series ID.
 * @param {number} currentSeason - Current season number.
 * @param {number} currentEpisode - Current episode number.
 * @param {Promise<Object|null>} metadata - Already requested series metadata.
 * @param {AbortSignal} signal - Lifetime of the active player route.
 * @returns {Promise<Object|null>} Route params object for the next episode, or null.
 */
async function checkForNextEpisode(seriesId, currentSeason, currentEpisode, metadata, signal) {
    try {
        const seasonDetails = await Api.getSeasonDetails(seriesId, currentSeason);
        if (signal.aborted) return null;
        if (seasonDetails?.episodes?.some(e => e.episode_number === currentEpisode + 1)) {
            return { id: seriesId, type: 'tv', season: currentSeason, episode: currentEpisode + 1 };
        }
        const seriesDetails = await metadata;
        if (seriesDetails?.seasons?.some(s => s.season_number === currentSeason + 1)) {
            return { id: seriesId, type: 'tv', season: currentSeason + 1, episode: 1 };
        }
    } catch {
        // Ignore next-episode lookup failures
    }
    return null;
}
