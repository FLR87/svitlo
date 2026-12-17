package ua.flr.svitlo;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Перевірка розбору: спершу зразки, потім (з адресою) жива стрічка. */
public class Check {
    static String post(int id, String at, String t) {
        return "<div class=\"m\" data-post=\"x/" + id + "\"><div class=\"tgme_widget_message_text js-message_text\" dir=\"auto\">" + t.replace("\n", "<br/>")
                + "</div><time datetime=\"" + at + "\" class=\"time\">1</time></div>";
    }
    static int city(String t) { return Channel.alert(Channel.posts(post(1, "2026-12-17T20:16:00+00:00", t)).get(0)).city; }
    static void ok(boolean b, String what) { if (!b) throw new AssertionError(what); System.out.println("ок: " + what); }
    static String off(Channel.Day d, String g) {
        TreeMap<Long, String[]> m = new TreeMap<>();
        String[] v = new String[24]; char[] r = d.groups.get(g);
        for (int h = 0; h < 24; h++) v[h] = Channel.value(r[h * 2], r[h * 2 + 1]);
        m.put(d.date.atStartOfDay(Core.KYIV).toEpochSecond(), v);
        return Core.dayOff(Core.spans(m), d.date);
    }
    public static void main(String[] x) throws Exception {
        String foot = "\n△ Під час екстрених відключень графік може не застосовуватися.";
        List<Channel.Post> p = Channel.posts("<html>"
            + post(1, "2026-12-16T19:48:00+00:00", "<b>◷ Графік відключень · 17.12.2026</b>\n⟡ ДТЕК · Дніпропетровська область\n◇ ГРУПИ 1.1 · 14.1\n◷ 01:00–07:30\n◷ 10:00–16:30\n◷ 19:00–24:00\n◇ ГРУПА 2.1\n◷ 03:30–10:00" + foot)
            + post(2, "2026-12-16T13:30:00+00:00", "⟡ ДТЕК · Через 30 хвилин\n◇ ГРУПИ 1.1 · 14.1\n◷ 16:00–22:30" + foot)
            + post(3, "2026-12-16T19:30:00+00:00", "◷ Графік відключень · 17.12.2026\n⟡ ЦЕК\n◇ ГРУПА 1.1\n◷ 00:00–05:30")
            + post(4, "2026-12-16T12:01:34+00:00", "Аварійні відключення\nГрупи 13.1 та 14.1, частина лівого берега &amp; інше.\nВідновлення — приблизно до 15:30.")
            + post(5, "2026-12-16T21:00:00+00:00", "Аварійні роботи, вул. Березинська, до 01:00")
            + post(6, "2026-12-16T21:00:00+00:00", "ДТЕК 17.12.2026\nГРУПА 1.1\n01:15–02:00"));
        ok(p.size() == 6, "усі пости прочитані");
        Channel.Day d = Channel.day(p.get(0));
        ok(d.date.equals(LocalDate.of(2026, 12, 17)) && off(d, "14.1").equals("Без світла: 01:00–07:30, 10:00–16:30, 19:00–24:00. Разом 18 год."), "графік 14.1: " + off(d, "14.1"));
        ok(off(d, "2.1").contains("03:30–10:00"), "групи не змішані");
        ok(Channel.alert(p.get(0)) == null && Channel.alert(p.get(1)) == null, "графік і нагадування не аварійки");
        ok(Channel.day(p.get(1)) == null && Channel.day(p.get(2)) == null && Channel.day(p.get(5)) == null, "без дати, ЦЕК і дивні хвилини відкинуті");
        Channel.Alert a = Channel.alert(p.get(3));
        ok(a.mine("14.1") && !a.mine("2.1") && Core.clock(a.until).equals("15:30") && a.text.contains("& інше"), "аварійка для 14.1 до 15:30");
        a = Channel.alert(p.get(4));
        ok(a.home && a.mine("9.1") && Core.clock(a.until).equals("01:00") && a.until > a.at, "Березинська до 01:00 наступної доби");
        String tail = "\nГрафік відключень - https://t.me/+x";
        ok(city("Шановні споживачі м. Дніпро‼️\nЗа командою НЕК \"Укренерго\" застосовуються екстрені відключення. Графіки не діють." + tail) == 1, "екстрені в місті");
        ok(city("Дніпропетровщина: за командою Укренерго застосовані екстрені відключення\nГрафіки не діють" + tail) == 1, "екстрені в області");
        ok(city("Шановні споживачі м.Дніпро!\nЕкстрені відключення скасовуються. Повертаємося до графіків." + tail) == -1, "екстрені скасовано");
        ok(city("△ ЕКСТРЕНІ ВІДКЛЮЧЕННЯ\n⟡ ДТЕК · Дніпропетровська область\nВведено екстрені відключення електроенергії.\n↳ Планові графіки тимчасово можуть не застосовуватися.\nПро відновлення роботи за графіками повідомимо додатково.") == 1, "шаблон ДТЕК");
        ok(city("За наказом НЕК Укренерго у Нікополі діють екстрені відключення світла. Тут графіки не діють.\nДля решти області продовжуються стабілізаційні відключення.") == -1, "лише Нікополь");
        ok(city("У частині м. Дніпро діють екстрені відключення") == 0, "частина міста не все місто");
        ok(Channel.alert(Channel.posts(post(1, "2026-12-17T10:07:00+00:00", "Вул. Березинська: припинено водопостачання через аварійні роботи")).get(0)) == null, "вода не світло");
        if (x.length == 0) return;
        java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(x[0]).openConnection();
        List<Channel.Post> live = Channel.posts(new String(h.getInputStream().readAllBytes(), "UTF-8"));
        System.out.println("Жива стрічка, постів: " + live.size());
        for (Channel.Post q : live) {
            Channel.Day y = Channel.day(q);
            if (y != null) { System.out.println(q.id + " графік " + y.date); for (Map.Entry<String, char[]> e : y.groups.entrySet()) System.out.println("   " + e.getKey() + " " + off(y, e.getKey())); }
            Channel.Alert z = Channel.alert(q);
            if (z != null) System.out.println(q.id + " аварійка групи " + z.groups + " місто " + z.city + " поруч " + (z.home || z.near) + " | " + z.text.replace("\n", " / "));
        }
    }
}
