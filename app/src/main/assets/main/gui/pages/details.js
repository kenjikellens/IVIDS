import { Api } from '../../logic/api.js';
import { Router } from '../js/router.js';
import { Playlists } from '../../logic/playlists.js';
import { SpatialNav } from '../js/spatial-nav.js';
import { getWatchedItem } from '../../logic/recentlyWatched.js';
import I18n from '../js/i18n.js';
import { getLoaderHtml } from '../js/loader.js';
import { ErrorHandler } from '../js/error-handler.js';
import { imageCache } from '../../logic/image-cache.js';
import { attachImageWithLoader, loadBackgroundWithLoader, manageModal } from '../js/utils/ui-helper.js';
import { escapeHtml, isSafeMediaUrl } from '../js/utils/sanitize.js';

let currentSeriesId = null;
let closePlaylistModalFn = null;
let detailsTabAnimation = null;

/**
 * Initializes the details page by fetching content metadata.
 * Renders the UI and sets up season selection and remote control focus.
 */
export async function init(params) {
    try {
        if (!params || !params.id) {
            console.error('No ID provided for details page');
            Router.loadPage('home');
            return;
        }

        currentSeriesId = params.id;

        // Fetch details from the API.
        let details = null;
        try {
            details = await Api.getDetails(params.id, params.type);
        } catch (detailsError) {
            console.error('Error fetching details from API:', detailsError);
        }

        // Fallback for mock data if API key is missing and getDetails returns null/mock
        if (!details && Api.getApiKey().includes('TODO')) {
            try {
                const mock = Api.getMockData().find(m => m.id == params.id);
                if (mock) details = mock;
            } catch (mockError) {
                console.error('Error fetching mock data:', mockError);
            }
        }

        if (details) {
            render(details, params.type);

            // Focus on the Play button for remote control navigation
            try {
                setTimeout(() => {
                    const playBtn = document.getElementById('details-play');
                    if (playBtn) {
                        SpatialNav.setFocus(playBtn);
                    }
                }, 150);
            } catch (focusError) {
                console.error('Error setting focus:', focusError);
            }

        } else {
            console.error('No details available for this item');
            ErrorHandler.show('Failed to load details. Please try again.', () => init(params));
        }
    } catch (error) {
        console.error('Critical error in details.init:', error);
        ErrorHandler.show('An error occurred while loading the page.');
    }
}

/**
 * Updates a details action button's accessible and visible text label.
 * @param {HTMLButtonElement} button - Action button whose visible or accessible label changes.
 * @param {string} label - Translated label to expose for the action.
 */
function setDetailsActionLabel(button, label) {
    button.setAttribute('aria-label', label);
    const labelElement = button.querySelector('.btn__label');
    if (labelElement) labelElement.textContent = label;
}

/**
 * Renders the details page content, setting up metadata, backdrop image, buttons, and tabs.
 * Updates the details DOM elements and checks recently watched history.
 * @param {Object} item - The details metadata object of the content.
 * @param {string} type - The media type ('movie' or 'tv').
 */
