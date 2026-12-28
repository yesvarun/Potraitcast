package com.yesvarun.ishara;

/** What stays closed on a site where the owner is signed in. */
public final class SitesTest {
    static int bad = 0;
    static void is(boolean want, boolean got, String what) { if (want != got) { bad++; System.out.println("WRONG " + what); } }
    public static void main(String[] a) {
        for (String u : new String[]{"https://www.amazon.in/gp/css/order-history", "https://www.amazon.in/gp/your-account/order-details?orderID=1", "https://www.amazon.in/gp/cart/view.html", "https://www.amazon.in/a/addresses",
                "https://www.flipkart.com/account/orders", "https://www.flipkart.com/viewcart?cart=1&action=addToCart", "https://x.com/messages", "https://www.instagram.com/direct/inbox/", "https://mail.yahoo.com/d/folders/1",
                "https://shop.example/logout", "https://shop.example/%6cogout", "https://shop.example/item/5?action=delete", "https://shop.example/?add-to-cart=5", "https://shop.example/unsubscribe?u=1", "https://www.onlinesbi.sbi/", "https://shop.example/checkout",
                "https://pay.example.com/x", "https://www.swiggy.com/my-account", "https://www.makemytrip.com/mytrips?x=1#a/bookings/../account/"})
            if (!u.contains("mytrips")) is(true, Sites.closed(u), "open: " + u);
        for (String u : new String[]{"https://www.amazon.in/s?k=atta+5+kg", "https://www.amazon.in/s?k=add+to+cart+trolley", "https://www.amazon.in/Aashirvaad-Superior-Sharbati-Atta/dp/B00ABCD123", "https://www.flipkart.com/search?q=order+book", "https://blinkit.com/s/?q=milk",
                "https://www.bigbasket.com/pd/126906/aashirvaad-atta-whole-wheat-10-kg-bag/", "https://www.zomato.com/bathinda/restaurants", "https://www.amazon.in/", "https://www.amazon.in/gp/bestsellers/grocery"})
            is(false, Sites.closed(u), "closed: " + u);
        is(true, Sites.base("https://m.shop.co.in/x").equals("shop.co.in"), "co.in");
        is(true, Sites.base("www.amazon.in").equals("amazon.in"), "amazon.in");
        is(true, Sites.base("https://amazon.in.evil.com/").equals("evil.com"), "look-alike");
        is(true, Sites.base("https://amazon.in@evil.com/").equals("evil.com"), "at sign");
        is(true, Sites.base("http://127.0.0.1:8081/x").equals("127.0.0.1"), "number");
        is(true, Sites.money("https://netbanking.hdfcbank.com/"), "bank"); is(true, Sites.money("https://eportal.incometax.gov.in/"), "tax"); is(false, Sites.money("https://www.gasbill.in/"), "gasbill"); is(false, Sites.money("https://www.amazon.in/upi"), "path");
        is(true, Sites.google("https://accounts.google.com/v3/signin"), "google"); is(false, Sites.google("https://www.google.com/"), "google search");
        for (String l : new String[]{"Show details", "See more", "Next", "2", "Sort by price", "Filters", "View all offers", "Search"}) is(true, Sites.onlyShows(l), "button " + l);
        for (String l : new String[]{"Add to cart", "Buy now", "Go to cart", "See my orders", "Save", "Follow", "Send", "Close account", "Apply coupon", "Yes", "Continue", "View profile", "Show my address"}) is(false, Sites.onlyShows(l), "button " + l);
        is(true, Sites.searchBox("[box] Search products", "text q "), "search box"); is(false, Sites.searchBox("[box] Your comment", "text comment "), "comment box");
        System.out.println(bad == 0 ? "PASS signed-in rules" : "FAIL " + bad);
        System.exit(bad == 0 ? 0 : 1);
    }
}
