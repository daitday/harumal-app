package com.harumal.app;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * 학습 알림 예약.
 * - 쉼 알림: 마지막 학습 후 gap분 뒤 처음 울리고, rep분마다 다시 울려요 (rep=0이면 3·7·14·30일째).
 * - 매일 알림: 정한 시각에, 그날 아직 공부하지 않았을 때만 울려요 (최대 3개).
 * - 방해 금지 시간에는 쉼 알림을 끝나는 시각으로 미뤄요.
 */
public final class Reminders {
    static final String CHANNEL = "study";
    static final String PREFS = "harumal";
    static final int TEST_ID = 99;
    static final int KIND_CHAIN = 1, KIND_DAILY = 2, KIND_TEST = 3;
    static final int RC_CHAIN = 100, RC_DAILY = 300, MAX_DAILY = 3;
    static final long MIN = 60_000L, HOUR = 3_600_000L, DAY = 86_400_000L;
    static final int[] LONG_DAYS = {3, 7, 14, 30};
    static final String DEFAULT_CFG = "{\"on\":true,\"gap\":1440,\"rep\":0,\"times\":[],\"quiet\":true,\"qs\":\"22:00\",\"qe\":\"09:00\"}";

    private Reminders() { }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /* ---------- 설정 ---------- */
    static final class Cfg {
        boolean on = true, quiet = true;
        int gap = 1440, rep = 0, qs = 22 * 60, qe = 9 * 60;
        List<Integer> times = new ArrayList<>();
    }

    static int hm(String s, int def) {
        try {
            String[] p = s.split(":");
            int h = Integer.parseInt(p[0].trim()), m = Integer.parseInt(p[1].trim());
            if (h < 0 || h > 23 || m < 0 || m > 59) return def;
            return h * 60 + m;
        } catch (Exception e) { return def; }
    }

    static String hmStr(int v) {
        return String.format(Locale.US, "%02d:%02d", v / 60, v % 60);
    }

    static Cfg cfg(Context c) {
        Cfg k = new Cfg();
        try {
            JSONObject o = new JSONObject(prefs(c).getString("cfg", DEFAULT_CFG));
            k.on = o.optBoolean("on", true);
            k.gap = Math.max(30, Math.min(7 * 1440, o.optInt("gap", 1440)));
            k.rep = Math.max(0, Math.min(7 * 1440, o.optInt("rep", 0)));
            if (k.rep > 0 && k.rep < 30) k.rep = 30;
            k.quiet = o.optBoolean("quiet", true);
            k.qs = hm(o.optString("qs", "22:00"), 22 * 60);
            k.qe = hm(o.optString("qe", "09:00"), 9 * 60);
            JSONArray t = o.optJSONArray("times");
            if (t != null) for (int i = 0; i < t.length() && k.times.size() < MAX_DAILY; i++) {
                int v = hm(t.optString(i, ""), -1);
                if (v >= 0 && !k.times.contains(v)) k.times.add(v);
            }
        } catch (Exception ignored) { }
        return k;
    }

    /** 화면에서 보낸 설정을 검사해서 저장하고 다시 예약해요. 저장된 설정을 돌려줘요. */
    static String saveCfg(Context c, String json) {
        try {
            JSONObject in = new JSONObject(json);
            prefs(c).edit().putString("cfg", in.toString()).apply();
        } catch (Exception ignored) { }
        reschedule(c);
        return cfgJson(c);
    }

    static String cfgJson(Context c) {
        Cfg k = cfg(c);
        try {
            JSONObject o = new JSONObject();
            o.put("on", k.on); o.put("gap", k.gap); o.put("rep", k.rep); o.put("quiet", k.quiet);
            o.put("qs", hmStr(k.qs)); o.put("qe", hmStr(k.qe));
            JSONArray t = new JSONArray();
            for (int v : k.times) t.put(hmStr(v));
            o.put("times", t);
            o.put("next", prefs(c).getLong("next", 0));
            o.put("last", prefs(c).getLong("last", 0));
            return o.toString();
        } catch (Exception e) { return DEFAULT_CFG; }
    }