function render(item, type) {
    try {
        const bg = document.getElementById('details-backdrop');
        const pageLoader = document.getElementById('details-page-loader');
        if (pageLoader) {
            pageLoader.classList.add('hidden');
            pageLoader.style.display = 'none';
        }
        const detailsLayout = document.querySelector('.details-layout');
        if (detailsLayout) detailsLayout.classList.remove('is-loading');
        const title = document.getElementById('details-title');
        const date = document.getElementById('details-date');
        const overview = document.getElementById('details-overview');
        const overviewToggle = document.getElementById('details-overview-toggle');
        const playBtn = document.getElementById('details-play');
        const trailerBtn = document.getElementById('details-trailer');
        const playlistBtn = document.getElementById('details-playlist');

        // Check for critical DOM elements
        if (!title || !playBtn) {
            console.error('Critical DOM elements missing');
            return;
        }

        const backBtn = document.getElementById('details-back-btn');
        if (backBtn) {
            backBtn.onclick = () => {
                Router.goBack('home');
            };
        }

        title.textContent = item.title || item.name || I18n.t('details.unknownTitle');

        // Render Genres
        const genresContainer = document.getElementById('details-genres');
        if (genresContainer) {
            try {
                genresContainer.innerHTML = '';
                if (item.genres && item.genres.length > 0) {
                    item.genres.forEach(genre => {
                        const btn = document.createElement('button');
                        btn.type = 'button';
                        btn.className = 'chip chip--genre focusable';
                        btn.textContent = genre.name || '';
                        btn.onclick = () => {
                            Router.loadPage('search', { genreId: genre.id, type: type });
                        };
                        genresContainer.appendChild(btn);
                    });
                }
            } catch (genreError) {
                console.error('Error rendering genres:', genreError);
            }
        }

        // Render Date in Box
        if (date) {
            try {
                const year = (item.release_date || item.first_air_date || '').substring(0, 4);
                date.innerHTML = year ? `<span class="badge badge--primary">${escapeHtml(year)}</span>` : '';
            } catch (dateError) {
                console.error('Error rendering date:', dateError);
            }
        }

        // Render Rating
        const ratingEl = document.getElementById('details-rating');
        if (ratingEl) {
            try {
                const rating = getRating(item, type);
                if (rating) {
                    const isAdult = rating === 'R' || rating === 'TV-MA' || rating === 'NC-17';
                    const ratingClass = isAdult ? 'chip chip--rating rating-R' : 'chip chip--rating';
                    ratingEl.innerHTML = `<span class="${ratingClass}">${escapeHtml(rating)}</span>`;
                } else {
                    ratingEl.innerHTML = '';
                }
            } catch (ratingError) {
                console.error('Error rendering rating:', ratingError);
            }
        }

        const resolvedTitle = item.title || item.name || '';
        const mobileHeaderTitle = document.getElementById('mobile-top-header-title');
        if (mobileHeaderTitle && resolvedTitle && document.getElementById('app')?.classList.contains('app-shell--mobile-subpage')) {
            mobileHeaderTitle.textContent = resolvedTitle;
        }

        if (overview) {
            const cleanOverview = (item.overview || '').trim();
            overview.textContent = cleanOverview;
            overview.classList.toggle('hidden', !cleanOverview);
            overview.classList.remove('is-expanded');

            if (overviewToggle) {
                const translateSafe = (key, fallback) => {
                    const text = I18n.t(key);
                    return text && text !== key ? text : fallback;
                };
                const isExpandable = cleanOverview.length > 110;
                overviewToggle.classList.toggle('hidden', !isExpandable);
                overviewToggle.setAttribute('aria-expanded', 'false');
                overviewToggle.textContent = translateSafe('details.more', '...more');
                /**
                 * Toggles expanded full synopsis text inside the mobile LivingAlbumHero header.
                 */
                overviewToggle.onclick = () => {
                    const expanded = overview.classList.toggle('is-expanded');
                    overviewToggle.setAttribute('aria-expanded', expanded ? 'true' : 'false');
                    overviewToggle.textContent = expanded
                        ? translateSafe('details.less', 'Less')
                        : translateSafe('details.more', '...more');
                };
            }
        }

        if (bg) {
            if (!item.backdrop_path) {
                bg.style.backgroundImage = '';
                bg.classList.add('media-backdrop--empty');
            } else {
                const backdropSize = Api.getRecommendedBackdropSize();
                const backdropUrl = Api.getImageUrl(item.backdrop_path, backdropSize);
                // Use blob cache for instant backdrop rendering
                // Keep the fallback gradient visible until the real backdrop has been fetched (w300 on slow connections)
                bg.classList.add('media-backdrop--empty');

                bg.style.willChange = 'background-image';
                // Swap in the real backdrop once fetched; keep the fallback gradient if it fails
                if (backdropUrl) {
                    imageCache.getOrFetch(backdropUrl).then(blobUrl => {
                        bg.style.backgroundImage = `url(${blobUrl || backdropUrl})`;
                        bg.classList.remove('media-backdrop--empty');
                    }).catch(() => {
                        bg.style.backgroundImage = '';
                        bg.classList.add('media-backdrop--empty');
                    });

                }
            }
        }

        const poster = document.getElementById('details-poster');
        if (poster) {
            if (item.poster_path) {
                if (poster.parentElement) poster.parentElement.classList.remove('is-empty');
                poster.classList.remove('hidden');
                poster.onerror = () => {
                    poster.classList.add('hidden');
                    if (poster.parentElement) poster.parentElement.classList.add('is-empty');
                };
            try {
                const posterSize = Api.getRecommendedDetailPosterSize();
                const posterUrl = Api.getImageUrl(item.poster_path, posterSize);
                // Use blob cache for instant poster rendering
                attachImageWithLoader(poster, poster.parentElement, posterUrl, () => {
                    poster.classList.add('hidden');
                    if (poster.parentElement) poster.parentElement.classList.add('is-empty');
                });
                if (false && imageCache.has(posterUrl)) {
                    poster.src = imageCache.get(posterUrl);
                } else {
                    // handled by attachImageWithLoader
                    // cached by attachImageWithLoader
                }
                poster.style.willChange = 'transform';
            } catch (pError) {
                    console.error('Error setting poster image:', pError);
                }
            } else {
                poster.removeAttribute('src');
                poster.classList.add('hidden');
                if (poster.parentElement) poster.parentElement.classList.add('is-empty');
            }
        }

        // Check watch history for resume functionality
        try {
            const watchedItem = getWatchedItem(item.id, type);

            if (watchedItem && watchedItem.season !== undefined && watchedItem.episode !== undefined) {
                // Update button text to show Resume for series
                setDetailsActionLabel(playBtn, `${I18n.t('details.resume')} S${watchedItem.season}:E${watchedItem.episode}`);
                playBtn.onclick = () => Router.loadPage('player', {
                    id: item.id,
                    type: type,
                    season: watchedItem.season,
                    episode: watchedItem.episode
                });
            } else {
                setDetailsActionLabel(playBtn, I18n.t('details.play'));
                playBtn.onclick = () => {
                    if (type === 'tv') {
                        Router.loadPage('player', { id: item.id, type: type, season: 1, episode: 1 });
                    } else {
                        Router.loadPage('player', { id: item.id, type: type });
                    }
                };
            }
        } catch (watchError) {
            console.error('Error checking watch history:', watchError);
            // Fallback to normal play button
            setDetailsActionLabel(playBtn, I18n.t('details.play'));
            playBtn.onclick = () => {
                if (type === 'tv') {
                    Router.loadPage('player', { id: item.id, type: type, season: 1, episode: 1 });
                } else {
                    Router.loadPage('player', { id: item.id, type: type });
                }
            };
        }

        // Watch Trailer Button Logic
        let mainTrailerKey = null;
        if (item.videos?.results) {
            const trailer = item.videos.results.find(v => (v.site || '').toLowerCase() === 'youtube' && (v.type || '').toLowerCase() === 'trailer');
            const fallback = item.videos.results.find(v => (v.site || '').toLowerCase() === 'youtube' && ((v.type || '').toLowerCase() === 'teaser' || (v.type || '').toLowerCase() === 'clip'));
            mainTrailerKey = trailer ? trailer.key : (fallback ? fallback.key : null);
        }

        if (trailerBtn) {
            if (mainTrailerKey) {
                trailerBtn.classList.remove('hidden');
                trailerBtn.style.display = '';
                const trailerObj = item.videos.results.find(v => v.key === mainTrailerKey);
                const trailerName = trailerObj ? ` (${trailerObj.name})` : '';
                setDetailsActionLabel(trailerBtn, `${I18n.t('details.watchTrailer')}${trailerName}`);
                trailerBtn.onclick = () => Router.loadPage('player', { id: item.id, type: 'trailer', ytKey: mainTrailerKey, mediaType: type });
            } else {
                trailerBtn.classList.add('hidden');
                trailerBtn.style.display = 'none';
            }
        }

        // Playlist Button Logic
        if (playlistBtn) {
            playlistBtn.onclick = () => {
                try {
                    openPlaylistModal(item, type);
                } catch (modalError) {
                    console.error('Error opening playlist modal:', modalError);
                    ErrorHandler.show('Failed to open playlist. Please try again.');
                }
            };
        }

        // Render Tab Panels Data
        renderExtras(item.videos, item.id, type);
        renderAbout(item.overview, item.credits);

        // Bind tab buttons click events
        const tabSeasons = document.getElementById('tab-seasons');
        const tabExtra = document.getElementById('tab-extra');
        const tabAbout = document.getElementById('tab-about');
        if (tabSeasons) {
            tabSeasons.onclick = (e) => {
                if (e) e.preventDefault();
                switchTab('seasons');
            };
        }
        if (tabExtra) {
            tabExtra.onclick = (e) => {
                if (e) e.preventDefault();
                switchTab('extra');
            };
        }
        if (tabAbout) {
            tabAbout.onclick = (e) => {
                if (e) e.preventDefault();
                switchTab('about');
            };
        }

        // Toggle Seasons tab based on content type
        if (tabSeasons) {
            if (type === 'tv' && item.seasons && item.seasons.length > 0) {
                tabSeasons.classList.remove('hidden');
                tabSeasons.style.display = 'inline-flex';
                renderSeasons(item.seasons, item.id);
                switchTab('seasons');
            } else {
                tabSeasons.classList.add('hidden');
                tabSeasons.style.display = 'none';
                // For movies or items without seasons, default to Extra tab if trailers exist, else About tab
                const hasExtras = item.videos && item.videos.results && item.videos.results.some(v => (v.site || '').toLowerCase() === 'youtube');
                if (hasExtras) {
                    switchTab('extra');
                } else {
                    switchTab('about');
                }
            }
        }

        // Enable swipe gestures on tab panels for mobile navigation
        setupTabSwipe();

    } catch (error) {
        console.error('Error in render function:', error);
        ErrorHandler.show('Failed to render details. Some information may be missing.');
    }
}

