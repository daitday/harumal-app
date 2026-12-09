package com.harumal.app;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.Calendar;

/** 마지막 학습 시각을 기준으로 "안 했을 때만" 울리는 알림을 예약해요. */
public final class Reminders {
    static final String CHANNEL = "study";
    static final String PREFS = "harumal";
    /** 마지막 학습 후 1일, 3일, 7일, 14일, 30일 */
    static final int[] DAYS = {1, 3, 7, 14, 30};
    static final int TEST_ID = 99;

    private Reminders() { }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void ensureChannel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "학습 알림", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("하루 넘게 공부하지 않았을 때 알려 줘요");
            nm.createNotificationChannel(ch);
        }
    }

    static void onStudied(Context c, int streak, int dueSoon) {
        prefs(c).edit()
                .putLong("last", System.currentTimeMillis())
                .putInt("streak", streak)
                .putInt("due", dueSoon)
                .apply();
        reschedule(c);
    }

    static void reschedule(Context c) {
        long last = prefs(c).getLong("last", 0);
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        for (int i = 0; i < DAYS.length; i++) {
            PendingIntent pi = pending(c, i);
            am.cancel(pi);
            if (last == 0) continue;
            long at = adjust(last + DAYS[i] * 86_400_000L);
            if (at <= System.currentTimeMillis()) continue;
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    static void scheduleTest(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 5000, pending(c, TEST_ID));
    }

    private static PendingIntent pending(Context c, int idx) {
        Intent i = new Intent(c, ReminderReceiver.class).putExtra("idx", idx);
        return PendingIntent.getBroadcast(c, 100 + idx, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 밤 10시~아침 9시에는 울리지 않고 다음 아침 9시로 미뤄요. */
    static long adjust(long t) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(t);
        int h = cal.get(Calendar.HOUR_OF_DAY);
        if (h < 9) {
            cal.set(Calendar.HOUR_OF_DAY, 9);
            cal.set(Calendar.MINUTE, 0);
        } else if (h >= 22) {
            cal.add(Calendar.DAY_OF_MONTH, 1);
            cal.set(Calendar.HOUR_OF_DAY, 9);
            cal.set(Calendar.MINUTE, 0);
        }
        return cal.getTimeInMillis();
    }

    static int daysBetween(long from, long to) {
        Calendar a = Calendar.getInstance(), b = Calendar.getInstance();
        a.setTimeInMillis(from); b.setTimeInMillis(to);
        for (Calendar x : new Calendar[]{a, b}) {
            x.set(Calendar.HOUR_OF_DAY, 0); x.set(Calendar.MINUTE, 0);
            x.set(Calendar.SECOND, 0); x.set(Calendar.MILLISECOND, 0);
        }
        return (int) Math.round((b.getTimeInMillis() - a.getTimeInMillis()) / 86_400_000.0);
    }

    static String message(Context c, int idx) {
        SharedPreferences p = prefs(c);
        int streak = p.getInt("streak", 0), due = p.getInt("due", 0);
        long last = p.getLong("last", 0);
        if (idx == TEST_ID) return "알림 테스트예요. 하루 넘게 공부하지 않으면 이렇게 알려 드려요.";
        switch (idx) {
            case 0:
                if (streak > 0 && daysBetween(last, System.currentTimeMillis()) == 1)
                    return "오늘 아직 공부 안 했어요! 지금 5분이면 연속 " + (streak + 1) + "일을 이어 가요.";
                return due > 0 ? "하루 넘게 쉬었어요. 복습 " + due + "개가 기다리고 있어요." : "하루 넘게 쉬었어요. 오늘의 복습 하나만 해 볼까요?";
            case 1: return "3일째 쉬는 중이에요. 오늘의 복습 15개만 해도 다시 감이 돌아와요.";
            case 2: return "일주일 동안 못 봤어요. 기다리고 있을게요. 1분만 들러 주세요.";
            case 3: return "2주 만이에요! 배운 내용이 잊히기 전에 잠깐만 복습해요.";
            default: return "한 달이 지났어요. 처음부터가 아니라 복습부터 천천히 다시 시작해요.";
        }
    }
}
