package com.kenjigames.ivids;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * UpdateManager handles the automatic OTA (Over-The-Air) update checking and installation process.
 * It interacts with the GitHub API to find the latest releases, compares version tags,
 * downloads the new APK securely via HTTP, and initiates the Android package installation intent.
 * It acts as a bridge between the WebView (JavaScript) and native Android code.
 */
public class UpdateManager {
    private static final String TAG = "UpdateManager";
    private static final String GITHUB_API_URL = "https://api.github.com/repos/kenjikellens/IVIDS/releases";
    private static final String REPO_APK_URL = "https://github.com/kenjikellens/IVIDS/raw/main/IVIDS.apk";
    private static final String VERSION_MARKER_FILE = "update-version.txt";

    private final Activity mActivity;
    private final WebView mWebView;
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();

    private volatile String mDownloadUrl = null;
    private volatile String mLatestVersion = null;

    /**
     * Constructs a new UpdateManager instance.
     * 
     * @param activity The main activity context used for accessing system services and starting intents.
     * @param webView The WebView instance used to send JavaScript callbacks regarding the update progress.
     */
    public UpdateManager(Activity activity, WebView webView) {
        this.mActivity = activity;
        this.mWebView = webView;
    }

    /**
     * Checks the GitHub releases API for newer app versions and downloads the matching TV or Mobile APK.
     * This method runs in a background thread and updates the WebView status callbacks via javascript.
     */
    @JavascriptInterface
    public void checkForUpdates() {
        Log.d(TAG, "Checking for updates...");

        if (!isNetworkAvailable()) {
            Log.e(TAG, "No network connection available.");
            notifyWebUpdateError();
            return;
        }

        mExecutor.execute(() -> {
            HttpURLConnection conn = null;
            BufferedReader reader = null;
            try {
                URL url = URI.create(GITHUB_API_URL).toURL();
                notifyWebUpdateStatus("connecting-api");
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("Accept", "application/vnd.github.v3+json");
                conn.setRequestProperty("User-Agent", "IVIDS-Android-App");

                int responseCode = conn.getResponseCode();
                if (responseCode == HttpURLConnection.HTTP_OK) {
                    reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    StringBuilder response = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        response.append(line);
                    }

                    JSONArray releases = new JSONArray(response.toString());
                    notifyWebUpdateStatus("fetching-releases");
                    if (releases.length() == 0) {
                        Log.d(TAG, "No releases found");
                        notifyWebNoUpdateFound();
                        return;
                    }

                    JSONObject latestRelease = releases.getJSONObject(0);
                    mLatestVersion = latestRelease.getString("tag_name");
                    mDownloadUrl = null;

                    String currentVersion = mActivity.getPackageManager()
                            .getPackageInfo(mActivity.getPackageName(), 0).versionName;

                    Log.d(TAG, "Current version: " + currentVersion + ", Latest version: " + mLatestVersion);

                    if (isNewerVersion(currentVersion, mLatestVersion)) {
                        Log.d(TAG, "New update found: " + mLatestVersion);
                        
                        boolean isTv = false;
                        android.app.UiModeManager uiModeManager = (android.app.UiModeManager) mActivity.getSystemService(Context.UI_MODE_SERVICE);
                        if (uiModeManager != null) {
                            isTv = uiModeManager.getCurrentModeType() == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION;
                        }
                        String targetKeyword = isTv ? "tv" : "mobile";
                        Log.d(TAG, "Device target UI mode television is: " + isTv + ", seeking keyword: " + targetKeyword);

                        JSONArray assets = latestRelease.getJSONArray("assets");
                        String fallbackApkUrl = null;
                        
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject asset = assets.getJSONObject(i);
                            String assetName = asset.getString("name").toLowerCase(Locale.ROOT);
                            if (assetName.endsWith(".apk")) {
                                String downloadUrl = asset.getString("browser_download_url");
                                if (!isAllowedUpdateUrl(downloadUrl)) {
                                    Log.w(TAG, "Skipping disallowed release asset URL: " + downloadUrl);
                                    continue;
                                }
                                if (assetName.contains(targetKeyword)) {
                                    mDownloadUrl = downloadUrl;
                                    Log.d(TAG, "Selected asset matched target keyword '" + targetKeyword + "': " + assetName);
                                    break;
                                }
                                if (fallbackApkUrl == null) {
                                    fallbackApkUrl = downloadUrl;
                                }
                            }
                        }

                        if (mDownloadUrl == null) {
                            mDownloadUrl = fallbackApkUrl;
                            if (mDownloadUrl != null) {
                                Log.d(TAG, "No asset matched target keyword '" + targetKeyword + "', falling back to: " + mDownloadUrl);
                            }
                        }

                        if (mDownloadUrl != null) {
                            Log.d(TAG, "Found APK download URL: " + mDownloadUrl);
                            notifyWebFoundUpdate(mLatestVersion, latestRelease, mDownloadUrl);
                        } else {
                            Log.e(TAG, "No APK found in the latest release");
                            notifyWebNoUpdateFound();
                        }
                    } else {
                        Log.d(TAG, "App is up to date");
                        notifyWebNoUpdateFound();
                    }
                } else {
                    Log.e(TAG, "GitHub API returned error: " + responseCode);
                    notifyWebUpdateError();
                }
            } catch (MalformedURLException e) {
                Log.e(TAG, "Invalid URL", e);
                notifyWebUpdateError();
            } catch (IOException e) {
                Log.e(TAG, "Error connecting to GitHub API", e);
                notifyWebUpdateError();
            } catch (JSONException e) {
                Log.e(TAG, "Error parsing JSON response", e);
                notifyWebUpdateError();
            } catch (Exception e) {
                Log.e(TAG, "An unexpected error occurred while checking for updates", e);
                notifyWebUpdateError();
            } finally {
                if (reader != null) {
                    try {
                        reader.close();
                    } catch (IOException e) {
                        Log.e(TAG, "Error closing reader", e);
                    }
                }
                if (conn != null) {
                    conn.disconnect();
                }
            }
        });
    }

    /**
     * Compares the current installed app version against the latest version tag from GitHub.
     * Handles semantic versioning comparison (e.g., v1.0.1 vs v1.0.2).
     * 
     * @param current The current app version name (e.g., "1.0.0").
     * @param latest The latest release tag from GitHub (e.g., "v1.0.1").
     * @return true if the latest version is newer than the current version, false otherwise.
     */
    private boolean isNewerVersion(String current, String latest) {
        // ... (existing implementation is reasonably robust)
        try {
            notifyWebUpdateStatus("comparing-versions");

            // Special case: if current is "1.0", it's a legacy incorrect version
            // and should be considered older than any "v0.x.x" release.
            if ("1.0".equals(current) || "1.0.0".equals(current)) {
                return true;
            }

            // Remove 'v' prefix if present
            String c = current.startsWith("v") ? current.substring(1) : current;
            String l = latest.startsWith("v") ? latest.substring(1) : latest;

            String[] cParts = c.split("\\.");
            String[] lParts = l.split("\\.");

            int length = Math.max(cParts.length, lParts.length);
            for (int i = 0; i < length; i++) {
                int cPart = i < cParts.length ? Integer.parseInt(cParts[i].replaceAll("[^0-9]", "")) : 0;
                int lPart = i < lParts.length ? Integer.parseInt(lParts[i].replaceAll("[^0-9]", "")) : 0;

                if (lPart > cPart)
                    return true;
                if (cPart > lPart)
                    return false;
            }
        } catch (NumberFormatException e) {
            Log.e(TAG, "Error comparing versions", e);
            // Fallback: simple string comparison if parsing fails
            return !current.equals(latest);
        }
        return false;
    }

    /**
     * Retrieves the current app version name from the Android package manager or returns the default version.
     * This method is exposed to JavaScript to allow version checks and updates.
     * 
     * @return The installed version name string (e.g., "v0.4.1").
     */
    @JavascriptInterface
    public String getCurrentVersion() {
        try {
            return mActivity.getPackageManager()
                    .getPackageInfo(mActivity.getPackageName(), 0).versionName;
        } catch (Exception e) {
            Log.e(TAG, "Error getting package version name", e);
            return "v0.0.0";
        }
    }

    /**
     * Returns the app-private cache subdirectory for downloaded update APKs.
     * Keeps update binaries isolated from shared external storage to prevent tampering.
     *
     * @return The private updates cache directory inside internal cache storage.
     */
    private File getUpdateDirectory() {
        return new File(mActivity.getCacheDir(), "updates");
    }

    /**
     * Attempts to trigger the installation of an already downloaded APK if it exists on disk.
     * Prevents unnecessary re-downloading if the installation failed or was interrupted by system permission prompts.
     * 
     * @return true if the downloaded APK exists and installation was initiated, false otherwise.
     */
    @JavascriptInterface
    public boolean installExistingApk() {
        File downloadDir = getUpdateDirectory();
        File apkFile = new File(downloadDir, "IVIDS-update.apk");
        if (apkFile.exists() && apkFile.length() > 0 && verifyApkSigningCertificate(apkFile)) {
            Log.d(TAG, "Found existing downloaded APK (" + apkFile.length() + " bytes). Re-triggering installation...");
            mActivity.runOnUiThread(() -> installApk(apkFile));
            return true;
        }
        return false;
    }

    /**
     * Clears any previously downloaded update APK file stored in the cache directory.
     * Forces subsequent update requests to perform a fresh download.
     * 
     * @return true if an existing cached file was removed, false otherwise.
     */
    @JavascriptInterface
    public boolean clearCachedApk() {
        try {
            File downloadDir = getUpdateDirectory();
            File apkFile = new File(downloadDir, "IVIDS-update.apk");
            File markerFile = new File(downloadDir, VERSION_MARKER_FILE);
            boolean deleted = false;
            if (apkFile.exists()) {
                deleted = apkFile.delete();
                Log.d(TAG, "cleared cached update APK: " + deleted);
            }
            if (markerFile.exists()) {
                markerFile.delete();
            }
            return deleted;
        } catch (Exception e) {
            Log.e(TAG, "Error clearing cached update APK", e);
        }
        return false;
    }

    /**
     * Saves a version marker file alongside the downloaded APK using try-with-resources.
     * Used to verify that a cached APK matches the intended update target version.
     *
     * @param version The version string to store (e.g., "v0.6.1").
     */
    private void saveVersionMarker(String version) {
        File downloadDir = getUpdateDirectory();
        File markerFile = new File(downloadDir, VERSION_MARKER_FILE);
        try (FileOutputStream fos = new FileOutputStream(markerFile)) {
            fos.write(version.getBytes("UTF-8"));
        } catch (Exception e) {
            Log.e(TAG, "Error saving version marker", e);
        }
    }

    /**
     * Reads the stored version marker using try-with-resources to identify the cached APK version.
     *
     * @return The version string of the cached APK, or null if no marker exists.
     */
    private String getVersionMarker() {
        File downloadDir = getUpdateDirectory();
        File markerFile = new File(downloadDir, VERSION_MARKER_FILE);
        if (!markerFile.exists()) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(markerFile);
             BufferedReader reader = new BufferedReader(new InputStreamReader(fis, "UTF-8"))) {
            String version = reader.readLine();
            return version != null ? version.trim() : null;
        } catch (Exception e) {
            Log.e(TAG, "Error reading version marker", e);
        }
        return null;
    }

    /**
     * Attempts to install a cached APK only if its version marker matches the specified target version.
     * Prevents stale cached APKs from being installed when updating to a newer version.
     * 
     * @param targetVersion The expected version string (e.g., "v0.6.1").
     * @return true if the cached APK matched and installation was initiated, false otherwise.
     */
    @JavascriptInterface
    public boolean installExistingApkForVersion(String targetVersion) {
        File downloadDir = getUpdateDirectory();
        File apkFile = new File(downloadDir, "IVIDS-update.apk");
        if (apkFile.exists() && apkFile.length() > 0) {
            String cachedVersion = getVersionMarker();
            if (cachedVersion != null && cachedVersion.equals(targetVersion) && verifyApkSigningCertificate(apkFile)) {
                Log.d(TAG, "Cached APK matches target version " + targetVersion + ". Re-triggering installation...");
                mActivity.runOnUiThread(() -> installApk(apkFile));
                return true;
            } else {
                Log.d(TAG, "Cached APK version (" + cachedVersion + ") invalid or does not match target (" + targetVersion + "). Will re-download.");
                apkFile.delete();
                File markerFile = new File(downloadDir, VERSION_MARKER_FILE);
                if (markerFile.exists()) markerFile.delete();
                return false;
            }
        }
        return false;
    }


    /**
     * Initiates a direct forced download of the APK from the repository's raw URL.
     * This method is exposed to JavaScript via the @JavascriptInterface annotation.
     */
    @JavascriptInterface
    public void downloadFromRepo() {
        Log.d(TAG, "Requesting direct download from repository...");
        mDownloadUrl = REPO_APK_URL;
        downloadAndInstall();
    }

    /**
     * Validates that an OTA update URL uses HTTPS and points exclusively to official IVIDS GitHub release hosts.
     * Rejects non-HTTPS schemes, embedded credentials, and untrusted third-party domains.
     *
     * @param rawUrl Candidate download URL.
     * @return true if the URL belongs to the official GitHub/CDN allowlist, false otherwise.
     */
    private boolean isAllowedUpdateUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            return false;
        }
        try {
            URI uri = new URI(rawUrl.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null) {
                return false;
            }
            String host = uri.getHost();
            if (host == null || host.trim().isEmpty()) {
                return false;
            }
            String hostLower = host.toLowerCase(Locale.ROOT);
            String path = uri.getPath();
            String pathLower = path != null ? path.toLowerCase(Locale.ROOT) : "";
            if ("github.com".equals(hostLower) || "raw.githubusercontent.com".equals(hostLower)) {
                return pathLower.startsWith("/kenjikellens/ivids/")
                        && !pathLower.contains("..");
            }
            if ("media.githubusercontent.com".equals(hostLower)) {
                return pathLower.startsWith("/media/kenjikellens/ivids/")
                        && !pathLower.contains("..");
            }
            return "objects.githubusercontent.com".equals(hostLower)
                    || "release-assets.githubusercontent.com".equals(hostLower);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Sanitizes a version identifier to safe alphanumeric/dot/dash/underscore/plus characters.
     *
     * @param version Raw version string.
     * @return Sanitized version string, or "unknown" if empty.
     */
    private String sanitizeVersionString(String version) {
        if (version == null) {
            return "unknown";
        }
        String cleaned = version.replaceAll("[^a-zA-Z0-9._+-]", "");
        return cleaned.isEmpty() ? "unknown" : cleaned;
    }

    /**
     * Encodes a Java string as a safe double-quoted JavaScript string literal for evaluateJavascript calls.
     * Prevents JavaScript injection via crafted version tags or status values.
     *
     * @param value Raw string value to encode.
     * @return Escaped JavaScript string literal including surrounding quotes.
     */
    private String escapeJsString(String value) {
        String quoted = JSONObject.quote(value == null ? "" : value);
        return quoted
                .replace("<", "\\u003c")
                .replace(">", "\\u003e")
                .replace("\u2028", "\\u2028")
                .replace("\u2029", "\\u2029");
    }

    /**
     * Directs the native downloader to download and install a package from a validated official URL.
     * This method is exposed to JavaScript via the @JavascriptInterface annotation.
     * 
     * @param url The HTTPS download link to the APK file on official GitHub release hosts.
     */
    @JavascriptInterface
    public void downloadAndInstallForUrl(String url) {
        if (!isAllowedUpdateUrl(url)) {
            Log.e(TAG, "Blocked disallowed custom download URL: " + url);
            notifyWebUpdateError();
            return;
        }
        Log.d(TAG, "Requesting custom download URL: " + url);
        mDownloadUrl = url;
        downloadAndInstall();
    }

    /**
     * Directs the native downloader to download and install a package from a validated official URL with explicit version tagging.
     * Guarantees that the saved cache version marker matches the exact target release.
     * 
     * @param url The HTTPS download link to the APK file on official GitHub release hosts.
     * @param version The target version string (e.g. "v0.6.4").
     */
    @JavascriptInterface
    public void downloadAndInstallForUrlAndVersion(String url, String version) {
        if (!isAllowedUpdateUrl(url)) {
            Log.e(TAG, "Blocked disallowed custom download URL: " + url);
            notifyWebUpdateError();
            return;
        }
        Log.d(TAG, "Requesting custom download URL: " + url + " for version: " + version);
        mDownloadUrl = url;
        mLatestVersion = sanitizeVersionString(version);
        downloadAndInstall();
    }

    /**
     * Begins the background download of the latest APK file from a validated official URL.
     * Enforces URL allowlist checks across all HTTP redirects, writes the stream to external cache,
     * and publishes progress updates back to the WebView interface.
     * This method is exposed to JavaScript via the @JavascriptInterface annotation.
     */
    @JavascriptInterface
    public void downloadAndInstall() {
        if (!isAllowedUpdateUrl(mDownloadUrl)) {
            Log.e(TAG, "No valid download URL available");
            notifyWebUpdateError();
            return;
        }

        Log.d(TAG, "Starting download: " + mDownloadUrl);
        mExecutor.execute(() -> {
            HttpURLConnection conn = null;
            InputStream is = null;
            FileOutputStream fos = null;
            try {
                notifyWebUpdateStatus("downloading");

                // Follow redirects manually while enforcing the official URL allowlist on every hop
                String finalUrl = mDownloadUrl;
                int redirectCount = 0;
                final int MAX_REDIRECTS = 5;

                while (redirectCount < MAX_REDIRECTS) {
                    if (!isAllowedUpdateUrl(finalUrl)) {
                        Log.e(TAG, "Blocked disallowed redirect target: " + finalUrl);
                        notifyWebUpdateError();
                        return;
                    }
                    conn = (HttpURLConnection) URI.create(finalUrl).toURL().openConnection();
                    conn.setRequestProperty("User-Agent", "IVIDS-Android-App");
                    conn.setInstanceFollowRedirects(false);
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    conn.connect();

                    int responseCode = conn.getResponseCode();
                    Log.d(TAG, "Response code: " + responseCode + " for URL: " + finalUrl);

                    if (responseCode == HttpURLConnection.HTTP_MOVED_PERM ||
                            responseCode == HttpURLConnection.HTTP_MOVED_TEMP ||
                            responseCode == 307 || responseCode == 308) {
                        String location = conn.getHeaderField("Location");
                        conn.disconnect();
                        conn = null;
                        if (location == null || location.isEmpty()) {
                            Log.e(TAG, "Redirect with no Location header");
                            notifyWebUpdateError();
                            return;
                        }
                        String nextUrl = URI.create(finalUrl).resolve(location).toString();
                        if (!isAllowedUpdateUrl(nextUrl)) {
                            Log.e(TAG, "Blocked disallowed redirect destination: " + nextUrl);
                            notifyWebUpdateError();
                            return;
                        }
                        Log.d(TAG, "Redirecting to: " + nextUrl);
                        finalUrl = nextUrl;
                        redirectCount++;
                    } else if (responseCode == HttpURLConnection.HTTP_OK) {
                        break;
                    } else {
                        Log.e(TAG, "HTTP error: " + responseCode);
                        notifyWebUpdateError();
                        return;
                    }
                }

                if (redirectCount >= MAX_REDIRECTS || conn == null) {
                    Log.e(TAG, "Too many redirects");
                    notifyWebUpdateError();
                    return;
                }

                File downloadDir = getUpdateDirectory();
                if (!downloadDir.exists()) {
                    downloadDir.mkdirs();
                }

                File apkFile = new File(downloadDir, "IVIDS-update.apk");
                if (apkFile.exists()) {
                    apkFile.delete();
                }

                is = new BufferedInputStream(conn.getInputStream());
                fos = new FileOutputStream(apkFile);

                byte[] data = new byte[8192];
                int count;
                long total = 0;
                int fileLength = conn.getContentLength();
                int lastProgress = -1;
                while ((count = is.read(data)) != -1) {
                    total += count;
                    // Throttle UI thread progress callbacks to changed integer percentages only
                    if (fileLength > 0) {
                        final int progress = Math.max(0, Math.min(100, (int) (total * 100 / fileLength)));
                        if (progress != lastProgress) {
                            lastProgress = progress;
                            runJsOnUiThread("if(typeof onUpdateProgress === 'function') onUpdateProgress(" + progress + ");");
                        }
                    }
                    fos.write(data, 0, count);
                }

                Log.d(TAG, "Download complete: " + apkFile.getAbsolutePath());
                fos.close();
                fos = null;
                if (fileLength > 0 && total != fileLength) {
                    throw new IOException("Incomplete APK download");
                }
                saveVersionMarker(mLatestVersion != null ? mLatestVersion : "branch");
                installApk(apkFile);
            } catch (IOException e) {
                Log.e(TAG, "Error downloading update", e);
                notifyWebUpdateError();
            } finally {
                try {
                    if (fos != null)
                        fos.close();
                    if (is != null)
                        is.close();
                } catch (IOException e) {
                    Log.e(TAG, "Error closing streams", e);
                }
                if (conn != null) {
                    conn.disconnect();
                }
            }
        });
    }

    /**
     * Verifies that a downloaded update APK shares the installed app's package name and signing certificate.
     * Deletes tampered or mismatched archives before the system package installer is ever invoked.
     *
     * @param apkFile The downloaded APK file to verify against the running package signature.
     * @return true when package identity and SHA-256 signing certificate match, false otherwise.
     */
    private boolean verifyApkSigningCertificate(File apkFile) {
        if (apkFile == null || !apkFile.exists()) {
            return false;
        }
        try {
            PackageManager pm = mActivity.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;

            PackageInfo installedInfo = pm.getPackageInfo(mActivity.getPackageName(), flags);
            PackageInfo archiveInfo = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), flags);
            if (archiveInfo == null || !mActivity.getPackageName().equals(archiveInfo.packageName)) {
                Log.e(TAG, "Update APK package mismatch or unreadable archive.");
                return false;
            }

            Signature[] installedSigs = extractSignatures(installedInfo);
            Signature[] archiveSigs = extractSignatures(archiveInfo);
            if (installedSigs == null || archiveSigs == null || installedSigs.length == 0 || archiveSigs.length == 0) {
                Log.e(TAG, "Missing signing certificates for update verification.");
                return false;
            }

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] expectedHash = digest.digest(installedSigs[0].toByteArray());
            for (Signature archiveSig : archiveSigs) {
                if (MessageDigest.isEqual(expectedHash, digest.digest(archiveSig.toByteArray()))) {
                    return true;
                }
            }
            Log.e(TAG, "Update APK signing certificate does not match installed app.");
            return false;
        } catch (Exception e) {
            Log.e(TAG, "Failed to verify update APK signing certificate", e);
            return false;
        }
    }

    /**
     * Extracts signing certificates from a PackageInfo across pre-Pie and Pie+ Android API levels.
     * Keeps certificate comparison uniform on both legacy and modern Android devices.
     *
     * @param packageInfo The PackageInfo instance from the installed package or APK archive.
     * @return The array of signing Signature entries, or null if unavailable.
     */
    private Signature[] extractSignatures(PackageInfo packageInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return packageInfo.signingInfo != null ? packageInfo.signingInfo.getApkContentsSigners() : null;
        }
        return packageInfo.signatures;
    }

    /**
     * Triggers the Android system package installer to install the downloaded APK.
     * Uses FileProvider to securely grant the installer read access to the downloaded file.
     * 
     * @param apkFile The File object pointing to the downloaded APK in the cache directory.
     */
    private void installApk(File apkFile) {
        try {
            if (!verifyApkSigningCertificate(apkFile)) {
                apkFile.delete();
                clearCachedApk();
                notifyWebUpdateError("package-verification");
                return;
            }
            PackageManager pm = mActivity.getPackageManager();
            PackageInfo installedInfo = pm.getPackageInfo(mActivity.getPackageName(), 0);
            PackageInfo archiveInfo = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
            if (archiveInfo == null) {
                notifyWebUpdateError("package-verification");
                return;
            }
            long installedCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? installedInfo.getLongVersionCode() : installedInfo.versionCode;
            long archiveCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? archiveInfo.getLongVersionCode() : archiveInfo.versionCode;
            if (archiveCode < installedCode) {
                notifyWebUpdateError("downgrade");
                return;
            }
            notifyWebUpdateStatus("installing");

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!mActivity.getPackageManager().canRequestPackageInstalls()) {
                    Log.d(TAG, "Requesting install unknown apps permission...");
                    Intent settingsIntent = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                    settingsIntent.setData(Uri.parse("package:" + mActivity.getPackageName()));
                    mActivity.startActivity(settingsIntent);
                    notifyWebUpdateStatus("permission_required");
                    return;
                }
            }

            Uri apkUri = FileProvider.getUriForFile(mActivity,
                    mActivity.getPackageName() + ".fileprovider", apkFile);

            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            mActivity.startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "Error starting installation", e);
            notifyWebUpdateError("install");
        }
    }

    /**
     * Checks if the device currently has an active network connection (Wi-Fi or Cellular).
     * 
     * @return true if a network connection is available, false otherwise.
     */
    private boolean isNetworkAvailable() {
        ConnectivityManager connectivityManager = (ConnectivityManager) mActivity
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivityManager == null) {
            return false;
        }
        NetworkInfo activeNetworkInfo = connectivityManager.getActiveNetworkInfo();
        return activeNetworkInfo != null && activeNetworkInfo.isConnected();
    }

    /**
     * Closes/exits the Android application by finishing the main activity on the UI thread.
     * Accessible to JavaScript running in the WebView via the AndroidUpdate interface.
     */
    @JavascriptInterface
    public void exitApp() {
        Log.d(TAG, "exitApp: exiting application");
        mActivity.runOnUiThread(() -> {
            if (!mActivity.isFinishing() && !mActivity.isDestroyed()) {
                mActivity.finish();
            }
        });
    }

    /**
     * Shuts down the background executor service.
     * Should be called when the activity is destroyed to prevent memory leaks.
     */
    public void shutdown() {
        mExecutor.shutdown();
    }

    /**
     * Evaluates JavaScript safely on the UI thread only if the Activity and WebView are still active.
     *
     * @param script JavaScript expression to execute in the WebView.
     */
    private void runJsOnUiThread(String script) {
        mActivity.runOnUiThread(() -> {
            if (!mActivity.isFinishing() && !mActivity.isDestroyed() && mWebView != null) {
                mWebView.evaluateJavascript(script, null);
            }
        });
    }

    /**
     * Sends the exact release notes and selected APK URL to the shared update screen.
     * Escapes all remote strings as safe JavaScript literals before evaluating.
     *
     * @param version The version string of the new update.
     * @param release The matching GitHub release metadata.
     * @param downloadUrl The validated APK URL selected for this device.
     */
    private void notifyWebFoundUpdate(String version, JSONObject release, String downloadUrl) {
        final String jsVersion = escapeJsString(version);
        final String jsRelease = "{tag_name:" + jsVersion
                + ",name:" + escapeJsString(release.optString("name", version))
                + ",body:" + escapeJsString(release.optString("body", "")) + "}";
        runJsOnUiThread("if(typeof onUpdateFound === 'function') onUpdateFound("
                + jsVersion + "," + jsRelease + "," + escapeJsString(downloadUrl) + ");");
    }

    /**
     * Sends a JavaScript callback to the WebView notifying that no new updates were found.
     */
    private void notifyWebNoUpdateFound() {
        runJsOnUiThread("if(typeof onNoUpdateFound === 'function') onNoUpdateFound();");
    }

    /**
     * Sends a JavaScript callback to the WebView to update the UI on the current stage of the update process.
     * Escapes the status key as a safe JS literal before evaluating.
     *
     * @param statusKey A string representing the current status (e.g., "downloading", "installing").
     */
    private void notifyWebUpdateStatus(String statusKey) {
        final String jsStatus = escapeJsString(statusKey);
        runJsOnUiThread("if(typeof onUpdateStatus === 'function') onUpdateStatus(" + jsStatus + ");");
    }

    /**
     * Sends a JavaScript callback to the WebView notifying that an error occurred during the update process.
     */
    private void notifyWebUpdateError() {
        notifyWebUpdateError("network");
    }

    /** Reports an update failure category for localized feedback in the shared screen. */
    private void notifyWebUpdateError(String reason) {
        runJsOnUiThread("if(typeof onUpdateCheckError === 'function') onUpdateCheckError("
                + escapeJsString(reason) + ");");
    }
}