/**
 * Gets the release rating certification (e.g. PG-13, TV-MA).
 * Returns rating key or empty string.
 * @param {Object} item - Media details metadata.
 * @param {string} type - Media type ('movie' or 'tv').
 * @returns {string} Rating string.
 */
function getRating(item, type) {
    try {
        if (type === 'movie' && item.release_dates && item.release_dates.results) {
            const usRelease = item.release_dates.results.find(r => r.iso_3166_1 === 'US');
            if (usRelease && usRelease.release_dates) {
                const cert = usRelease.release_dates.find(d => d.certification);
                return cert ? cert.certification : '';
            }
        } else if (type === 'tv' && item.content_ratings && item.content_ratings.results) {
            const usRating = item.content_ratings.results.find(r => r.iso_3166_1 === 'US');
            return usRating ? usRating.rating : '';
        }
    } catch (e) {
        console.error('Error extracting rating:', e);
    }
    return '';
}

/**
 * Handles opening and populating the Playlist selection modal list.
 * Updates the modal layout, sets up focus trap, and binds item addition click events.
 * @param {Object} item - Media details metadata.
 * @param {string} type - Media type ('movie' or 'tv').
 */
function openPlaylistModal(item, type) {
    try {
        const modal = document.getElementById('add-to-playlist-modal');
        const listContainer = document.getElementById('playlist-selection-list');
        const cancelBtn = document.getElementById('add-to-playlist-cancel');

        if (!modal || !listContainer) {
            console.error('Playlist modal elements not found');
            ErrorHandler.show('Playlist feature is not available.');
            return;
        }

        const closeModal = () => {
            if (closePlaylistModalFn) {
                const fn = closePlaylistModalFn;
                closePlaylistModalFn = null;
                fn();
            } else {
                modal.classList.remove('is-open');
                modal.style.display = 'none';
            }
        };

        listContainer.innerHTML = '';

        let playlists = [];
        try {
            playlists = Playlists.getPlaylists();
        } catch (playlistError) {
            console.error('Error fetching playlists:', playlistError);
            listContainer.innerHTML = '<p class="text-error text-center">Error loading playlists.</p>';
            return;
        }

        if (playlists.length === 0) {
            listContainer.innerHTML = '<p class="text-muted-light text-center">No playlists found. Create one in the Playlists page.</p>';
        } else {
            playlists.forEach(playlist => {
                try {
                    const btn = document.createElement('button');
                    btn.type = 'button';
                    btn.className = 'btn btn--secondary focusable universal-onclick';
                    btn.textContent = playlist.name || I18n.t('details.unnamedPlaylist');

                    const exists = playlist.items && playlist.items.some(i => i.id === item.id && i.media_type === type);
                    if (exists) {
                        btn.textContent += ` (${I18n.t('details.added', 'Added')})`;
                        btn.classList.add('is-added');
                    }

                    btn.onclick = () => {
                        try {
                            if (!exists) {
                                const itemToAdd = {
                                    id: item.id,
                                    title: item.title,
                                    name: item.name,
                                    poster_path: item.poster_path,
                                    backdrop_path: item.backdrop_path,
                                    media_type: type,
                                    overview: item.overview
                                };

                                Playlists.addToPlaylist(playlist.id, itemToAdd);
                                ErrorHandler.show(`${I18n.t('details.addedToPlaylist')} ${playlist.name}`, null, 'Success');
                                closeModal();
                            } else {
                                ErrorHandler.show(I18n.t('details.alreadyInPlaylist'));
                            }
                        } catch (addError) {
                            console.error('Error adding to playlist:', addError);
                            ErrorHandler.show(I18n.t('details.failedToAdd'));
                        }
                    };

                    listContainer.appendChild(btn);
                } catch (itemError) {
                    console.error('Error rendering playlist item:', itemError);
                }
            });
        }

        if (cancelBtn) {
            cancelBtn.onclick = () => closeModal();
        }

        const firstFocus = listContainer.querySelector('.btn.focusable') || cancelBtn;
        closePlaylistModalFn = manageModal(modal, firstFocus);
    } catch (error) {
        console.error('Error in openPlaylistModal:', error);
        ErrorHandler.show('Failed to open playlist modal.');
    }
}

