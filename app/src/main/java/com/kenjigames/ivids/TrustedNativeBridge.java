package com.kenjigames.ivids;

import android.webkit.JavascriptInterface;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.json.JSONArray;
import org.json.JSONObject;

/** Exposes native operations through a capability held only by the bundled top-level document. */
public final class TrustedNativeBridge {
    private final String capability;
    private final SettingsBridge settings;
    private final UpdateManager updates;

    /** Creates the bridge for one WebView session. */
    public TrustedNativeBridge(String capability, SettingsBridge settings, UpdateManager updates) {
        this.capability = capability;
        this.settings = settings;
        this.updates = updates;
    }

    /** Dispatches only explicitly supported operations after validating the session capability. */
    @JavascriptInterface
    public String invoke(String suppliedCapability, String operation, String arguments) {
        if (suppliedCapability == null || operation == null || arguments == null || arguments.length() > 5 * 1024 * 1024
                || !MessageDigest.isEqual(capability.getBytes(StandardCharsets.UTF_8), suppliedCapability.getBytes(StandardCharsets.UTF_8))) {
            return "null";
        }
        try {
            JSONArray args = new JSONArray(arguments);
            Object result = null;
            switch (operation) {
                case "settings.getString": result = settings.getString(args.getString(0)); break;
                case "settings.setString": result = settings.setString(args.getString(0), args.getString(1)); break;
                case "settings.remove": settings.remove(args.getString(0)); break;
                case "settings.isTV": result = settings.isTV(); break;
                case "settings.setLanProviderHosts": AndroidStreamProxy.setLanProviderHosts(args.getJSONArray(0)); break;
                case "settings.cancelStreamSession": AndroidStreamProxy.cancelStreamSession(args.getString(0)); break;
                case "update.getCurrentVersion": result = updates.getCurrentVersion(); break;
                case "update.checkForUpdates": updates.checkForUpdates(); break;
                case "update.clearCachedApk": result = updates.clearCachedApk(); break;
                case "update.installExistingApk": result = updates.installExistingApk(); break;
                case "update.installExistingApkForVersion": result = updates.installExistingApkForVersion(args.getString(0)); break;
                case "update.downloadFromRepo": updates.downloadFromRepo(); break;
                case "update.downloadAndInstall": updates.downloadAndInstall(); break;
                case "update.downloadAndInstallForUrl": updates.downloadAndInstallForUrl(args.getString(0)); break;
                case "update.downloadAndInstallForUrlAndVersion": updates.downloadAndInstallForUrlAndVersion(args.getString(0), args.getString(1)); break;
                case "update.exitApp": updates.exitApp(); break;
                default: return "null";
            }
            if (result == null) return "null";
            return result instanceof String ? JSONObject.quote((String) result) : result.toString();
        } catch (Exception error) {
            return "null";
        }
    }
}
