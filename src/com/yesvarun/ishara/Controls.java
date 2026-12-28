package com.yesvarun.ishara;

import android.content.Intent;
import android.provider.Settings;

import java.util.Locale;

/** Ishara's own switches, worked by voice. What makes it less careful still needs the owner's finger. */
final class Controls {
    private final IsharaService s;
    private final Store store;
    private final Hands hands;
    private final Hands.Owner owner;

    Controls(IsharaService service, Store st, Hands h, Hands.Owner o) { s = service; store = st; hands = h; owner = o; }

    static final String COMMANDS = "Start and stop\n"
            + "• Hello Ishara, ਸੁਣ ਇਸ਼ਾਰਾ, सुनो इशारा: start\n"
            + "• Stop listening, ਬੱਸ ਕਰ: stops the talk. “Hello Ishara” starts it again\n"
            + "• Switch yourself off, ਬੰਦ ਹੋ ਜਾ: fully off until you tap the blue button\n\n"
            + "Aladin's team\n"
            + "• Aladin, compare the price of 5 kilo atta in three shops\n"
            + "• What is the team doing? Stop the team\n\n"
            + "Teach it\n"
            + "• Watch me, this is called morning news: then do it by hand and say Done\n"
            + "• Do morning news\n"
            + "• In Blinkit, always tap the top bar to search\n"
            + "• Remember that…, Forget that…, What have you learned?\n\n"
            + "Sound\n"
            + "• Sound check\n"
            + "• Talk in my AirPods, music on the TV\n"
            + "• Your voice from the TV, the phone or the earphones\n"
            + "• Use the phone's microphone, or the earphones' microphone\n"
            + "• Music volume 40, your voice louder\n\n"
            + "Ishara itself\n"
            + "• Speak Punjabi, Hindi or English\n"
            + "• Bigger words at the bottom, or hide them\n"
            + "• Hide or show the blue button\n"
            + "• Think deeper on or off, screen video on or off\n"
            + "• Ask me before sending: on or off\n"
            + "• Keep this app private\n"
            + "• Start Smooth Wheel, start Portrait Cast\n"
            + "• What are your settings?";

    private static final String[] PLACES = {"the same place as music", "the phone speaker", "the TV", "the earphones"};

