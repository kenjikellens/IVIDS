# IVIDS: generated JavaScript architecture inventory

Parsed from the browser assets and Electron hosts. Lists declared top-level bindings, classes, direct members and local ES imports; inferred types, dynamic calls, CommonJS requires and runtime cardinalities are not asserted. Does not read HTML/CSS or output initializers/credentials.

[Kotlin inventory](EERD-GENERATED.md) · [Android Java inventory](EERD-JAVA.md) · [Logical EERD](EERD.md)

## [app/src/main/assets/main/gui/components/sidebar/sidebar.js](../app/src/main/assets/main/gui/components/sidebar/sidebar.js)

- `binding _cachedHtml`
- `binding responsiveNavMediaQuery`
- `binding responsiveNavMediaHandler`
- `object Sidebar`
- `field Sidebar.init`
- `field Sidebar.setupResponsiveNavigation`
- `field Sidebar.attachListeners`
- `field Sidebar.updateActiveLink`
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)

## [app/src/main/assets/main/gui/js/action-delay.js](../app/src/main/assets/main/gui/js/action-delay.js)

- `class ActionDelayManager`
- `field _instance`
- `operation getInstance`
- `operation init`
- `operation constructor`
- `operation loadDelay`
- `operation setDelay`
- `operation getDelay`
- `operation init`
- `operation findInteractiveTarget`
- `operation handleClickCapture`
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)

## [app/src/main/assets/main/gui/js/app.js](../app/src/main/assets/main/gui/js/app.js)

- `class UpdateCoordinator`
- `operation getUpdateMode`
- `operation triggerAutoIdleDownload`
- `operation showUpdateToast`
- `operation triggerManualToast`
- `operation triggerDevToast`
- `operation init`
- `class NetworkMonitor`
- `operation constructor`
- `operation checkSpeed`
- `operation purgeImageAndApiCaches`
- `operation init`
- `class AppBootstrapper`
- `operation constructor`
- `operation loadSettings`
- `operation initServices`
- `operation initUI`
- `operation showExitConfirmation`
- `operation initNavigation`
- `operation initHistoryTrap`
- `operation boot`
- `binding appBootstrapper`
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/gui/components/sidebar/sidebar.js](../app/src/main/assets/main/gui/components/sidebar/sidebar.js)
- imports [app/src/main/assets/main/gui/js/splash.js](../app/src/main/assets/main/gui/js/splash.js)
- imports [app/src/main/assets/main/gui/js/error-handler.js](../app/src/main/assets/main/gui/js/error-handler.js)
- imports [app/src/main/assets/main/gui/js/toast.js](../app/src/main/assets/main/gui/js/toast.js)
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)
- imports [app/src/main/assets/main/logic/library-transfer.js](../app/src/main/assets/main/logic/library-transfer.js)
- imports [app/src/main/assets/main/gui/js/utils/ui-helper.js](../app/src/main/assets/main/gui/js/utils/ui-helper.js)
- imports [app/src/main/assets/main/logic/constants.js](../app/src/main/assets/main/logic/constants.js)
- imports [app/src/main/assets/main/logic/image-cache.js](../app/src/main/assets/main/logic/image-cache.js)
- imports [app/src/main/assets/main/logic/cache-manager.js](../app/src/main/assets/main/logic/cache-manager.js)
- imports [app/src/main/assets/main/gui/js/ripple.js](../app/src/main/assets/main/gui/js/ripple.js)
- imports [app/src/main/assets/main/gui/js/action-delay.js](../app/src/main/assets/main/gui/js/action-delay.js)
- imports [app/src/main/assets/main/gui/js/tizen-bridge.js](../app/src/main/assets/main/gui/js/tizen-bridge.js)
- imports [app/src/main/assets/main/gui/js/flag-emoji-polyfill.js](../app/src/main/assets/main/gui/js/flag-emoji-polyfill.js)
- imports [app/src/main/assets/main/gui/js/mobile/mobile-shell-controller.js](../app/src/main/assets/main/gui/js/mobile/mobile-shell-controller.js)
- imports [app/src/main/assets/main/gui/js/update-view.js](../app/src/main/assets/main/gui/js/update-view.js)
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)
- imports [app/src/main/assets/main/gui/js/loader.js](../app/src/main/assets/main/gui/js/loader.js)
- imports [app/src/main/assets/main/gui/js/i18n.js](../app/src/main/assets/main/gui/js/i18n.js)

## [app/src/main/assets/main/gui/js/catalog-settings-targets.js](../app/src/main/assets/main/gui/js/catalog-settings-targets.js)

- `binding TARGETS`
- `operation catalogSettingsSelector`

## [app/src/main/assets/main/gui/js/category-renderer.js](../app/src/main/assets/main/gui/js/category-renderer.js)

- `class CategoryRenderer`
- `operation renderRows`
- imports [app/src/main/assets/main/logic/constants.js](../app/src/main/assets/main/logic/constants.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)

## [app/src/main/assets/main/gui/js/dom-recycler.js](../app/src/main/assets/main/gui/js/dom-recycler.js)

- `class DomRecycler`
- `operation constructor`
- `operation init`
- `operation reset`
- `operation observe`
- `operation prune`
- `operation restore`
- `binding domRecycler`

## [app/src/main/assets/main/gui/js/error-handler.js](../app/src/main/assets/main/gui/js/error-handler.js)

- `class ErrorHandler`
- `operation init`
- `operation show`
- `operation hide`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/gui/js/i18n.js](../app/src/main/assets/main/gui/js/i18n.js)
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)

## [app/src/main/assets/main/gui/js/flag-emoji-polyfill.js](../app/src/main/assets/main/gui/js/flag-emoji-polyfill.js)

- `class FlagEmojiPolyfill`
- `field _loaded`
- `field _loadPromise`
- `operation ensureLoaded`

## [app/src/main/assets/main/gui/js/hero-scroll-effect.js](../app/src/main/assets/main/gui/js/hero-scroll-effect.js)


## [app/src/main/assets/main/gui/js/hero-slider.js](../app/src/main/assets/main/gui/js/hero-slider.js)

- `binding CONFIG`
- `class HeroSlider`
- `operation constructor`
- `operation showUnavailable`
- `operation loadSlideBackdrop`
- `operation preloadLookahead`
- `operation init`
- `operation step`
- `operation updateMetadata`
- `operation render`
- `operation startAutoPlay`
- `operation stopAutoPlay`
- `operation next`
- `operation prev`
- `operation goTo`
- `operation destroy`
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/gui/js/splash.js](../app/src/main/assets/main/gui/js/splash.js)
- imports [app/src/main/assets/main/logic/image-cache.js](../app/src/main/assets/main/logic/image-cache.js)
- imports [app/src/main/assets/main/logic/constants.js](../app/src/main/assets/main/logic/constants.js)

## [app/src/main/assets/main/gui/js/hls-loader.js](../app/src/main/assets/main/gui/js/hls-loader.js)

- `binding SCRIPT_LOAD_TIMEOUT_MS`
- `class HlsLoader`
- `field _loadPromise`
- `operation isReady`
- `operation ensureLoaded`
- `operation loadScript`

## [app/src/main/assets/main/gui/js/hls.min.js](../app/src/main/assets/main/gui/js/hls.min.js)


## [app/src/main/assets/main/gui/js/i18n.js](../app/src/main/assets/main/gui/js/i18n.js)

- `class I18n`
- `operation constructor`
- `operation init`
- `operation loadLanguage`
- `operation applyDocumentDirection`
- `operation setLanguage`
- `operation applyTranslations`
- `operation getTranslation`
- `operation t`
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)
- imports [app/src/main/assets/main/logic/constants.js](../app/src/main/assets/main/logic/constants.js)

## [app/src/main/assets/main/gui/js/lazy-loader.js](../app/src/main/assets/main/gui/js/lazy-loader.js)

- `object CONFIG`
- `field CONFIG.ROOT_MARGIN`
- `field CONFIG.THRESHOLD`
- `class LazyLoader`
- `operation constructor`
- `operation init`
- `operation reset`
- `operation register`
- `operation observeItem`
- `operation loadImage`
- `operation preloadAdjacentRowPosters`
- `operation handleIntersection`
- `operation runProgressivePipeline`
- `binding lazyLoader`
- imports [app/src/main/assets/main/gui/js/loader.js](../app/src/main/assets/main/gui/js/loader.js)
- imports [app/src/main/assets/main/logic/image-cache.js](../app/src/main/assets/main/logic/image-cache.js)

## [app/src/main/assets/main/gui/js/loader.js](../app/src/main/assets/main/gui/js/loader.js)

- `operation getLoaderHtml`
- `operation createLoaderElement`
- `operation injectCircle`
- `operation initLoader`

## [app/src/main/assets/main/gui/js/mobile/mobile-action-sheet.js](../app/src/main/assets/main/gui/js/mobile/mobile-action-sheet.js)

- `binding DISMISS_SWIPE_THRESHOLD_PX`
- `class MobileActionSheet`
- `operation constructor`
- `operation attach`
- `operation detach`
- `operation _handleTouchStart`
- `operation _handleTouchMove`
- `operation _handleTouchEnd`

## [app/src/main/assets/main/gui/js/mobile/mobile-shell-controller.js](../app/src/main/assets/main/gui/js/mobile/mobile-shell-controller.js)

- `binding MOBILE_MEDIA_QUERY`
- `binding FULLSCREEN_CHROME_HIDDEN_PAGES`
- `binding IME_OBSTRUCTION_THRESHOLD_PX`
- `class MobileShellController`
- `operation constructor`
- `operation init`
- `operation isMobileMode`
- `operation syncRoute`
- `operation syncOfflineState`
- `operation refresh`
- `operation _handleFocusIn`
- `operation _handleFocusOut`
- `operation _syncImeState`
- `operation destroy`

## [app/src/main/assets/main/gui/js/mobile/navigation-transition-coordinator.js](../app/src/main/assets/main/gui/js/mobile/navigation-transition-coordinator.js)

- `binding MOBILE_ROOT_ROUTES`
- `binding TRANSITION_CLASSES`
- `class NavigationTransitionCoordinator`
- `operation constructor`
- `operation resolveDirection`
- `operation playTransition`
- `operation clearTransition`

## [app/src/main/assets/main/gui/js/native-bridge.js](../app/src/main/assets/main/gui/js/native-bridge.js)


## [app/src/main/assets/main/gui/js/ripple.js](../app/src/main/assets/main/gui/js/ripple.js)

- `binding MOBILE_RIPPLE_MEDIA_QUERY`
- `class RippleEffect`
- `field _initialized`
- `field _activeWave`
- `field _startX`
- `field _startY`
- `field _touchSlop`
- `operation isMobileViewport`
- `operation init`
- `operation findTarget`
- `operation handlePointerDown`
- `operation handlePointerMove`
- `operation handlePointerUp`
- `operation handlePointerCancel`
- `operation cancelActiveRipple`
- `operation createRipple`

## [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)

