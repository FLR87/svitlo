"""Читає публічну стрічку Telegram-каналу і складає повідомлення про аварійки в alerts.json."""
import json, os, re, sys, urllib.request
from datetime import datetime, timedelta, timezone
from html.parser import HTMLParser
from zoneinfo import ZoneInfo

CHANNEL = "vklyuchatel_dnepr_svet"
PREV = "https://raw.githubusercontent.com/FLR87/svitlo/data/alerts.json"
HOME = re.compile(r"бер[её]зин", re.I)
NEAR = re.compile(r"індустріальн|индустриальн|лів\w+ берег|лев\w+ берег|лівобереж|левобереж", re.I)
EMERG = re.compile(r"екстрен|экстрен|аварі|авари|ремонтн", re.I)
OVER = re.compile(r"зняв|знято|скасо|снят|отмен|(?:світло|електропостачання) (?:вже )?(?:відновлено|повернули)", re.I)
GROUP = re.compile(r"(?<![\d.:])((?:1[0-8]|[1-9])\.1)(?![\d.]*\d)")
RANGE = re.compile(r"\d{1,2}:\d\d\s*[-–—]\s*\d{1,2}:\d\d")
UNTIL = re.compile(r"(?<!\w)до\s*~?\s*([01]?\d|2[0-4])[:.]([0-5]\d)(?!\d)", re.I)
KYIV = ZoneInfo("Europe/Kyiv")


class Feed(HTMLParser):
    def __init__(self):
        super().__init__()
        self.posts, self.cur, self.depth = [], None, 0

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if a.get("data-post"):
            self.cur = {"id": a["data-post"].split("/")[-1], "text": "", "at": None}
            self.posts.append(self.cur)
        if not self.cur:
            return
        if tag == "br" and self.depth:
            self.cur["text"] += "\n"
        if tag == "div":
            if self.depth:
                self.depth += 1
            elif "js-message_text" in (a.get("class") or ""):
                self.depth = 1
        if tag == "time" and a.get("datetime"):
            self.cur["at"] = a["datetime"]

    def handle_endtag(self, tag):
        if tag == "div" and self.depth:
            self.depth -= 1

    def handle_data(self, data):
        if self.depth:
            self.cur["text"] += data


def city(s):
    """Екстрені на все місто: 1 ввели, -1 скасували, 0 не про це. Те саме, що в Channel.java."""
    low = s.lower()
    if not re.search("екстрен|экстрен", low) or GROUP.search(s) or RANGE.search(s) or "частин" in low:
        return 0
    town = re.search(r"(?<!\w)дніпр[оаіу](?!\w)", low)
    if not town and "решт" in low:
        return -1
    if not town and not re.search(r"дніпропетровщин|дніпропетровськ\w+ обл", low):
        return 0
    if re.search("скасо|знят|зняв|припинен|поверта|повернен", low):
        return -1
    return 1 if re.search("застосов|введен|діють|запровад", low) else 0


def classify(p):
    text = re.sub(r"[ \t\xa0]+", " ", p["text"]).strip()
    text = "\n".join(l for l in text.split("\n") if not re.search(r"може не (?:застосов|діяти|діє)", l, re.I))
    if re.search(r"через \d+ (?:хв|мин|год)", text, re.I):  # нагадування про графік, а не аварійка
        return None
    if re.search(r"водопостач|водоканал|подач\w+ води", text, re.I):
        return None
    if not p["at"] or not p["id"].isdigit() or not EMERG.search(text):
        return None
    if len(RANGE.findall(text)) >= 4:  # це звичайний графік, а не аварійка
        return None
    if "ЦЕК" in text and "ДТЕК" not in text:
        return None
    at = datetime.fromisoformat(p["at"])
    until = None
    m = UNTIL.findall(text)
    if m:
        loc = at.astimezone(KYIV)
        u = loc.replace(hour=0, minute=0, second=0) + timedelta(hours=int(m[-1][0]), minutes=int(m[-1][1]))
        if u < loc - timedelta(minutes=30):
            u += timedelta(days=1)
        until = u.astimezone(timezone.utc).isoformat()
    lines = [l.strip() for l in text.split("\n") if l.strip() and not re.search(r"https?://|t\.me/|підпис|подпис", l, re.I)]
    short = "\n".join(lines)
    return {"id": p["id"], "at": at.astimezone(timezone.utc).isoformat(),
            "text": short[:400] + ("…" if len(short) > 400 else ""),
            "groups": sorted(set(GROUP.findall(text)), key=float),
            "home": bool(HOME.search(text)), "near": bool(NEAR.search(text)),
            "city": city(text),
            "part": "частин" in text.lower() and bool(re.search(r"(?<!\w)дніпр[оаіу](?!\w)", text, re.I)),
            "over": bool(OVER.search(text)), "until": until}


def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "svitlo (github.com/FLR87/svitlo)"})
    return urllib.request.urlopen(req, timeout=30).read().decode("utf-8")


def main():
    try:
        old = json.loads(get(PREV))
    except Exception:
        old = {"checked": None, "posts": []}
    now = datetime.now(timezone.utc)
    posts = {p["id"]: p for p in old["posts"]}
    checked, seen = old["checked"], 0
    try:
        f = Feed()
        f.feed(get(f"https://t.me/s/{CHANNEL}"))
        seen = len(f.posts)
        if not seen:
            raise ValueError("у стрічці немає жодного поста")
        for p in f.posts:
            posts.pop(p["id"], None)
            if c := classify(p):
                posts[c["id"]] = c
        checked = now.isoformat()
    except Exception as e:  # не валимо запуск: сторінка сама покаже, що перевірка стара
        print("::warning::Канал не прочитався:", e)
    keep = [p for p in posts.values() if now - datetime.fromisoformat(p["at"]) < timedelta(hours=24)]
    keep.sort(key=lambda p: p["at"])
    os.makedirs("out", exist_ok=True)
    with open("out/alerts.json", "w", encoding="utf-8") as fh:
        json.dump({"checked": checked, "seen": seen, "posts": keep}, fh, ensure_ascii=False, indent=1)
    print("постів:", seen, "аварійок за добу:", len(keep))


if __name__ == "__main__":
    main()
