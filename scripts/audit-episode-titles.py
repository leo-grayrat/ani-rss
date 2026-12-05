#!/usr/bin/env python3
"""Audit real release titles against the existing Java REG_STR; no downloads."""
import collections
import concurrent.futures
import json
import pathlib
import re
import subprocess
import tempfile
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[1]
JAVA = ROOT / "ani-rss-application/src/main/java/ani/rss/util/other/RenameUtil.java"
GROUPS = ["ani", "lolihouse", "喵萌奶茶屋", "kirara_fantasia", "桜都字幕组",
          "雪飄工作室", "绿茶字幕组", "prejudice_studio", "三明治摆烂组"]

def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": "ani-rss-title-audit/1.0"})
    with urllib.request.urlopen(request, timeout=12) as response:
        return response.read(12_000_000)

def rss(url):
    return [x.text for x in ET.fromstring(fetch(url)).findall("./channel/item/title") if x.text]

def garden(page):
    url = "https://api.animes.garden/resources?" + urllib.parse.urlencode(
        {"provider": "mikan", "page": page, "pageSize": 100, "duplicate": "true"})
    data = json.loads(fetch(url))
    return [x["title"] for x in data["resources"] if x.get("provider") == "mikan"]

def fixture(name):
    url = "https://raw.githubusercontent.com/yjl9903/AnimeGarden/main/packages/anipar/test/__assets__/" + urllib.parse.quote(name + ".csv")
    titles = fetch(url).decode("utf-8").splitlines()
    return [t.strip().removeprefix('"').removesuffix('"') if t.strip().startswith('"') and t.strip().endswith('"') else t.strip()
            for t in titles if t.strip()]

def run_java(titles, java_source=None):
    literal = re.search(r'REG_STR\s*=\s*("(?:\\.|[^"\\])*")', (java_source if java_source is not None else JAVA.read_text(encoding="utf-8"))).group(1)
    source = """
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;
class Audit {
    public static void main(String[] args) throws Exception {
        Pattern pattern = Pattern.compile(LITERAL);
        Pattern digits = Pattern.compile("\\\\d+(\\\\.5)?");
        var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String title; (title = reader.readLine()) != null;) {
            title = title.replace("\\n", " ").trim().replace("\\t", " ").trim()
                .replaceAll("\\\\[([A-Z]|\\\\d){8}]$", "").trim();
            Matcher match = pattern.matcher(title);
            if (match.find()) {
                Matcher episode = digits.matcher(match.group(2));
                if (episode.find()) { System.out.println(episode.group()); continue; }
            }
            System.out.println("-");
        }
    }
}
""".replace("LITERAL", literal)
    with tempfile.TemporaryDirectory() as tmp:
        path = pathlib.Path(tmp) / "Audit.java"
        path.write_text(source, encoding="utf-8")
        proc = subprocess.run(["java", str(path)], input="\n".join(titles) + "\n",
                              text=True, encoding="utf-8", capture_output=True, check=True)
        result = proc.stdout.splitlines()
        assert len(result) == len(titles), (len(result), len(titles))
        return result

RANGE = re.compile(r"(?:\[|【|\s-\s)(\d{1,3})\s*([-~～—–至&＆+＋、,，])\s*(\d{1,3})(?=\s*(?:[\]】]|[vV]\d|END|FIN|修正|合集|全集|全|完|\[|\(|$))", re.I)
SINGLE_SUFFIX = re.compile(r"\[\d{1,3}(?:\.5)?[_ ]?(?:END|FIN|rev|修正|完|REPACK|FIX)[^\]]*\]", re.I)
SPECIAL = re.compile(r"剧场版|劇場版|movie|电影|電影|\bOVA\b|\bOAD\b|NCOP|NCED|特典|特别篇|特別篇|PV|预告|預告|TVSP", re.I)
BATCH = re.compile(r"合集|全集|batch|complete|S\d+\s*[-+]\s*S\d+", re.I)

def category(title, episode):
    r = RANGE.search(title)
    if r:
        a, b = int(r[1]), int(r[3])
        return "range_2" if b == a+1 else "range_3_5" if a+1 < b <= a+4 else "range_6plus" if b > a+4 else "range_other"
    if episode != "-":
        return "matched_other"
    if SINGLE_SUFFIX.search(title):
        return "single_suffix_candidate"
    if SPECIAL.search(title):
        return "special_candidate"
    if BATCH.search(title):
        return "batch_candidate"
    return "unclassified"

def main():
    sources = {
        "mikan_direct": lambda: rss("https://mikanani.kas.pub/RSS/Classic"),
        "nyaa_direct": lambda: rss("https://nyaa.si/?page=rss&c=1_2"),
        **{f"mikan_via_garden_{p}": lambda p=p: garden(p) for p in range(1, 11)},
        **{f"fixture_{g}": lambda g=g: fixture(g) for g in GROUPS},
    }
    results = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as executor:
        pending = {executor.submit(fn): name for name, fn in sources.items()}
        for job in concurrent.futures.as_completed(pending):
            name = pending[job]
            try:
                results[name] = job.result()
                print(f"SOURCE {name}: {len(results[name])}", flush=True)
            except Exception as exc:
                print(f"SOURCE {name}: ERROR {type(exc).__name__}: {exc}", flush=True)

    output = pathlib.Path("episode-audit-output")
    output.mkdir(exist_ok=True)
    for label, names in {
        "mikan_direct": ["mikan_direct"],
        "nyaa_direct": ["nyaa_direct"],
        "mikan_via_garden": [n for n in results if n.startswith("mikan_via_garden_")],
        "historical_fixtures": [n for n in results if n.startswith("fixture_")],
    }.items():
        titles = sorted({t.replace("\r", " ").replace("\n", " ") for n in names for t in results.get(n, [])})
        if not titles:
            print(f"SUMMARY {label}: no data")
            continue
        episodes = run_java(titles)
        baseline = run_java(titles, subprocess.check_output(["git", "show", "22f98c03bd94192ed3f2f2a8c4658b8afc223579:ani-rss-application/src/main/java/ani/rss/util/other/RenameUtil.java"], text=True, encoding="utf-8"))
        new = sum(a == "-" and b != "-" for a, b in zip(baseline, episodes))
        lost = sum(a != "-" and b == "-" for a, b in zip(baseline, episodes))
        changed = sum(a != "-" and b != "-" and a != b for a, b in zip(baseline, episodes))
        print(f"COMPARE {label}: newly_matched={new} lost={lost} changed={changed}")
        assert not lost and not changed, "Existing matches regressed"
        rows = [{"title": t, "episode": e, "category": category(t, e)} for t, e in zip(titles, episodes)]
        counts = collections.Counter((r["category"], "unmatched" if r["episode"] == "-" else "matched") for r in rows)
        print(f"SUMMARY {label}: total={len(rows)} unmatched={episodes.count('-')}")
        for (cat, status), count in sorted(counts.items()):
            print(f"  {cat} {status}: {count}")
        (output / f"{label}.json").write_text(json.dumps(rows, ensure_ascii=False, indent=2), encoding="utf-8")
    if not results:
        raise SystemExit("No samples available")

if __name__ == "__main__":
    main()