- `binding _transitionCoordinator`
- `binding _catalogSettingsHandoff`
- `binding _htmlCache`
- `binding PAGE_TEMPLATE_CACHE_VERSION`
- `binding _initialLoadComplete`
- `binding _loadGeneration`
- `binding _androidCatalogVodRevision`
- `binding _activeAbortController`
- `binding _activePageModule`
- `binding NAV_HISTORY_STORAGE_KEY`
- `binding MAX_NAV_HISTORY`
- `binding VALID_ROUTES`
- `binding PRIVATE_ROUTE_FIELDS`
- `binding privateRouteParams`
- `binding routeRefCounter`
- `operation publicRouteParams`
- `operation captureRouteFocus`
- `object Router`
- `field Router.currentPage`
- `field Router.params`
- `field Router.history`
- `field Router.isLoading`
- `field Router._pendingBrowserRoute`
- `field Router._browserBackPending`
- `field Router._pendingBack`
- `field Router._shellController`
- `field Router._temporaryViewClose`
- `field Router._catalogOpen`
- `field Router._catalogResume`
- `operation Router.catalogSettings`
- `operation Router.openAndroidCatalogVod`
- `operation Router.saveCatalogSettings`
- `operation Router.signOutCatalog`
- `operation Router.openCatalog`
- `operation Router.setTemporaryView`
- `operation Router.setShellController`
- `operation Router.saveHistory`
- `operation Router.restoreHistory`
- `operation Router.buildQueryString`
- `operation Router.parseCurrentUrl`
- `operation Router.syncUrl`
- `operation Router.updateSubpageParams`
- `operation Router.reloadCurrentPage`
- `operation Router._teardownActivePage`
- `operation Router._scheduleIdleHtmlPrefetch`
- `operation Router.loadPage`
- `operation Router.updateActiveNavLink`
- `operation Router.resetFocus`
- `operation Router.goBack`
- `operation Router.restoreBrowserRoute`
- `operation Router.getFallbackRoute`
- `operation Router.getFallbackPage`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)
- imports [app/src/main/assets/main/gui/js/utils/ui-helper.js](../app/src/main/assets/main/gui/js/utils/ui-helper.js)
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)
- imports [app/src/main/assets/main/logic/library-transfer.js](../app/src/main/assets/main/logic/library-transfer.js)
- imports [app/src/main/assets/main/logic/catalog-settings-handoff.js](../app/src/main/assets/main/logic/catalog-settings-handoff.js)
- imports [app/src/main/assets/main/gui/js/catalog-settings-targets.js](../app/src/main/assets/main/gui/js/catalog-settings-targets.js)
- imports [app/src/main/assets/main/gui/js/loader.js](../app/src/main/assets/main/gui/js/loader.js)
- imports [app/src/main/assets/main/gui/js/splash.js](../app/src/main/assets/main/gui/js/splash.js)
- imports [app/src/main/assets/main/gui/components/sidebar/sidebar.js](../app/src/main/assets/main/gui/components/sidebar/sidebar.js)
- imports [app/src/main/assets/main/gui/js/lazy-loader.js](../app/src/main/assets/main/gui/js/lazy-loader.js)
- imports [app/src/main/assets/main/gui/js/dom-recycler.js](../app/src/main/assets/main/gui/js/dom-recycler.js)
- imports [app/src/main/assets/main/gui/js/mobile/navigation-transition-coordinator.js](../app/src/main/assets/main/gui/js/mobile/navigation-transition-coordinator.js)

## [app/src/main/assets/main/gui/js/skeleton-renderer.js](../app/src/main/assets/main/gui/js/skeleton-renderer.js)

- `operation renderSkeletonRow`
- `operation renderSkeletonErrorRow`

## [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)

- `object KEY_MAP`
- `field KEY_MAP.ArrowLeft`
- `field KEY_MAP.Left`
- `field KEY_MAP.ArrowUp`
- `field KEY_MAP.Up`
- `field KEY_MAP.ArrowRight`
- `field KEY_MAP.Right`
- `field KEY_MAP.ArrowDown`
- `field KEY_MAP.Down`
- `field KEY_MAP.Enter`
- `field KEY_MAP.DpadCenter`
- `field KEY_MAP.AndroidEnter`
- `field KEY_MAP.Escape`
- `field KEY_MAP.Backspace`
- `field KEY_MAP.Back`
- `field KEY_MAP.AndroidBack`
- `field KEY_MAP.MediaPlay`
- `field KEY_MAP.MediaPause`
- `field KEY_MAP.MediaPlayPause`
- `field KEY_MAP.MediaFastForward`
- `field KEY_MAP.MediaRewind`
- `field KEY_MAP.MediaStop`
- `field KEY_MAP.MediaTrackNext`
- `field KEY_MAP.MediaTrackPrevious`
- `binding TEXT_INPUT_TYPES`
- `binding NATIVE_EDIT_KEYS`
- `operation isTextInput`
- `object SpatialNav`
- `field SpatialNav.focusableSelector`
- `field SpatialNav.focusTrapContainer`
- `field SpatialNav.focusTrapStack`
- `field SpatialNav.focusVersion`
- `field SpatialNav.currentPageLogic`
- `field SpatialNav.lastFocusedElement`
- `field SpatialNav._initialized`
- `field SpatialNav.isMouseInteraction`
- `field SpatialNav.backHandlers`
- `field SpatialNav._prefetchTimer`
- `field SpatialNav._cachedMainView`
- `field SpatialNav._activeCenteredRow`
- `field SpatialNav._lastNavTimestamp`
- `operation SpatialNav.getScrollBehavior`
- `operation SpatialNav.isPortrait`
- `operation SpatialNav.getMainView`
- `operation SpatialNav.scheduleDetailsPrefetch`
- `operation SpatialNav.fastIsVisible`
- `operation SpatialNav.findScrollParent`
- `operation SpatialNav.findRowSibling`
- `operation SpatialNav.findAdjacentRowItem`
- `operation SpatialNav.init`
- `operation SpatialNav.ensureTabindex`
- `operation SpatialNav.pushBackHandler`
- `operation SpatialNav.popBackHandler`
- `operation SpatialNav.clearBackHandlers`
- `operation SpatialNav.back`
- `operation SpatialNav.activateInput`
- `operation SpatialNav.deactivateInput`
- `operation SpatialNav.setPageLogic`
- `operation SpatialNav.setFocusTrap`
- `operation SpatialNav.clearFocusTrap`
- `operation SpatialNav.resetFocusTraps`
- `operation SpatialNav.isVisible`
- `operation SpatialNav.focusFirst`
- `operation SpatialNav.setFocus`
- `operation SpatialNav.refocus`
- `operation SpatialNav.centerElement`
- `operation SpatialNav.getTextInputTarget`
- `operation SpatialNav.handleKey`
- `operation SpatialNav.findNext`
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/gui/js/lazy-loader.js](../app/src/main/assets/main/gui/js/lazy-loader.js)

## [app/src/main/assets/main/gui/js/splash.js](../app/src/main/assets/main/gui/js/splash.js)

- `object CONFIG`
- `field CONFIG.MIN_DURATION`
- `field CONFIG.SLOW_LOAD_TIMEOUT`
- `field CONFIG.MAX_DURATION`
- `field CONFIG.TRANSITION_FALLBACK`
- `class Splash`
- `operation init`
- `operation signalContentLoaded`
- `operation checkReady`
- `operation showFeedback`
- `operation dismiss`

## [app/src/main/assets/main/gui/js/tizen-bridge.js](../app/src/main/assets/main/gui/js/tizen-bridge.js)

- `class TizenBridge`
- `field _loadPromise`
- `operation isTizenRuntime`
- `operation ensureLoaded`

## [app/src/main/assets/main/gui/js/toast.js](../app/src/main/assets/main/gui/js/toast.js)

- `object CONFIG`
- `field CONFIG.DEFAULT_DURATION`
- `field CONFIG.HIDE_TRANSITION_DELAY`
- `binding ALLOWED_TOAST_TAGS`
- `binding DROPPED_TOAST_TAGS`
- `binding ALLOWED_TOAST_ATTRS`
- `class Toast`
- `field containers`
- `field activeToasts`
- `field queue`
- `field MAX_ACTIVE`
- `operation init`
- `operation sanitizeToastHtml`
- `operation show`
- `operation processQueue`
- `operation hide`
- `class NetworkStatusOverlay`
- `field element`
- `field connectedTimeout`
- `operation init`
- `operation show`

## [app/src/main/assets/main/gui/js/update-view.js](../app/src/main/assets/main/gui/js/update-view.js)

- `binding CHECK_STAGES`
- `binding INSTALL_STAGES`
- `binding RELEASES_API`
- `binding REPO_URL`
- `operation t`
- `class UpdateSession`
- `operation constructor`
- `operation setPhase`
- `operation beginCheck`
- `operation select`
- `operation found`
- `operation noUpdate`
- `operation handleStatus`
- `operation handleProgress`
- `operation handleError`
- `operation install`
- `operation resume`
- `binding updateSession`
- `class UpdateView`
- `field element`
- `field previousFocus`
- `field previousScroll`
- `field previousLogic`
- `field suppressedElements`
- `field developer`
- `field selecting`
- `field releaseRequest`
- `operation isOpen`
- `operation open`
- `operation show`
- `operation mount`
- `operation close`
- `operation check`
- `operation render`
- `operation showVersions`
- `operation addVersion`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/gui/js/updater.js](../app/src/main/assets/main/gui/js/updater.js)
- imports [app/src/main/assets/main/gui/js/version-manager.js](../app/src/main/assets/main/gui/js/version-manager.js)
- imports [app/src/main/assets/main/gui/js/utils/markdown-parser.js](../app/src/main/assets/main/gui/js/utils/markdown-parser.js)
- imports [app/src/main/assets/main/gui/js/utils/url-security-policy.js](../app/src/main/assets/main/gui/js/utils/url-security-policy.js)

## [app/src/main/assets/main/gui/js/updater.js](../app/src/main/assets/main/gui/js/updater.js)

- `object Config`
- `field Config.isNative`
- `field Config.isElectron`
- `field Config.isStaticWeb`
- `operation getLocalVersion`
- `operation isNewer`
- `operation checkForUpdates`
- `operation initAutoCheck`
- `object Updater`
- `field Updater.checkForUpdates`
- `field Updater.initAutoCheck`
- `field Updater.isNewer`
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)
- imports [app/src/main/assets/main/gui/js/version-manager.js](../app/src/main/assets/main/gui/js/version-manager.js)

## [app/src/main/assets/main/gui/js/utils/debounce.js](../app/src/main/assets/main/gui/js/utils/debounce.js)

- `operation debounce`

## [app/src/main/assets/main/gui/js/utils/markdown-parser.js](../app/src/main/assets/main/gui/js/utils/markdown-parser.js)

- `operation parseMarkdown`
- `operation inlineFormatting`

## [app/src/main/assets/main/gui/js/utils/poster-grid-controller.js](../app/src/main/assets/main/gui/js/utils/poster-grid-controller.js)

- `class PosterGridController`
- `field _boundContainers`
- `operation bindContainer`
- `operation handleClick`
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)

## [app/src/main/assets/main/gui/js/utils/proxy.js](../app/src/main/assets/main/gui/js/utils/proxy.js)

- `operation isLocalhost`
- `operation proxyUrl`

## [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)