/**
 * Renders the seasons button list and dropdown select element for layout modes.
 * Populates desktop buttons and mobile select tags with seasonal episode lists.
 * @param {Array} seasons - List of season metadata objects.
 * @param {number|string} seriesId - TMDB Series ID.
 */
function renderSeasons(seasons, seriesId) {
    try {
        const container = document.getElementById('seasons-list');
        if (!container) {
            console.error('Seasons list container not found');
            return;
        }

        container.innerHTML = '';

        const dropdown = document.getElementById('seasons-dropdown');
        if (dropdown) {
            dropdown.innerHTML = '';
        }

        if (!seasons || seasons.length === 0) {
            container.innerHTML = `<p class="text-muted-light">${I18n.t('details.noSeasons')}</p>`;
            return;
        }

        // Sort by season number
        try {
            seasons.sort((a, b) => (a.season_number || 0) - (b.season_number || 0));
        } catch (sortError) {
            console.error('Error sorting seasons:', sortError);
        }

        seasons.forEach(season => {
            try {
                const btn = document.createElement('button');
                btn.className = 'btn btn--secondary season-btn focusable universal-onclick';
                btn.textContent = season.name || `${I18n.t('details.season')} ${season.season_number || '?'}`; // e.g. "Season 1"
                btn.dataset.seasonNumber = season.season_number || 0;

                btn.onclick = () => {
                    try {
                        container.querySelectorAll('.season-btn').forEach(b => {
                            b.classList.remove('btn--primary');
                            b.classList.add('btn--secondary');
                        });
                        btn.classList.remove('btn--secondary');
                        btn.classList.add('btn--primary');

                        if (dropdown) {
                            dropdown.value = season.season_number || 0;
                        }

                        loadSeasonEpisodes(seriesId, season.season_number);
                    } catch (clickError) {
                        console.error('Error handling season click:', clickError);
                    }
                };

                container.appendChild(btn);

                if (dropdown) {
                    const opt = document.createElement('option');
                    opt.value = season.season_number || 0;
                    opt.textContent = season.name || `${I18n.t('details.season')} ${season.season_number || '?'}`;
                    dropdown.appendChild(opt);
                }
            } catch (btnError) {
                console.error('Error creating season button:', btnError);
            }
        });

        if (dropdown) {
            dropdown.onchange = (e) => {
                const selectedVal = parseInt(e.target.value);
                container.querySelectorAll('.season-btn').forEach(b => {
                    if (parseInt(b.dataset.seasonNumber) === selectedVal) {
                        b.classList.remove('btn--secondary');
                        b.classList.add('btn--primary');
                    } else {
                        b.classList.remove('btn--primary');
                        b.classList.add('btn--secondary');
                    }
                });
                loadSeasonEpisodes(seriesId, selectedVal);
            };
        }

        // Set first one active initially if it exists and load its episodes
        try {
            const firstBtn = container.querySelector('.season-btn[data-season-number="1"]') || container.querySelector('.season-btn');
            if (firstBtn) {
                firstBtn.classList.remove('btn--secondary');
                firstBtn.classList.add('btn--primary');

                const selectedVal = parseInt(firstBtn.dataset.seasonNumber);
                if (dropdown) {
                    dropdown.value = selectedVal;
                }
                loadSeasonEpisodes(seriesId, selectedVal);
            }
        } catch (activateError) {
            console.error('Error activating first season:', activateError);
        }

        SpatialNav.ensureTabindex(container);
    } catch (error) {
        console.error('Error in renderSeasons:', error);
    }
}

