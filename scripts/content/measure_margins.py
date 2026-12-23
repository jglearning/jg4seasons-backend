# -*- coding: utf-8 -*-
"""지문 음원의 앞뒤 여백을 재서 여백 표(TSV)를 만든다(ADR 0046). build_manifest.py --margins가 읽는다.

사용법:
    python -I -X utf8 scripts/content/measure_margins.py <자료 폴더> <여백 표 경로> [--only 코드,코드] [--zero]
        [--extra-passages <다른 판 결과물 폴더>]

- 자료 폴더: build_manifest.py와 같은 폴더. 같은 함수로 회차·지문·문장 파일을 찾는다
- --extra-passages: build_manifest.py에 줄 값과 같게(ADR 0060). 자료 폴더 아래가 아니면 표를 건드리지 않고 종료 코드 1
- 지문 × 목소리마다 지문 음원, 문장 1 파일, 마지막 문장 파일의 무음 구간을 ffmpeg silencedetect로 잰다(docker 필요, 실행 한 번)
  - lead = 지문 음원 첫 말소리 − 문장 1 파일 첫 말소리
  - tail = 지문 길이 − 마지막 문장 시작 − 마지막 문장 길이. 마지막 문장 시작 = 끝 무음으로 잡은 예상 위치에서 250ms 안의 말소리 시작 − 그 파일 앞 무음
  - 마지막 문장 파일이 소리로 끝나 끝 무음을 못 찾으면 0으로 보고 예상 위치를 잡는다(그런 트랙 수를 출력)
  - lead·tail이 200~700ms 밖이거나 위치를 못 찾으면 실패
- 실패가 하나라도 있으면 표를 쓰지 않고 종료 코드 1. 지난 표는 시작할 때 지운다(예외로 끝나도 옛 표로 manifest를 만들지 않게)
- 무음 기록이 어긋나면(시작 없는 끝, 끝나기 전 다시 시작) 실패. 음수 시작(mp3 앞 지연)은 0으로
- --zero: 측정 없이 모든 트랙 0·0(되돌리기용. ADR 0027과 같은 문장 시각). docker를 부르지 않는다
- 표: `#` 측정 조건 줄 뒤에 머리 `fileKey durationMs leadMs tailMs`(탭). durationMs는 잰 때의 지문 음원 길이
- 표준 출력: lead·tail 분포, 문장 시작 오차 점검(ADR 0046 재검토 조건 — 길이 650ms 이상 쉼의 끝을 실제 시작으로)
"""
import argparse
import os
import statistics
import subprocess
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path

# python -I는 스크립트 폴더를 sys.path에 넣지 않는다
sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_manifest import (LESSON_DIR, MARGIN_CONDITION_KEYS, MARGIN_HEADER, VOICES, check_extra_root,  # noqa: E402
                            extra_lesson_dir, find_lessons, lesson_passages, mp3_ms, one_file, passage_key,
                            read_script, sentence_files)

IMAGE = "linuxserver/ffmpeg:9.0.2-cli-ls89"  # 12/5 측정에 쓴 이미지(digest 822d04f0…)
NOISE_DB, MIN_SILENCE_S = -40, 0.05
SILENCEDETECT = f"silencedetect=noise={NOISE_DB}dB:d={MIN_SILENCE_S}"
# ffmpeg 출력에서 고르는 줄. 음수(앞 지연)·지수 표기도 잡는다 — 못 잡은 줄은 조용히 빠져 앞 무음이 0이 된다
SILENCE_GREP = r"silence_(start|end): -?[0-9.]+(e[-+]?[0-9]+)?"
NEAR_MS = 250            # 마지막 문장 예상 위치와 실제 말소리 시작의 허용 거리
MARGIN_MIN, MARGIN_MAX = 200, 700
END_SLACK_MS = 150       # 프레임 수로 잰 길이는 디코딩 길이보다 수십 ms 김 — 끝 무음 판정 여유
PAUSE_MS = 650           # 오차 점검: 이 길이 이상 무음 = 문장 사이 쉼
HEADER = MARGIN_HEADER                  # 읽는 쪽(build_manifest.read_margins)과 같은 머리·조건 키
CONDITION_KEYS = MARGIN_CONDITION_KEYS
BASELINE = "기준(12/5): 늦음 > 100ms 1개 · 늦음 최대 103ms · 못 센 지문 1개"


