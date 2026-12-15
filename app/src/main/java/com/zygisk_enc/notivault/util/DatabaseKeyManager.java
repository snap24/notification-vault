package com.zygisk_enc.notivault.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import com.zygisk_enc.notivault.database.AppDatabase;
import java.io.File;
import java.security.KeyStore;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Manages the 256-bit passphrase for SQLCipher whole-database encryption.
 * The raw passphrase is generated once on-device, encrypted using an AES-256 key
 * inside the hardware AndroidKeyStore (TEE / StrongBox), and stored in private app preferences.
 */
public class DatabaseKeyManager {

    private static final String KEY_ALIAS = "NotiVaultDatabaseMasterKey";
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_LENGTH = 128;
    private static final int PASSPHRASE_LENGTH_BYTES = 32; // 256 bits

    private static final String PREFS_NAME = "notivault_secure_keystore_prefs";
    private static final String PREF_KEY_ENCRYPTED_PASSPHRASE = "encrypted_db_passphrase";
    private static final String PREF_KEY_IV = "encrypted_db_iv";

    private static volatile SecretKey cachedMasterKey = null;

    private static synchronized SecretKey getMasterKey() throws Exception {
        if (cachedMasterKey != null) {
            return cachedMasterKey;
        }
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER);
        keyStore.load(null);
        if (!keyStore.containsAlias(KEY_ALIAS)) {
            KeyGenerator keyGenerator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
            KeyGenParameterSpec.Builder builder = new KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256);
            keyGenerator.init(builder.build());
            cachedMasterKey = keyGenerator.generateKey();
        } else {
            cachedMasterKey = (SecretKey) keyStore.getKey(KEY_ALIAS, null);
        }
        return cachedMasterKey;
    }

    /**
     * Retrieves or creates the 256-bit SQLCipher passphrase.
     * Decrypted in memory and returned as a byte array.
     */
    public static synchronized byte[] getDatabasePassphrase(Context context) {
        if (context == null) return null;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String encPassphraseB64 = prefs.getString(PREF_KEY_ENCRYPTED_PASSPHRASE, null);
        String ivB64 = prefs.getString(PREF_KEY_IV, null);

        if (encPassphraseB64 != null || ivB64 != null) {
            if (encPassphraseB64 == null || ivB64 == null) {
                if (!hasDatabaseFilesOnDisk(context)) {
                    clearStoredKeyMetadata(prefs);
                } else {
                    throw new IllegalStateException("Corrupted database key metadata in preferences; refusing to overwrite.");
                }
            } else {
                try {
                    byte[] iv = Base64.decode(ivB64, Base64.NO_WRAP);
                    byte[] encryptedBytes = Base64.decode(encPassphraseB64, Base64.NO_WRAP);

                    SecretKey masterKey = getMasterKey();
                    if (masterKey == null) {
                        throw new IllegalStateException("AndroidKeyStore master key returned null for existing passphrase.");
                    }
                    Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                    GCMParameterSpec spec = new GCMParameterSpec(GCM_TAG_LENGTH, iv);
                    cipher.init(Cipher.DECRYPT_MODE, masterKey, spec);

                    return cipher.doFinal(encryptedBytes);
                } catch (Exception e) {
                    cachedMasterKey = null;
                    if (!hasDatabaseFilesOnDisk(context)) {
                        // Orphaned keystore prefs restored on a fresh install with no DB file yet:
                        // safe to discard stale metadata and generate a new passphrase.
                        clearStoredKeyMetadata(prefs);
                    } else {
                        throw new IllegalStateException("Failed to unwrap stored database passphrase; refusing to overwrite existing key.", e);
                    }
                }
            }
        }

        // First-time initialization: generate a new 256-bit passphrase and persist it atomically
        byte[] rawPassphrase = new byte[PASSPHRASE_LENGTH_BYTES];
        new SecureRandom().nextBytes(rawPassphrase);

        try {
            SecretKey masterKey = getMasterKey();
            if (masterKey == null) {
                throw new IllegalStateException("AndroidKeyStore returned null master key.");
            }
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, masterKey);
            byte[] iv = cipher.getIV();
            byte[] encryptedBytes = cipher.doFinal(rawPassphrase);

            boolean saved = prefs.edit()
                    .putString(PREF_KEY_ENCRYPTED_PASSPHRASE, Base64.encodeToString(encryptedBytes, Base64.NO_WRAP))
                    .putString(PREF_KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                    .commit();
            if (!saved) {
                throw new IllegalStateException("Failed to commit newly generated database passphrase.");
            }

            return rawPassphrase;
        } catch (RuntimeException e) {
            cachedMasterKey = null;
            throw e;
        } catch (Exception e) {
            cachedMasterKey = null;
            throw new IllegalStateException("Failed to wrap and store new database passphrase.", e);
        }
    }

    public static synchronized boolean saveNewPassphrase(Context context, byte[] newPassphrase) {
        if (context == null || newPassphrase == null) return false;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            SecretKey masterKey = getMasterKey();
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, masterKey);
            byte[] iv = cipher.getIV();
            byte[] encryptedBytes = cipher.doFinal(newPassphrase);

            prefs.edit()
                    .putString(PREF_KEY_ENCRYPTED_PASSPHRASE, Base64.encodeToString(encryptedBytes, Base64.NO_WRAP))
                    .putString(PREF_KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                    .apply();
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    private static boolean hasDatabaseFilesOnDisk(Context context) {
        if (context == null) return false;
        Context appCtx = context.getApplicationContext();
        if (appCtx == null) appCtx = context;
        return hasNonEmptyDatabaseFile(
                appCtx.getDatabasePath(AppDatabase.DATABASE_NAME),
                appCtx.getDatabasePath("notivault_database")
        );
    }

    static boolean hasNonEmptyDatabaseFile(File... files) {
        if (files == null) return false;
        for (File file : files) {
            if (file != null && file.exists() && file.length() > 0L) {
                return true;
            }
        }
        return false;
    }

    private static void clearStoredKeyMetadata(SharedPreferences prefs) {
        prefs.edit()
                .remove(PREF_KEY_ENCRYPTED_PASSPHRASE)
                .remove(PREF_KEY_IV)
                .commit();
    }

    public static String getMasterKeyAlias() {
        return KEY_ALIAS;
    }

    public static String getKeyStoreProvider() {
        return KEYSTORE_PROVIDER;
    }
}
