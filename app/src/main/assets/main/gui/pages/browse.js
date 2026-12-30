import { Api } from '../../logic/api.js';
import { getRecentlyWatched } from '../../logic/recentlyWatched.js';
import { HeroSlider } from '../js/hero-slider.js';
import { ErrorHandler } from '../js/error-handler.js';
import { setupRow, setupLazyLoadedRows } from '../js/utils/ui-helper.js';
import { CategoryRenderer } from '../js/category-renderer.js';
import { CATEGORY_CONFIG } from '../../logic/constants.js';
import { regionalCategoryService } from '../../logic/regional-categories.js';

/**
 * Resolves the async data fetcher function for a given category item configuration.
 * Handles static genres, themes, tropes, universes, and dynamic regional (country/language) fetchers.
 * @param {Object} cat - Category item definition from CATEGORY_CONFIG or RegionalCategoryService.
 * @param {string} view - The active browse view ('home', 'movies', or 'series').
 * @returns {Function} Parameterless async fetcher function returning an array of media objects.
 */
function resolveCategoryFetcher(cat, view) {
    if (cat.fetchConfig) {
        const { type, code, mediaType } = cat.fetchConfig;
        if (type === 'country') {
            return () => Api.fetchByCountry(code, mediaType || (view === 'series' ? 'tv' : 'movie'));
        }
        if (type === 'lang') {
            return () => Api.fetchByLanguage(code, mediaType || (view === 'series' ? 'tv' : 'movie'));
        }
    }

    const staticFetchers = catalogMethods(view);

    if (staticFetchers[cat.id]) {
        return () => Api[staticFetchers[cat.id]]();
    }

    // Fallback: popularity discover by type
    return () => (view === 'series' ? Api.fetchPopularTV() : Api.fetchTrending());
}

/** Shares the configured category methods between the web and Kotlin catalogs. */
function catalogMethods(view) {
    return {
        // Universal / Home & Shared
        'trending-today-row': 'fetchTrendingToday',
        'top-rated-row': 'fetchTopRated',
        'new-this-year-row': 'fetchNewThisYear',
        'popular-movies-row': 'fetchTrending',
        'popular-series-row': 'fetchPopularTV',
        'blockbuster-movies-row': 'fetchTrending',
        'award-winners-row': 'fetchAwardWinners',
        'true-story-row': 'fetchTrueStoryMovies',
        'heist-movies-row': 'fetchHeistMovies',
        'zombie-apocalypse-row': 'fetchZombieMovies',
        'sports-movies-row': 'fetchSportsMovies',
        'marvel-row': 'fetchMarvelMovies',
        'dc-universe-row': 'fetchDcMovies',
        'anime-row': (view === 'series' ? 'fetchAnimeSeries' : 'fetchAnimeMovies'),
        'anime-movies-row': 'fetchAnimeMovies',
        'anime-series-row': 'fetchAnimeSeries',
        'classics-row': 'fetchClassicMovies',
        'action-movies-row': 'fetchActionMovies',
        'comedy-movies-row': 'fetchComedyMovies',
        'romcom-movies-row': 'fetchRomComMovies',
        'thriller-movies-row': 'fetchThrillerMovies',
        'horror-movies-row': 'fetchHorrorMovies',
        'scifi-movies-row': 'fetchSciFiMovies',
        'family-movies-row': (view === 'series' ? 'fetchFamilySeries' : 'fetchFamilyMovies'),
        'documentary-movies-row': (view === 'series' ? 'fetchDocumentarySeries' : 'fetchDocumentaryMovies'),
        'fantasy-movies-row': 'fetchFantasyMovies',

        // Movies Page Specific
        'trending-movies-today-row': 'fetchTrendingToday',
        'top-rated-movies-row': 'fetchTopRated',
        'award-winners-movies-row': 'fetchAwardWinners',
        'true-story-movies-row': 'fetchTrueStoryMovies',
        'zombie-movies-row': 'fetchZombieMovies',
        'psychological-thriller-movies-row': 'fetchPsychologicalThrillers',
        'cyberpunk-movies-row': 'fetchCyberpunkMovies',
        'adventure-movies-row': 'fetchAdventureMovies',
        'animation-movies-row': 'fetchAnimationMovies',
        'crime-movies-row': (view === 'series' ? 'fetchCrimeSeries' : 'fetchCrimeMovies'),
        'mystery-movies-row': (view === 'series' ? 'fetchMysterySeries' : 'fetchMysteryMovies'),
        'romance-movies-row': 'fetchRomanceMovies',
        'western-movies-row': (view === 'series' ? 'fetchWesternSeries' : 'fetchWesternMovies'),
        'standup-comedy-movies-row': 'fetchStandupComedy',
        'music-movies-row': 'fetchMusicMovies',

        // Series Page Specific
        'trending-series-today-row': 'fetchTrendingToday',
        'top-rated-series-row': 'fetchTopRatedTV',
        'mini-series-row': 'fetchMiniSeries',
        'docuseries-series-row': 'fetchDocuseries',
        'sitcoms-series-row': 'fetchSitcoms',
        'marvel-series-row': 'fetchMarvelSeries',
        'dc-series-row': 'fetchDcSeries',
        'action-adventure-series-row': 'fetchActionAdventureSeries',
        'scifi-fantasy-series-row': 'fetchSciFiFantasySeries',
        'crime-series-row': 'fetchCrimeSeries',
        'mystery-series-row': 'fetchMysterySeries',
        'animation-series-row': 'fetchAnimationSeries',
        'family-series-row': 'fetchFamilySeries',
        'drama-series-row': 'fetchDramaSeries',
        'kids-series-row': 'fetchKidsSeries',
        'reality-series-row': 'fetchRealitySeries'
    };
}

