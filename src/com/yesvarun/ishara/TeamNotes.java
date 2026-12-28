package com.yesvarun.ishara;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.List;

/** Tells the owner when an order is finished, when a helper needs them, and quietly what is going on. */
final class TeamNotes {
    private static final String ASK = "team_ask", QUIET = "team_work";
    private final Context c;
    private final Store store;
    private final NotificationManager nm;

    TeamNotes(Context context, Store s) {
        c = context;
        store = s;
        nm = c.getSystemService(NotificationManager.class);
        nm.deleteNotificationChannel("team_done");
        // Android ties a sound to a channel, so every sound has its own.
        for (int i = 1; i < Tone.SOUNDS.length; i++) channel("done_" + i, i == Tone.SOUNDS.length - 1 ? "Finished orders, no sound" : "Finished orders: " + Tone.SOUNDS[i], Tone.raw(i));
        channel(ASK, "A helper needs you", R.raw.ask);
        NotificationChannel b = new NotificationChannel(QUIET, "Team at work", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(b);
    }

    private void channel(String id, String name, int raw) {
        NotificationChannel a = new NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH);
        a.setSound(raw == 0 ? null : android.net.Uri.parse("android.resource://" + c.getPackageName() + "/" + raw), raw == 0 ? null : new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        nm.createNotificationChannel(a);
    }

    private PendingIntent report(long id) {
        return PendingIntent.getActivity(c, (int) id, new Intent(c, ReportActivity.class).putExtra("id", id).setAction("report" + id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent open(long id) {
        return PendingIntent.getActivity(c, (int) id, new Intent(c, TeamActivity.class).putExtra("id", id).setAction("open" + id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static int tag(Team.Order o) { return (int) (o.id % 1_000_000_000) + 10; }

    void done(Team.Order o) {
        boolean good = o.state == Team.DONE;
        String head = good ? o.report == null ? "Aladin: " + o.title + " is done" : Screen.cut(o.report.optString("headline", o.title), 90) : "Aladin: " + o.title + " could not be finished", text = o.brief.isEmpty() ? Screen.cut(o.result.replace('\n', ' '), 200) : o.brief;
        Notification.Builder n = new Notification.Builder(c, "done_" + (good ? Tone.sound(store.sound(), o.mood) : 4)).setSmallIcon(R.drawable.ic_team).setColor(c.getColor(R.color.accent)).setSubText("Aladin · " + Screen.cut(o.title, 40))
                .setContentTitle(head).setContentText(text).setContentIntent(o.report == null ? open(o.id) : report(o.id)).setAutoCancel(true);
        android.graphics.Bitmap b = null;
        if (o.report != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"P(\\d{1,2})\"").matcher(o.report.toString());
            while (b == null && m.find()) { int i = Integer.parseInt(m.group(1)); if (i >= 1 && i <= o.pictures.size() && !o.pictures.get(i - 1).file.isEmpty()) b = android.graphics.BitmapFactory.decodeFile(o.pictures.get(i - 1).file); }
        }
        if (b != null) n.setLargeIcon(b).setStyle(new Notification.BigPictureStyle().bigPicture(b).bigLargeIcon((android.graphics.Bitmap) null).setSummaryText(text));
        else n.setStyle(new Notification.BigTextStyle().bigText(o.brief.isEmpty() ? Screen.cut(o.result, 900) : o.brief));
        nm.notify(tag(o), n.build());
    }

    void asks(Team.Order o, int n) {
        PendingIntent p = PendingIntent.getActivity(c, (int) o.id, new Intent(c, FormActivity.class).putExtra("id", o.id).setAction("form" + o.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(tag(o), new Notification.Builder(c, ASK).setSmallIcon(R.drawable.ic_team).setColor(c.getColor(R.color.accent)).setContentTitle("Aladin has " + n + (n == 1 ? " question" : " questions")).setContentText(o.title + ". Tap to answer, then the team starts.").setContentIntent(p).setAutoCancel(true).build());
    }
    void gone(Team.Order o) { nm.cancel(tag(o)); }

    void needsYou(Team.Order o, String title, String text) {
        nm.notify(tag(o), new Notification.Builder(c, ASK).setSmallIcon(R.drawable.ic_team).setColor(c.getColor(R.color.accent)).setContentTitle(title).setContentText(text).setContentIntent(open(o.id)).setAutoCancel(true).build());
    }

    void working(List<Team.Order> l) {
        if (l.isEmpty()) return;
        Notification.InboxStyle s = new Notification.InboxStyle();
        int all = 0, ready = 0;
        for (Team.Order o : l) for (Team.Helper h : o.helpers) { all++; if (h.over()) ready++; if (all <= 6) s.addLine(h.title() + ": " + h.now); }
        PendingIntent stop = PendingIntent.getBroadcast(c, 1, new Intent(c, Stop.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(1, new Notification.Builder(c, QUIET).setSmallIcon(R.drawable.ic_team).setColor(c.getColor(R.color.accent)).setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false)
                .setContentTitle(l.size() == 1 ? "Working: " + l.get(0).title : "Working on " + l.size() + " orders")
                .setContentText(all == 0 ? "Aladin is planning" : ready + " of " + all + " helpers ready").setStyle(s).setContentIntent(open(l.get(0).id))
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build()).build());
    }
    void quiet() { nm.cancel(1); }

    public static final class Stop extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) { Team.get(c).stopAll(); }
    }
}