- `object HTML_ESCAPE_MAP`
- `binding SAFE_RASTER_DATA_URI_RE`
- `binding SAFE_HTTP_URL_RE`
- `binding SAFE_RELATIVE_IMAGE_RE`
- `binding CONTROL_CHARS_RE`
- `operation escapeHtml`
- `operation isSafeMediaUrl`

## [app/src/main/assets/main/gui/js/utils/settings-category-navigator.js](../app/src/main/assets/main/gui/js/utils/settings-category-navigator.js)

- `class SettingsCategoryNavigator`
- `operation constructor`
- `operation openCategory`
- `operation restoreActiveSection`
- `operation destroy`

## [app/src/main/assets/main/gui/js/utils/source-list-editor.js](../app/src/main/assets/main/gui/js/utils/source-list-editor.js)

- `class SourceListEditor`
- `operation constructor`
- `operation renderList`
- `operation attachDragHandlers`
- `operation moveItem`

## [app/src/main/assets/main/gui/js/utils/stream-options-drawer.js](../app/src/main/assets/main/gui/js/utils/stream-options-drawer.js)

- `class StreamOptionsDrawer`
- `operation constructor`
- `operation isOpen`
- `operation open`
- `operation close`
- `operation showAttemptFailure`
- `operation toggle`
- `operation navigateBack`
- `operation refresh`
- `operation render`
- `operation _buildCategoryHtml`
- `operation _buildOptionHtml`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)

## [app/src/main/assets/main/gui/js/utils/ui-helper.js](../app/src/main/assets/main/gui/js/utils/ui-helper.js)

- `operation triggerBootImageLoaded`
- `operation setupRow`
- `operation setupLazyLoadedRows`
- `operation manageModal`
- `operation createPosterElement`
- `operation attachImageWithLoader`
- `operation loadBackgroundWithLoader`
- `operation applyAccentColorTheme`
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/gui/js/loader.js](../app/src/main/assets/main/gui/js/loader.js)
- imports [app/src/main/assets/main/gui/js/lazy-loader.js](../app/src/main/assets/main/gui/js/lazy-loader.js)
- imports [app/src/main/assets/main/logic/image-cache.js](../app/src/main/assets/main/logic/image-cache.js)
- imports [app/src/main/assets/main/gui/js/dom-recycler.js](../app/src/main/assets/main/gui/js/dom-recycler.js)
- imports [app/src/main/assets/main/gui/js/skeleton-renderer.js](../app/src/main/assets/main/gui/js/skeleton-renderer.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/gui/js/utils/poster-grid-controller.js](../app/src/main/assets/main/gui/js/utils/poster-grid-controller.js)
- imports [app/src/main/assets/main/gui/js/mobile/mobile-action-sheet.js](../app/src/main/assets/main/gui/js/mobile/mobile-action-sheet.js)

## [app/src/main/assets/main/gui/js/utils/url-security-policy.js](../app/src/main/assets/main/gui/js/utils/url-security-policy.js)

- `binding ALLOWED_RELEASE_PATH_PREFIX`
- `binding ALLOWED_GITHUB_ASSET_HOSTS`
- `binding XTREAM_LIVE_CREDENTIALS`
- `class UrlSecurityPolicy`
- `operation isAllowedReleaseUrl`
- `operation isSafeEmbedUrl`
- `operation redactUrlSecrets`

## [app/src/main/assets/main/gui/js/version-manager.js](../app/src/main/assets/main/gui/js/version-manager.js)

- `class VersionManager`
- `field instance`
- `field cachedVersion`
- `operation getInstance`
- `operation getVersion`
- `operation getVersionSync`
- `operation bindDisplayElement`

## [app/src/main/assets/main/gui/pages/account.js](../app/src/main/assets/main/gui/pages/account.js)

- `operation init`
- `operation signOutAccount`
- `operation initializeAccountControls`
- `binding verificationController`
- `object lastResend`
- `field lastResend.uid`
- `field lastResend.at`
- `operation disposeAccountControls`
- `binding destroy`
- `operation initializeVerificationControls`
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/gui/js/utils/ui-helper.js](../app/src/main/assets/main/gui/js/utils/ui-helper.js)
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)

## [app/src/main/assets/main/gui/pages/browse.js](../app/src/main/assets/main/gui/pages/browse.js)

- `operation resolveCategoryFetcher`
- `operation catalogMethods`
- `operation catalogRows`
- `operation init`
- `operation setupHero`
- `operation initHome`
- `operation initMovies`
- `operation initSeries`
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/logic/recentlyWatched.js](../app/src/main/assets/main/logic/recentlyWatched.js)
- imports [app/src/main/assets/main/gui/js/hero-slider.js](../app/src/main/assets/main/gui/js/hero-slider.js)
- imports [app/src/main/assets/main/gui/js/error-handler.js](../app/src/main/assets/main/gui/js/error-handler.js)
- imports [app/src/main/assets/main/gui/js/utils/ui-helper.js](../app/src/main/assets/main/gui/js/utils/ui-helper.js)
- imports [app/src/main/assets/main/gui/js/category-renderer.js](../app/src/main/assets/main/gui/js/category-renderer.js)
- imports [app/src/main/assets/main/logic/constants.js](../app/src/main/assets/main/logic/constants.js)
- imports [app/src/main/assets/main/logic/regional-categories.js](../app/src/main/assets/main/logic/regional-categories.js)

## [app/src/main/assets/main/gui/pages/details.js](../app/src/main/assets/main/gui/pages/details.js)

- `binding currentSeriesId`
- `binding closePlaylistModalFn`
- `binding detailsTabAnimation`
- `operation init`
- `operation setDetailsActionLabel`
- `operation render`
- `operation getRating`
- `operation openPlaylistModal`
- `operation renderSeasons`
- `operation loadSeasonEpisodes`
- `operation formatEpisodeDuration`
- `operation formatEpisodeAirDate`
- `operation renderEpisodes`
- `operation switchTab`
- `operation getVisibleTabs`
- `operation getActiveTab`
- `operation setupTabSwipe`
- `operation renderExtrasEmptyState`
- `operation renderExtras`
- `operation renderAbout`
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/logic/playlists.js](../app/src/main/assets/main/logic/playlists.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/recentlyWatched.js](../app/src/main/assets/main/logic/recentlyWatched.js)
- imports [app/src/main/assets/main/gui/js/i18n.js](../app/src/main/assets/main/gui/js/i18n.js)
- imports [app/src/main/assets/main/gui/js/loader.js](../app/src/main/assets/main/gui/js/loader.js)
- imports [app/src/main/assets/main/gui/js/error-handler.js](../app/src/main/assets/main/gui/js/error-handler.js)
- imports [app/src/main/assets/main/logic/image-cache.js](../app/src/main/assets/main/logic/image-cache.js)
- imports [app/src/main/assets/main/gui/js/utils/ui-helper.js](../app/src/main/assets/main/gui/js/utils/ui-helper.js)
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)

## [app/src/main/assets/main/gui/pages/livetv.js](../app/src/main/assets/main/gui/pages/livetv.js)

- `operation loadMergedSettings`
- `operation captureDesktopLiveGuide`
- `operation serializeCanonicalChannel`
- `binding allChannels`
- `binding filteredChannels`
- `binding searchQuery`
- `binding selectedChannel`
- `binding activeCategoryKey`
- `binding previewEngine`
- `binding previewTimeout`
- `binding searchDebounceTimer`
- `binding categoryFocusTimer`
- `binding progressiveRenderTimer`
- `binding detailUiDebounceTimer`
- `binding activeSourceLoadId`
- `binding activeRestoreRouter`
- `binding detailRequestId`
- `binding isPageActive`
- `binding activeProgressCallback`
- `binding pendingRestoreChannel`
- `binding pendingRestoreIndex`
- `binding desktopFallback`
- `binding desktopFallbackTimer`
- `binding fallbackManualCleanup`
- `operation scheduleDesktopFallback`
- `operation findChannelIndex`
- `operation sameSelection`
- `binding guideAccountKey`
- `operation isLowRamAndroidDevice`
- `binding channelWindow`
- `binding rowPitch`
- `binding channelRows`
- `binding windowStartIndex`
- `binding windowEndIndex`
- `binding rowGap`
- `binding windowResizeObserver`
- `binding observedChannelRow`
- `binding renderedFilterKey`
- `binding selectedRow`
- `binding playingPreviewChannel`
- `operation clearPreviewPlayingState`
- `binding scrollRafPending`
- `binding failedLogoUrls`
- `binding rowMetaMap`
- `operation getMaxRenderedNodes`
- `binding PRIORITY_COUNTRIES`
- `binding ALLOWED_GENRES`
- `operation formatPrimaryCategory`
- `operation triggerDeferredLoad`
- `operation init`
- `operation startLegacySources`
- `operation destroy`
- `operation initPreviewEngine`
- `operation renderLoadingSkeletons`
- `operation renderCategoriesList`
- `operation loadAllSources`
- `operation updateFilteredChannelsArray`
- `operation filterAndRenderChannels`
- `operation showChannelDetail`
- `operation cleanupPreview`
- `operation destroyPreviewEngine`
- `operation createKotlinGuideAdapter`
- `operation playChannel`
- `operation setupEventListeners`
- `binding CHANNEL_ROW_PROTOTYPE`
- `operation getChannelRowPrototype`
- `operation createChannelRow`
- `operation releaseRowMedia`
- `operation measureChannelRows`
- `operation renderChannelWindow`
- `operation getAdjacentChannelRow`
- `operation getPreferredChannelRow`
- imports [app/src/main/assets/main/logic/livetv/core/source-manager.js](../app/src/main/assets/main/logic/livetv/core/source-manager.js)
- imports [app/src/main/assets/main/logic/desktop-live-fallback.js](../app/src/main/assets/main/logic/desktop-live-fallback.js)
- imports [app/src/main/assets/main/gui/js/toast.js](../app/src/main/assets/main/gui/js/toast.js)
- imports [app/src/main/assets/main/logic/livetv/core/live-stream-engine.js](../app/src/main/assets/main/logic/livetv/core/live-stream-engine.js)
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/livetv/epg-manager.js](../app/src/main/assets/main/logic/livetv/epg-manager.js)
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)
- imports [app/src/main/assets/main/gui/js/utils/url-security-policy.js](../app/src/main/assets/main/gui/js/utils/url-security-policy.js)
- imports [app/src/main/assets/main/gui/js/i18n.js](../app/src/main/assets/main/gui/js/i18n.js)

## [app/src/main/assets/main/gui/pages/login.js](../app/src/main/assets/main/gui/pages/login.js)

- `binding RATE_LIMIT_KEY`
- `binding EMAIL_RE`
- `binding profileRestore`
- `binding mode`
- `binding successRoute`
- `binding submissionPending`
- `binding pageVersion`
- `binding countdownTimer`
- `binding resetEmailDraft`
- `operation init`
- `operation enableNativeMobileInputs`
- `operation t`
- `operation setMode`
- `operation getPassword`
- `operation validate`
- `operation getRateState`
- `operation setRateState`
- `operation getCooldownMs`
- `operation isLocked`
- `operation incrementFailures`
- `operation clearFailures`
- `operation updateCooldownMessage`
- `operation setMessage`
- `operation setLoading`
- `operation hydrateSession`
- `operation destroy`
- `operation handleSubmit`
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/gui/js/utils/ui-helper.js](../app/src/main/assets/main/gui/js/utils/ui-helper.js)
- imports [app/src/main/assets/main/gui/js/toast.js](../app/src/main/assets/main/gui/js/toast.js)
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)
- imports [app/src/main/assets/main/logic/cloud-profile-restore.js](../app/src/main/assets/main/logic/cloud-profile-restore.js)

