package ua.flr.svitlo;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;

/** Розрахунок сповіщень. Без Android, щоб можна було перевірити окремо. */
final class Core {
    static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");
    static final long MIN = 60_000L;

    static final class Cfg {
        String group = "";
        int[] off = {30, 10}, on = {10};
        boolean quiet = true, alerts = true, changes = true;
        int qa = 23, qb = 7;
    }

    /** s: '0' немає, '1' є, '?' можливо. */
    static final class Span {
        final char s; final long a; long b;
        Span(char s, long a, long b) { this.s = s; this.a = a; this.b = b; }
    }

    static final class Msg {
        String title, body; boolean off; final List<String> keys = new ArrayList<>();
    }

    static String half(String v) {
        switch (v) {
            case "yes": return "11";
            case "no": return "00";
            case "first": return "01";
            case "second": return "10";
            case "mfirst": return "?1";
            case "msecond": return "1?";
            default: return "??";
        }
    }

    /** days: початок доби в секундах -> 24 значення ДТЕК. */
    static List<Span> spans(SortedMap<Long, String[]> days) {
        List<Span> out = new ArrayList<>();
        for (Map.Entry<Long, String[]> e : days.entrySet()) {
            LocalDate d = Instant.ofEpochSecond(e.getKey()).atZone(KYIV).toLocalDate();
            for (int i = 0; i < 48; i++) {
                char s = half(e.getValue()[i / 2]).charAt(i % 2);
                long a = at(d, i), b = at(d, i + 1);
                Span last = out.isEmpty() ? null : out.get(out.size() - 1);
                if (last != null && last.s == s && last.b == a) last.b = b;
                else out.add(new Span(s, a, b));
            }
        }
        return out;
    }

    private static long at(LocalDate d, int slot) {
        if (slot == 48) { d = d.plusDays(1); slot = 0; }
        return d.atTime(slot / 2, slot % 2 * 30).atZone(KYIV).toInstant().toEpochMilli();
    }

    static String clock(long ms) {
        ZonedDateTime z = Instant.ofEpochMilli(ms).atZone(KYIV);
        return String.format("%02d:%02d", z.getHour(), z.getMinute());
    }

    static String dur(long m) {
        long h = m / 60; m %= 60;
        return h == 0 ? m + " хв" : h + " год" + (m > 0 ? " " + m + " хв" : "");
    }

    static String length(List<Span> sp, int i) {
        Span x = sp.get(i);
        boolean known = i + 1 < sp.size() && sp.get(i + 1).a == x.b;
        String t = dur((x.b - x.a) / MIN), end = clock(x.b);
        return known ? "приблизно " + t + ", до " + (end.equals("00:00") ? "24:00" : end)
                     : "щонайменше " + t + ", далі графіка ще немає";
    }

    static String describe(List<Span> sp, int i) {
        boolean off = sp.get(i).s == '0';
        String r = (off ? "Без світла " : "Світло буде ") + length(sp, i) + ".";
        if (off && i + 1 < sp.size() && sp.get(i + 1).a == sp.get(i).b && sp.get(i + 1).s == '1')
            r += " Потім світло " + length(sp, i + 1) + ".";
        return r;
    }

    private static boolean event(List<Span> sp, int i) {
        return i > 0 && sp.get(i).s != '?' && sp.get(i - 1).b == sp.get(i).a;
    }

    private static String key(Span x, int lead) { return x.a + ":" + x.s + ":" + lead; }