    /* ---------- 채널 ---------- */
    static void ensureChannel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "학습 알림", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("공부를 쉬고 있을 때, 정해 둔 시간에 알려 줘요");
            nm.createNotificationChannel(ch);
        }
    }

    static boolean notiOk(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        return nm != null && nm.areNotificationsEnabled();
    }

    static boolean exactOk(Context c) {
        if (Build.VERSION.SDK_INT < 31) return true;
        AlarmManager am = c.getSystemService(AlarmManager.class);
        return am != null && am.canScheduleExactAlarms();
    }

    /* ---------- 예약 ---------- */
    static void onStudied(Context c, int streak, int dueSoon) {
        prefs(c).edit()
                .putLong("last", System.currentTimeMillis())
                .putInt("streak", streak)
                .putInt("due", dueSoon)
                .apply();
        reschedule(c);
    }

    static void reschedule(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        // 이전 버전(1·3·7·14·30일 알림)이 남긴 예약도 지워요
        for (int i = 0; i < 5; i++) am.cancel(pending(c, KIND_CHAIN, RC_CHAIN + i));
        for (int i = 0; i < MAX_DAILY; i++) am.cancel(pending(c, KIND_DAILY, RC_DAILY + i));

        Cfg k = cfg(c);
        long now = System.currentTimeMillis(), last = prefs(c).getLong("last", 0), soonest = 0;
        if (!k.on) { prefs(c).edit().putLong("next", 0).apply(); return; }

        if (last > 0) {
            long at = nextChain(k, last, prefs(c).getLong("chainAt", 0), now);
            if (at > 0) { set(c, am, at, pending(c, KIND_CHAIN, RC_CHAIN)); soonest = at; }
        }
        for (int i = 0; i < k.times.size(); i++) {
            long at = nextAt(k.times.get(i), now);
            set(c, am, at, pending(c, KIND_DAILY, RC_DAILY + i));
            if (soonest == 0 || at < soonest) soonest = at;
        }
        prefs(c).edit().putLong("next", soonest).apply();
    }

    /** 지금 이후 처음 울릴 쉼 알림 시각. 마지막 학습 후 30일이 지나면 멈춰요. */
    static long nextChain(Cfg k, long last, long chainAt, long now) {
        long limit = last + 30 * DAY + HOUR, after = now + MIN;
        long t = last + k.gap * MIN;
        // 반복 알림은 실제로 마지막에 울린 때부터 세요 (방해 금지 뒤에 몰려 울리지 않게)
        if (k.rep > 0 && chainAt > last) t = Math.max(t, chainAt + k.rep * MIN);
        int guard = 0;
        while (t <= limit && guard++ < 5000) {
            long at = quietAdjust(k, t);
            if (at > after) return at;
            if (k.rep > 0) t += k.rep * MIN;
            else {
                long nx = 0;
                for (int d : LONG_DAYS) { long v = last + d * DAY; if (v > t) { nx = v; break; } }
                if (nx == 0) return 0;
                t = nx;
            }
        }
        return 0;
    }

    static boolean inQuiet(Cfg k, int m) {
        if (!k.quiet || k.qs == k.qe) return false;
        return k.qs < k.qe ? (m >= k.qs && m < k.qe) : (m >= k.qs || m < k.qe);
    }

    /** 방해 금지 시간이면 끝나는 시각으로 미뤄요. */
    static long quietAdjust(Cfg k, long t) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(t);
        int m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        if (!inQuiet(k, m)) return t;
        cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
        if (m >= k.qe) cal.add(Calendar.DAY_OF_MONTH, 1);
        cal.set(Calendar.HOUR_OF_DAY, k.qe / 60);
        cal.set(Calendar.MINUTE, k.qe % 60);
        return cal.getTimeInMillis();
    }

    static long nextAt(int minuteOfDay, long now) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        cal.set(Calendar.HOUR_OF_DAY, minuteOfDay / 60);
        cal.set(Calendar.MINUTE, minuteOfDay % 60);
        cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= now + 30_000L) cal.add(Calendar.DAY_OF_MONTH, 1);
        return cal.getTimeInMillis();
    }

    static void set(Context c, AlarmManager am, long at, PendingIntent pi) {
        try {
            if (exactOk(c)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    static void scheduleTest(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        set(c, am, System.currentTimeMillis() + 5000, pending(c, KIND_TEST, TEST_ID));
    }

    private static PendingIntent pending(Context c, int kind, int rc) {
        Intent i = new Intent(c, ReminderReceiver.class).putExtra("kind", kind);
        return PendingIntent.getBroadcast(c, rc, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /* ---------- 문구 ---------- */
    static long startOfDay(long t) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(t);
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    static String message(Context c, int kind) {
        SharedPreferences p = prefs(c);
        int streak = p.getInt("streak", 0), due = p.getInt("due", 0);
        long last = p.getLong("last", 0), now = System.currentTimeMillis();
        if (kind == KIND_TEST) return "알림 테스트예요. 정해 둔 대로 이렇게 알려 드려요.";
        boolean today = last >= startOfDay(now);
        boolean yesterday = !today && last >= startOfDay(now) - DAY;
        String dueTxt = due > 0 ? " 복습 " + due + "개가 기다리고 있어요." : "";
        if (kind == KIND_DAILY) {
            if (streak > 0 && yesterday) return "공부할 시간이에요! 지금 5분이면 연속 " + (streak + 1) + "일을 이어 가요.";
            return "공부할 시간이에요. 오늘 레슨 하나만 해 볼까요?" + dueTxt;
        }
        long h = (now - last) / HOUR;
        if (h < 24) {
            if (!today && streak > 0 && yesterday) return "오늘 아직 공부 안 했어요! 지금 하면 연속 " + (streak + 1) + "일이에요.";
            return "마지막 공부 후 " + Math.max(1, h) + "시간이 지났어요. 잊기 전에 5분만 복습해요." ;
        }
        long d = h / 24;
        if (d < 3) return (streak > 0 && yesterday ? "오늘 아직 공부 안 했어요! 지금 5분이면 연속 " + (streak + 1) + "일을 이어 가요." : "하루 넘게 쉬었어요." + (due > 0 ? dueTxt : " 오늘의 복습 하나만 해 볼까요?"));
        if (d < 7) return d + "일째 쉬는 중이에요. 오늘의 복습 15개만 해도 다시 감이 돌아와요.";
        if (d < 14) return "일주일 넘게 못 봤어요. 기다리고 있을게요. 1분만 들러 주세요.";
        if (d < 30) return "2주 만이에요! 배운 내용이 잊히기 전에 잠깐만 복습해요.";
        return "한 달이 지났어요. 처음부터가 아니라 복습부터 천천히 다시 시작해요.";
    }
}
