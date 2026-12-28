package com.yesvarun.ishara;

/** The same app, said and written in many ways. */
public final class NamesTest {
    static int bad = 0;
    static void is(boolean ok, String what) { if (!ok) { bad++; System.out.println("WRONG " + what); } }
    public static void main(String[] a) {
        for (String s : new String[]{"Osho Radio", "osho radio app", "ओशो रेडियो", "ਓਸ਼ੋ ਰੇਡੀਓ", "ਓਸ਼ੋ ਰੇਡਿਓ", "Oshow radio", "Osho rediyo", "ओशो रेडियो चलाओ", "ਓਸ਼ੋ ਰੇਡੀਓ ਐਪ ਖੋਲ੍ਹੋ", "OshoRadio", "Ocho Radio", "osho ka radio".replace("ka ", ""), "Radio Osho"}) {
            is(Names.own(s) != null && Names.own(s)[0].equals("Osho Radio"), "radio: " + s + " " + Names.like("Osho Radio", s));
            is(Names.like("Osho Music", s) < 0.6, "music for " + s);
        }
        for (String s : new String[]{"Osho Music", "ओशो म्यूजिक", "ओशो म्यूज़िक", "ਓਸ਼ੋ ਮਿਊਜ਼ਿਕ", "ਓਸ਼ੋ ਮਿਊਜ਼ਿਕ ਐਪ", "osho musik", "Osho world music", "From the World of Osho", "play osho music"})
            is(Names.own(s) != null && Names.own(s)[0].equals("Osho Music"), "music: " + s + " " + Names.like("Osho Music", s));
        for (String s : new String[]{"Satinder Sartaaj Udaarian", "music", "radio", "YouTube Music", "Osho", "Osho talk on love", "radio mirchi", "Jio radio"}) is(Names.own(s) == null, "own for " + s);
        String[][] same = {{"WhatsApp", "व्हाट्सऐप"}, {"Settings", "सेटिंग्स"}, {"Blinkit", "ब्लिंकिट"}, {"YouTube", "यूट्यूब"}, {"Smooth Wheel", "smooth will"}, {"Portrait Cast", "ਪੋਰਟਰੇਟ ਕਾਸਟ"}, {"YouTube Music", "ਯੂਟਿਊਬ ਮਿਊਜ਼ਿਕ"}, {"Camera", "ਕੈਮਰਾ"}, {"Gmail", "जीमेल"}};
        for (String[] p : same) System.out.println(p[0] + " / " + p[1] + " " + Names.like(p[0], p[1]) + " " + Names.words(p[1]));
        String[][] other = {{"Phone", "Photos"}, {"Maps", "Messages"}, {"Calendar", "Calculator"}, {"Clock", "Camera"}, {"YouTube", "YouTube Music"}, {"Paytm", "Photos"}, {"PhonePe", "Phone"}, {"Chrome", "Camera"}, {"Files", "Phone"}, {"Kosh", "Osho"}};
        for (String[] p : other) is(Names.like(p[0], p[1]) < 0.6, p[0] + " is not " + p[1] + " " + Names.like(p[0], p[1]));
        System.out.println(bad == 0 ? "PASS names" : "FAIL " + bad);
        System.exit(bad == 0 ? 0 : 1);
    }
}