def parse_silences(text):
    """`#경로` 줄 뒤의 silence_start·silence_end(초) → {경로: [(시작 ms, 끝 ms 또는 None)]}"""
    found, cur = {}, None
    for line in text.splitlines():
        if line.startswith("#"):
            cur = line[1:]
            found[cur] = []
            continue
        k, v = line.split(": ")
        ms = float(v) * 1000
        s = found[cur]
        if k == "silence_start":
            if s and s[-1][1] is None:
                raise ValueError(f"{cur}: 무음이 끝나기 전에 다시 시작({line})")
            s.append((max(ms, 0.0), None))  # mp3 앞 지연으로 첫 시작이 음수로 찍혀도 0에서 시작한 무음
        else:
            if not s or s[-1][1] is not None:
                raise ValueError(f"{cur}: 시작 없는 무음 끝({line})")
            s[-1] = (s[-1][0], ms)
    return found


def _first_onset(s):
    """앞 무음의 끝. 첫 무음이 0에서 시작하지 않으면 앞 무음이 검출 길이보다 짧은 것 → None"""
    return s[0][1] if s and s[0][0] < 1 and s[0][1] is not None else None


def has_end_silence(s, duration_ms):
    """마지막 무음이 파일 끝까지 이어지는가"""
    return bool(s) and (s[-1][1] is None or s[-1][1] >= duration_ms - END_SLACK_MS)


def _end_silence(s, duration_ms, what):
    if not has_end_silence(s, duration_ms):
        raise ValueError(f"{what} 끝 무음을 찾지 못함(길이 {duration_ms}ms, 마지막 무음 {s[-1] if s else None})")
    return duration_ms - s[-1][0]


def starts(sentence_ms, duration_ms, lead, tail):
    """PassageTimings와 같은 식의 문장 시작(반올림 전)"""
    n = len(sentence_ms)
    gap = (duration_ms - lead - tail - sum(sentence_ms)) / (n - 1) if n > 1 else 0
    out, t = [], float(lead)
    for d in sentence_ms:
        out.append(t)
        t += d + gap
    return out


def margins(full, first, last, duration_ms, sentence_ms):
    """(lead, tail) ms. 실패는 ValueError"""
    onset = _first_onset(full)
    if onset is None:
        raise ValueError("지문 음원에 앞 무음이 없음")
    lead = round(onset - (_first_onset(first) or 0.0))
    n = len(sentence_ms)
    if n == 1:
        tail = duration_ms - lead - sentence_ms[0]  # 반올림한 lead로: 합이 지문 길이와 정확히 같아야 함(PassageTimings)
    else:
        # 마지막 문장 파일이 소리로 끝나면(끝 무음이 검출 길이보다 짧음) 그 끝 무음은 0으로 본다.
        # 이 값은 예상 위치를 잡는 데만 쓰고 tail은 아래에서 실제 말소리 시작으로 다시 계산하므로, 틀린 예상은 NEAR_MS 검사가 잡는다
        last_end = (_end_silence(last, sentence_ms[-1], "마지막 문장 파일")
                    if has_end_silence(last, sentence_ms[-1]) else 0.0)
        tail_end = _end_silence(full, duration_ms, "지문 음원") - last_end
        last_lead = _first_onset(last) or 0.0
        guess = starts(sentence_ms, duration_ms, lead, tail_end)[-1] + last_lead
        onsets = [e for _, e in full if e is not None]
        near = min(onsets, key=lambda x: abs(x - guess))
        if abs(near - guess) > NEAR_MS:
            raise ValueError(f"마지막 문장 예상 위치 {guess:.0f}ms의 {NEAR_MS}ms 안에 말소리 시작이 없음(가장 가까운 {near:.0f}ms)")
        tail = duration_ms - (near - last_lead) - sentence_ms[-1]
    lead, tail = round(lead), round(tail)
    if not (MARGIN_MIN <= lead <= MARGIN_MAX and MARGIN_MIN <= tail <= MARGIN_MAX):
        raise ValueError(f"여백이 {MARGIN_MIN}~{MARGIN_MAX}ms 밖: lead {lead}, tail {tail}")
    return lead, tail


def onset_errors(full, sentence_starts, first_lead_ms, duration_ms):
    """문장 2~n의 (계산 시작 + 문장 1 파일 앞 무음 − 실제 시작). 실제 시작 = 앞 무음 끝, 길이 PAUSE_MS 이상 쉼의 끝.
    쉼 개수가 문장 수와 다르면 None(못 셈). 양수 = 늦음"""
    onset = _first_onset(full)
    if onset is None:
        return None
    truth = [onset] + [e for st, e in full[1:]
                       if e is not None and e - st >= PAUSE_MS and e < duration_ms - END_SLACK_MS]
    if len(truth) != len(sentence_starts):
        return None
    return [sentence_starts[k] + first_lead_ms - truth[k] for k in range(1, len(truth))]