    String run(String what, String value) {
        String v = Screen.squash(value);
        boolean on = !v.matches(".*\\b(off|no|false|stop|hide|disable)\\b.*");
        switch (what) {
            case "stop_listening": s.finish(false); return "Say one short goodbye now. Listening stops right after it." + (s.wakes() ? " They can say Hello Ishara to start again." : " The blue button starts it again.");
            case "switch_off": s.finish(true); return "Say one short goodbye now. Ishara then goes fully off, until the owner taps the blue button.";
            case "wake_word": store.wake(on ? 1 : 2); s.wakeChanged(); return on ? "From now on “Hello Ishara” starts a conversation whenever the screen is on." : "Only the blue button starts a conversation now.";
            case "status": return status();
            case "commands": return "Tell them the few most useful ones, not all:\n" + COMMANDS;
            case "sound_check": return Route.describe(s, store);
            case "voice_from": { int p = place(v); store.voiceOut(p); s.soundChanged(); return "The voice now comes from " + PLACES[p] + "."; }
            case "microphone": { boolean e = place(v) == Mouth.EARPHONES; store.earphoneMic(e); s.soundChanged(); return "Now using the microphone of the " + (e ? "earphones." : "phone."); }
            case "talk_on_earphones": store.split(on); s.soundChanged(); return on ? "With earphones and a TV connected, talking is in the earphones and songs on the TV. " + Route.describe(s, store) : "Turned off.";
            case "bluetooth_settings": s.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return "Opened Bluetooth settings. " + Route.HOW;
            case "live_video": store.video(on); return "Screen video is " + word(on) + ".";
            case "think_deeper":
                if (on && !store.paid()) return "Not turned on. Gemini only does this properly on a key with billing. On a free key it makes Ishara stop working. If their key has billing, they can switch on “My key has billing” in the app first.";
                store.deep(on); return "Think deeper is " + word(on) + ", from the next conversation.";
            case "blue_button": store.bubble(on); s.bubbleSetting(); return on ? "The blue button stays on the screen." : "The blue button hides when you are not listening. The Quick Settings tile still works.";
            case "words_on_screen": { int n = !on ? 0 : v.matches(".*(large|big|tv).*") ? 2 : 1; store.captionSize(n); return "Words are " + new String[]{"hidden", "small", "large"}[n] + "."; }
            case "lower_music": store.quietOthers(on); s.soundChanged(); return "Lowering music while listening is " + word(on) + ".";
            case "talking_over":
                if (!on) { store.overSpeaker(false); return "On a speaker, Ishara now listens only when it has finished talking. Holding the blue button cuts in. With earphones they can always talk over it."; }
                store.overSpeaker(true); { int n = v.contains("easy") ? 0 : v.contains("hard") ? 2 : 1; store.cutIn(n); s.soundChanged(); return "Talking over Ishara is now " + new String[]{"easy", "normal", "hard"}[n] + "."; }
            case "ask_before_sending":
                if (on) { store.askMore(true); return "From now on every send, post, call and delete waits for the owner's Yes."; }
                return confirm("Stop asking before sending or deleting?", () -> { store.askMore(false); s.tell("Done. Only money is asked about now."); });
            case "learning": hands.memory.on(on); return "Learning is " + word(on) + ".";
            case "forget_everything": return confirm("Forget everything Ishara has learned?", () -> { hands.memory.clear(); hands.lessons.clear(); s.tell("Everything learned is forgotten."); });
            case "make_app_private": {
                String[] a = hands.findApp(value);
                if (a == null) return "No app has that name.";
                store.setPrivate(a[0], true);
                return a[1] + " is private now. It will not be read or touched.";
            }
            case "allow_app": {
                String[] a = hands.findApp(value);
                if (a == null) return "No app has that name.";
                if (!store.isPrivate(a[0], a[1])) return a[1] + " is not private.";
                return confirm("Let Ishara see and use " + a[1] + "?", () -> { store.setPrivate(a[0], false); s.tell(a[1] + " can be used now."); });
            }
            case "smooth_wheel": return s.helper(0, v);
            case "portrait_cast": return s.helper(1, v);
            case "settings_page": s.startActivity(new Intent(s, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return "Opened Ishara's page for the owner. You cannot see it.";
        }
        return "There is no such setting. The API key can only be changed by hand in the app.";
    }

    private String confirm(String q, Runnable yes) {
        owner.ask(q, yes);
        return "The phone is asking the owner to tap Yes or No. Wait for the answer.";
    }

    private static int place(String v) {
        return v.matches(".*(ear|airpod|bud|head|bluetooth).*") ? Mouth.EARPHONES : v.matches(".*(tv|television|hdmi).*") ? Mouth.TV : v.matches(".*(phone|speaker|mobile).*") ? Mouth.SPEAKER : Mouth.AUTO;
    }

    private static String word(boolean on) { return on ? "on" : "off"; }

    String status() {
        return "Ishara " + BuildConfig.VERSION_NAME + " build " + BuildConfig.VERSION_CODE + ". Answers in " + IsharaService.TONGUES[store.language()]
                + ". Hello Ishara: " + word(s.wakes()) + ". Screen video: " + word(store.video()) + ". Think deeper: " + word(store.deep() && store.paid())
                + ". Blue button: " + word(store.bubble()) + ". Lower music while listening: " + word(store.quietOthers())
                + ". Ask before sending: " + word(store.askMore()) + ". Learning: " + word(hands.memory.on())
                + ". Taught jobs: " + (hands.lessons.jobs().isEmpty() ? "none" : String.join(", ", hands.lessons.jobs())) + ". " + Route.describe(s, store);
    }
}
