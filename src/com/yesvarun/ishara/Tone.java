package com.yesvarun.ishara;

/** How the report speaks, and how a finished order sounds. */
final class Tone {
    private Tone() {}
    static final String[] NAMES = {"Auto", "Short", "Friendly", "Professional", "Teacher", "Story", "Fun"};
    private static final String[] RULES = {
            "Choose the tone that fits the order: calm and careful for health, money and trouble; plain and neutral for news; warm for family, faith and travel; exact for prices, times and technical things.",
            "Short and straight. The answer first, no greeting, no filler, only what matters. Few blocks.",
            "Like a warm friend from Malwa: simple everyday words, a light touch, never silly about serious things.",
            "Professional and polished, as for an office: precise, well ordered, no slang.",
            "Like a patient teacher: simple words, one idea after the other, a small example where it helps, explain hard terms.",
            "Tell it as a story with a beginning, a middle and an end, vivid but true to the facts.",
            "Playful and lively, with light humour, facts still exact."};
    static String rule(int i) { return "Tone: " + RULES[i < 0 || i >= RULES.length ? 0 : i]; }

    static final String[] SOUNDS = {"Fits the order", "Santoor", "Bell", "Dhol", "Soft", "No sound"};
    private static final int[] RAW = {0, R.raw.santoor, R.raw.bell, R.raw.dhol, R.raw.soft, 0};

    /** The sound for an order: what the owner chose, or what fits its kind. */
    static int sound(int chosen, String mood) {
        if (chosen > 0) return chosen;
        switch (mood) { case "fun": case "celebration": return 3; case "shopping": case "work": return 2; case "serious": return 4; default: return 1; }
    }
    static int raw(int sound) { return sound < 1 || sound >= RAW.length ? 0 : RAW[sound]; }
}
