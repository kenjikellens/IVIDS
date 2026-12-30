/** Installs the Android compatibility facade only inside the trusted top-level application. */
(() => {
    if (window.top !== window || location.origin !== 'https://appassets.androidplatform.net' || !window.IVIDSNativeBridge) return;
    const url = new URL(location.href);
    const supplied = url.searchParams.get('nativeBridge');
    const suppliedProxy = url.searchParams.get('nativeProxy');
    if (supplied) {
        sessionStorage.setItem('ivids-native-capability', supplied);
        if (suppliedProxy) sessionStorage.setItem('ivids-proxy-capability', suppliedProxy);
        url.searchParams.delete('nativeBridge');
        url.searchParams.delete('nativeProxy');
        history.replaceState(history.state, '', url.href);
    }
    const capability = supplied || sessionStorage.getItem('ivids-native-capability');
    if (!capability) return;
    const nativeBridge = window.IVIDSNativeBridge;
    const proxyCapability = suppliedProxy || sessionStorage.getItem('ivids-proxy-capability');
    if (proxyCapability) {
        /** Authorizes an app-local media URL without sending the capability upstream. */
        window.ividsAuthorizeProxyUrl = value => {
            const proxy = new URL(value, location.origin);
            if (proxy.origin !== location.origin || proxy.pathname !== '/proxy') return value;
            proxy.searchParams.set('session', proxyCapability);
            return proxy.pathname + proxy.search;
        };
    }

    /** Invokes a single native operation without disclosing the capability to other frames. */
    const call = (operation, ...args) => JSON.parse(nativeBridge.invoke(capability, operation, JSON.stringify(args)) || 'null');

    window.AndroidSettings = Object.freeze({
        libraryReady: () => call('library.ready'),
        openCatalog: () => call('catalog.open'),
        openPlayer: () => call('player.open'),
        openLiveGuide: () => call('live.open'),
        closeLiveGuide: () => call('live.close'),
        getString: key => call('settings.getString', key),
        setString: (key, value) => call('settings.setString', key, value),
        remove: key => call('settings.remove', key),
        isTV: () => call('settings.isTV'),
        setLanProviderHosts: hosts => call('settings.setLanProviderHosts', hosts),
        cancelStreamSession: streamSession => call('settings.cancelStreamSession', streamSession)
    });
    window.AndroidUpdate = Object.freeze({
        getCurrentVersion: () => call('update.getCurrentVersion'),
        checkForUpdates: () => call('update.checkForUpdates'),
        clearCachedApk: () => call('update.clearCachedApk'),
        installExistingApk: () => call('update.installExistingApk'),
        installExistingApkForVersion: version => call('update.installExistingApkForVersion', version),
        downloadFromRepo: () => call('update.downloadFromRepo'),
        downloadAndInstall: () => call('update.downloadAndInstall'),
        downloadAndInstallForUrl: url => call('update.downloadAndInstallForUrl', url),
        downloadAndInstallForUrlAndVersion: (url, version) => call('update.downloadAndInstallForUrlAndVersion', url, version),
        exitApp: () => call('update.exitApp')
    });
})();
