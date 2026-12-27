package com.yesvarun.ishara;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

/**
 * Where talking goes. Earphones can be used like a phone call, for Ishara's voice and the owner's, while songs and
 * videos stay on the TV.
 */
final class Route {
    private Route() {}
    private static final Object LOCK = new Object();
    private static int users;

    /** The rule on its own, so it can be tested without any devices. */
    static boolean onHeadset(boolean headset, boolean tv, boolean split, boolean wantMic) { return headset && (wantMic || split && tv); }

    static boolean tv(AudioManager am) {
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) if (Mouth.kind(d.getType()) == Mouth.TV) return true;
        return false;
    }

    static boolean isHeadset(int t) {
        return t == AudioDeviceInfo.TYPE_BLE_HEADSET || t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || t == AudioDeviceInfo.TYPE_USB_HEADSET || t == AudioDeviceInfo.TYPE_WIRED_HEADSET;
    }

    /** The earphones to talk through, or null for the phone itself. */
    static AudioDeviceInfo headset(AudioManager am, Store store) {
        if (Build.VERSION.SDK_INT < 31) return null;
        AudioDeviceInfo found = null;
        for (AudioDeviceInfo d : am.getAvailableCommunicationDevices()) if (isHeadset(d.getType())) { found = d; if (d.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET || d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) break; }
        return onHeadset(found != null, tv(am), store.split(), store.earphoneMic()) ? found : null;
    }

    /** Opens the earphones for talking. Call close once for each open that returned true. */
    static boolean open(AudioManager am, AudioDeviceInfo d) {
        if (Build.VERSION.SDK_INT < 31) return false;
        synchronized (LOCK) {
            AudioDeviceInfo now = am.getCommunicationDevice();
            boolean there = users > 0 && now != null && now.getId() == d.getId();
            if (!there && !am.setCommunicationDevice(d)) { Log.i("Ishara", "earphones refused"); return false; }
            users++;
            if (there) return true;
        }
        for (int i = 0; i < 25; i++) {                              // Bluetooth takes about a second to switch over
            AudioDeviceInfo now = am.getCommunicationDevice();
            if (now != null && now.getId() == d.getId()) break;
            SystemClock.sleep(80);
        }
        SystemClock.sleep(500);
        Log.i("Ishara", "talking through earphones");
        return true;
    }

    static void close(AudioManager am) {
        if (Build.VERSION.SDK_INT < 31) return;
        synchronized (LOCK) { if (users > 0 && --users == 0) am.clearCommunicationDevice(); }
    }

    static boolean isOpen() { synchronized (LOCK) { return users > 0; } }

    /** Where Android sends songs and videos now: a Mouth place, or AUTO when it does not tell. */
    static int music(AudioManager am) {
        if (Build.VERSION.SDK_INT < 33) return Mouth.AUTO;
        int place = Mouth.AUTO;
        for (AudioDeviceInfo d : am.getAudioDevicesForAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())) {
            int k = Mouth.kind(d.getType());
            if (k != Mouth.AUTO) place = k;
        }
        return place;
    }

    static final String HOW = "In Bluetooth settings, open the gear beside the earphones, turn off “Audio” (or “Media audio”) and leave “Calls” on. "
            + "Then songs and videos play on the TV, and the earphones stay for talking. Turn Audio on again to hear music in them.";

    /** The whole sound picture in words. */
    static String describe(Context c, Store store) {
        AudioManager am = c.getSystemService(AudioManager.class);
        AudioDeviceInfo h = headset(am, store);
        String[] names = {"unknown", "the phone speaker", "the TV", "the earphones"};
        int music = music(am);
        String r = "TV sound " + (tv(am) ? "is connected" : "is not connected") + ". Ishara's voice and microphone: "
                + (h != null ? "the earphones (" + Screen.str(h.getProductName()) + ")" : "voice on " + (store.voiceOut() == Mouth.AUTO ? "the same place as music" : names[store.voiceOut()]) + ", microphone of the phone")
                + ". Songs and videos: " + names[music] + ".";
        return h != null && tv(am) && music == Mouth.EARPHONES ? r + " " + HOW : r;
    }
}