## [app/src/main/assets/main/gui/pages/player.js](../app/src/main/assets/main/gui/pages/player.js)

- `binding activeHudController`
- `binding playerBackHandler`
- `binding activeHls`
- `binding activePlaybackMode`
- `binding activeRouteController`
- `binding activePlaybackController`
- `binding activeSubtitleController`
- `binding activeSubtitleBlobUrl`
- `binding activeManifestBlobUrl`
- `binding cachedStremioSubtitles`
- `binding activeExternalSubId`
- `binding activeAudioTrackId`
- `binding activeHlsQualityLevel`
- `binding MAX_PLAYLIST_BYTES`
- `binding MAX_SUBTITLE_BYTES`
- `operation formatTime`
- `operation t`
- `operation syncPlayPauseIcons`
- `operation teardownNativeMedia`
- `operation bindNativeVideoListeners`
- `operation exitPlayer`
- `operation destroy`
- `operation togglePlayPause`
- `operation seekBy`
- `operation parseMediaUrl`
- `operation readMediaText`
- `operation fetchMediaText`
- `operation loadStremioSubtitles`
- `operation convertSrtToVtt`
- `operation activateStremioSubtitle`
- `operation disableAllSubtitles`
- `operation setOverlayPlaybackMode`
- `operation createManifestBlobUrl`
- `operation probeStreamFormat`
- `operation showPlaybackStatus`
- `operation showRateLimitStatus`
- `operation startNativePlayback`
- `operation startEmbedPlayback`
- `class PlayerHudController`
- `operation constructor`
- `operation clearTimer`
- `operation resetTimer`
- `operation show`
- `operation hide`
- `operation handleSurfaceTap`
- `operation bindControls`
- `operation destroy`
- `operation init`
- `operation checkForNextEpisode`
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/logic/recentlyWatched.js](../app/src/main/assets/main/logic/recentlyWatched.js)
- imports [app/src/main/assets/main/gui/js/error-handler.js](../app/src/main/assets/main/gui/js/error-handler.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/vod/vod-stream-resolver.js](../app/src/main/assets/main/logic/vod/vod-stream-resolver.js)
- imports [app/src/main/assets/main/logic/vod/desktop-vod-eligibility.js](../app/src/main/assets/main/logic/vod/desktop-vod-eligibility.js)
- imports [app/src/main/assets/main/gui/js/utils/proxy.js](../app/src/main/assets/main/gui/js/utils/proxy.js)
- imports [app/src/main/assets/main/gui/js/utils/stream-options-drawer.js](../app/src/main/assets/main/gui/js/utils/stream-options-drawer.js)
- imports [app/src/main/assets/main/gui/js/hls-loader.js](../app/src/main/assets/main/gui/js/hls-loader.js)
- imports [app/src/main/assets/main/gui/js/utils/url-security-policy.js](../app/src/main/assets/main/gui/js/utils/url-security-policy.js)
- imports [app/src/main/assets/main/logic/vod/playback-diagnostics.js](../app/src/main/assets/main/logic/vod/playback-diagnostics.js)

## [app/src/main/assets/main/gui/pages/playlist-details.js](../app/src/main/assets/main/gui/pages/playlist-details.js)

- `binding currentPlaylistId`
- `binding activeMoveIndex`
- `binding activeMoveBackHandler`
- `binding activeOptionsBackHandler`
- `binding focusFirstTimerId`
- `binding moveFocusTimerId`
- `operation getActiveMoveIndex`
- `operation setActiveMoveIndex`
- `operation getPlaylistItemsCount`
- `operation moveItemInActivePlaylist`
- `operation animateGridReorder`
- `operation moveTileInDom`
- `operation exitMoveMode`
- `operation clearMoveModeBackHandler`
- `operation reRenderList`
- `operation syncPageBridge`
- `operation init`
- `operation render`
- `operation toggleMoveMode`
- `operation createItemElement`
- `operation attachPosterPointerController`
- `operation openItemContextModal`
- `operation openAddToOtherPlaylistModal`
- `operation openEditPlaylistModal`
- `binding activeOptionsSubmenu`
- `operation resetOptionsToRoot`
- `operation openOptionsConfirmSubmenu`
- `operation navigatePlaylistOptionsBack`
- `operation closePlaylistOptionsPanel`
- `operation attachListeners`
- `operation showConfirmationModal`
- imports [app/src/main/assets/main/logic/playlists.js](../app/src/main/assets/main/logic/playlists.js)
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/gui/js/toast.js](../app/src/main/assets/main/gui/js/toast.js)
- imports [app/src/main/assets/main/gui/js/lazy-loader.js](../app/src/main/assets/main/gui/js/lazy-loader.js)
- imports [app/src/main/assets/main/gui/js/utils/ui-helper.js](../app/src/main/assets/main/gui/js/utils/ui-helper.js)
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)

## [app/src/main/assets/main/gui/pages/playlists.js](../app/src/main/assets/main/gui/pages/playlists.js)

- `operation formatItemCount`
- `operation formatPlaylistTotal`
- `operation init`
- `operation render`
- `operation createPlaylistCard`
- `operation attachListeners`
- `binding destroy`
- imports [app/src/main/assets/main/logic/playlists.js](../app/src/main/assets/main/logic/playlists.js)
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/gui/js/toast.js](../app/src/main/assets/main/gui/js/toast.js)
- imports [app/src/main/assets/main/gui/js/utils/ui-helper.js](../app/src/main/assets/main/gui/js/utils/ui-helper.js)
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)

## [app/src/main/assets/main/gui/pages/search.js](../app/src/main/assets/main/gui/pages/search.js)

- `object currentFilters`
- `field currentFilters.types`
- `field currentFilters.genres`
- `field currentFilters.certification`
- `field currentFilters.originCountry`
- `field currentFilters.sortBy`
- `field currentFilters.year`
- `field currentFilters.watchRegion`
- `binding pendingFilters`
- `binding currentPage`
- `binding isLoading`
- `binding hasMoreResults`
- `binding currentQuery`
- `binding isSearchMode`
- `binding cachedCountryItems`
- `binding searchGeneration`
- `binding debouncedSearch`
- `binding removeSearchHandlers`
- `operation destroy`
- `operation init`
- `operation renderAllFilters`
- `operation updateGenreBadge`
- `operation updateFilterBadge`
- `operation resetFilters`
- `operation performSearch`
- `operation fetchResults`
- `operation renderResultItems`
- `operation loadVisibleSearchImages`
- `operation initInfiniteScroll`
- `operation getRecentSearches`
- `operation saveRecentSearch`
- `operation renderRecentSearches`
- `operation removeRecentSearch`
- `operation filterCountries`
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/recentlyWatched.js](../app/src/main/assets/main/logic/recentlyWatched.js)
- imports [app/src/main/assets/main/gui/js/loader.js](../app/src/main/assets/main/gui/js/loader.js)
- imports [app/src/main/assets/main/gui/js/lazy-loader.js](../app/src/main/assets/main/gui/js/lazy-loader.js)
- imports [app/src/main/assets/main/gui/js/utils/debounce.js](../app/src/main/assets/main/gui/js/utils/debounce.js)
- imports [app/src/main/assets/main/gui/js/utils/ui-helper.js](../app/src/main/assets/main/gui/js/utils/ui-helper.js)
- imports [app/src/main/assets/main/gui/js/utils/poster-grid-controller.js](../app/src/main/assets/main/gui/js/utils/poster-grid-controller.js)
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)

## [app/src/main/assets/main/gui/pages/settings.js](../app/src/main/assets/main/gui/pages/settings.js)

- `binding settingsManagerInstance`
- `binding LANGUAGE_OPTIONS`
- `operation init`
- `operation destroy`
- `class SettingsManager`
- `operation constructor`
- `operation loadSettings`
- `operation saveSettings`
- `operation isMobileLayout`
- `operation setUiScale`
- `operation initializeUI`
- `operation destroy`
- `operation openCategoryModal`
- `operation _handleMovingKeydown`
- `operation updateDisplays`
- `operation handleCheckUpdatesClick`
- `operation openVersionSelector`
- `operation openChangesPopup`
- `operation openModal`
- `operation syncActiveChips`
- `operation previewLanguageModalHeading`
- `operation renderLanguageOptions`
- `operation filterLanguageOptions`
- `operation syncLanguageOptions`
- `operation closeModal`
- `operation setPending`
- `operation applyPending`
- `operation renderSourceOrderList`
- `operation renderPlayerProviders`
- `operation renderM3uPlaylists`
- `operation _getSourceListEditor`
- `operation moveItem`
- `operation _applyThemeVariablesToDocument`
- `operation applySettings`
- `operation applySettingsGlobally`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/gui/js/update-view.js](../app/src/main/assets/main/gui/js/update-view.js)
- imports [app/src/main/assets/main/gui/js/toast.js](../app/src/main/assets/main/gui/js/toast.js)
- imports [app/src/main/assets/main/gui/js/utils/ui-helper.js](../app/src/main/assets/main/gui/js/utils/ui-helper.js)
- imports [app/src/main/assets/main/gui/js/utils/markdown-parser.js](../app/src/main/assets/main/gui/js/utils/markdown-parser.js)
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/logic/vod/real-debrid-client.js](../app/src/main/assets/main/logic/vod/real-debrid-client.js)
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)
- imports [app/src/main/assets/main/gui/js/version-manager.js](../app/src/main/assets/main/gui/js/version-manager.js)
- imports [app/src/main/assets/main/gui/js/utils/source-list-editor.js](../app/src/main/assets/main/gui/js/utils/source-list-editor.js)
- imports [app/src/main/assets/main/gui/js/flag-emoji-polyfill.js](../app/src/main/assets/main/gui/js/flag-emoji-polyfill.js)

## [app/src/main/assets/main/gui/pages/tv-player.js](../app/src/main/assets/main/gui/pages/tv-player.js)

- `binding overlayTimeout`
- `binding zappingHudTimeout`
- `binding zapDebounceTimer`
- `binding playerEngine`
- `binding epgRequestId`
- `operation formatLocalizedTrackLabel`
- `operation formatPrimaryCategory`
- `operation init`
- `operation destroy`
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/livetv/epg-manager.js](../app/src/main/assets/main/logic/livetv/epg-manager.js)
- imports [app/src/main/assets/main/gui/js/toast.js](../app/src/main/assets/main/gui/js/toast.js)
- imports [app/src/main/assets/main/logic/livetv/core/live-stream-engine.js](../app/src/main/assets/main/logic/livetv/core/live-stream-engine.js)
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)
- imports [app/src/main/assets/main/gui/js/utils/url-security-policy.js](../app/src/main/assets/main/gui/js/utils/url-security-policy.js)
- imports [app/src/main/assets/main/gui/js/utils/stream-options-drawer.js](../app/src/main/assets/main/gui/js/utils/stream-options-drawer.js)
- imports [app/src/main/assets/main/gui/js/i18n.js](../app/src/main/assets/main/gui/js/i18n.js)

