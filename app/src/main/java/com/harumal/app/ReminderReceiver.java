package com.harumal.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

public class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        int kind = intent.getIntExtra("kind", Reminders.KIND_CHAIN);
        if (intent.hasExtra("idx") && !intent.hasExtra("kind")) kind = Reminders.KIND_CHAIN; // 이전 버전 예약
        SharedPreferences p = Reminders.prefs(c);
        long now = System.currentTimeMillis(), last = p.getLong("last", 0);
        boolean show = true;
        if (kind != Reminders.KIND_TEST) {
            Reminders.Cfg k = Reminders.cfg(c);
            if (!k.on) show = false;
            else if (kind == Reminders.KIND_CHAIN) {
                // 그 사이에 공부했다면 울리지 않아요
                if (last == 0 || now - last < k.gap * Reminders.MIN - 2 * Reminders.MIN) show = false;
            } else {
                // 매일 알림: 오늘 이미 공부했다면 울리지 않아요
                if (last >= Reminders.startOfDay(now)) show = false;
            }
            // 20분 안에 이미 알림을 보냈다면 겹치지 않게 건너뛰어요
            if (show && now - p.getLong("lastNoti", 0) < 20 * Reminders.MIN) show = false;
        }
        if (show) notify(c, kind);
        if (kind == Reminders.KIND_CHAIN) p.edit().putLong("chainAt", now).apply();
        if (kind != Reminders.KIND_TEST) Reminders.reschedule(c);
    }

    static void notify(Context c, int kind) {
        Reminders.ensureChannel(c);
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String msg = Reminders.message(c, kind);
        Notification n = new Notification.Builder(c, Reminders.CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("하루말")
                .setContentText(msg)
                .setStyle(new Notification.BigTextStyle().bigText(msg))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        try {
            if (nm != null) nm.notify(1, n);
            if (kind != Reminders.KIND_TEST) Reminders.prefs(c).edit().putLong("lastNoti", System.currentTimeMillis()).apply();
        } catch (SecurityException ignored) { }
    }
}
