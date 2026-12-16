package ua.flr.svitlo;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/** Завантажує графік, показує сповіщення і ставить наступний будильник. */
final class Engine {
    static final String DATA = "https://raw.githubusercontent.com/Baskerville42/outage-data-ua/main/data/dnipro.json";
    static final String ALERTS = "https://raw.githubusercontent.com/FLR87/svitlo/data/alerts.json";
    static final String TEST = "ua.flr.svitlo.TEST";

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("svitlo", Context.MODE_PRIVATE); }

    static int[] ints(JSONArray a) {
        int[] r = new int[a == null ? 0 : a.length()];
        for (int i = 0; i < r.length; i++) r[i] = a.optInt(i);
        return r;
    }

    static JSONObject settings(Context c) {
        try { return new JSONObject(prefs(c).getString("settings", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    static Core.Cfg cfg(Context c) {
        JSONObject j = settings(c);
        Core.Cfg g = new Core.Cfg();
        g.group = j.optString("group", "");
        if (j.has("off")) g.off = ints(j.optJSONArray("off"));
        if (j.has("on")) g.on = ints(j.optJSONArray("on"));
        g.quiet = j.optBoolean("quiet", true);
        g.qa = j.optInt("qa", 23);
        g.qb = j.optInt("qb", 7);
        g.alerts = j.optBoolean("alerts", true);
        g.changes = j.optBoolean("changes", true);
        return g;
    }

    static List<Core.Span> spans(String json, String group) {
        TreeMap<Long, String[]> days = new TreeMap<>();
        try {
            JSONObject all = new JSONObject(json).getJSONObject("fact").getJSONObject("data");
            for (Iterator<String> it = all.keys(); it.hasNext(); ) {
                String ts = it.next();
                JSONObject row = all.getJSONObject(ts).optJSONObject("GPV" + group);
                if (row == null) continue;
                String[] v = new String[24];
                for (int h = 1; h <= 24; h++) v[h - 1] = row.optString(String.valueOf(h), "maybe");
                days.put(Long.parseLong(ts), v);
            }
        } catch (Exception e) { days.clear(); }
        return Core.spans(days);
    }

    static String get(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(10000);
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
            return o.toString("UTF-8");
        } finally { h.disconnect(); }
    }

    static synchronized void run(Context c, boolean fetch) {
        Core.Cfg g = cfg(c);
        if (g.group.isEmpty()) return;
        // Спершу бронюємо наступне пробудження: навіть якщо далі щось впаде, ланцюжок не обірветься.
        wake(c, System.currentTimeMillis() + 30 * Core.MIN);
        fire(c, g);
        SharedPreferences p = prefs(c);
        long now = System.currentTimeMillis();
        if (fetch && Math.abs(now - p.getLong("tried", 0)) > 3 * Core.MIN) {
            p.edit().putLong("tried", now).apply();
            try { load(c, g); } catch (Exception e) { Log.w("svitlo", "графік", e); }
            try { alerts(c, g); } catch (Exception e) { Log.w("svitlo", "аварійки", e); }
            fire(c, g);
        }
        now = System.currentTimeMillis();
        long n = Core.next(g, spans(p.getString("data", ""), g.group), now, done(p));
        p.edit().putLong("next", n).apply();
        long t = now + 30 * Core.MIN;
        if (n > 0) {
            t = Math.min(t, n);
            // За 4 хвилини до сповіщення перепитуємо графік, щоб не збрехати.
            if (n - 4 * Core.MIN > now + Core.MIN) t = Math.min(t, n - 4 * Core.MIN);
        }
        wake(c, t);
    }

    private static Set<String> done(SharedPreferences p) { return new HashSet<>(p.getStringSet("done", new HashSet<>())); }

    private static void fire(Context c, Core.Cfg g) {
        SharedPreferences p = prefs(c);
        long now = System.currentTimeMillis();
        Set<String> done = done(p);
        List<Core.Msg> due = Core.due(g, spans(p.getString("data", ""), g.group), now, done);
        if (due.isEmpty()) return;
        for (Core.Msg m : due) {
            done.addAll(m.keys);
            if (m.title != null) show(c, 1, m.off ? "off" : "on", m.title, m.body, null, Core.quiet(g, now));
        }
        for (Iterator<String> it = done.iterator(); it.hasNext(); )
            if (Long.parseLong(it.next().split(":")[0]) < now - 48 * 60 * Core.MIN) it.remove();
        p.edit().putStringSet("done", done).apply();
    }

    private static void load(Context c, Core.Cfg g) throws Exception {
        String s = get(DATA);
        JSONObject d = new JSONObject(s);
        JSONObject keep = new JSONObject().put("lastUpdated", d.getString("lastUpdated"))
                .put("fact", d.getJSONObject("fact"));
        keep.getJSONObject("fact").getJSONObject("data");
        SharedPreferences p = prefs(c);
        long now = System.currentTimeMillis();
        List<Core.Span> was = spans(p.getString("data", ""), g.group), is = spans(keep.toString(), g.group);
        p.edit().putString("data", keep.toString()).putLong("fetched", now).apply();
        if (g.changes && Core.changed(was, is, now))
            show(c, 2, "change", "ДТЕК змінив графік", Core.upcoming(is, now), null, Core.quiet(g, now));
    }

    private static void alerts(Context c, Core.Cfg g) throws Exception {
        JSONArray a = new JSONObject(get(ALERTS)).getJSONArray("posts");
        SharedPreferences p = prefs(c);
        long last = p.getLong("post", -1), max = Math.max(last, 0), now = System.currentTimeMillis();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            long id = Long.parseLong(o.getString("id"));
            max = Math.max(max, id);
            if (last < 0 || id <= last || !g.alerts) continue;
            List<String> groups = new ArrayList<>();
            JSONArray gs = o.getJSONArray("groups");
            for (int k = 0; k < gs.length(); k++) groups.add(gs.getString(k));
            if (o.optBoolean("home") || groups.contains(g.group) || (o.optBoolean("near") && groups.isEmpty()))
                show(c, 3, "alert", o.optBoolean("over") ? "Аварійку ніби зняли" : "Аварійка", o.getString("text"),
                        "https://t.me/vklyuchatel_dnepr_svet/" + id, Core.quiet(g, now));
        }
        p.edit().putLong("post", max).apply();
    }

    static void show(Context c, int id, String kind, String title, String body, String link, boolean quiet) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        channel(nm, "off", "Вимкнення світла", NotificationManager.IMPORTANCE_HIGH);
        channel(nm, "on", "Ввімкнення світла", NotificationManager.IMPORTANCE_HIGH);
        channel(nm, "alert", "Аварійки", NotificationManager.IMPORTANCE_HIGH);
        channel(nm, "change", "Зміни графіка", NotificationManager.IMPORTANCE_DEFAULT);
        channel(nm, "quiet", "Тихі години", NotificationManager.IMPORTANCE_LOW);
        Intent i = link == null ? new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                : new Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, id, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(id, new Notification.Builder(c, quiet ? "quiet" : kind)
                .setSmallIcon(R.drawable.n).setColor(0xffffc93d)
                .setContentTitle(title).setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(pi).setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC).build());
    }

    private static void channel(NotificationManager nm, String id, String name, int level) {
        nm.createNotificationChannel(new NotificationChannel(id, name, level));
    }

    static boolean exact(Context c) {
        return Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    private static void wake(Context c, long t) { alarm(c, t, new Intent(c, Tick.class), 1); }

    static void test(Context c) {
        alarm(c, System.currentTimeMillis() + Core.MIN, new Intent(c, Tick.class).setAction(TEST), 2);
    }

    private static void alarm(Context c, long t, Intent i, int code) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (exact(c)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
    }
}
