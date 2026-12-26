package com.yesvarun.ishara;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Safety rules that run on the phone and do not depend on what the AI says.
 * Plain Java with no Android classes, so it can be tested anywhere.
 */
final class Guard {
    private Guard() {}

    /** Words on a button that mean "ask Varun first". */
    private static final Set<String> RISKY = new HashSet<>(Arrays.asList(
            // sending and publishing
            "send", "resend", "post", "publish", "tweet", "share", "submit", "upload", "broadcast",
            // money and commitments
            "pay", "payment", "buy", "purchase", "order", "checkout", "transfer", "donate", "recharge", "subscribe",
            "book", "bid", "invest", "withdraw", "redeem", "rent", "renew",
            // destroying things
            "delete", "remove", "erase", "clear", "reset", "uninstall", "format", "discard", "trash", "wipe", "unsend",
            "deactivate", "disable", "block",
            // calls and consent
            "call", "dial", "confirm", "agree", "accept", "allow", "authorize", "authorise", "approve", "install",
            "logout", "signout", "sign", "continue_to_pay",
            // Hindi
            "भेजें", "भेजो", "भेजिए", "भुगतान", "खरीदें", "ख़रीदें", "ऑर्डर", "हटाएं", "हटाएँ", "मिटाएं", "मिटाएँ",
            "डिलीट", "पोस्ट", "शेयर", "कॉल", "पुष्टि", "स्वीकार", "सहमत", "अनुमति", "जमा",
            // Punjabi
            "ਭੇਜੋ", "ਭੁਗਤਾਨ", "ਖਰੀਦੋ", "ਖ਼ਰੀਦੋ", "ਆਰਡਰ", "ਹਟਾਓ", "ਮਿਟਾਓ", "ਡਿਲੀਟ", "ਪੋਸਟ", "ਸ਼ੇਅਰ", "ਕਾਲ",
            "ਪੁਸ਼ਟੀ", "ਸਵੀਕਾਰ", "ਸਹਿਮਤ", "ਆਗਿਆ", "ਜਮ੍ਹਾਂ"));

    /** Resource-name parts such as com.whatsapp:id/send. A shorter list, because ids are noisy. */
    private static final Set<String> RISKY_ID = new HashSet<>(Arrays.asList(
            "send", "pay", "buy", "checkout", "delete", "remove", "submit", "publish", "post", "call", "uninstall",
            "purchase", "order", "confirm"));

    private static final Pattern PRIVATE_FIELD = Pattern.compile(
            "(?iu)(password|passcode|\\bpin\\b|\\botp\\b|\\bcvv\\b|\\bcvc\\b|card number|security code|"
            + "verification code|one[- ]time|aadhaar|\\bpan\\b number|account number|net ?banking|पासवर्ड|ਪਾਸਵਰਡ|पिन|ਪਿੰਨ)");

    /** Apps Ishara never reads or touches unless the person removes them from the list. */
    static final Set<String> PRIVATE_APPS = new HashSet<>(Arrays.asList(
            "com.google.android.apps.nbu.paisa.user", "com.phonepe.app", "net.one97.paytm", "in.org.npci.upiapp",
            "com.dreamplug.androidapp", "com.mobikwik_new", "com.freecharge.android", "com.samsung.android.spay",
            "com.samsung.android.spaymini", "com.google.android.apps.walletnfcrel", "com.sbi.lotusintouch",
            "com.sbi.SBIFreedomPlus", "com.sbi.upi", "com.csam.icici.bank.imobile", "com.snapwork.hdfc",
            "com.axis.mobile", "com.msf.kbank.mobile", "com.Version1", "com.bankofbaroda.mconnect",
            "com.canarabank.mobility", "com.paypal.android.p2pmobile", "com.zerodha.kite3", "com.nextbillion.groww",
            "com.google.android.apps.authenticator2", "com.azure.authenticator", "com.authy.authy",
            "com.samsung.android.samsungpass", "com.x8bit.bitwarden", "com.lastpass.lpandroid",
            "com.onepassword.android", "com.digilocker.android", "in.gov.uidai.mAadhaarPlus"));

    /** System screens that decide permissions and installs. These are always the person's own call. */
    private static final Set<String> SYSTEM_GATES = new HashSet<>(Arrays.asList(
            "com.google.android.permissioncontroller", "com.android.permissioncontroller",
            "com.google.android.packageinstaller", "com.android.packageinstaller",
            "com.samsung.android.packageinstaller"));

    private static final Pattern MONEY_NAME = Pattern.compile(
            "(?iu)(\\bbank\\b|banking|\\bupi\\b|wallet|\\bpay\\b|\\bmoney\\b|credit card|authenticator|password|बैंक|ਬੈਂਕ)");

    static boolean isSystemGate(String pkg) { return SYSTEM_GATES.contains(pkg); }

    /** Default choice for an app: known list, or a name that sounds like money or passwords. */
    static boolean privateByDefault(String pkg, String label) {
        if (PRIVATE_APPS.contains(pkg)) return true;
        String p = pkg.toLowerCase(Locale.ROOT);
        if (p.contains("bank") || p.contains(".upi") || p.contains("wallet") || p.contains("authenticator")) return true;
        return label != null && MONEY_NAME.matcher(label).find();
    }

    static boolean isPrivateField(String... labels) {
        for (String s : labels) if (s != null && PRIVATE_FIELD.matcher(s.replace('_', ' ')).find()) return true;
        return false;
    }

    /** True when tapping something with this label must be confirmed by the person. */
    static boolean riskyLabel(String label) {
        if (label == null) return false;
        String[] w = words(label);
        if (w.length == 0) return false;
        if (RISKY.contains(w[0])) return true;              // "Send ₹500 to ..." at any length
        if (w.length > 6) return false;                     // long text is content, not a button
        for (String s : w) if (RISKY.contains(s)) return true;
        return w.length >= 2 && (pair(w, "log", "out") || pair(w, "place", "order") || pair(w, "go", "live"));
    }

    static boolean riskyId(String id) {
        if (id == null) return false;
        int slash = id.indexOf('/');
        String name = id.substring(slash + 1).replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
        for (String s : name.split("[^a-z]+")) if (RISKY_ID.contains(s)) return true;
        return false;
    }

    /** Pressing Enter is harmless in a search box, and may send a message anywhere else. */
    static boolean isSearchField(String... labels) {
        for (String s : labels) {
            if (s == null) continue;
            String l = s.toLowerCase(Locale.ROOT);
            if (l.contains("search") || l.contains("url") || l.contains("web address") || l.contains("खोज") || l.contains("ਖੋਜ"))
                return true;
        }
        return false;
    }

    private static boolean pair(String[] w, String a, String b) {
        for (int i = 0; i + 1 < w.length; i++) if (w[i].equals(a) && w[i + 1].equals(b)) return true;
        return false;
    }

    private static String[] words(String s) {
        // \p{M} keeps Gurmukhi and Devanagari vowel signs attached to their letters.
        String t = s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim();
        return t.isEmpty() ? new String[0] : t.split(" ");
    }
}