/**
 * Fetches episodes metadata for a specific season from TMDb and triggers rendering.
 * Affects the display of episodes inside the seasons tab panel.
 * @param {number|string} seriesId - The TMDB Series ID.
 * @param {number} seasonNumber - The season number.
 */
async function loadSeasonEpisodes(seriesId, seasonNumber) {
    try {
        const container = document.getElementById('details-episodes');
        if (!container) {
            console.error('Episodes container not found');
            return;
        }

        container.innerHTML = `<div class="loader-center-container">${getLoaderHtml()}</div>`;

        let seasonDetails = null;
        try {
            seasonDetails = await Api.getSeasonDetails(seriesId, seasonNumber);
        } catch (apiError) {
            console.error('Error fetching season details:', apiError);
            container.innerHTML = `<div class="text-error text-center">Failed to load episodes. Please try again.</div>`;
            return;
        }

        if (seasonDetails && seasonDetails.episodes) {
            renderEpisodes(seasonDetails.episodes, seriesId, seasonNumber);
        } else {
            container.innerHTML = `<div class="text-muted-light text-center">${I18n.t('details.noEpisodes')}</div>`;
        }
    } catch (error) {
        console.error('Error in loadSeasonEpisodes:', error);
        const container = document.getElementById('details-episodes');
        if (container) {
            container.innerHTML = '<div class="text-error text-center">An error occurred while loading episodes.</div>';
        }
    }
}

/**
 * Formats episode duration in minutes to human-readable string (e.g. "45m" or "1h 15m").
 * @param {number|null} minutes - Duration in minutes.
 * @returns {string} Formatted duration string or empty string.
 */
function formatEpisodeDuration(minutes) {
    if (!minutes || typeof minutes !== 'number') return '';
    if (minutes < 60) return `${minutes}m`;
    const hrs = Math.floor(minutes / 60);
    const mins = minutes % 60;
    return mins > 0 ? `${hrs}h ${mins}m` : `${hrs}h`;
}

/**
 * Formats episode air date to a 4-digit release year string.
 * @param {string|null} dateStr - Date string YYYY-MM-DD.
 * @returns {string} Formatted year or empty string.
 */
function formatEpisodeAirDate(dateStr) {
    if (!dateStr || typeof dateStr !== 'string') return '';
    return dateStr.substring(0, 4);
}

/**
 * Renders the episodes vertical list for TV shows.
 * Updates the episodes container inside the seasons tab panel.
 * @param {Array} episodes - List of episode metadata objects.
 * @param {number|string} seriesId - TMDB Series ID.
 * @param {number} seasonNumber - Season number.
 */
