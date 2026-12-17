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
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Завантажує графік, показує сповіщення і ставить наступний будильник. */
final class Engine {
    static final String DATA = "https://raw.githubusercontent.com/Baskerville42/outage-data-ua/main/data/dnipro.json";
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

    /** Графік ДТЕК, а для днів, яких у ньому ще немає, графік із каналу. */
    static List<Core.Span> spans(SharedPreferences p, String group) {
        TreeMap<Long, String[]> days = new TreeMap<>();
        try { rows(days, new JSONObject(p.getString("chan", "{}")), group); } catch (Exception ignored) { }
        try { rows(days, new JSONObject(p.getString("data", "")).getJSONObject("fact").getJSONObject("data"), group); } catch (Exception ignored) { }
        return Core.spans(days);
    }

    private static void rows(TreeMap<Long, String[]> days, JSONObject all, String group) throws Exception {
        for (Iterator<String> it = all.keys(); it.hasNext(); ) {
            String ts = it.next();
            JSONObject row = all.getJSONObject(ts).optJSONObject("GPV" + group);
            if (row == null) continue;
            String[] v = new String[24];
            for (int h = 1; h <= 24; h++) v[h - 1] = row.optString(String.valueOf(h), "maybe");
            days.put(Long.parseLong(ts), v);
        }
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
            List<Core.Span> was = spans(p, g.group);
            try { load(p); } catch (Exception e) { Log.w("svitlo", "графік", e); }
            try { channel(c, g); } catch (Exception e) { Log.w("svitlo", "канал", e); }
            news(c, g, was);
            fire(c, g);
        }
        now = System.currentTimeMillis();
        long n = Core.next(g, spans(p, g.group), now, done(p));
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
        List<Core.Msg> due = Core.due(g, spans(p, g.group), now, done);
        if (due.isEmpty()) return;
        for (Core.Msg m : due) {
            done.addAll(m.keys);
            if (m.title != null) show(c, 1, m.off ? "off" : "on", m.title,
                    m.body + (emergency(p) ? " Увага: діють екстрені, години можуть не збігтися." : ""), null, Core.quiet(g, now));
        }
        for (Iterator<String> it = done.iterator(); it.hasNext(); )
            if (Long.parseLong(it.next().split(":")[0]) < now - 48 * 60 * Core.MIN) it.remove();
        p.edit().putStringSet("done", done).apply();
    }

    private static void load(SharedPreferences p) throws Exception {
        JSONObject d = new JSONObject(get(DATA));
        JSONObject keep = new JSONObject().put("lastUpdated", d.getString("lastUpdated"))
                .put("fact", d.getJSONObject("fact"));
        keep.getJSONObject("fact").getJSONObject("data");
        p.edit().putString("data", keep.toString()).apply();
    }

    /** Чи зʼявився графік на завтра і чи змінилися вже відомі години. */
    private static void news(Context c, Core.Cfg g, List<Core.Span> was) {
        SharedPreferences p = prefs(c);
        List<Core.Span> is = spans(p, g.group);
        if (is.isEmpty()) return;
        long now = System.currentTimeMillis();
        boolean quiet = Core.quiet(g, now);
        LocalDate today = LocalDate.now(Core.KYIV), next = today.plusDays(1);
        for (LocalDate t : new LocalDate[]{today, next}) {
            String a = Core.ranges(was, t), b = Core.ranges(is, t);
            if (b == null || b.equals(a) || (a == null && t.equals(today))) continue;
            log(p, t, a, b, now);
        }
        if (!g.changes) return;
        if (Core.changed(was, is, now)) {
            String a = Core.ranges(was, today), b = Core.ranges(is, today);
            boolean now1 = a != null && b != null && !a.equals(b);
            if (!now1) { a = Core.ranges(was, next); b = Core.ranges(is, next); }
            show(c, 2, "change", "ДТЕК змінив графік на " + (now1 ? "сьогодні" : "завтра"),
                    a == null || b == null ? Core.upcoming(is, now) : "Було: " + a + ".\nСтало: " + b + ".", null, quiet);
        }
        String off = Core.dayOff(is, next);
        if (off == null || next.toString().equals(p.getString("told", ""))) return;
        p.edit().putString("told", next.toString()).apply();
        if (Core.dayOff(was, next) == null) show(c, 5, "change", "Є графік на завтра", off, null, quiet);
    }

    /** Журнал змін графіка за дві доби, його показує сторінка. */
    private static void log(SharedPreferences p, LocalDate day, String was, String is, long now) {
        JSONArray out = new JSONArray();
        try {
            JSONArray old = new JSONArray(p.getString("log", "[]"));
            for (int i = 0; i < old.length(); i++)
                if (now - old.getJSONObject(i).getLong("at") < 48 * 60 * Core.MIN) out.put(old.getJSONObject(i));
            out.put(new JSONObject().put("at", now).put("day", day.toString()).put("was", was == null ? JSONObject.NULL : was).put("is", is));
        } catch (Exception e) { return; }
        p.edit().putString("log", out.toString()).apply();
    }

    /** Чи діють зараз екстрені на все місто. Без новин понад 12 годин вважаємо, що ні. */
    static boolean emergency(SharedPreferences p) {
        return p.getInt("city", 0) == 1 && System.currentTimeMillis() - p.getLong("cityAt", 0) < 12 * 60 * Core.MIN;
    }

    /** Читає канал: нові аварійки та графік на дні, яких ДТЕК у джерелі ще не має. */
    private static void channel(Context c, Core.Cfg g) throws Exception {
        List<Channel.Post> posts = Channel.posts(get(Channel.URL));
        if (posts.isEmpty()) throw new IOException("порожня стрічка");
        SharedPreferences p = prefs(c);
        long last = p.getLong("post", -1), max = Math.max(last, 0), now = System.currentTimeMillis();
        LocalDate today = LocalDate.now(Core.KYIV);

        JSONObject chan = new JSONObject(), old = new JSONObject(p.getString("chan", "{}"));
        for (Iterator<String> it = old.keys(); it.hasNext(); ) {
            String ts = it.next();
            if (Long.parseLong(ts) * 1000 > now - 24 * 60 * Core.MIN) chan.put(ts, old.getJSONObject(ts));
        }
        TreeMap<Long, JSONObject> keep = new TreeMap<>();
        JSONArray before = new JSONObject(p.getString("alerts", "{}")).optJSONArray("posts");
        for (int i = 0; before != null && i < before.length(); i++) keep.put(before.getJSONObject(i).getLong("id"), before.getJSONObject(i));

        for (Channel.Post x : posts) {
            max = Math.max(max, x.id);
            Channel.Day d = Channel.day(x);
            if (d != null && !d.date.isBefore(today) && !d.date.isAfter(today.plusDays(1))) {
                String ts = String.valueOf(d.date.atStartOfDay(Core.KYIV).toEpochSecond());
                JSONObject rows = chan.has(ts) ? chan.getJSONObject(ts) : new JSONObject();
                for (Map.Entry<String, char[]> e : d.groups.entrySet()) {
                    JSONObject row = new JSONObject();
                    for (int h = 0; h < 24; h++) row.put(String.valueOf(h + 1), Channel.value(e.getValue()[h * 2], e.getValue()[h * 2 + 1]));
                    rows.put("GPV" + e.getKey(), row);
                }
                chan.put(ts, rows);
            }
            Channel.Alert a = Channel.alert(x);
            if (a == null) { keep.remove(x.id); continue; }
            keep.put(x.id, new JSONObject().put("id", String.valueOf(a.id)).put("at", Instant.ofEpochMilli(a.at).toString())
                    .put("text", a.text).put("groups", new JSONArray(a.groups)).put("home", a.home).put("near", a.near)
                    .put("over", a.over).put("city", a.city).put("part", a.part).put("until", a.until == 0 ? JSONObject.NULL : Instant.ofEpochMilli(a.until).toString()));
            // Старі пости не розсилаємо: після ночі без інтернету вони вже нікому не треба.
            if (last >= 0 && x.id > last && g.alerts && a.mine(g.group) && now - a.at < 120 * Core.MIN)
                show(c, 3, "alert", a.over ? "Аварійку ніби зняли" : "Аварійка", a.text,
                        "https://t.me/vklyuchatel_dnepr_svet/" + a.id, Core.quiet(g, now));
        }
        JSONArray out = new JSONArray();
        int city = 0; long cityAt = 0;
        for (JSONObject o : keep.values()) {
            long at = Instant.parse(o.getString("at")).toEpochMilli();
            if (now - at < 24 * 60 * Core.MIN) out.put(o);
            if (o.optInt("city") != 0) { city = o.getInt("city"); cityAt = at; }
        }
        // Повідомляємо про підсумок, а не про кожен пост: уточнення часто приходить за хвилину.
        int before1 = emergency(p) ? 1 : 0;
        if (city != 0) p.edit().putInt("city", city).putLong("cityAt", cityAt).apply();
        if (last >= 0 && g.alerts && now - cityAt < 120 * Core.MIN) {
            if (city == 1 && before1 == 0)
                show(c, 6, "alert", "Екстрені відключення в Дніпрі", "За командою Укренерго. Погодинний графік зараз не діє.", null, Core.quiet(g, now));
            if (city == -1 && before1 == 1)
                show(c, 6, "alert", "Екстрені скасували", "Знову діє графік. " + Core.upcoming(spans(p, g.group), now), null, Core.quiet(g, now));
        }
        p.edit().putLong("post", max).putString("chan", chan.toString())
                .putString("alerts", new JSONObject().put("checked", Instant.ofEpochMilli(now).toString()).put("posts", out).toString()).apply();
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
