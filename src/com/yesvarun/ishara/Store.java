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
    static final String FREE = "gemini-4-live", BEST = "gemini-live-1";
    private static final String ALIAS = "ishara_key";
    private final SharedPreferences p;

    Store(Context c) { p = c.getApplicationContext().getSharedPreferences("ishara", Context.MODE_PRIVATE); }

    String apiKey() { return unlock("key"); }
    private String unlock(String name) {
        String v = p.getString(name, null);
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

    boolean saveApiKey(String key) { return lock("key", key); }
    /** The free keys of the other writers, kept in the same way. */
    String writerKey(String id) { return unlock(id + "_key"); }
    boolean writerKey(String id, String key) { if (key.isEmpty()) { p.edit().remove(id + "_key").apply(); return true; } return lock(id + "_key", key); }

    private boolean lock(String name, String key) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, secret());
            byte[] iv = c.getIV(), ct = c.doFinal(key.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[12 + ct.length];
            System.arraycopy(iv, 0, all, 0, 12);
            System.arraycopy(ct, 0, all, 12, ct.length);
            p.edit().putString(name, Base64.encodeToString(all, Base64.NO_WRAP)).apply();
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

    String model() { return p.getString("live_model", FREE); }
    void model(String m) { p.edit().putString("live_model", m).apply(); }

    /** Lets the model reason in the background. Better at long jobs, a little slower. */
    boolean deep() { return p.getBoolean("deep", false); }
    void deep(boolean b) { p.edit().putBoolean("deep", b).apply(); }

    /** Money is always asked about. This adds sending, posting, calling and deleting. */
    boolean askMore() { return p.getBoolean("ask_more", false); }
    void askMore(boolean b) { p.edit().putBoolean("ask_more", b).apply(); }

    boolean video() { return p.getBoolean("video", true); }
    void video(boolean b) { p.edit().putBoolean("video", b).apply(); }

    /** A key with billing: Google Search inside Gemini, sharper video and a longer memory. Free keys are refused for these. */
    boolean paid() { return p.getBoolean("paid", false); }
    void paid(boolean b) { p.edit().putBoolean("paid", b).apply(); }

    /** Google's last refusal, word for word, so the real reason can be read in the app. */
    void problem(String s) { p.edit().putString("problem", new SimpleDateFormat("d MMM, HH:mm", Locale.ENGLISH).format(new Date()) + "\n" + s).apply(); }
    String problem() { return p.getString("problem", ""); }
    void clearProblem() { p.edit().remove("problem").apply(); }

    /** The end of the saved key, to see which one is in use. */
    String keyTail() { String k = apiKey(); return k.length() < 12 ? "" : "…" + k.substring(k.length() - 4); }

    /** How easily the owner can talk over Ishara: 0 easy, 1 normal, 2 hard. */
    /** Keep the microphone open while Ishara talks on a loudspeaker. Off, because it then answers its own voice. */
    boolean overSpeaker() { return p.getBoolean("over_speaker", false); }
    void overSpeaker(boolean b) { p.edit().putBoolean("over_speaker", b).apply(); }

    int cutIn() { return p.getInt("cut_in", 1); }
    void cutIn(int v) { p.edit().putInt("cut_in", v).apply(); }
    double ease() { return new double[]{0.68, 0.85, 1.15}[Math.max(0, Math.min(2, cutIn()))]; }

    boolean quietOthers() { return p.getBoolean("quiet_others", true); }
    void quietOthers(boolean b) { p.edit().putBoolean("quiet_others", b).apply(); }

    /** 0 off, 1 small, 2 large. */
    int captionSize() { return p.getInt("caption_size", p.getBoolean("captions", true) ? 1 : 0); }
    void captionSize(int v) { p.edit().putInt("caption_size", v).apply(); }

    /** 0 follows the owner, 1 Punjabi, 2 Hindi, 3 English. */
    int language() { return Math.max(0, Math.min(3, p.getInt("language", 0))); }
    void language(int v) { p.edit().putInt("language", v).apply(); }

    /** Where the voice plays: see Mouth.AUTO and the others. */
    int voiceOut() { return Math.max(0, Math.min(3, p.getInt("voice_out", 0))); }
    void voiceOut(int v) { p.edit().putInt("voice_out", v).apply(); }

    /** What to do with a helper app when a TV is connected: Tv.ASK, ALWAYS or NEVER. */
    int tvMode(String pkg) { return p.getInt("tv_" + pkg, Tv.ASK); }
    void tvMode(String pkg, int mode) { p.edit().putInt("tv_" + pkg, mode).apply(); }

    /** Talking on the earphones while songs and videos play on the TV. */
    boolean split() { return p.getBoolean("split", true); }
    void split(boolean b) { p.edit().putBoolean("split", b).apply(); }

    /** How Aladin writes, how a finished order sounds, and whether he goes deep. */
    int tone() { return p.getInt("tone", 0); }
    void tone(int i) { p.edit().putInt("tone", i).apply(); }
    int sound() { return p.getInt("sound", 0); }
    void sound(int i) { p.edit().putInt("sound", i).apply(); }
    boolean deepWork() { return p.getBoolean("deep_work", true); }
    /** 0 quick, 1 deep, 2 a whole book. */
    int depth() { return p.getInt("depth", deepWork() ? 1 : 0); }
    void depth(int i) { p.edit().putInt("depth", i).apply(); }

    /** Sites where the owner signed in himself. Only their names are kept here. */
    Set<String> signedIn() { return new java.util.TreeSet<>(p.getStringSet("signed_in", new HashSet<>())); }
    void signedIn(String site) { Set<String> s = signedIn(); s.add(site); p.edit().putStringSet("signed_in", s).apply(); }
    void signedOut() { p.edit().remove("signed_in").apply(); }

    /** "Hello Ishara": 0 not asked yet, 1 yes, 2 no. */
    int wake() { return p.getInt("wake", 0); }
    void wake(int v) { p.edit().putInt("wake", v).apply(); }

    /** Switched fully off by voice, until the blue button is tapped. */
    boolean asleep() { return p.getBoolean("asleep", false); }
    void asleep(boolean b) { p.edit().putBoolean("asleep", b).apply(); }

    boolean earphoneMic() { return p.getBoolean("ear_mic", false); }
    void earphoneMic(boolean b) { p.edit().putBoolean("ear_mic", b).apply(); }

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
                .putInt("sec", same ? p.getInt("sec", 0) : 0)
                .putInt("in", (same ? p.getInt("in", 0) : 0) + in)
                .putInt("out", (same ? p.getInt("out", 0) : 0) + out).apply();
    }

    synchronized void addTime(int seconds) {
        addUsage(0, 0);
        p.edit().putInt("sec", p.getInt("sec", 0) + seconds).apply();
    }

    /** {seconds live, tokens in, tokens out} for today. */
    int[] usage() {
        if (!today().equals(p.getString("day", ""))) return new int[3];
        return new int[]{p.getInt("sec", 0), p.getInt("in", 0), p.getInt("out", 0)};
    }

    /** Test builds can point at a local mock server. The release build always talks to Google. */
    String baseUrl() {
        return BuildConfig.DEBUG ? p.getString("url", Gemini.GOOGLE) : Gemini.GOOGLE;
    }
    /** Where single questions go. The tests answer them on the next port. */
    String askUrl() { return baseUrl().replace(":8080", ":8081"); }
    void debugUrl(String u) { if (BuildConfig.DEBUG) p.edit().putString("url", u).commit(); }
}
