package ua.flr.svitlo;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Розбір публічної стрічки Telegram-каналу: аварійки та графіки ДТЕК. Без Android. */
final class Channel {
    static final String URL = "https://t.me/s/vklyuchatel_dnepr_svet";

    static final class Post { long id, at; String text = ""; }

    static final class Alert {
        long id, at, until; String text; TreeSet<String> groups = new TreeSet<>(); boolean home, near, over, part;
        /** Екстрені на все місто: 1 ввели, -1 скасували, 0 не про це. */
        int city;
        boolean mine(String group) { return city == 0 && (home || groups.contains(group) || ((near || part) && groups.isEmpty())); }
    }

    /** Графік на одну добу: група -> 48 півгодин, '0' немає, '1' є. */
    static final class Day { LocalDate date; final Map<String, char[]> groups = new LinkedHashMap<>(); }

    private static Pattern p(String s) { return Pattern.compile(s, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }

    private static final Pattern HOME = p("бер[её]зин"),
            NEAR = p("індустріальн|индустриальн|лів\\p{L}+ берег|лев\\p{L}+ берег|лівобереж|левобереж"),
            EMERG = p("екстрен|экстрен|аварі|авари|ремонтн"),
            OVER = p("зняв|знято|скасо|снят|отмен|(?:світло|електропостачання) (?:вже )?(?:відновлено|повернули)"),
            NOTE = p("може не (?:застосов|діяти|діє)|https?://|t\\.me/|підпис|подпис"),
            WATER = p("водопостач|водоканал|подач\\p{L}+ води"),
            EXTRA = p("екстрен|экстрен"),
            TOWN = p("(?<!\\p{L})дніпр[оаіу](?!\\p{L})"),
            REGION = p("дніпропетровщин|дніпропетровськ\\p{L}+ обл"),
            CANCEL = p("скасо|знят|зняв|припинен|поверта|повернен"),
            START = p("застосов|введен|введено|діють|запровад"),
            SOON = p("через \\d+ (?:хв|мин|год)"),
            GROUP = p("(?<![\\d.:])((?:1[0-8]|[1-9])\\.1)(?![\\d.]*\\d)"),
            RANGE = p("(\\d{1,2}):(\\d\\d)\\s*[-–—]\\s*(\\d{1,2}):(\\d\\d)"),
            UNTIL = p("(?<![\\p{L}\\d])до\\s*~?\\s*([01]?\\d|2[0-4])[:.]([0-5]\\d)(?!\\d)"),
            DATE = p("(?<!\\d)(\\d\\d)\\.(\\d\\d)\\.(20\\d\\d)(?!\\d)"),
            HEAD = p("груп[аи]"),
            TAG = Pattern.compile("<[^>]*>"),
            TIME = Pattern.compile("<time[^>]* datetime=\"([^\"]+)\"");

    static List<Post> posts(String html) {
        List<Post> out = new ArrayList<>();
        String[] parts = html.split("data-post=\"");
        for (int i = 1; i < parts.length; i++) {
            String s = parts[i];
            Post x = new Post();
            Matcher t = TIME.matcher(s);
            while (t.find()) {
                try { x.at = OffsetDateTime.parse(t.group(1)).toInstant().toEpochMilli(); } catch (DateTimeException ignored) { }
            }
            try { x.id = Long.parseLong(s.substring(s.indexOf('/') + 1, s.indexOf('"'))); } catch (RuntimeException e) { continue; }
            int a = s.indexOf("js-message_text");
            if (a >= 0) x.text = text(s.substring(s.indexOf('>', a) + 1));
            if (x.at > 0) out.add(x);
        }
        return out;
    }

    private static String text(String s) {
        StringBuilder b = new StringBuilder();
        Matcher m = TAG.matcher(s);
        int from = 0, depth = 1;
        while (m.find()) {
            b.append(s, from, m.start());
            from = m.end();
            String g = m.group().toLowerCase();
            if (g.startsWith("<br")) b.append('\n');
            else if (g.startsWith("<div")) depth++;
            else if (g.startsWith("</div") && --depth == 0) break;
        }
        Matcher e = Pattern.compile("&(#x?[0-9a-fA-F]+|\\w+);").matcher(b);
        StringBuffer o = new StringBuffer();
        while (e.find()) {
            String k = e.group(1), v = e.group();
            try {
                if (k.startsWith("#x")) v = new String(Character.toChars(Integer.parseInt(k.substring(2), 16)));
                else if (k.startsWith("#")) v = new String(Character.toChars(Integer.parseInt(k.substring(1))));
                else if (k.equals("amp")) v = "&";
                else if (k.equals("lt")) v = "<";
                else if (k.equals("gt")) v = ">";
                else if (k.equals("quot")) v = "\"";
                else if (k.equals("nbsp")) v = " ";
            } catch (RuntimeException ignored) { }
            e.appendReplacement(o, Matcher.quoteReplacement(v));
        }
        e.appendTail(o);
        return o.toString().replaceAll("[ \\t\\u00a0]+", " ").trim();
    }

    private static int count(Pattern p, String s) { int n = 0; for (Matcher m = p.matcher(s); m.find(); ) n++; return n; }

    private static boolean cekOnly(String s) { return s.contains("ЦЕК") && !s.contains("ДТЕК"); }

    static int city(String s) {
        if (!EXTRA.matcher(s).find() || GROUP.matcher(s).find() || RANGE.matcher(s).find() || s.toLowerCase().contains("частин")) return 0;
        boolean town = TOWN.matcher(s).find();
        if (!town && !REGION.matcher(s).find() && !s.toLowerCase().contains("решт")) return 0;
        // «У Нікополі екстрені, для решти області графіки»: у Дніпрі екстрених немає.
        if (!town && s.toLowerCase().contains("решт")) return -1;
        return CANCEL.matcher(s).find() ? -1 : START.matcher(s).find() ? 1 : 0;
    }

    static Alert alert(Post x) {
        StringBuilder b = new StringBuilder();
        for (String l : x.text.split("\n")) if (!l.trim().isEmpty() && !NOTE.matcher(l).find()) b.append(l.trim()).append('\n');
        String s = b.toString().trim();
        // Графіки й нагадування «через 30 хвилин» не є аварійками.
        if (!EMERG.matcher(s).find() || count(RANGE, s) >= 4 || SOON.matcher(s).find() || cekOnly(s) || WATER.matcher(s).find()) return null;
        Alert a = new Alert();
        a.id = x.id;
        a.at = x.at;
        a.text = s.length() > 400 ? s.substring(0, 400) + "…" : s;
        for (Matcher m = GROUP.matcher(s); m.find(); ) a.groups.add(m.group(1));
        a.home = HOME.matcher(s).find();
        a.near = NEAR.matcher(s).find();
        a.over = OVER.matcher(s).find();
        a.city = city(s);
        a.part = s.toLowerCase().contains("частин") && TOWN.matcher(s).find();
        for (Matcher m = UNTIL.matcher(s); m.find(); ) {
            int mins = Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
            ZonedDateTime at = java.time.Instant.ofEpochMilli(x.at).atZone(Core.KYIV);
            ZonedDateTime u = at.toLocalDate().atStartOfDay(Core.KYIV).plusMinutes(mins);
            if (u.isBefore(at.minusMinutes(30))) u = u.plusDays(1);
            a.until = u.toInstant().toEpochMilli();
        }
        return a;
    }

    /** Графік ДТЕК із поста або null. Усе сумнівне відкидаємо: краще нічого, ніж неправильні години. */
    static Day day(Post x) {
        String s = x.text;
        if (!s.contains("ДТЕК") || s.contains("ЦЕК")) return null;
        Day d = new Day();
        try {
            for (Matcher m = DATE.matcher(s); m.find(); ) {
                LocalDate v = LocalDate.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
                if (d.date != null && !d.date.equals(v)) return null;
                d.date = v;
            }
        } catch (DateTimeException e) { return null; }
        if (d.date == null) return null;
        List<String> now = new ArrayList<>();
        for (String l : s.split("\n")) {
            if (HEAD.matcher(l).find() && GROUP.matcher(l).find()) {
                now = new ArrayList<>();
                for (Matcher m = GROUP.matcher(l); m.find(); ) now.add(m.group(1));
            }
            for (Matcher m = RANGE.matcher(l); m.find(); ) {
                int a = slot(m.group(1), m.group(2)), b = slot(m.group(3), m.group(4));
                if (b == 0) b = 48;
                if (a < 0 || b < 0 || a >= b || now.isEmpty()) return null;
                for (String g : now) {
                    char[] r = d.groups.get(g);
                    if (r == null) { r = new char[48]; Arrays.fill(r, '1'); d.groups.put(g, r); }
                    Arrays.fill(r, a, b, '0');
                }
            }
        }
        return d.groups.isEmpty() ? null : d;
    }

    private static int slot(String h, String m) {
        int t = Integer.parseInt(h) * 60 + Integer.parseInt(m);
        return t % 30 != 0 || t > 1440 ? -1 : t / 30;
    }

    static String value(char a, char b) { return a == '0' ? (b == '0' ? "no" : "first") : b == '0' ? "second" : "yes"; }
}