def conditions(mode, image, ffmpeg, measured_at):
    values = {"mode": mode, "image": image, "ffmpeg": ffmpeg, "silencedetect": SILENCEDETECT,
              "tail": f"b near={NEAR_MS}ms", "range": f"{MARGIN_MIN}~{MARGIN_MAX}ms", "measured": measured_at}
    return [f"# {k} {values[k]}" for k in CONDITION_KEYS]


def run_ffmpeg(source, paths):
    """docker 한 번으로 paths(자료 폴더 기준 상대 경로)의 무음 구간을 잰다 → ({경로: 무음 목록}, ffmpeg 버전 줄, 이미지@digest)"""
    with tempfile.TemporaryDirectory() as work:
        work = Path(work)
        # newline="\n": Windows 기본(\r\n)이면 컨테이너가 파일 이름 끝에 \r을 붙여 하나도 못 엶
        with (work / "list.txt").open("w", encoding="utf-8", newline="\n") as f:
            f.write("\n".join(paths) + "\n")
        loop = ("ffmpeg -version | head -n 1 > /w/version.txt; "
                'while IFS= read -r f; do echo "#$f"; '
                f'ffmpeg -nostdin -hide_banner -i "/a/$f" -af {SILENCEDETECT} -f null - 2>&1 '
                f"| grep -oE '{SILENCE_GREP}'; true; done < /w/list.txt > /w/silence.txt")
        subprocess.run(["docker", "run", "--rm", "-v", f"{source.resolve()}:/a:ro", "-v", f"{work}:/w",
                        "--entrypoint", "sh", IMAGE, "-c", loop], check=True)
        version = (work / "version.txt").read_text(encoding="utf-8").strip()
        # 같은 태그가 다시 빌드돼도 어떤 이미지로 쟀는지 남게
        digest = subprocess.run(["docker", "image", "inspect", IMAGE, "--format", "{{index .RepoDigests 0}}"],
                                check=True, capture_output=True, text=True).stdout.strip().split("@", 1)[1]
        return parse_silences((work / "silence.txt").read_text(encoding="utf-8")), version, f"{IMAGE}@{digest}"


def find_tracks(source, only, failures, extra=None):
    """[(키, 지문 음원, 문장 파일들, 위치)]. 찾기 실패는 failures에. extra: 추가 지문 폴더(build_manifest와 같은 지문 집합)"""
    tracks, seen = [], set()
    for lesson_dir in find_lessons(source):
        label = f"{lesson_dir.parent.name}/{lesson_dir.name}"
        try:
            if not LESSON_DIR.match(lesson_dir.name):
                raise ValueError(f"회차 폴더 이름 규칙이 아니다: {lesson_dir.name}")
            script, code = read_script(lesson_dir)
            if only and code not in only:
                continue
            seen.add(code)
            passages, pdirs = lesson_passages(lesson_dir, script, code, extra_lesson_dir(extra, lesson_dir))
            for p in passages:
                no = int(p["지문ID"].rsplit("-P", 1)[1])
                where = f"{code} 지문 {no}"
                if no not in pdirs:
                    raise ValueError(f"{where}: 지문 폴더 없음")
                for voice, name in VOICES.items():
                    full = one_file(pdirs[no] / "1_지문 전체", f"* 전체 · 영어 · {name}.mp3", where)
                    files = sentence_files(pdirs[no], name, len(p["문장"]), f"{where} {voice}")
                    tracks.append((passage_key(code, no, voice), full, files, f"{where} {voice}"))
        except Exception as e:  # 회차 하나의 오류가 다른 회차를 막지 않는다
            failures.append(f"{label}: {type(e).__name__}: {e}")
    for code in sorted(only - seen):
        failures.append(f"--only {code}: 그런 회차가 없다")
    return tracks


def _dist(name, values):
    v = sorted(values)
    return f"{name}: 최소 {v[0]:.0f} · 중앙 {statistics.median(v):.0f} · 최대 {v[-1]:.0f}"


