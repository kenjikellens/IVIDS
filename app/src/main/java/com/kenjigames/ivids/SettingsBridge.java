package com.kenjigames.ivids;

import android.app.UiModeManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.SharedPreferences;
import android.util.Log;
import android.util.Base64;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.webkit.JavascriptInterface;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;
import java.util.Map;

/**
 * SettingsBridge is a Native-to-JavaScript bridge class that exposes Android SharedPreferences
 * to the WebView. This allows web applications to store preferences securely and persistently
 * in a way that survives application updates.
 */
public class SettingsBridge {
    private static final String TAG = "SettingsBridge";
    private static final String PREFS_NAME = "ivids_settings";
    private static final String KEY_ALIAS = "ivids_settings_aes";
    private static final String ENCRYPTED_PREFIX = "ivids-gcm-v1:";
    private final Context mContext;
    private final SharedPreferences mPrefs;
    private SecretKey cachedKey;

    /**
     * Constructs a SettingsBridge instance.
     *
     * @param context The application context used to obtain SharedPreferences.
     */
    public SettingsBridge(Context context) {
        this.mContext = context.getApplicationContext();
        this.mPrefs = this.mContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Retrieves a stored string value from SharedPreferences for a given key.
     *
     * @param key The key associated with the preference.
     * @return The retrieved string value, or null if the key does not exist.
     */
    @JavascriptInterface
    public String getString(String key) {
        if (isSyncJournalKey(key)) return null;
        try {
            String stored = mPrefs.getString(key, null);
            if (stored == null || Build.VERSION.SDK_INT < 23) return stored;
            if (stored.startsWith(ENCRYPTED_PREFIX)) return decodePreference(stored);
            // Migrate old plaintext values only after a successful encrypted write.
            setString(key, stored);
            return stored;
        } catch (Exception e) {
            Log.e(TAG, "Error reading from SharedPreferences for key: " + key, e);
            return null;
        }
    }

    /**
     * Stores a string value in SharedPreferences for a given key.
     *
     * @param key   The key to associate the preference with.
     * @param value The string value to store.
     */
    @JavascriptInterface
    public boolean setString(String key, String value) {
        if (isSyncJournalKey(key)) return false;
        try {
            String stored = Build.VERSION.SDK_INT >= 23 ? encodePreference(value) : value;
            return mPrefs.edit().putString(key, stored).commit();
        } catch (Exception e) {
            Log.e(TAG, "Error writing to SharedPreferences for key: " + key, e);
            return false;
        }
    }

    /** Retrieves or generates the device-bound AES key on Android 6 and later. */
    @androidx.annotation.RequiresApi(23)
    private synchronized SecretKey storageKey() throws Exception {
        if (cachedKey != null) return cachedKey;
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY_ALIAS)) {
            cachedKey = (SecretKey) store.getKey(KEY_ALIAS, null);
            return cachedKey;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        cachedKey = generator.generateKey();
        return cachedKey;
    }

    /** Encrypts a preference using a new AES-GCM nonce for every write. */
    @androidx.annotation.RequiresApi(23)
    private String encodePreference(String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, storageKey());
        String iv = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP);
        String data = Base64.encodeToString(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        return ENCRYPTED_PREFIX + iv + ":" + data;
    }

    /** Decrypts and authenticates a stored encrypted preference. */
    @androidx.annotation.RequiresApi(23)
    private String decodePreference(String stored) throws Exception {
        String[] parts = stored.substring(ENCRYPTED_PREFIX.length()).split(":", 2);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, storageKey(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    private boolean isSyncJournalKey(String key) {
        return key != null && key.startsWith("ivids-library-sync-v");
    }

    /** Android's JavaScriptInterface does not attest the calling frame or a server session.
     * Keep protected journal access unavailable until an owner-bound trusted bridge exists. */
    @JavascriptInterface
    public String readProtectedSyncJournal(String owner) {
        return "{\"status\":\"unavailable\"}";
    }

    @JavascriptInterface
    public boolean writeProtectedSyncJournal(String owner, String value) {
        return false;
    }

    /**
     * Removes a stored preference from SharedPreferences for a given key.
     *
     * @param key The key of the preference to remove.
     */
    @JavascriptInterface
    public void remove(String key) {
        if (isSyncJournalKey(key)) return;
        try {
            mPrefs.edit().remove(key).apply();
        } catch (Exception e) {
            Log.e(TAG, "Error removing from SharedPreferences for key: " + key, e);
        }
    }

    /**
     * Retrieves all stored preferences as a JSON string representation.
     *
     * @return A JSON formatted string containing all preference key-value pairs.
     */
    @JavascriptInterface
    public String getAll() {
        try {
            Map<String, ?> allEntries = mPrefs.getAll();
            JSONObject jsonObject = new JSONObject();
            for (Map.Entry<String, ?> entry : allEntries.entrySet()) {
                if (isSyncJournalKey(entry.getKey())) continue;
                jsonObject.put(entry.getKey(), getString(entry.getKey()));
            }
            return jsonObject.toString();
        } catch (Exception e) {
            Log.e(TAG, "Error retrieving all entries from SharedPreferences", e);
            return "{}";
        }
    }

    /**
     * Checks if the device is running Android TV or Leanback mode.
     * Queries UiModeManager and PackageManager for TV system features.
     *
     * @return true if the active device is an Android TV / Google TV device.
     */
    @JavascriptInterface
    public boolean isTV() {
        try {
            UiModeManager uiModeManager = (UiModeManager) mContext.getSystemService(Context.UI_MODE_SERVICE);
            if (uiModeManager != null && uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) {
                return true;
            }
            PackageManager pm = mContext.getPackageManager();
            return pm != null && (pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                    || pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION));
        } catch (Exception e) {
            Log.e(TAG, "Error querying TV device mode", e);
            return false;
        }
    }
}