## [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)

- `binding _activeAccountCache`
- `binding _cacheInitialized`
- `operation clearActiveAccountCache`
- `operation getActiveAccount`
- `operation getActiveAccountId`
- `operation getNamespacedKey`
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)

## [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)

- `binding API_KEY`
- `binding NETWORK_COMPANIES`
- `binding DEFAULT_PLAYER_PROVIDERS`
- `binding DEFAULT_PLAYBACK_SOURCE_ORDER`
- `binding DEFAULT_DEBRID_CONFIG`
- `operation getDefaultPlaybackSourceOrder`
- `class NetworkQualityMonitor`
- `operation constructor`
- `operation bindEnvironmentListeners`
- `operation markMeasuredSlowConnection`
- `operation invalidateSlowConnectionCache`
- `operation invalidateImageQualityCache`
- `operation markSlowConnection`
- `operation isTV`
- `operation isSlowConnection`
- `operation getRecommendedPosterSize`
- `operation getRecommendedDetailPosterSize`
- `operation getRecommendedBackdropSize`
- `operation getRecommendedSizeForContainer`
- `operation getImageUrl`
- `operation prefetchImage`
- `class PlayerConfigStore`
- `operation constructor`
- `operation invalidate`
- `operation getLanguageCode`
- `operation getIncludeAdult`
- `operation getPlayerConfig`
- `operation getServers`
- `operation getVideoUrl`
- `class TmdbHttpClient`
- `operation constructor`
- `operation getTodayDate`
- `operation normalizeTtlMinutes`
- `operation shuffleArray`
- `operation filterReleased`
- `operation mergeOriginalArtwork`
- `operation fetchWithRetry`
- `operation deduplicatedFetch`
- `operation fetchTmdb`
- `binding networkMonitor`
- `binding configStore`
- `binding httpClient`
- `object DISCOVER_RECIPES`
- `field DISCOVER_RECIPES.fetchActionMovies`
- `field DISCOVER_RECIPES.fetchAdventureMovies`
- `field DISCOVER_RECIPES.fetchAnimationMovies`
- `field DISCOVER_RECIPES.fetchComedyMovies`
- `field DISCOVER_RECIPES.fetchCrimeMovies`
- `field DISCOVER_RECIPES.fetchDocumentaryMovies`
- `field DISCOVER_RECIPES.fetchDramaMovies`
- `field DISCOVER_RECIPES.fetchFamilyMovies`
- `field DISCOVER_RECIPES.fetchFantasyMovies`
- `field DISCOVER_RECIPES.fetchHistoryMovies`
- `field DISCOVER_RECIPES.fetchHorrorMovies`
- `field DISCOVER_RECIPES.fetchMusicMovies`
- `field DISCOVER_RECIPES.fetchMysteryMovies`
- `field DISCOVER_RECIPES.fetchRomanceMovies`
- `field DISCOVER_RECIPES.fetchSciFiMovies`
- `field DISCOVER_RECIPES.fetchThrillerMovies`
- `field DISCOVER_RECIPES.fetchWarMovies`
- `field DISCOVER_RECIPES.fetchWesternMovies`
- `field DISCOVER_RECIPES.fetchAnimeMovies`
- `field DISCOVER_RECIPES.fetchDisneyMovies`
- `field DISCOVER_RECIPES.fetchMarvelMovies`
- `field DISCOVER_RECIPES.fetchPixarMovies`
- `field DISCOVER_RECIPES.fetchStudioGhibli`
- `field DISCOVER_RECIPES.fetchHighlyRated`
- `field DISCOVER_RECIPES.fetchNewThisYear`
- `field DISCOVER_RECIPES.fetchClassicMovies`
- `field DISCOVER_RECIPES.fetchAwardWinners`
- `field DISCOVER_RECIPES.fetchOscarWinners`
- `field DISCOVER_RECIPES.fetchMindBending`
- `field DISCOVER_RECIPES.fetchNostalgia80s90s`
- `field DISCOVER_RECIPES.fetchIndieGems`
- `field DISCOVER_RECIPES.fetchDcMovies`
- `field DISCOVER_RECIPES.fetchDcSeries`
- `field DISCOVER_RECIPES.fetchTrueStoryMovies`
- `field DISCOVER_RECIPES.fetchHeistMovies`
- `field DISCOVER_RECIPES.fetchZombieMovies`
- `field DISCOVER_RECIPES.fetchSportsMovies`
- `field DISCOVER_RECIPES.fetchRomComMovies`
- `field DISCOVER_RECIPES.fetchPsychologicalThrillers`
- `field DISCOVER_RECIPES.fetchCyberpunkMovies`
- `field DISCOVER_RECIPES.fetchStandupComedy`
- `field DISCOVER_RECIPES.fetchMiniSeries`
- `field DISCOVER_RECIPES.fetchDocuseries`
- `field DISCOVER_RECIPES.fetchSitcoms`
- `field DISCOVER_RECIPES.fetchBollywood`
- `field DISCOVER_RECIPES.fetchKoreanContent`
- `field DISCOVER_RECIPES.fetchActionAdventureSeries`
- `field DISCOVER_RECIPES.fetchAnimationSeries`
- `field DISCOVER_RECIPES.fetchComedySeries`
- `field DISCOVER_RECIPES.fetchCrimeSeries`
- `field DISCOVER_RECIPES.fetchDocumentarySeries`
- `field DISCOVER_RECIPES.fetchDramaSeries`
- `field DISCOVER_RECIPES.fetchFamilySeries`
- `field DISCOVER_RECIPES.fetchKidsSeries`
- `field DISCOVER_RECIPES.fetchMysterySeries`
- `field DISCOVER_RECIPES.fetchRealitySeries`
- `field DISCOVER_RECIPES.fetchSciFiFantasySeries`
- `field DISCOVER_RECIPES.fetchSoapSeries`
- `field DISCOVER_RECIPES.fetchWarPoliticsSeries`
- `field DISCOVER_RECIPES.fetchWesternSeries`
- `field DISCOVER_RECIPES.fetchAnimeSeries`
- `field DISCOVER_RECIPES.fetchDisneySeries`
- `field DISCOVER_RECIPES.fetchMarvelSeries`
- `field DISCOVER_RECIPES.fetchNetflixSeries`
- `field DISCOVER_RECIPES.fetchKoreanSeries`
- `field DISCOVER_RECIPES.fetchTvMovies`
- `field DISCOVER_RECIPES.fetchTalkNewsSeries`
- `object Api`
- `operation Api.catalogRecipe`
- `field Api.getApiKey`
- `field Api.POSTER_SIZE`
- `field Api.BACKDROP_SIZE`
- `field Api.STILL_SIZE`
- `field Api.DETAIL_POSTER_SIZE`
- `field Api.isTV`
- `field Api.markSlowConnection`
- `field Api.isSlowConnection`
- `field Api.getRecommendedPosterSize`
- `field Api.getRecommendedDetailPosterSize`
- `field Api.getRecommendedBackdropSize`
- `field Api.getRecommendedStillSize`
- `field Api.getRecommendedProfileSize`
- `field Api.getRecommendedSizeForContainer`
- `field Api.invalidateImageQualityCache`
- `field Api.getImageUrl`
- `field Api.prefetchImage`
- `field Api.getLanguageCode`
- `field Api.getIncludeAdult`
- `field Api.getPlayerConfig`
- `field Api.invalidatePlayerConfig`
- `field Api.SERVERS`
- `field Api.getVideoUrl`
- `operation Api._fetchWithCache`
- `operation Api._fetchPagedList`
- `operation Api._fetchTrendingList`
- `operation Api.fetchTrending`
- `operation Api.fetchTrendingToday`
- `operation Api.fetchTopRated`
- `operation Api.fetchPopularTV`
- `operation Api.fetchTopRatedTV`
- `operation Api._fetchDiscover`
- `operation Api.fetchNetflixOriginals`
- `operation Api.fetchByCountry`
- `operation Api.fetchByLanguage`
- `operation Api.fetchDecadeContent`
- `operation Api.fetchNetworkContent`
- `operation Api.searchContent`
- `operation Api.searchMulti`
- `operation Api.fetchRecommendations`
- `operation Api.getDetails`
- `operation Api.fetchDetails`
- `operation Api.getSeasonDetails`
- `operation Api.getSeasons`
- `operation Api.getEpisodes`
- `operation Api.getGenres`
- `operation Api.getCertifications`
- `operation Api.fetchCountries`
- `operation Api.fetchWatchProviders`
- `operation Api.discoverContent`
- `operation Api.getMockData`
- imports [app/src/main/assets/main/logic/cache-manager.js](../app/src/main/assets/main/logic/cache-manager.js)
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)
- imports [app/src/main/assets/main/logic/constants.js](../app/src/main/assets/main/logic/constants.js)

## [app/src/main/assets/main/logic/cache-manager.js](../app/src/main/assets/main/logic/cache-manager.js)

- `class CacheManager`
- `operation constructor`
- `operation has`
- `operation get`
- `operation set`
- `operation _scheduleStorageFlush`
- `operation _flushPendingWrites`
- `operation setMemoryCache`
- `operation clear`
- `operation clearExpiredStorage`
- `operation _startPeriodicCleanup`
- `operation destroy`
- `binding cacheManager`

## [app/src/main/assets/main/logic/catalog-settings-handoff.js](../app/src/main/assets/main/logic/catalog-settings-handoff.js)

- `class CatalogSettingsHandoff`
- `field #sequence`
- `field #pending`
- `operation begin`
- `operation claim`

## [app/src/main/assets/main/logic/cloud-library-merge.js](../app/src/main/assets/main/logic/cloud-library-merge.js)

- `class CloudLibraryMerge`
- `operation merge`
- imports [app/src/main/assets/main/logic/cloud-library-snapshot.js](../app/src/main/assets/main/logic/cloud-library-snapshot.js)

## [app/src/main/assets/main/logic/cloud-library-snapshot.js](../app/src/main/assets/main/logic/cloud-library-snapshot.js)

- `class CloudLibrarySnapshot`
- `field fields`
- `field preferenceFields`
- `operation owner`
- `operation item`
- `operation items`
- `operation mediaId`
- `operation list`
- `operation normalize`
- `operation equal`
- `class CloudLibraryLocal`
- `operation constructor`
- `operation prefix`
- `operation read`
- `operation overlayItems`
- `operation overlayLists`
- `operation apply`

## [app/src/main/assets/main/logic/cloud-library-sync.js](../app/src/main/assets/main/logic/cloud-library-sync.js)

- `class CloudLibrarySyncService`
- `operation constructor`
- `operation cancel`
- `operation synchronize`
- `operation run`
- imports [app/src/main/assets/main/logic/cloud-library-snapshot.js](../app/src/main/assets/main/logic/cloud-library-snapshot.js)
- imports [app/src/main/assets/main/logic/cloud-library-merge.js](../app/src/main/assets/main/logic/cloud-library-merge.js)
- imports [app/src/main/assets/main/logic/cloud-sync-journal.js](../app/src/main/assets/main/logic/cloud-sync-journal.js)