function renderEpisodes(episodes, seriesId, seasonNumber) {
    try {
        const container = document.getElementById('details-episodes');
        if (!container) {
            console.error('Episodes container not found');
            return;
        }

        container.innerHTML = '';

        if (!episodes || episodes.length === 0) {
            container.innerHTML = `<div class="text-muted-light text-center">${I18n.t('details.noEpisodes')}</div>`;
            return;
        }

        // Get watch history to mark watched episode
        let watchedItem = null;
        try {
            watchedItem = getWatchedItem(seriesId, 'tv');
        } catch (watchError) {
            console.error('Error getting watch history:', watchError);
        }

        episodes.forEach(episode => {
            try {
                const el = document.createElement('div');
                el.className = 'card card--row card--interactive disney-episode-item focusable universal-onclick';
                el.tabIndex = 0; // Make focusable

                // Check if this episode was watched
                if (watchedItem && watchedItem.season === seasonNumber && watchedItem.episode === episode.episode_number) {
                    el.classList.add('watched');
                }

                const episodeNumber = episode.episode_number || '?';
                const episodeName = episode.name || I18n.t('details.untitled');
                const episodeOverview = (episode.overview || '').trim();
                const descHtml = episodeOverview ? `<p class="card__desc">${escapeHtml(episodeOverview)}</p>` : '';
                const stillPath = episode.still_path ? Api.getImageUrl(episode.still_path, Api.getRecommendedStillSize()) : '';
                const thumbStyle = '';
                const durationStr = formatEpisodeDuration(episode.runtime);
                const airDateStr = formatEpisodeAirDate(episode.air_date);
                const metaParts = [];
                if (durationStr) metaParts.push(`<span class="episode-meta__item">${escapeHtml(durationStr)}</span>`);
                if (airDateStr) metaParts.push(`<span class="episode-meta__item">${escapeHtml(airDateStr)}</span>`);
                const metaHtml = metaParts.length > 0 ? `<div class="episode-meta">${metaParts.join('')}</div>` : '';

                el.innerHTML = `
                    <div class="card__thumb"${thumbStyle}></div>
                    <div class="card__body">
                        <div class="card__title">${escapeHtml(String(episodeNumber))}. ${escapeHtml(episodeName)}</div>
                        ${metaHtml}
                        ${descHtml}
                    </div>
                `;

                el.onclick = () => {
                    try {
                        Router.loadPage('player', { id: seriesId, type: 'tv', season: seasonNumber, episode: episode.episode_number });
                    } catch (navError) {
                        console.error('Error navigating to player:', navError);
                        ErrorHandler.show('Failed to load player.');
                    }
                };

                if (isSafeMediaUrl(stillPath)) loadBackgroundWithLoader(el.querySelector('.card__thumb'), stillPath);
                container.appendChild(el);
            } catch (episodeError) {
                console.error('Error rendering episode:', episodeError);
            }
        });

        SpatialNav.ensureTabindex(container);
    } catch (error) {
        console.error('Error in renderEpisodes:', error);
        const container = document.getElementById('details-episodes');
        if (container) {
            container.innerHTML = '<div class="text-error text-center">Failed to render episodes.</div>';
        }
    }
}

/**
 * Switches the active tab panel view and highlights the selected tab button.
 * Affects display states of tab buttons and content panels.
 * @param {string} tabName - The ID name of the tab to open.
 */
function switchTab(tabName) {
    try {
        if (getActiveTab() === tabName) return;

        if (detailsTabAnimation) {
            detailsTabAnimation.cancel();
            detailsTabAnimation = null;
        }

        document.querySelectorAll('.tab-panel, .disney-tab-panel').forEach(panel => {
            panel.classList.add('hidden');
            panel.style.display = 'none';
        });
        
        document.querySelectorAll('#details-tabs .btn, .tab-btn, .disney-tab-btn').forEach(btn => {
            btn.classList.remove('is-active', 'active', 'btn--primary');
            btn.classList.add('btn--secondary');
            btn.setAttribute('aria-selected', 'false');
        });
        
        const activePanel = document.getElementById(`panel-${tabName}`);
        if (activePanel) {
            activePanel.classList.remove('hidden');
            activePanel.style.removeProperty('display');
            SpatialNav.ensureTabindex(activePanel);

            const prefersReducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
            if (!prefersReducedMotion && typeof activePanel.animate === 'function') {
                const animation = activePanel.animate(
                    [
                        { opacity: 0, transform: 'translateY(8px)' },
                        { opacity: 1, transform: 'translateY(0)' }
                    ],
                    { duration: 200, easing: 'cubic-bezier(0.2, 0, 0, 1)' }
                );
                detailsTabAnimation = animation;
                animation.onfinish = () => {
                    if (detailsTabAnimation === animation) detailsTabAnimation = null;
                };
            }
        }
        
        const activeBtn = document.getElementById(`tab-${tabName}`);
        if (activeBtn) {
            activeBtn.classList.remove('btn--secondary');
            activeBtn.classList.add('is-active', 'active', 'btn--primary');
            activeBtn.setAttribute('aria-selected', 'true');
        }
    } catch (e) {
        console.error('Error switching tabs:', e);
    }
}

/**
 * Returns the list of currently visible tab names based on which tab buttons
 * are not hidden via display:none (e.g. 'seasons' is hidden for movies).
 * @returns {string[]} Array of visible tab name strings.
 */