/** Describes the actual configured rows without serializing any credentials or content. */
export function catalogRows() {
    const pages = {};
    for (const view of ['home', 'movies', 'series']) {
        const methods = catalogMethods(view);
        const configs = regionalCategoryService.generateShuffledPageCategories(view, CATEGORY_CONFIG[view]);
        pages[view] = configs.map(cat => {
            const recipe = Api.catalogRecipe(methods[cat.id], cat.fetchConfig);
            if (!recipe) return null;
            return { id: cat.id, name: window.i18n?.getTranslation(cat.i18nKey) || cat.defaultTitle, ...recipe };
        }).filter(Boolean);
    }
    return pages;
}

/**
 * Initializes the unified browse page based on the current active route (home, movies, or series).
 * Loads appropriate hero sliders, populates watch history (for home), and sets up lazy loaded rows.
 * @param {Object} params - The initialization parameters containing the active route identifier.
 * @param {string} params.route - The name of the current route ('home', 'movies', or 'series').
 * @returns {Promise<void>} Resolves when initialization is complete.
 */
export async function init(params) {
    const route = params?.route || 'home';
    try {
        if (route === 'home') {
            await initHome();
        } else if (route === 'movies') {
            await initMovies();
        } else if (route === 'series') {
            await initSeries();
        } else {
            console.warn(`Unknown browse route: ${route}, defaulting to Home.`);
            await initHome();
        }
    } catch (error) {
        console.error(`Critical error initializing browse page for route ${route}:`, error);
        ErrorHandler.show(`Failed to initialize ${route} page.`, () => init(params));
    }
}

/** Use one shared header, including the retry state, across all three browse routes. */
function setupHero(items) {
    new HeroSlider(items, {
        containerId: 'hero',
        titleId: 'hero-title',
        descId: 'hero-desc',
        playBtnId: 'play-btn'
    });
}

/**
 * Loads trending titles and watch history before registering the Home categories.
 */
async function initHome() {
    // 1. Generate dynamic shuffled category configurations (including 4 regional rows)
    const categoryConfigs = regionalCategoryService.generateShuffledPageCategories('home', CATEGORY_CONFIG.home);
    CategoryRenderer.renderRows(document.getElementById('home-rows-container'), categoryConfigs);

    // 2. Load Hero and Recently Watched concurrently for faster initial render
    const trendingPromise = Api.fetchTrending()
        .then(val => ({ status: 'fulfilled', value: val }))
        .catch(err => ({ status: 'rejected', reason: err }));
    const recentPromise = Promise.resolve().then(() => { try { return getRecentlyWatched(); } catch (e) { return []; } })
        .then(val => ({ status: 'fulfilled', value: val }))
        .catch(err => ({ status: 'rejected', reason: err }));

    const [trendingResult, recentResult] = await Promise.all([trendingPromise, recentPromise]);

    const trending = trendingResult.status === 'fulfilled' ? trendingResult.value : [];
    const recentlyWatched = recentResult.status === 'fulfilled' ? recentResult.value : [];

    setupHero(trending);

    // Setup Recently Watched (Verder kijken)
    const rwContainer = document.getElementById('recently-watched-container');
    const rwRow = document.getElementById('recently-watched-row');
    if (recentlyWatched && recentlyWatched.length > 0 && rwRow) {
        if (rwContainer) rwContainer.classList.remove('hidden');
        setupRow('recently-watched-row', recentlyWatched);
    } else {
        if (rwContainer) rwContainer.classList.add('hidden');
    }

    // Build categories for lazy loading
    const categories = categoryConfigs.map(cat => ({
        id: cat.id,
        fetcher: resolveCategoryFetcher(cat, 'home')
    }));

    // Register lazy loaders
    setupLazyLoadedRows(categories);
}

/**
 * Loads popular movies to initialize the movies page.
 * Instantiates the movie hero slider carousel, generates shuffled categories, and registers lazy rows.
 * @returns {Promise<void>} Resolves when the movies components are loaded.
 */
async function initMovies() {
    // 1. Generate dynamic shuffled category configurations (including 4 regional rows)
    const categoryConfigs = regionalCategoryService.generateShuffledPageCategories('movies', CATEGORY_CONFIG.movies);
    CategoryRenderer.renderRows(document.getElementById('movies-rows-container'), categoryConfigs);

    let popular = [];
    try { popular = await Api.fetchTrending(); } catch (e) { console.error(e); }

    // Filter for movies
    const movies = popular.filter(m => m.media_type === 'movie' || !m.media_type);

    setupHero(movies);

    // Build categories for lazy loading
    const categories = categoryConfigs.map(cat => ({
        id: cat.id,
        fetcher: resolveCategoryFetcher(cat, 'movies')
    }));

    // Register lazy loaders
    setupLazyLoadedRows(categories, 'movie');
}

/**
 * Loads popular TV series to initialize the series page.
 * Instantiates the TV show hero slider carousel, generates shuffled categories, and registers lazy rows.
 * @returns {Promise<void>} Resolves when the series components are loaded.
 */
async function initSeries() {
    // 1. Generate dynamic shuffled category configurations (including 4 regional rows)
    const categoryConfigs = regionalCategoryService.generateShuffledPageCategories('series', CATEGORY_CONFIG.series);
    CategoryRenderer.renderRows(document.getElementById('series-rows-container'), categoryConfigs);

    let popular = [];
    try { popular = await Api.fetchPopularTV(); } catch (e) { console.error(e); }

    setupHero(popular);

    // Build categories for lazy loading
    const categories = categoryConfigs.map(cat => ({
        id: cat.id,
        fetcher: resolveCategoryFetcher(cat, 'series')
    }));

    // Register lazy loaders
    setupLazyLoadedRows(categories, 'tv');
}