## [app/src/main/assets/main/logic/cloud-profile-restore.js](../app/src/main/assets/main/logic/cloud-profile-restore.js)

- `class CloudProfileRestore`
- `operation constructor`
- `operation apply`
- `operation seed`
- `operation preferences`
- `operation playlist`
- `operation item`

## [app/src/main/assets/main/logic/cloud-protected-journal-storage.js](../app/src/main/assets/main/logic/cloud-protected-journal-storage.js)

- `class CloudProtectedJournalStorage`
- `operation constructor`
- `operation read`
- `operation write`
- imports [app/src/main/assets/main/logic/cloud-library-snapshot.js](../app/src/main/assets/main/logic/cloud-library-snapshot.js)

## [app/src/main/assets/main/logic/cloud-sync-binding.js](../app/src/main/assets/main/logic/cloud-sync-binding.js)

- `class CloudSyncBinding`
- `operation constructor`
- `operation wait`
- `operation connect`
- `operation changed`
- `operation ownerChanged`
- `operation close`
- imports [app/src/main/assets/main/logic/cloud-library-snapshot.js](../app/src/main/assets/main/logic/cloud-library-snapshot.js)

## [app/src/main/assets/main/logic/cloud-sync-journal.js](../app/src/main/assets/main/logic/cloud-sync-journal.js)

- `class CloudSyncJournal`
- `operation constructor`
- `operation revision`
- `operation read`
- `operation intent`
- `operation recovery`
- `operation write`
- imports [app/src/main/assets/main/logic/cloud-library-snapshot.js](../app/src/main/assets/main/logic/cloud-library-snapshot.js)

## [app/src/main/assets/main/logic/constants.js](../app/src/main/assets/main/logic/constants.js)

- `binding HERO_CONFIG`
- `binding NETWORK_CONFIG`
- `binding CACHE_CONFIG`
- `binding I18N_CONFIG`
- `binding API_CONFIG`
- `binding IMAGE_TIER_CONFIG`
- `binding PLAYER_CONFIG`
- `binding UI_CONFIG`
- `binding CATEGORY_CONFIG`

## [app/src/main/assets/main/logic/crypto.js](../app/src/main/assets/main/logic/crypto.js)

- `binding FIREBASE_API_KEY`
- `binding AUTH_URL`
- `binding TOKEN_URL`
- `binding DATABASE_URL`
- `binding SESSION_KEY`
- `binding PROFILE_KEY`
- `binding SESSION_VERSION`
- `binding activeSession`
- `binding sessionGeneration`
- `binding refreshPromise`
- `class AuthError`
- `extends Error`
- `operation constructor`
- `operation requestJson`
- `operation authRequest`
- `operation readStoredSession`
- `operation normalizeResponse`
- `operation persistSession`
- `operation assertCurrent`
- `operation getValidSession`
- `operation accountRequest`
- `operation defaultName`
- `operation establishAccount`
- `operation login`
- `operation register`
- `operation resetPassword`
- `operation lookupVerification`
- `operation getEmailVerificationStatus`
- `operation resendVerificationEmail`
- `operation restoreSession`
- `operation cancelPendingAuthentication`
- `operation clearSession`
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)

## [app/src/main/assets/main/logic/desktop-live-fallback.js](../app/src/main/assets/main/logic/desktop-live-fallback.js)

- `class DesktopLiveFallback`
- `operation constructor`
- `operation digest`
- `operation cancel`
- `operation hasTime`
- `operation allowsCategoryActivation`
- `operation cancelFromInput`
- `operation discardMatched`
- `operation claimMatched`
- `operation match`

## [app/src/main/assets/main/logic/image-cache.js](../app/src/main/assets/main/logic/image-cache.js)

- `binding HIGH_RES_TIMEOUT_MS`
- `binding FALLBACK_TIMEOUT_MS`
- `binding SLOW_MODE_TIMEOUT_MS`
- `binding MAX_SINGLE_BLOB_BYTES`
- `operation isConstrainedDevice`
- `class ImageCache`
- `operation constructor`
- `operation has`
- `operation get`
- `operation put`
- `operation getOrFetch`
- `operation _enqueue`
- `operation _processQueue`
- `operation _rewriteUrlForSlowNetwork`
- `operation _triggerSlowNetworkMode`
- `operation _fetchBlobWithTimeout`
- `operation _fetchAndCache`
- `operation isBypassActive`
- `operation destroy`
- `operation clearAndBypassHttpCache`
- `binding imageCache`
- imports [app/src/main/assets/main/logic/constants.js](../app/src/main/assets/main/logic/constants.js)

## [app/src/main/assets/main/logic/library-transfer.js](../app/src/main/assets/main/logic/library-transfer.js)

- `class LibraryTransfer`
- `operation read`
- `operation entries`
- `operation profile`
- `operation applyChanges`
- `operation capture`
- `operation connect`
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)

## [app/src/main/assets/main/logic/livetv/catalogs/regional-sources.js](../app/src/main/assets/main/logic/livetv/catalogs/regional-sources.js)

- `binding REGIONAL_CATALOG`

## [app/src/main/assets/main/logic/livetv/core/channel-health.js](../app/src/main/assets/main/logic/livetv/core/channel-health.js)

- `binding bytes`
- `binding hex`
- `operation isHealthId`
- `operation healthId`
- `operation getBrokenProviderUrls`
- imports [app/src/main/assets/main/logic/livetv/core/channel.js](../app/src/main/assets/main/logic/livetv/core/channel.js)
- imports [app/src/main/assets/main/logic/livetv/core/stream-optimizer.js](../app/src/main/assets/main/logic/livetv/core/stream-optimizer.js)

## [app/src/main/assets/main/logic/livetv/core/channel.js](../app/src/main/assets/main/logic/livetv/core/channel.js)

- `binding EXACT_COUNTRY_LOOKUP`
- `class Channel`
- `operation constructor`
- `operation addCountry`
- `operation resolveExactCountry`
- `operation detectSports`
- `operation extractQuality`
- `operation cleanChannelName`
- `operation createChannelId`
- `operation normalizeUrl`
- `operation _buildGroupTags`
- `operation getStreamScore`
- `operation matchesFilter`
- `operation clone`

## [app/src/main/assets/main/logic/livetv/core/live-stream-engine.js](../app/src/main/assets/main/logic/livetv/core/live-stream-engine.js)

- `binding DEAD_HOST_TTL_MS`
- `binding MAX_DEAD_HOSTS`
- `class LiveStreamEngine`
- `field _sessionCounter`
- `field _successfulCandidates`
- `operation _isHostDead`
- `operation _markHostDead`
- `operation constructor`
- `operation _extractUpstreamHost`
- `operation loadChannel`
- `operation _buildRouteOrder`
- `operation _attemptSingleEndpoint`
- `operation _startNativePlayback`
- `operation _clearWatchdog`
- `operation _cleanupCurrentAttempt`
- `operation stop`
- `operation cancelNativeStreamSession`
- `operation getStreamOptions`
- `operation setQualityLevel`
- `operation setAudioTrack`
- `operation setSubtitleTrack`
- `operation destroy`
- imports [app/src/main/assets/main/logic/livetv/core/stream-optimizer.js](../app/src/main/assets/main/logic/livetv/core/stream-optimizer.js)
- imports [app/src/main/assets/main/gui/js/hls-loader.js](../app/src/main/assets/main/gui/js/hls-loader.js)
- imports [app/src/main/assets/main/gui/js/utils/url-security-policy.js](../app/src/main/assets/main/gui/js/utils/url-security-policy.js)
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)

## [app/src/main/assets/main/logic/livetv/core/source-manager.js](../app/src/main/assets/main/logic/livetv/core/source-manager.js)

- `binding ALLOWED_GENRES`
- `binding ALLOWED_GENRE_MAP`
- `binding CHANNEL_NAME_COLLATOR`
- `binding LIVETV_IDB_NAME`
- `binding LIVETV_IDB_STORE`
- `binding LIVETV_IDB_KEY`
- `binding CATALOG_KEY`
- `binding DISK_CACHE_TTL_MS`
- `class SourceManager`
- `operation constructor`
- `operation isLowRamDevice`
- `operation unsubscribeProgress`
- `operation hasDeferredProviders`
- `operation _openCacheDb`
- `operation _readCachedSnapshot`
- `operation _writeCachedSnapshot`
- `operation _loadBrokenUrlsSet`
- `operation registerProvider`
- `operation unregisterProvider`
- `operation registerDefaultProviders`
- `operation configureForAccount`
- `operation _sortChannels`
- `operation _linkMirrorFallbackUrls`
- `operation _rebuildCategoryIndex`
- `operation getChannelsByCategory`
- `operation _ingestProviderChannels`
- `operation _runProviderPool`
- `operation hasFreshCache`
- `operation loadAllChannels`
- `operation loadDeferredProviders`
- `operation getProviderCount`
- `operation clearCache`
- `binding sourceManager`
- imports [app/src/main/assets/main/logic/livetv/core/channel.js](../app/src/main/assets/main/logic/livetv/core/channel.js)
- imports [app/src/main/assets/main/logic/livetv/core/channel-health.js](../app/src/main/assets/main/logic/livetv/core/channel-health.js)
- imports [app/src/main/assets/main/logic/livetv/providers/sports-provider.js](../app/src/main/assets/main/logic/livetv/providers/sports-provider.js)
- imports [app/src/main/assets/main/logic/livetv/providers/m3u-provider.js](../app/src/main/assets/main/logic/livetv/providers/m3u-provider.js)
- imports [app/src/main/assets/main/logic/livetv/providers/xtream-provider.js](../app/src/main/assets/main/logic/livetv/providers/xtream-provider.js)
- imports [app/src/main/assets/main/logic/livetv/catalogs/regional-sources.js](../app/src/main/assets/main/logic/livetv/catalogs/regional-sources.js)
- imports [app/src/main/assets/main/logic/livetv/core/stream-optimizer.js](../app/src/main/assets/main/logic/livetv/core/stream-optimizer.js)

## [app/src/main/assets/main/logic/livetv/core/stream-optimizer.js](../app/src/main/assets/main/logic/livetv/core/stream-optimizer.js)

- `binding DEAD_HOST_OVERRIDES`
- `binding TS_EXT_REGEX`
- `class StreamOptimizer`
- `operation isLocalhost`
- `operation isAndroidWebView`
- `operation canUseProxy`
- `operation optimizeStreamUrl`
- `operation optimizePlaylistUrl`
- `operation getRequiredHeaders`
- `operation getProxiedStreamUrl`

## [app/src/main/assets/main/logic/livetv/epg-manager.js](../app/src/main/assets/main/logic/livetv/epg-manager.js)

