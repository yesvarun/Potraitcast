package com.yesvarun.ishara;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What the helpers may do on a site where the owner is signed in: look and search, nothing else.
 * Plain Java with no Android classes, so it can be tested anywhere.
 */
final class Sites {
    private Sites() {}

    /** Sites most people here use. The owner can add any other. */
    static final String[][] KNOWN = {{"Amazon", "amazon.in"}, {"Flipkart", "flipkart.com"}, {"Blinkit", "blinkit.com"}, {"BigBasket", "bigbasket.com"}, {"Zepto", "zepto.com"},
            {"Swiggy", "swiggy.com"}, {"Zomato", "zomato.com"}, {"MakeMyTrip", "makemytrip.com"}};

    static String host(String url) {
        try { String h = new URI(url.trim().replaceAll("[?#].*", "").replace(" ", "%20")).getHost(); return h == null ? "" : h.toLowerCase(Locale.ROOT); } catch (Exception e) { return ""; }
    }

    /** www.amazon.in and m.amazon.in are both amazon.in. */
    static String base(String url) {
        String h = host(url.matches("(?i)https?://.*") ? url : "https://" + url);
        if (h.isEmpty() || h.matches("[\\d.]+")) return h;
        String[] p = h.split("\\.");
        int n = p.length >= 3 && p[p.length - 1].length() == 2 && p[p.length - 2].matches("co|com|org|net|gov|nic|ac|edu|gen|ind") ? 3 : 2;
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, p.length - n); i < p.length; i++) b.append(b.length() == 0 ? "" : ".").append(p[i]);
        return b.toString();
    }

    private static final Pattern MONEY = Pattern.compile("(bank|(^|[.-]|online)sbi([.-]|$)|hdfc|icici|kotak|axis(bank|direct)|paytm|phonepe|(^|[.-])upi|npci|paypal|razorpay|billdesk|payu|zerodha|groww|upstox|wallet|cred\\.club"
            + "|incometax|uidai|digilocker|epfindia|(^|\\.)gov\\.in$|(^|\\.)nic\\.in$|1password|lastpass|bitwarden|passwords\\.google)");
    /** Money, identity and passwords stay outside Ishara altogether. */
    static boolean money(String url) { return MONEY.matcher(host(url)).find(); }

    /** Google does not let people sign in inside other apps, and Ishara respects that. */
    static boolean google(String url) { return host(url).matches("accounts\\.(google|youtube)\\..*"); }

    private static final Pattern CLOSED = Pattern.compile("(?i)(^|[/?&=_.;+-])(my-?)?(accounts?|profile|orders?|order-?(history|details)|purchases|address(es)?|addressbook|messages?|inbox|direct|chats?|mail|notifications?|settings|preferences|security|privacy|"
            + "password|wallet|payments?|pay|checkout|cart|basket|buy|bookings?|trips|subscriptions?|subscribe|unsubscribe|invoices?|statements?|wish-?list|add-?to-?(cart|bag|list|wishlist)|add|remove|delete|cancel|return|returns|"
            + "sign-?out|log-?out|sign-?in|log-?in|register|edit|update|save|confirm|follow|like|vote|css|your-account|youraccount|yourstore)(?=$|[/?&=_.;+-])");
    /** The owner's own pages, and addresses that change something. */
    static boolean closed(String url) {
        String h = host(url), rest = url.replaceFirst("(?i)^https?://[^/?#]*", "");
        if (money(url) || h.matches("(mail|accounts?|account|inbox|messages?|web|my|secure|pay|payments?|checkout|cart)\\..*")) return true;
        String path = rest.replaceAll("[?#].*", ""), q = rest.contains("?") ? rest.substring(rest.indexOf('?') + 1) : "";
        try { path = java.net.URLDecoder.decode(path, "UTF-8"); } catch (Exception e) { return true; }
        if (CLOSED.matcher(path).find()) return true;
        // Of the part after the question mark only the names and "do this" values count, not what is being searched for.
        for (String kv : q.split("[&;]")) {
            String k = kv.replaceAll("=.*", ""), v = kv.contains("=") ? kv.substring(kv.indexOf('=') + 1) : "";
            if (k.matches("(?i)(action|act|do|cmd|command|op|operation|method|task|event|redirect|return_?to|next)") && CLOSED.matcher(v).find()) return true;
            if (k.matches("(?i).*(add|remove|delete|logout|signout|unsubscribe).*")) return true;
        }
        return false;
    }

    private static final Pattern LOOK = Pattern.compile("(?iu)^(show|see|view|load|read|more|less|next|prev(ious)?|filters?|sort( by)?|details|all|expand|close|back|menu|search|apply|size|colou?r|specifications?|reviews?|ratings?|description|offers|compare|ok|go|page \\d+|\\d{1,3})\\b.{0,40}$");
    private static final Pattern CHANGE = Pattern.compile("(?iu)\\b(add|buy|cart|bag|order|orders|save|wish|wishlist|like|follow|subscribe|review this|write|rate|report|message|chat|book|cancel|return|account|profile|address|log|sign|join|start|activate|redeem|claim|apply coupon|notify)\\b");
    /** A button that only shows something. Everything unknown counts as a change. */
    static boolean onlyShows(String label) { String l = label.replaceFirst("^\\[(box|list)] ", "").trim(); return LOOK.matcher(l).find() && !CHANGE.matcher(l).find(); }
    static boolean searchBox(String label, String kind) { return (label + " " + kind).matches("(?is).*(search|\\bq\\b|query|keyword|find|खोज|ਖੋਜ).*"); }
}
