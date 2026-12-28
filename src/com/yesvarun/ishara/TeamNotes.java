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
    private static final String LOUD = "team_done", QUIET = "team_work";
    private final Context c;
    private final NotificationManager nm;

    TeamNotes(Context context) {
        c = context;
        nm = c.getSystemService(NotificationManager.class);
        NotificationChannel a = new NotificationChannel(LOUD, "Finished orders", NotificationManager.IMPORTANCE_HIGH);
        NotificationChannel b = new NotificationChannel(QUIET, "Team at work", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(a);
        nm.createNotificationChannel(b);
    }

    private PendingIntent open(long id) {
        return PendingIntent.getActivity(c, (int) id, new Intent(c, TeamActivity.class).putExtra("id", id).setAction("open" + id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static int tag(Team.Order o) { return (int) (o.id % 1_000_000_000) + 10; }

    void done(Team.Order o) {
        String head = o.state == Team.DONE ? "Aladin: " + o.title + " is done" : "Aladin: " + o.title + " could not be finished";
        nm.notify(tag(o), new Notification.Builder(c, LOUD).setSmallIcon(R.drawable.ic_team).setColor(c.getColor(R.color.accent)).setContentTitle(head)
                .setContentText(Screen.cut(o.result.replace('\n', ' '), 200)).setStyle(new Notification.BigTextStyle().bigText(Screen.cut(o.result, 900))).setContentIntent(open(o.id)).setAutoCancel(true).build());
    }

    void needsYou(Team.Order o, String title, String text) {
        nm.notify(tag(o), new Notification.Builder(c, LOUD).setSmallIcon(R.drawable.ic_team).setColor(c.getColor(R.color.accent)).setContentTitle(title).setContentText(text).setContentIntent(open(o.id)).setAutoCancel(true).build());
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
