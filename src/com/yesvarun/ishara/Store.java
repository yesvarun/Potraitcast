package com.yesvarun.ishara;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Settings, the encrypted API key, the private-apps list and today's usage. */
final class Store {
    static final String LITE = "gemini-3.5-flash-lite", SMART = "gemini-3.8-flash";
    private static final String ALIAS = "ishara_key";
    private final SharedPreferences p;

    Store(Context c) { p = c.getApplicationContext().getSharedPreferences("ishara", Context.MODE_PRIVATE); }

    String apiKey() {
        String v = p.getString("key", null);
        if (v == null) return "";
        try {
            byte[] all = Base64.decode(v, Base64.NO_WRAP);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, secret(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    boolean saveApiKey(String key) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, secret());
            byte[] iv = c.getIV(), ct = c.doFinal(key.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[12 + ct.length];
            System.arraycopy(iv, 0, all, 0, 12);
            System.arraycopy(ct, 0, all, 12, ct.length);
            p.edit().putString("key", Base64.encodeToString(all, Base64.NO_WRAP)).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    void removeApiKey() { p.edit().remove("key").apply(); }

    private static SecretKey secret() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey k = (SecretKey) ks.getKey(ALIAS, null);
        if (k != null) return k;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }

    String model() { return p.getString("model", LITE); }
    void model(String m) { p.edit().putString("model", m).apply(); }

    boolean speak() { return p.getBoolean("speak", true); }
    void speak(boolean b) { p.edit().putBoolean("speak", b).apply(); }

    boolean screenshots() { return p.getBoolean("shots", true); }
    void screenshots(boolean b) { p.edit().putBoolean("shots", b).apply(); }

    boolean bubble() { return p.getBoolean("bubble", true); }
    void bubble(boolean b) { p.edit().putBoolean("bubble", b).apply(); }

    int bubbleX(int d) { return p.getInt("bx", d); }
    int bubbleY(int d) { return p.getInt("by", d); }
    void bubbleAt(int x, int y) { p.edit().putInt("bx", x).putInt("by", y).apply(); }

    /** Private apps: the default rule, plus or minus what the person changed. */
    boolean isPrivate(String pkg, String label) {
        if (p.getStringSet("allow", new HashSet<>()).contains(pkg)) return false;
        return p.getStringSet("deny", new HashSet<>()).contains(pkg) || Guard.privateByDefault(pkg, label);
    }

    void setPrivate(String pkg, boolean on) {
        Set<String> allow = new HashSet<>(p.getStringSet("allow", new HashSet<>()));
        Set<String> deny = new HashSet<>(p.getStringSet("deny", new HashSet<>()));
        if (on) { allow.remove(pkg); deny.add(pkg); } else { deny.remove(pkg); allow.add(pkg); }
        p.edit().putStringSet("allow", allow).putStringSet("deny", deny).apply();
    }

    private static String today() { return new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date()); }

    synchronized void addUsage(int in, int out) {
        boolean same = today().equals(p.getString("day", ""));
        p.edit().putString("day", today())
                .putInt("req", (same ? p.getInt("req", 0) : 0) + 1)
                .putInt("in", (same ? p.getInt("in", 0) : 0) + in)
                .putInt("out", (same ? p.getInt("out", 0) : 0) + out).apply();
    }

    /** {requests, tokens in, tokens out} for today. */
    int[] usage() {
        if (!today().equals(p.getString("day", ""))) return new int[3];
        return new int[]{p.getInt("req", 0), p.getInt("in", 0), p.getInt("out", 0)};
    }

    /** Test builds can point at a local mock server. The release build always talks to Google. */
    String baseUrl() {
        return BuildConfig.DEBUG ? p.getString("url", Gemini.GOOGLE) : Gemini.GOOGLE;
    }
    void debugUrl(String u) { if (BuildConfig.DEBUG) p.edit().putString("url", u).commit(); }
}
