package org.libretale.reader;

import android.content.SharedPreferences;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

final class SavedLogin {
    private static final String ALIAS = "bookharbor-login";
    private static final String COMPATIBLE_ALIAS = "bookharbor-login-aes128";
    private final SharedPreferences preferences;

    SavedLogin(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    static final class Account {
        final String address;
        final String name;
        final JSONObject data;

        Account(JSONObject data) {
            this.data = data;
            address = data.optString("address");
            name = data.optString("name");
        }

        String label() { return name + " · " + address; }
    }

    List<Account> accounts() {
        ArrayList<Account> accounts = new ArrayList<>();
        try {
            JSONArray saved = new JSONArray(preferences.getString("accounts", "[]"));
            for (int i = 0; i < saved.length(); i++) {
                JSONObject data = saved.optJSONObject(i);
                if (data != null) accounts.add(new Account(data));
            }
            if (preferences.contains("login_ciphertext") && accounts.stream().noneMatch(this::active)) {
                accounts.add(new Account(new JSONObject()
                        .put("address", preferences.getString("address", ""))
                        .put("name", preferences.getString("name", ""))
                        .put("login_key", preferences.getString("login_key", ALIAS))
                        .put("login_ciphertext", preferences.getString("login_ciphertext", ""))
                        .put("login_iv", preferences.getString("login_iv", ""))
                        .put("legacyPosition", !preferences.contains("accounts") || preferences.getBoolean("legacy_position", false))));
            }
        } catch (org.json.JSONException ignored) { }
        return accounts;
    }

    boolean active(Account account) {
        return account.address.equals(preferences.getString("address", ""))
                && account.name.equals(preferences.getString("name", ""));
    }

    String password() throws Exception {
        for (Account account : accounts()) if (active(account)) return password(account);
        return "";
    }

    String password(Account account) throws Exception {
        String encoded = account.data.optString("login_ciphertext");
        if (encoded.isEmpty()) return "";
        byte[] iv = Base64.decode(account.data.optString("login_iv"), Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(account.data.optString("login_key", ALIAS), false),
                new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(Base64.decode(encoded, Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    void save(String address, String login, String password) throws Exception {
        String alias = preferences.getString("login_key", ALIAS);
        Cipher cipher;
        try {
            cipher = encryptionCipher(alias);
        } catch (java.security.GeneralSecurityException | java.security.ProviderException error) {
            alias = COMPATIBLE_ALIAS;
            cipher = encryptionCipher(alias);
        }
        byte[] ciphertext = cipher.doFinal(password.getBytes(StandardCharsets.UTF_8));
        Cipher check = Cipher.getInstance("AES/GCM/NoPadding");
        check.init(Cipher.DECRYPT_MODE, key(alias, false), new GCMParameterSpec(128, cipher.getIV()));
        if (!password.equals(new String(check.doFinal(ciphertext), StandardCharsets.UTF_8))) {
            throw new java.io.IOException("Keystore verification failed");
        }
        JSONArray accounts = new JSONArray();
        boolean legacyPosition = false;
        for (Account account : accounts()) {
            if (address.equals(account.address) && login.equals(account.name)) {
                legacyPosition = account.data.optBoolean("legacyPosition");
            } else accounts.put(account.data);
        }
        Account account = new Account(new JSONObject().put("address", address).put("name", login)
                .put("login_key", alias)
                .put("login_ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .put("login_iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                .put("legacyPosition", legacyPosition));
        accounts.put(account.data);
        activate(account, preferences.edit().putString("accounts", accounts.toString()));
    }

    void activate(Account account) throws java.io.IOException {
        JSONArray saved = new JSONArray();
        for (Account item : accounts()) saved.put(item.data);
        activate(account, preferences.edit().putString("accounts", saved.toString()));
    }

    private void activate(Account account, SharedPreferences.Editor edit) throws java.io.IOException {
        if (!edit.putString("address", account.address).putString("name", account.name)
                .putString("login_key", account.data.optString("login_key"))
                .putString("login_ciphertext", account.data.optString("login_ciphertext"))
                .putString("login_iv", account.data.optString("login_iv"))
                .putBoolean("legacy_position", account.data.optBoolean("legacyPosition")).commit()) {
            throw new java.io.IOException("Could not persist login");
        }
    }

    private Cipher encryptionCipher(String alias) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(alias, true));
        return cipher;
    }

    void forget() {
        JSONArray saved = new JSONArray();
        for (Account account : accounts()) if (!active(account)) saved.put(account.data);
        preferences.edit().putString("accounts", saved.toString())
                .remove("address").remove("name").remove("legacy_position").remove("login_key")
                .remove("login_ciphertext").remove("login_iv").apply();
    }

    private SecretKey key(String alias, boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(alias, null);
        if (existing != null) return existing;
        if (!create) throw new IllegalStateException("Saved login key unavailable");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        KeyGenParameterSpec.Builder parameters = new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE);
        if (COMPATIBLE_ALIAS.equals(alias)) parameters.setKeySize(128);
        generator.init(parameters.build());
        return generator.generateKey();
    }
}
