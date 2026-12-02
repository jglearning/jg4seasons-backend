#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""mem-sample.sh의 CSV를 짧게 요약한다. 파일을 읽기만 한다.

mem-summary.py <csv>

- all: 전체, one_app·two_apps·no_app: 앱 컨테이너(blue·green)가 1개·2개·0개인 동안. two_apps가 배포 중이다
- 값이 없으면 unknown이다. 0으로 바꾸지 않는다. 일부만 없으면 WARNING으로 몇 줄인지 알린다(컨테이너 값 포함)
- 앱 컨테이너를 한 번도 보지 못하면 WARNING이다(측정 실패가 배포 없음처럼 보이지 않게)
- 서버 누적값(pswpin·pswpout·oom_kill)은 처음과 마지막의 차이다. 중간에 줄었으면(재부팅) unknown이다
- 컨테이너의 peak_mb와 oom_kill은 처음 본 값->마지막 값이다
- current·peak에는 파일 캐시가 들어 있다. anon_max_mb는 프로세스가 쓴 메모리의 최댓값이다(파일 캐시, 공유 메모리·tmpfs, 스왑은 들어 있지 않다). anon이 없는 첫 측정 파일은 unknown이다
"""
import datetime
import re
import sys

HEADER = "time,mem_available_kb,swap_used_kb,pswpin,pswpout,oom_kill,psi_full_avg10,containers"
COLUMNS = HEADER.split(",")[1:7]
APP = re.compile(r"^jg4seasons-app-(blue|green)-1$")
CONTAINER = re.compile(r"^([A-Za-z0-9][A-Za-z0-9_.-]*)=(\d*)/(\d*)/(\d*)/(\d*)(?:/(\d*))?$")
MAX_GAP = 15  # 초. 5초마다 재므로 이보다 벌어지면 알린다


class BadFile(Exception):
    """오류 문구에는 파일의 값을 넣지 않는다."""


def number(text, pattern, kind):
    if text == "":
        return None
    if not re.match(pattern, text):
        raise ValueError
    return kind(text)


def parse_row(line):
    parts = line.split(",")
    if len(parts) != 8:
        raise ValueError
    row = {"time": parts[0], "at": datetime.datetime.strptime(parts[0], "%Y-%m-%dT%H:%M:%SZ"), "containers": {}}
    for name, text in zip(COLUMNS[:5], parts[1:6]):
        row[name] = number(text, r"^\d+$", int)
    row[COLUMNS[5]] = number(parts[6], r"^\d+(\.\d+)?$", float)
    for item in parts[7].split(";") if parts[7] else []:
        match = CONTAINER.match(item)
        if not match:
            raise ValueError
        row["containers"][match.group(1)] = [int(x) if x else None for x in match.groups()[1:]]
    return row


def load(path):
    """(줄 목록, 잘린 마지막 줄이 있었는지)"""
    with open(path, "rb") as f:
        text = f.read().decode("utf-8")
    lines = text.split("\n")
    cut = lines.pop() != ""  # 줄바꿈으로 끝나지 않으면 마지막 줄은 쓰다가 멈춘 것이다
    if not lines or lines[0] != HEADER:
        raise BadFile("the header is not the one mem-sample.sh writes")
    rows = []
    for count, line in enumerate(lines[1:], 2):
        try:
            rows.append(parse_row(line))
        except ValueError:
            raise BadFile("line %d is not valid" % count)
    if not rows:
        raise BadFile("there are no rows")
    return rows, cut


def mb(value, unit):
    return "unknown" if value is None else "%.1f" % (value / unit)


def shown(value):
    return "unknown" if value is None else str(value)


def largest(values):
    values = [v for v in values if v is not None]
    return max(values) if values else None


def ends(values):
    """처음과 마지막으로 읽은 값"""
    values = [v for v in values if v is not None]
    return (values[0], values[-1]) if values else (None, None)


def period(label, rows):
    known = [r for r in rows if r["mem_available_kb"] is not None]
    low = min(known, key=lambda r: r["mem_available_kb"]) if known else None
    psi = largest(r["psi_full_avg10"] for r in rows)
    print("%s: rows=%d mem_available_min_mb=%s at=%s swap_used_max_mb=%s psi_full_avg10_max=%s" % (
        label, len(rows), mb(low["mem_available_kb"] if low else None, 1024), low["time"] if low else "unknown",
        mb(largest(r["swap_used_kb"] for r in rows), 1024), "unknown" if psi is None else "%.2f" % psi))


def counters(rows, warnings):
    out = []
    for name, label in (("pswpin", "pswpin_pages"), ("pswpout", "pswpout_pages"), ("oom_kill", "oom_kill")):
        values = [r[name] for r in rows if r[name] is not None]
        if any(b < a for a, b in zip(values, values[1:])):
            warnings.append("%s went down, the server may have restarted" % name)
            values = []
        out.append("%s=%s" % (label, "+%d" % (values[-1] - values[0]) if len(values) > 1 else "unknown"))
    print("all: " + " ".join(out))


def app_count(row):
    return sum(1 for name in row["containers"] if APP.match(name))


def spans(rows, wanted):
    """앱이 wanted개인 줄이 이어진 구간들"""
    found, current = [], []
    for row in rows + [None]:
        if row is not None and app_count(row) == wanted:
            current.append(row)
        elif current:
            found.append(current)
            current = []
    return found


def container(name, rows, warnings):
    seen = [r for r in rows if name in r["containers"]]
    current, peak, swap, oom, anon = zip(*[r["containers"][name] for r in seen])
    known = [v for v in peak if v is not None]
    if any(b < a for a, b in zip(known, known[1:])):
        warnings.append("the peak of %s went down, the container was probably created again" % name)
    # anon은 첫 측정 형식에 없어 빠져도 알리지 않는다(값은 unknown으로 나온다)
    for field, values in (("current", current), ("peak", peak), ("swap", swap), ("oom_kill", oom)):
        missing = sum(1 for v in values if v is None)
        if missing:
            warnings.append("%s %s is missing in %d of %d rows" % (name, field, missing, len(seen)))
    first, last = ends(peak)
    kills = ends(oom)
    print("%s: rows=%d from=%s to=%s current_max_mb=%s peak_mb=%s->%s swap_max_mb=%s oom_kill=%s->%s anon_max_mb=%s" % (
        name, len(seen), seen[0]["time"], seen[-1]["time"], mb(largest(current), 1048576),
        mb(first, 1048576), mb(last, 1048576), mb(largest(swap), 1048576), shown(kills[0]), shown(kills[1]),
        mb(largest(anon), 1048576)))


def summarize(rows, cut):
    warnings = ["the last row is not complete and was not used"] if cut else []
    gaps = [int((b["at"] - a["at"]).total_seconds()) for a, b in zip(rows, rows[1:])]
    gap = max(gaps) if gaps else 0
    if gap > MAX_GAP:
        warnings.append("longest gap is %d s" % gap)
    if any(g < 0 for g in gaps):
        warnings.append("the time went back")
    for name in COLUMNS:
        missing = sum(1 for r in rows if r[name] is None)
        if missing:
            warnings.append("%s is missing in %d of %d rows" % (name, missing, len(rows)))

    print("rows=%d from=%s to=%s longest_gap_s=%d" % (len(rows), rows[0]["time"], rows[-1]["time"], gap))
    period("all", rows)
    counters(rows, warnings)
    for label, wanted in (("no_app", 0), ("one_app", 1), ("two_apps", 2)):
        part = [r for r in rows if app_count(r) == wanted]
        if part:
            period(label, part)
    for span in spans(rows, 2):
        print("two_apps: from=%s to=%s" % (span[0]["time"], span[-1]["time"]))
    for name in sorted({name for r in rows for name in r["containers"]}):
        container(name, rows, warnings)
    # 컨테이너를 하나도 못 찾으면(cgroup 경로가 다른 서버 등) 측정 실패가 "배포 없음"처럼 보인다
    if not any(app_count(r) for r in rows):
        warnings.append("no app container (jg4seasons-app-blue-1/green-1) was seen")
    for text in warnings:
        print("WARNING: " + text)


def main(args):
    if len(args) != 1:
        print("usage: mem-summary.py <csv>")
        return 2
    try:
        rows, cut = load(args[0])
    except BadFile as e:
        print("FAILED: %s" % e)
        return 1
    except (OSError, UnicodeDecodeError) as e:
        print("FAILED: cannot read the file (%s)" % type(e).__name__)
        return 1
    summarize(rows, cut)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
