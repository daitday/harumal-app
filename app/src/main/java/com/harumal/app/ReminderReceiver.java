package com.harumal.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        int idx = intent.getIntExtra("idx", 0);
        if (idx != Reminders.TEST_ID) {
            long last = Reminders.prefs(c).getLong("last", 0);
            // 그 사이에 공부했다면 울리지 않아요 (안전장치)
            if (last == 0 || System.currentTimeMillis() - last < 20L * 3_600_000L) return;
        }
        Reminders.ensureChannel(c);
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String msg = Reminders.message(c, idx);
        Notification n = new Notification.Builder(c, Reminders.CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("하루말")
                .setContentText(msg)
                .setStyle(new Notification.BigTextStyle().bigText(msg))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        try { if (nm != null) nm.notify(1, n); } catch (SecurityException ignored) { }
    }
}