function getVisibleTabs() {
    const allTabs = ['seasons', 'extra', 'about'];
    return allTabs.filter(name => {
        const btn = document.getElementById(`tab-${name}`);
        return btn && btn.style.display !== 'none';
    });
}

/**
 * Returns the name of the currently active tab by checking which tab button
 * has the btn--primary or is-active class applied.
 * @returns {string|null} The active tab name or null if none found.
 */
function getActiveTab() {
    const activeBtn = document.querySelector('#details-tabs .btn.btn--primary, #details-tabs .btn.is-active, .tab-btn.is-active, .tab-btn.btn--primary, .disney-tab-btn.btn--primary');
    if (activeBtn && activeBtn.id) {
        return activeBtn.id.replace('tab-', '');
    }
    return null;
}

/**
 * Sets up touch swipe event listeners on the details layout container
 * to allow swiping left/right between the tab panels (Seasons, Extra, About)
 * on mobile devices. Only considers visible tabs in the swipe order.
 */
function setupTabSwipe() {
    const layout = document.querySelector('.details-layout');
    if (!layout) return;

    let touchStartX = 0;
    let touchStartY = 0;
    let touchEndX = 0;
    let touchEndY = 0;

    /**
     * Captures the initial touch coordinates when the user starts swiping.
     * @param {TouchEvent} e - The touchstart event.
     */
    layout.addEventListener('touchstart', (e) => {
        if (e.touches && e.touches.length > 0) {
            touchStartX = e.touches[0].clientX;
            touchStartY = e.touches[0].clientY;
            touchEndX = e.touches[0].clientX;
            touchEndY = e.touches[0].clientY;
        }
    }, { passive: true });

    /**
     * Tracks the ongoing touch position during a swipe gesture.
     * @param {TouchEvent} e - The touchmove event.
     */
    layout.addEventListener('touchmove', (e) => {
        if (e.touches && e.touches.length > 0) {
            touchEndX = e.touches[0].clientX;
            touchEndY = e.touches[0].clientY;
        }
    }, { passive: true });

    /**
     * Evaluates the completed swipe gesture direction and switches tabs accordingly.
     * Swipe left goes to the next tab, swipe right goes to the previous tab.
     */
    layout.addEventListener('touchend', () => {
        const diffX = touchEndX - touchStartX;
        const diffY = touchEndY - touchStartY;
        const minSwipeDistance = 50;

        // Only trigger if horizontal swipe is dominant and exceeds threshold
        if (Math.abs(diffX) > Math.abs(diffY) && Math.abs(diffX) > minSwipeDistance) {
            const visibleTabs = getVisibleTabs();
            const currentTab = getActiveTab();
            const currentIdx = visibleTabs.indexOf(currentTab);

            if (currentIdx === -1) return;

            if (diffX < 0 && currentIdx < visibleTabs.length - 1) {
                // Swipe left → next tab
                switchTab(visibleTabs[currentIdx + 1]);
            } else if (diffX > 0 && currentIdx > 0) {
                // Swipe right → previous tab
                switchTab(visibleTabs[currentIdx - 1]);
            }
        }

        // Reset coordinates
        touchStartX = 0;
        touchStartY = 0;
        touchEndX = 0;
        touchEndY = 0;
    });
}

/**
 * Renders the centered empty state with circular retry button for the Extras tab.
 * @param {HTMLElement} container - The extras-list container.
 * @param {number|string} contentId - TMDb media identifier.
 * @param {string} mediaType - Media type ('movie' or 'tv').
 */
function renderExtrasEmptyState(container, contentId, mediaType) {
    container.innerHTML = '';
    const emptyState = document.createElement('div');
    emptyState.className = 'empty-state empty-state--plain';
    emptyState.innerHTML = `
        <p class="empty-state__text">${I18n.t('details.noExtras')}</p>
        <button type="button" class="btn btn--secondary btn--circle-lg extras-retry-btn focusable universal-onclick" id="extras-retry-btn" title="${I18n.t('common.retry') || 'Retry'}" aria-label="${I18n.t('common.retry') || 'Retry'}">
            <img src="svg/retry.svg" class="btn__icon" alt="">
        </button>
    `;
    container.appendChild(emptyState);

    const retryBtn = emptyState.querySelector('#extras-retry-btn');
    if (retryBtn) {
        retryBtn.onclick = async () => {
            container.innerHTML = `<div class="loader-center-container">${getLoaderHtml()}</div>`;
            try {
                const refreshed = await Api.getDetails(contentId, mediaType);
                if (refreshed && refreshed.videos) {
                    renderExtras(refreshed.videos, contentId, mediaType);
                    const firstItem = container.querySelector('.disney-extra-item.focusable');
                    if (firstItem) SpatialNav.setFocus(firstItem);
                } else {
                    renderExtrasEmptyState(container, contentId, mediaType);
                const retryEl = container.querySelector('#extras-retry-btn');
                if (retryEl) SpatialNav.setFocus(retryEl);


                }
            } catch (err) {
                console.error('Error retrying extras:', err);
                renderExtrasEmptyState(container, contentId, mediaType);
                const retryEl = container.querySelector('#extras-retry-btn');
                if (retryEl) SpatialNav.setFocus(retryEl);

            }
        };
    }
    SpatialNav.ensureTabindex(container);
}