- `class EpgManager`
- `field GUIDES_URL`
- `field CACHE_TTL_MS`
- `field guideLookup`
- `field guideCache`
- `field failedGuideCache`
- `field FAILED_CACHE_TTL_MS`
- `field guideFetchPromises`
- `field channelProgramPromises`
- `field channelProgramCache`
- `field initPromise`
- `field initialized`
- `field metadataRetryAfter`
- `field METADATA_RETRY_MS`
- `field MAX_METADATA_BYTES`
- `field FETCH_TIMEOUT_MS`
- `field EPG_BASE_URL`
- `field MAX_GUIDE_CACHE_PC`
- `field MAX_GUIDE_CACHE_LOW_RAM`
- `field MAX_CHANNEL_PROGRAM_CACHE`
- `field MAX_DECOMPRESSED_BYTES_PC`
- `field MAX_DECOMPRESSED_BYTES_LOW_RAM`
- `field guideController`
- `field guideNativeSession`
- `field guideBudget`
- `field guideSessionCounter`
- `operation isLowRamDevice`
- `operation getMaxGuideCache`
- `operation getMaxDecompressedBytes`
- `operation clearGuideCache`
- `operation cancelPendingGuideRequests`
- `operation getGuideSignal`
- `operation _setBoundedCache`
- `operation init`
- `operation registerGuide`
- `operation getEpgshareCountryCode`
- `operation addGuideKey`
- `operation getCurrentProgram`
- `operation getUpcomingPrograms`
- `operation getChannelEpgBundle`
- `operation getProgramsForChannel`
- `operation lookupChannelPrograms`
- `operation certifyRecord`
- `operation resolveGuide`
- `operation fetchGuideXml`
- `operation fetchGuideRecord`
- `operation fetchSingleGuideXml`
- `operation readResponseBody`
- `operation _extractAttr`
- `operation _decodeXmlEntities`
- `operation indexRecord`
- `operation parsePrograms`
- `operation getCandidateChannelIds`
- `operation parseXmltvDate`
- `operation normalizeTvgId`
- `operation formatTime`
- `operation getNoEpgText`
- `operation createFallbackProgram`
- imports [app/src/main/assets/main/logic/livetv/guide-work.js](../app/src/main/assets/main/logic/livetv/guide-work.js)
- imports [app/src/main/assets/main/gui/js/utils/proxy.js](../app/src/main/assets/main/gui/js/utils/proxy.js)
- imports [app/src/main/assets/main/logic/livetv/fetch-response.js](../app/src/main/assets/main/logic/livetv/fetch-response.js)

## [app/src/main/assets/main/logic/livetv/fetch-response.js](../app/src/main/assets/main/logic/livetv/fetch-response.js)

- `operation fetchLiveResponse`
- `operation readLiveText`

## [app/src/main/assets/main/logic/livetv/guide-work.js](../app/src/main/assets/main/logic/livetv/guide-work.js)

- `class GuideDownloadBudget`
- `operation constructor`
- `operation run`
- `operation drain`
- `operation indexGuide`
- `operation certifyGuideChannels`

## [app/src/main/assets/main/logic/livetv/providers/base-provider.js](../app/src/main/assets/main/logic/livetv/providers/base-provider.js)

- `class BaseStreamProvider`
- `operation constructor`
- `operation fetchChannels`
- `operation createChannel`
- `operation fetchWithTimeout`
- imports [app/src/main/assets/main/logic/livetv/core/channel.js](../app/src/main/assets/main/logic/livetv/core/channel.js)
- imports [app/src/main/assets/main/logic/livetv/fetch-response.js](../app/src/main/assets/main/logic/livetv/fetch-response.js)

## [app/src/main/assets/main/logic/livetv/providers/m3u-provider.js](../app/src/main/assets/main/logic/livetv/providers/m3u-provider.js)

- `binding MAX_PLAYLIST_BYTES`
- `class M3uProvider`
- `extends BaseStreamProvider`
- `operation constructor`
- `operation _unwrapProxyEntryUrl`
- `operation fetchChannels`
- imports [app/src/main/assets/main/logic/livetv/providers/base-provider.js](../app/src/main/assets/main/logic/livetv/providers/base-provider.js)
- imports [app/src/main/assets/main/logic/m3u-parser.js](../app/src/main/assets/main/logic/m3u-parser.js)
- imports [app/src/main/assets/main/gui/js/utils/proxy.js](../app/src/main/assets/main/gui/js/utils/proxy.js)
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)
- imports [app/src/main/assets/main/logic/livetv/core/stream-optimizer.js](../app/src/main/assets/main/logic/livetv/core/stream-optimizer.js)
- imports [app/src/main/assets/main/logic/livetv/fetch-response.js](../app/src/main/assets/main/logic/livetv/fetch-response.js)

## [app/src/main/assets/main/logic/livetv/providers/sports-provider.js](../app/src/main/assets/main/logic/livetv/providers/sports-provider.js)

- `class SportsProvider`
- `extends BaseStreamProvider`
- `operation constructor`
- `operation fetchChannels`
- imports [app/src/main/assets/main/logic/livetv/providers/base-provider.js](../app/src/main/assets/main/logic/livetv/providers/base-provider.js)
- imports [app/src/main/assets/main/logic/livetv/core/stream-optimizer.js](../app/src/main/assets/main/logic/livetv/core/stream-optimizer.js)

## [app/src/main/assets/main/logic/livetv/providers/xtream-provider.js](../app/src/main/assets/main/logic/livetv/providers/xtream-provider.js)

- `class XtreamProvider`
- `extends BaseStreamProvider`
- `operation constructor`
- `operation fetchChannels`
- imports [app/src/main/assets/main/logic/livetv/providers/base-provider.js](../app/src/main/assets/main/logic/livetv/providers/base-provider.js)
- imports [app/src/main/assets/main/logic/livetv/xtream-api.js](../app/src/main/assets/main/logic/livetv/xtream-api.js)

## [app/src/main/assets/main/logic/livetv/xtream-api.js](../app/src/main/assets/main/logic/livetv/xtream-api.js)

- `class XtreamApi`
- `operation constructor`
- `operation isValid`
- `operation buildApiUrl`
- `operation _fetchEndpoint`
- `operation authenticate`
- `operation getLiveCategories`
- `operation getLiveStreams`
- `operation getShortEpg`
- `operation getStreamUrl`
- `operation formatChannel`
- imports [app/src/main/assets/main/gui/js/utils/proxy.js](../app/src/main/assets/main/gui/js/utils/proxy.js)

## [app/src/main/assets/main/logic/m3u-parser.js](../app/src/main/assets/main/logic/m3u-parser.js)

- `object M3UParser`
- `operation M3UParser.createChannelId`
- `operation M3UParser.parse`
- `operation M3UParser.fetchPlaylist`
- imports [app/src/main/assets/main/gui/js/utils/sanitize.js](../app/src/main/assets/main/gui/js/utils/sanitize.js)

## [app/src/main/assets/main/logic/migration.js](../app/src/main/assets/main/logic/migration.js)

- `operation hashPin`
- `operation runMigration`
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)

## [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)

- `class PersistentStorage`
- `field _memCache`
- `field _writeObservers`
- `operation subscribeWrites`
- `operation notifyWrite`
- `operation isProtectedKey`
- `operation nativeStorage`
- `operation getItem`
- `operation setItem`
- `operation removeItem`
- `operation clearMemCache`

## [app/src/main/assets/main/logic/playlists.js](../app/src/main/assets/main/logic/playlists.js)

- `binding STORAGE_KEY`
- `binding HISTORY_ID`
- `binding _playlistsCache`
- `binding _cacheOwnerId`
- `operation invalidatePlaylists`
- `operation isMusic`
- `object Playlists`
- `operation Playlists.getPlaylists`
- `operation Playlists.savePlaylists`
- `operation Playlists.createPlaylist`
- `operation Playlists.deletePlaylist`
- `operation Playlists.clearPlaylist`
- `operation Playlists.addToPlaylist`
- `operation Playlists.removeFromPlaylist`
- `operation Playlists.getPlaylist`
- `operation Playlists.sortPlaylist`
- `operation Playlists.moveItem`
- `operation Playlists.renamePlaylist`
- imports [app/src/main/assets/main/logic/recentlyWatched.js](../app/src/main/assets/main/logic/recentlyWatched.js)
- imports [app/src/main/assets/main/gui/js/toast.js](../app/src/main/assets/main/gui/js/toast.js)
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)

## [app/src/main/assets/main/logic/recentlyWatched.js](../app/src/main/assets/main/logic/recentlyWatched.js)

- `binding MAX_RECENTLY_WATCHED`
- `binding STORAGE_KEY`
- `binding _recentlyWatchedCache`
- `binding _cacheOwnerId`
- `binding _recentlyWatchedMap`
- `operation invalidateHistory`
- `operation _rebuildMap`
- `operation isMusic`
- `operation addToRecentlyWatched`
- `operation getRecentlyWatched`
- `operation getWatchedItem`
- `operation clearRecentlyWatched`
- `operation removeFromRecentlyWatched`
- `operation moveRecentlyWatchedItem`
- imports [app/src/main/assets/main/gui/js/toast.js](../app/src/main/assets/main/gui/js/toast.js)
- imports [app/src/main/assets/main/logic/account-helper.js](../app/src/main/assets/main/logic/account-helper.js)
- imports [app/src/main/assets/main/logic/persistent-storage.js](../app/src/main/assets/main/logic/persistent-storage.js)

## [app/src/main/assets/main/logic/regional-categories.js](../app/src/main/assets/main/logic/regional-categories.js)

- `object TIMEZONE_COUNTRY_MAP`
- `binding WORLD_MOVIE_POOL`
- `binding WORLD_SERIES_POOL`
- `class RegionalCategoryService`
- `operation constructor`
- `operation resolveUserContext`
- `operation _initBackgroundValidation`
- `operation getLocalCountryRow`
- `operation getLocalLanguageRow`
- `operation getRandomWorldRows`
- `operation generateShuffledPageCategories`
- `binding regionalCategoryService`

## [app/src/main/assets/main/logic/spatial-nav/browse-spatial-nav.js](../app/src/main/assets/main/logic/spatial-nav/browse-spatial-nav.js)

- `class BrowseSpatialNavController`
- `operation constructor`
- `operation getHeroButtons`
- `operation getVisibleRails`
- `operation getCardsInRail`
- `operation getFirstItemOfFirstRow`
- `operation findClosestCardInRail`
- `operation getDefaultFocus`
- `operation findNext`
- `operation handleBack`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-account.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-account.js)

- `object spatialNavAccount`
- `field spatialNavAccount.id`
- `field spatialNavAccount.getDefaultFocus`
- `field spatialNavAccount.findNext`
- `field spatialNavAccount.handleBack`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-details.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-details.js)

- `operation getVisibleTabs`
- `operation getActiveTabBtn`
- `operation getActiveTabPanel`
- `operation getFirstFocusableInPanel`
- `operation findAdjacentCastCard`
- `object spatialNavDetails`
- `field spatialNavDetails.id`
- `field spatialNavDetails.getDefaultFocus`
- `field spatialNavDetails.findNext`
- `field spatialNavDetails.handleBack`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

- `operation isElementVisible`
- `operation getActiveSidebarItem`

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-home.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-home.js)

- `binding spatialNavHome`
- imports [app/src/main/assets/main/logic/spatial-nav/browse-spatial-nav.js](../app/src/main/assets/main/logic/spatial-nav/browse-spatial-nav.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-livetv.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-livetv.js)