    /** Що показати просто зараз. Ключі з keys треба додати в done, навіть якщо title порожній. */
    static List<Msg> due(Cfg c, List<Span> sp, long now, Set<String> done) {
        List<Msg> out = new ArrayList<>();
        for (int i = 0; i < sp.size(); i++) {
            Span x = sp.get(i);
            if (!event(sp, i) || now >= x.a + 3 * MIN) continue;
            Msg m = new Msg();
            int nearest = Integer.MAX_VALUE; long soon = Long.MAX_VALUE;
            for (int lead : x.s == '0' ? c.off : c.on) {
                if (done.contains(key(x, lead))) continue;
                long fire = x.a - lead * MIN;
                if (fire <= now + 1000) { m.keys.add(key(x, lead)); nearest = Math.min(nearest, lead); }
                else soon = Math.min(soon, fire - now);
            }
            if (m.keys.isEmpty()) continue;
            long mins = Math.round((x.a - now) / (double) MIN);
            m.off = x.s == '0';
            boolean late = nearest - mins > 1;
            boolean passed = mins < 1 && nearest != 0;          // подія вже сталася, а «зараз» не просили
            if (!passed && !(late && soon < 5 * MIN)) {
                String verb = m.off ? "вимкнуть" : "ввімкнуть";
                m.title = mins < 1 ? "Зараз мають " + (m.off ? "вимкнути" : "ввімкнути") + " світло"
                                   : "Через " + dur(mins) + " " + verb + " світло";
                m.body = "О " + clock(x.a) + " за графіком. " + describe(sp, i);
            }
            out.add(m);
        }
        return out;
    }

    /** Коли прокинутися для наступного сповіщення, або 0. */
    static long next(Cfg c, List<Span> sp, long now, Set<String> done) {
        long best = 0;
        for (int i = 0; i < sp.size(); i++) {
            Span x = sp.get(i);
            if (!event(sp, i)) continue;
            for (int lead : x.s == '0' ? c.off : c.on) {
                long fire = x.a - lead * MIN;
                if (fire > now && !done.contains(key(x, lead)) && (best == 0 || fire < best)) best = fire;
            }
        }
        return best;
    }

    static char state(List<Span> sp, long t) {
        for (Span x : sp) if (x.a <= t && t < x.b) return x.s;
        return ' ';
    }

    /** Чи змінилися години, які вже були відомі раніше. */
    static boolean changed(List<Span> old, List<Span> now, long t) {
        if (old.isEmpty() || now.isEmpty()) return false;
        long end = Math.min(old.get(old.size() - 1).b, now.get(now.size() - 1).b);
        for (t += MIN; t < end; t += 30 * MIN) {
            char a = state(old, t), b = state(now, t);
            if (a != ' ' && b != ' ' && a != b) return true;
        }
        return false;
    }

    /** Найближча зміна, текстом. */
    static String upcoming(List<Span> sp, long now) {
        for (int i = 0; i < sp.size(); i++)
            if (event(sp, i) && sp.get(i).a > now)
                return "О " + clock(sp.get(i).a) + (sp.get(i).s == '0' ? " вимкнуть. " : " ввімкнуть. ") + describe(sp, i);
        return "Подивись новий графік у застосунку.";
    }

    /** Години без світла за добу, що починається о day, або null, якщо графіка ще немає. */
    static String dayOff(List<Span> sp, LocalDate date) {
        String r = ranges(sp, date);
        if (r == null) return null;
        long a = at(date, 0), b = at(date, 48), sum = 0;
        for (Span x : sp) if (x.s == '0') sum += Math.max(0, Math.min(x.b, b) - Math.max(x.a, a));
        return sum == 0 ? "Відключень за графіком немає." : "Без світла: " + r + ". Разом " + dur(sum / MIN) + ".";
    }

    /** «01:00–07:30, 10:00–16:30» або null, якщо графіка на цей день немає. */
    static String ranges(List<Span> sp, LocalDate date) {
        long a = at(date, 0), b = at(date, 48);
        if (state(sp, a) == ' ' || state(sp, b - MIN) == ' ') return null;
        StringBuilder r = new StringBuilder();
        for (Span x : sp) {
            long from = Math.max(x.a, a), to = Math.min(x.b, b);
            if (x.s != '0' || from >= to) continue;
            r.append(r.length() == 0 ? "" : ", ").append(clock(from)).append('–').append(to == b ? "24:00" : clock(to));
        }
        return r.length() == 0 ? "без відключень" : r.toString();
    }

    static boolean quiet(Cfg c, long now) {
        int h = Instant.ofEpochMilli(now).atZone(KYIV).getHour();
        return c.quiet && c.qa != c.qb && (c.qa < c.qb ? h >= c.qa && h < c.qb : h >= c.qa || h < c.qb);
    }
}