def measure(source, tracks, failures):
    """[(키, 길이, lead, tail)]과 표준 출력 요약 줄"""
    rel = lambda f: f.relative_to(source).as_posix()  # noqa: E731
    paths = [rel(f) for _, full, files, _ in tracks for f in (full, files[0], files[-1])]
    sil, version, image = run_ffmpeg(source, list(dict.fromkeys(paths)))
    missing = [p for p in paths if not sil.get(p)]
    if missing:
        # 기록이 없는 파일을 0으로 계산하면 실패가 정상 값처럼 보인다
        failures.append(f"무음 기록 없는 파일 {len(missing)}개, 예: {missing[:3]}")
        return [], version, image, []
    rows, errors, uncounted, no_first_lead, no_last_end = [], [], 0, 0, 0
    for key, full, files, where in tracks:
        duration, sentence_ms = mp3_ms(full), [mp3_ms(f) for f in files]
        first = sil[rel(files[0])]
        try:
            lead, tail = margins(sil[rel(full)], first, sil[rel(files[-1])], duration, sentence_ms)
        except ValueError as e:
            failures.append(f"{where}: {e}")
            continue
        rows.append((key, duration, lead, tail))
        first_lead = _first_onset(first)
        no_first_lead += first_lead is None
        no_last_end += len(sentence_ms) > 1 and not has_end_silence(sil[rel(files[-1])], sentence_ms[-1])
        if len(sentence_ms) > 1:
            e = onset_errors(sil[rel(full)], starts(sentence_ms, duration, lead, tail), first_lead or 0.0, duration)
            if e is None:
                uncounted += 1
            else:
                errors.extend(e)
    report = []
    if rows:
        report += [_dist("lead", [r[2] for r in rows]), _dist("tail", [r[3] for r in rows]),
                   f"문장 1 파일 앞 무음을 0으로 본 트랙 {no_first_lead}개",
                   f"마지막 문장 파일 끝 무음을 0으로 본 트랙 {no_last_end}개"]
    if errors:
        late = [x for x in errors if x > 0]
        report.append(f"문장 시작 오차(문장 2~n {len(errors)}개): 늦음 > 100ms {sum(1 for x in errors if x > 100)}개 · "
                      f"늦음 최대 {max(late) if late else 0:.0f}ms · 이름 최대 {-min(errors) if min(errors) < 0 else 0:.0f}ms · "
                      f"쉼 개수가 안 맞아 못 센 지문 {uncounted}개")
        report.append(BASELINE)
    return rows, version, image, report


def write_table(path, lines):
    """임시 파일에 쓰고 바꿔 넣는다(중간에 멈춰도 반쪽 표가 남지 않게)"""
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + ".tmp")
    with tmp.open("w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines) + "\n")
    os.replace(tmp, path)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("source", type=Path)
    parser.add_argument("table", type=Path)
    parser.add_argument("--only", default="", help="회차 코드(DB 코드) 쉼표 목록")
    parser.add_argument("--zero", action="store_true", help="측정 없이 모든 트랙 여백 0(되돌리기용)")
    parser.add_argument("--extra-passages", type=Path,
                        help="지문을 더 읽을 다른 판 결과물 폴더(자료 폴더 아래, ADR 0060). build_manifest.py에 준 값과 같게")
    args = parser.parse_args(argv)
    only = {c.strip() for c in args.only.split(",") if c.strip()}
    try:
        # 잘못 준 인자는 표를 건드리기 전에 끝낸다. 자료 폴더 밖 파일은 docker에 붙지 않아 잴 수 없다
        check_extra_root(args.source, args.extra_passages)
    except ValueError as e:
        print(f"추가 지문 폴더 오류: {e}", file=sys.stderr)
        return 1
    # 측정 목록은 자료 폴더 기준 상대 경로: 한쪽만 상대 경로로 받아도 계산되게 둘 다 절대 경로로
    args.source = args.source.resolve()
    if args.extra_passages is not None:
        args.extra_passages = args.extra_passages.resolve()
    # 먼저 지운다: 측정이 예외(docker 꺼짐·깨진 mp3)로 끝나도 지난 표로 manifest를 만들지 않게
    args.table.unlink(missing_ok=True)
    failures = []
    tracks = find_tracks(args.source, only, failures, args.extra_passages)
    measured_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")  # 표에 남기는 기록. 계산에는 쓰지 않음
    if not tracks:
        failures.append("트랙이 0개다(자료 폴더·--only 확인)")
        rows, cond, report = [], [], []
    elif args.zero:
        rows = [(key, mp3_ms(full), 0, 0) for key, full, _, _ in tracks]
        cond, report = conditions("zero", "-", "-", measured_at), []
    else:
        rows, version, image, report = measure(args.source, tracks, failures)
        cond = conditions("measure", image, version, measured_at)
    for line in report:
        print(line)
    if failures:
        args.table.unlink(missing_ok=True)  # 지난 표로 manifest를 만들지 않게
        print(f"\n실패 {len(failures)}개 — 표를 쓰지 않음", file=sys.stderr)
        for f in failures:
            print(f"  {f}", file=sys.stderr)
        return 1
    write_table(args.table, cond + ["\t".join(HEADER)] + ["\t".join(map(str, r)) for r in rows])
    print(f"트랙 {len(rows)}개 → {args.table}")
    return 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.exit(main())