- `operation sidebarTarget`
- `operation getVisibleTopControls`
- `operation getCategoryItems`
- `operation getChannelCards`
- `binding lastFocusedCategoryItem`
- `binding lastFocusedChannelCard`
- `operation getPreferredCategoryItem`
- `operation getPreferredChannelCard`
- `operation findAdjacentListItem`
- `object spatialNavLivetv`
- `field spatialNavLivetv.id`
- `field spatialNavLivetv.getDefaultFocus`
- `field spatialNavLivetv.findNext`
- `field spatialNavLivetv.handleBack`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-login.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-login.js)

- `operation getVisibleLoginFormElements`
- `object spatialNavLogin`
- `field spatialNavLogin.id`
- `field spatialNavLogin.getDefaultFocus`
- `field spatialNavLogin.findNext`
- `field spatialNavLogin.handleKey`
- `field spatialNavLogin.handleBack`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-movies.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-movies.js)

- `binding spatialNavMovies`
- imports [app/src/main/assets/main/logic/spatial-nav/browse-spatial-nav.js](../app/src/main/assets/main/logic/spatial-nav/browse-spatial-nav.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-player.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-player.js)

- `operation isOverlayVisible`
- `operation isSettingsPanelOpen`
- `operation getSettingsSidebarItems`
- `operation getTopBarControls`
- `operation getTransportButtons`
- `operation getProgressBar`
- `operation showHudAndFocusPrimary`
- `object spatialNavPlayer`
- `field spatialNavPlayer.id`
- `operation spatialNavPlayer.getDefaultFocus`
- `operation spatialNavPlayer.findNext`
- `operation spatialNavPlayer.handleKey`
- `operation spatialNavPlayer.handleBack`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-playlist-details.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-playlist-details.js)

- `operation getPageController`
- `operation getPrimaryActionBtn`
- `object spatialNavPlaylistDetails`
- `field spatialNavPlaylistDetails.id`
- `field spatialNavPlaylistDetails.getDefaultFocus`
- `field spatialNavPlaylistDetails.findNext`
- `field spatialNavPlaylistDetails.handleBack`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/gui/js/router.js](../app/src/main/assets/main/gui/js/router.js)
- imports [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-playlists.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-playlists.js)

- `operation findRowCardSibling`
- `operation findAdjacentGridCard`
- `object spatialNavPlaylists`
- `field spatialNavPlaylists.id`
- `field spatialNavPlaylists.getDefaultFocus`
- `field spatialNavPlaylists.findNext`
- `field spatialNavPlaylists.handleBack`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-search.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-search.js)

- `operation getGridCards`
- `operation getFirstGridCard`
- `operation getTopRowCards`
- `operation findClosestCardByX`
- `operation navigateGrid`
- `object spatialNavSearch`
- `field spatialNavSearch.id`
- `field spatialNavSearch.getDefaultFocus`
- `field spatialNavSearch.findNext`
- `field spatialNavSearch.handleBack`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-series.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-series.js)

- `binding spatialNavSeries`
- imports [app/src/main/assets/main/logic/spatial-nav/browse-spatial-nav.js](../app/src/main/assets/main/logic/spatial-nav/browse-spatial-nav.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-settings.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-settings.js)

- `operation getActiveModal`
- `operation findNextInModal`
- `operation findNextInSettingsPage`
- `object spatialNavSettings`
- `field spatialNavSettings.id`
- `field spatialNavSettings.getDefaultFocus`
- `field spatialNavSettings.findNext`
- `field spatialNavSettings.handleBack`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

## [app/src/main/assets/main/logic/spatial-nav/spatial-nav-tv-player.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-tv-player.js)

- `operation isOverlayVisible`
- `operation isSettingsPanelOpen`
- `operation getBackBtn`
- `operation getSettingsBtn`
- `operation getRetryBtn`
- `operation getSettingsOptions`
- `operation getSettingsSidebarItems`
- `object spatialNavTvPlayer`
- `field spatialNavTvPlayer.id`
- `operation spatialNavTvPlayer.getDefaultFocus`
- `operation spatialNavTvPlayer.findNext`
- `operation spatialNavTvPlayer.handleKey`
- `operation spatialNavTvPlayer.handleBack`
- imports [app/src/main/assets/main/gui/js/spatial-nav.js](../app/src/main/assets/main/gui/js/spatial-nav.js)
- imports [app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js](../app/src/main/assets/main/logic/spatial-nav/spatial-nav-helpers.js)

## [app/src/main/assets/main/logic/vod/desktop-vod-eligibility.js](../app/src/main/assets/main/logic/vod/desktop-vod-eligibility.js)

- `class DesktopVodEligibility`
- `operation progressive`
- `operation allows`
- `class DesktopVodDirectReceipt`
- `operation find`

## [app/src/main/assets/main/logic/vod/http-stream-provider.js](../app/src/main/assets/main/logic/vod/http-stream-provider.js)

- `class HttpStreamProvider`
- `operation constructor`
- `operation fetchStreams`
- `operation _rankAndNormalizeStreams`
- `operation _scoreHttpStream`
- `operation _extractCompactLabel`
- imports [app/src/main/assets/main/gui/js/utils/proxy.js](../app/src/main/assets/main/gui/js/utils/proxy.js)
- imports [app/src/main/assets/main/logic/vod/vod-request.js](../app/src/main/assets/main/logic/vod/vod-request.js)

## [app/src/main/assets/main/logic/vod/playback-diagnostics.js](../app/src/main/assets/main/logic/vod/playback-diagnostics.js)

- `binding DEFAULT_RETRY_SECONDS`
- `class PlaybackDiagnostics`
- `field rateLimitedHosts`
- `operation getHost`
- `operation retrySeconds`
- `operation getCooldown`
- `operation recordRateLimit`
- `operation reportFailure`

## [app/src/main/assets/main/logic/vod/real-debrid-client.js](../app/src/main/assets/main/logic/vod/real-debrid-client.js)

- `class RealDebridClient`
- `operation constructor`
- `operation getStatus`
- `operation isEnvBackupAvailable`
- `operation isPremiumActive`
- `operation hasCredentials`
- `operation resolveStreamUrl`
- `operation _resolveMagnetViaLocalServer`
- `operation _resolveMagnetDirectly`
- imports [app/src/main/assets/main/gui/js/utils/proxy.js](../app/src/main/assets/main/gui/js/utils/proxy.js)
- imports [app/src/main/assets/main/logic/vod/vod-request.js](../app/src/main/assets/main/logic/vod/vod-request.js)

## [app/src/main/assets/main/logic/vod/stremio-debrid-provider.js](../app/src/main/assets/main/logic/vod/stremio-debrid-provider.js)

- `class StremioDebridProvider`
- `operation constructor`
- `operation fetchStreams`
- `operation _buildDirectEndpoint`
- `operation _rankAndNormalizeStreams`
- `operation _scoreStream`
- `operation _extractCompactLabel`
- imports [app/src/main/assets/main/gui/js/utils/proxy.js](../app/src/main/assets/main/gui/js/utils/proxy.js)
- imports [app/src/main/assets/main/logic/vod/vod-request.js](../app/src/main/assets/main/logic/vod/vod-request.js)

## [app/src/main/assets/main/logic/vod/vod-request.js](../app/src/main/assets/main/logic/vod/vod-request.js)

- `operation fetchVodJson`
- imports [app/src/main/assets/main/logic/vod/playback-diagnostics.js](../app/src/main/assets/main/logic/vod/playback-diagnostics.js)

## [app/src/main/assets/main/logic/vod/vod-stream-resolver.js](../app/src/main/assets/main/logic/vod/vod-stream-resolver.js)

- `class VodStreamResolver`
- `operation constructor`
- `operation resolveMediaMetadata`
- `operation getSourceOrder`
- `operation resolveTier`
- `operation resolveCandidateUrl`
- `operation resolveInitialPlayback`
- imports [app/src/main/assets/main/logic/api.js](../app/src/main/assets/main/logic/api.js)
- imports [app/src/main/assets/main/logic/vod/real-debrid-client.js](../app/src/main/assets/main/logic/vod/real-debrid-client.js)
- imports [app/src/main/assets/main/logic/vod/stremio-debrid-provider.js](../app/src/main/assets/main/logic/vod/stremio-debrid-provider.js)
- imports [app/src/main/assets/main/logic/vod/http-stream-provider.js](../app/src/main/assets/main/logic/vod/http-stream-provider.js)
- imports [app/src/main/assets/main/logic/vod/playback-diagnostics.js](../app/src/main/assets/main/logic/vod/playback-diagnostics.js)

## [desktop-live-host.js](../desktop-live-host.js)

- `binding fs`
- `binding path`
- `binding crypto`
- `class DesktopLiveHost`
- `operation constructor`
- `operation open`
- `operation openCanonical`
- `operation openNativeFixture`
- `operation openSearchFixture`
- `operation openOwned`

## [desktop-live-transfer.js](../desktop-live-transfer.js)

- `binding fs`
- `binding path`
- `binding crypto`
- `class DesktopLiveTransfer`
- `operation constructor`
- `operation collect`
- `operation protect`
- `operation publish`

## [desktop-stream-proxy.js](../desktop-stream-proxy.js)

- `binding http`
- `binding https`
- `binding dns`
- `binding net`
- `binding deniedIPv4`
- `binding deniedIPv6`
- `binding publicIPv6`
- `operation isPublicAddress`
- `operation openUpstream`
- `operation rewriteManifest`
- `operation handleDesktopStreamRequest`

## [desktop-vod-host.js](../desktop-vod-host.js)

- `binding fs`
- `binding path`
- `binding net`
- `binding crypto`
- `class DesktopVodHost`
- `operation constructor`
- `operation validate`
- `operation open`
- `operation digestSource`
- `operation acceptDirectResult`
- `operation finishedResult`
- `operation requestRefresh`
- `operation refresh`
- `operation cancel`

## [main.js](../main.js)

- `binding path`
- `binding fs`
- `binding https`
- `binding crypto`
- `binding releaseFixture`
- `binding GITHUB_RELEASE_API_URL`
- `binding GUI_ROOT_DIR`
- `binding ASSET_ROOT_DIR`
- `binding APP_ORIGIN`
- `binding APP_ENTRY`
- `binding MAX_UPDATE_BYTES`
- `binding verifiedUpdates`
- `binding SECURE_PREFS_PATH`
- `binding securePreferences`
- `binding updateDir`
- `operation isAllowedUpdateUrl`
- `operation officialAssetTag`
- `operation getVerifiedReleaseAsset`
- `operation isAllowedApiUrl`
- `operation isAllowedLocalNavigation`
- `operation registerAppProtocol`
- `operation migrateDesktopStorage`
- `operation requestUrl`
- `operation fetchJson`
- `operation downloadFile`
- `binding STATIC_CDN_BYPASS_HOST_RE`
- `operation shouldBypassStreamInterceptor`
- `binding mainWindow`
- `operation isTrustedRenderer`
- `operation isSecurePreferenceKey`
- `operation readSecurePreferences`
- `operation writeSecurePreferences`
- `operation syncJournalKey`
- `operation registerSecurePreferenceIpc`
- `operation hashFile`
- `operation createWindow`
- `operation configureStreamNetworkInterceptors`

## [preload.js](../preload.js)