/**
 * Renders extra videos (trailers, clips, featurettes) inside a vertical list layout.
 * Affects the list of extra videos in the Extras panel.
 * @param {Object} videos - The TMDb videos response object.
 * @param {number|string} contentId - The TMDb content ID.
 * @param {string} mediaType - The media type ('movie' or 'tv').
 */
function renderExtras(videos, contentId, mediaType) {
    try {
        const container = document.getElementById('extras-list');
        if (!container) return;
        container.innerHTML = '';
        
        if (!videos || !videos.results || videos.results.length === 0) {
            renderExtrasEmptyState(container, contentId, mediaType);
            return;
        }
        
        // Sort trailers and teasers to the top
        const sortedVideos = [...videos.results].sort((a, b) => {
            const typeA = (a.type || '').toLowerCase();
            const typeB = (b.type || '').toLowerCase();
            if (typeA === 'trailer' && typeB !== 'trailer') return -1;
            if (typeA !== 'trailer' && typeB === 'trailer') return 1;
            if (typeA === 'teaser' && typeB !== 'teaser') return -1;
            if (typeA !== 'teaser' && typeB === 'teaser') return 1;
            return 0;
        });
        
        sortedVideos.forEach(video => {
            if ((video.site || '').toLowerCase() !== 'youtube') return;
            
            const card = document.createElement('div');
            card.className = 'card card--row card--interactive disney-extra-item focusable universal-onclick';
            card.tabIndex = 0;
            card.onclick = () => Router.loadPage('player', { id: contentId, type: 'trailer', ytKey: video.key, mediaType: mediaType });
            
            const thumbUrl = `https://img.youtube.com/vi/${video.key}/mqdefault.jpg`;
            
            let pubDateStr = '';
            if (video.published_at) {
                try {
                    const date = new Date(video.published_at);
                    pubDateStr = ` • Published: ${date.toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' })}`;
                } catch (e) {
                    pubDateStr = '';
                }
            }
            
            card.innerHTML = `
                <div class="card__thumb">
                    <div class="disney-extra-play-icon">▶</div>
                </div>
                <div class="card__body">
                    <div class="card__meta">${escapeHtml(video.type || '')}</div>
                    <div class="card__title">${escapeHtml(video.name || '')}</div>
                    <p class="card__desc">${escapeHtml(video.type || '')}${escapeHtml(pubDateStr)}</p>
                </div>
            `;
            if (isSafeMediaUrl(thumbUrl)) loadBackgroundWithLoader(card.querySelector('.card__thumb'), thumbUrl);
            container.appendChild(card);
        });

        if (container.children.length === 0) {
            renderExtrasEmptyState(container, contentId, mediaType);
            return;
        }

        SpatialNav.ensureTabindex(container);
    } catch (error) {
        console.error('Error rendering extras:', error);
    }
}

/**
 * Renders content details inside the About panel, including synopsis and top cast members.
 * Affects the display text and actor profile grids in the About panel.
 * @param {string} overview - The synopsis text.
 * @param {Object} credits - The credits TMDb object holding cast arrays.
 */
function renderAbout(overview, credits) {
    try {
        const descEl = document.getElementById('about-description');
        if (descEl) {
            const cleanAbout = (overview || '').trim();
            descEl.textContent = cleanAbout;
            descEl.classList.toggle('hidden', !cleanAbout);
        }
        
        const castContainer = document.getElementById('about-cast');
        if (!castContainer) return;
        castContainer.innerHTML = '';
        
        if (!credits || !credits.cast || credits.cast.length === 0) {
            castContainer.innerHTML = `<p class="text-muted-light py-20">${escapeHtml(I18n.t('details.noCast'))}</p>`;
            return;
        }
        
        const topCast = credits.cast.slice(0, 12);
        topCast.forEach(actor => {
            const card = document.createElement('div');
            card.className = 'card card--compact disney-cast-card focusable universal-onclick';
            card.tabIndex = 0;
            
            card.innerHTML = `
                <div class="disney-cast-img"></div>
                <div class="disney-cast-name">${escapeHtml(actor.name || '')}</div>
                <div class="disney-cast-character">${escapeHtml(actor.character || '')}</div>
            `;
            if (actor.profile_path) {
                const profileUrl = Api.getImageUrl(actor.profile_path, Api.getRecommendedProfileSize());
                if (isSafeMediaUrl(profileUrl)) loadBackgroundWithLoader(card.querySelector('.disney-cast-img'), profileUrl);
            }
            castContainer.appendChild(card);
        });

        SpatialNav.ensureTabindex(castContainer);
    } catch (error) {
        console.error('Error rendering about info:', error);
    }
}
