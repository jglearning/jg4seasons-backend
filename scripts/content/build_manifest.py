# -*- coding: utf-8 -*-
"""녹음된 교재 자료 폴더에서 회차별 manifest와 업로드용 음원 폴더를 만든다(ADR-27).

사용법:
    python -I -X utf8 scripts/content/build_manifest.py <자료 폴더> <출력 폴더> --book-words <새 어휘책 결과물 폴더>
        --margins <여백 표> [--extra-passages <다른 판 결과물 폴더>] [--passage-labels <교재 문항 번호 표>]
        [--word-test <단어시험 문항 TSV> ...] [--only 코드,코드]

- 자료 폴더: 레벨 폴더(1_…~5_…) 아래 회차 폴더(`NN회 · 제목`, `보충N회 · 제목`)가 있는 결과물 폴더. 지문과 회차 어휘를 읽는다
- --book-words: 새 어휘책 판 단어 음원 결과물 폴더. 자료 폴더와 같은 {레벨}/{회차} 아래 `단어/단어 목록.txt`와 음원(이슈 #88)
- --margins: measure_margins.py가 만든 여백 표(ADR 0046). 지문 트랙마다 leadMs·tailMs를 넣는다
  - 머리 줄이 다르거나 측정 조건 줄이 빠진 표는 회차를 하나도 만들지 않고 종료 코드 1
  - 표에 없는 트랙, 표의 길이가 지금 음원과 다른 트랙, 여백 0~1000ms 밖, 여백을 뺀 간격 0~3000ms 밖이면 그 회차만 실패
- --extra-passages: 지문을 더 읽을 다른 판 결과물 폴더(ADR 0060). 자료 폴더 아래에 있어야 한다(아니면 종료 코드 1)
  - 자료 폴더와 같은 {레벨}/{회차}의 원고에서, 자료 폴더 원고에 없는 지문 번호만 가져온다. 있는 번호는 자료 폴더 것 그대로
  - 가져오는 지문이 있는 회차는 두 원고가 함께 가진 지문의 문장이 같아야 한다. 다르거나 회차ID가 다르거나 폴더·원고가 없으면 그 회차 실패
  - 지문 폴더 `유형 연습 n · …`은 지문 n + 1(`핵심 지문`이 지문 1). 가져오는 지문의 원고 제목이 `유형 연습 n`인데 번호가 어긋나면 그 회차 실패
  - 원고에 같은 지문이 두 번이거나 추가 폴더에 원고에 없는 지문 폴더가 있으면 그 회차 실패
  - 여백을 잴 때와 지문 수가 달라 만든 회차의 여백 행이 남으면 그 회차 실패(measure_margins.py에만 옵션을 준 경우)
- --passage-labels: 교재 문항 번호 표 TSV(열 lessonCode no bookNo, ADR 0060). 표가 준 회차는 지문 제목이 `교재 n번`
  - 머리 행·칸 수·숫자·교재 번호 범위(1~99)가 틀리거나 같은 지문이 두 번이거나 행이 없으면 회차를 하나도 만들지 않고 종료 코드 1
  - 회차의 지문 일부만 표에 있거나, 회차에 없는 지문의 행이 있거나, 회차 안 교재 번호가 겹치면 그 회차 실패
  - 표에 없는 회차의 제목은 원고 그대로(블루는 번호·유형 제거). 추가 폴더에서 지문을 가져온 회차가 표에 없으면 그 회차 실패
- 출력 폴더: 저장소 밖에 둔다. 교재 원문(manifest)과 음원은 저장소에 넣지 않는다
  - manifest/{회차 코드}.json  앱의 import 실행기가 읽는다
  - audio/{회차 코드}/…        S3 키 이름 그대로(하드 링크, 안 되면 복사)
- 표준 라이브러리만 쓴다. mp3 길이는 프레임을 세서 구한다
- 오류는 회차별로 모아 마지막에 보이고 종료 코드 1
- --word-test: 단어시험 문항 TSV(열 lesson_code section no book_page prompt answer hint accepted). 행이 있는 회차만
  manifest에 wordTests를 넣는다(없는 회차는 칸이 없어 앱이 그 회차 문항을 건드리지 않는다). book_page는 버린다
  - accepted: 허용 답을 |로 구분, 빈 칸이면 빈 목록. 빈 원소·100자 초과·정답과 같은 값·중복은 그 회차 실패
  - hint는 영역마다 뜻이 다르다. A 빈칸 또는 품사 한 글자(명), B 인쇄된 첫 글자(g, 숙어 b… w… ~ing) 또는 빈칸,
    C 빈칸, D x (뜻 · 품사). 보이지 않는 문자 금지. 어기면 그 회차 실패(앱 import는 보이지 않는 문자와 B·C·D의 한 글자 첫 글자만 다시 본다)
  - wordTests는 그 회차 모든 영역의 전체 목록이다. 영역별 파일이면 그 회차에 넣을 파일을 모두 준다(여러 번 줄 수 있음).
    하나만 주면 앱이 다른 영역 문항을 지운다
  - 따옴표를 특별히 다루지 않는다(칸 안의 "는 글자 그대로). 머리 행이 다르거나(옛 7칸 형식 포함)
    칸 수가 8이 아닌 행은 행 번호와 함께 실패
"""
import argparse
import csv
import json
import os
import re
import shutil
import statistics
import sys
from pathlib import Path

VOICES = {"us_w": "미국 여자", "us_m": "미국 남자", "uk_w": "영국 여자", "uk_m": "영국 남자"}
WORD_VOICE = "us_w"  # 단어·예문 음원은 미국 여자 하나(1차)
BOOK_WORD_AUDIO = " · 영어 · 미국 여자.mp3"  # 새 어휘책 판 단어 음원 파일 이름 끝
POS = {"n.": "n", "v.": "v", "adj.": "adj", "adv.": "adv", "prep.": "prep", "conj.": "conj", "구": "phr"}
# 새 어휘책 판 품사 한 글자. 숙어는 품사가 비어 있고 phr. `명 · 동`처럼 여럿이면 첫 품사
BOOK_POS = {"명": "n", "동": "v", "형": "adj", "부": "adv", "전": "prep", "접": "conj", "대": "pron", "감": "interj"}
NARRATOR = "내레이터"
LIMITS = {"passage title": 120, "sentence": 800, "english": 50, "korean": 100,
          "example": 300, "example ko": 300, "speaker": 20}
# 단어시험 문항 칸 한도(V12, LessonManifest.WordTestItem과 같음)
TEST_LIMITS = {"prompt": 200, "answer": 100, "hint": 50}
TEST_SECTIONS = ("A", "B", "C", "D")
LESSON_DIR = re.compile(r"^(?:\d{2}회|보충\d회) · (.+)$")
CORE_PASSAGE_DIR = "핵심 지문"
EXERCISE_PASSAGE_DIR = re.compile(r"^유형 연습 (\d+) · ")
EXERCISE_TITLE = re.compile(r"^유형 연습 (\d+)(?!\d)")  # 원고 제목. 폴더 이름과 달리 뒤에 ` · `가 없을 수 있다
PASSAGE_LABEL_COLUMNS = ["lessonCode", "no", "bookNo"]  # 교재 문항 번호 표(ADR 0060)
BOOK_NO_MAX = 99
# 블루 원고 지문 제목 앞의 문제 번호·유형과 난이도(`4번 제목 · `, `8번 빈칸(중) · (중) `). 11/26 운영 SQL REGEXP_REPLACE와 같은 규칙(#92)
BLUE_TITLE_PREFIX = re.compile(r"^[0-9]+번 [^·]+ · (?:[(][상중하][)] )?")
GAP_MIN_MS, GAP_MAX_MS = 0, 3000  # import 검증과 같은 범위. 분포는 요약으로 따로 본다
MARGIN_MAX_MS = 1000  # 앞뒤 여백 범위 0~1000(import 검증 PassageTimings와 같음, ADR 0046)
MARGIN_HEADER = ["fileKey", "durationMs", "leadMs", "tailMs"]
# 여백 표의 측정 조건 줄(`# 키 값`). measure_margins.py가 같은 키로 쓴다
MARGIN_CONDITION_KEYS = ("mode", "image", "ffmpeg", "silencedetect", "tail", "range", "measured")

# --- mp3 길이 -------------------------------------------------------------------------------
_BITRATE = {1: [0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320],
            2: [0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160]}
_RATE = {3: [44100, 48000, 32000], 2: [22050, 24000, 16000], 0: [11025, 12000, 8000]}


def mp3_ms(path):
    """MPEG Layer III 프레임 수 × 프레임당 샘플 / 샘플레이트. Xing·Info 프레임은 세지 않는다."""
    b = path.read_bytes()
    i = 0
    if b[:3] == b"ID3":
        i = 10 + ((b[6] << 21) | (b[7] << 14) | (b[8] << 7) | b[9])
    frames = samples = 0
    rate = None
    while i + 4 <= len(b):
        if b[i] != 0xFF or (b[i + 1] & 0xE0) != 0xE0:
            i += 1
            continue
        ver, layer = (b[i + 1] >> 3) & 3, (b[i + 1] >> 1) & 3
        bri, sri, pad = b[i + 2] >> 4, (b[i + 2] >> 2) & 3, (b[i + 2] >> 1) & 1
        if ver == 1 or layer != 1 or bri in (0, 15) or sri == 3:
            i += 1
            continue
        sr = _RATE[ver][sri]
        spf = 1152 if ver == 3 else 576
        flen = (spf // 8) * _BITRATE[1 if ver == 3 else 2][bri] * 1000 // sr + pad
        if frames == 0 and (b"Xing" in b[i:i + 60] or b"Info" in b[i:i + 60]):
            i += flen
            continue
        frames += 1
        samples += spf
        rate = sr
        i += flen
    if not rate:
        raise ValueError(f"mp3 프레임이 없다: {path.name}")
    return round(samples * 1000 / rate)


# --- 회차 하나 ------------------------------------------------------------------------------
class LessonError(Exception):
    pass


def db_code(source_code):
    """자료의 블랙 L5-…는 DB 코드 K-…(ADR-27)"""
    return "K-" + source_code[3:] if source_code.startswith("L5-") else source_code


def check_len(errors, what, value, where):
    if value is not None and len(value) > LIMITS[what]:
        errors.append(f"{where}: {what} {len(value)}자 > {LIMITS[what]}")


def read_passage_labels(path):
    """교재 문항 번호 표(ADR 0060) → {DB 코드: {지문 번호: 교재 문항 번호}}.

    머리 행이 다르거나, 칸 수가 3이 아니거나, 숫자가 아니거나, 교재 번호가 1~99 밖이거나, 같은 (회차, 지문)이 두 번이면
    파일·행 번호와 함께 ValueError. 표 전체를 믿을 수 없으므로 부르는 쪽은 회차를 하나도 만들지 않는다
    """
    labels = {}
    with open(path, encoding="utf-8-sig", newline="") as f:
        reader = csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE)
        header = next(reader, None)
        if header != PASSAGE_LABEL_COLUMNS:
            raise ValueError(f"{path}: 머리 행이 {PASSAGE_LABEL_COLUMNS}가 아니다: {header}")
        for line, cells in enumerate(reader, start=2):
            if not cells:
                continue
            if len(cells) != len(PASSAGE_LABEL_COLUMNS):
                raise ValueError(f"{path} {line}행: 칸이 {len(cells)}개다({len(PASSAGE_LABEL_COLUMNS)}개여야 한다)")
            code = cells[0].strip()
            if not code or not all(c.strip().isascii() and c.strip().isdigit() for c in cells[1:]):
                raise ValueError(f"{path} {line}행: 회차 코드가 비었거나 번호가 숫자가 아니다: {cells}")
            no, book_no = int(cells[1]), int(cells[2])
            if not 1 <= book_no <= BOOK_NO_MAX or no < 1:
                raise ValueError(f"{path} {line}행: 지문 번호는 1 이상, 교재 번호는 1~{BOOK_NO_MAX}: {cells}")
            if no in labels.setdefault(code, {}):
                raise ValueError(f"{path} {line}행: {code} 지문 {no}이 두 번 나온다")
            labels[code][no] = book_no
    if not labels:  # 옵션을 줬는데 제목이 하나도 바뀌지 않는 실행을 막는다
        raise ValueError(f"{path}: 행이 없다")
    return labels


def passage_title(code, raw, where, errors, book_no=None):
    """학생 화면 지문 제목. 교재 문항 번호가 주어지면 `교재 n번`(ADR 0060).
    없으면 원고 그대로이되 블루(L3)만 앞의 문제 번호·유형·난이도를 뺀다. 빼고 나서 비면 오류"""
    if book_no is not None:
        return f"교재 {book_no}번"
    if not code.startswith("L3-"):
        return raw
    title = BLUE_TITLE_PREFIX.sub("", raw, count=1)
    if not title.strip():
        errors.append(f"{where}: 번호·유형을 빼면 지문 제목이 빈다({raw!r})")
    return title


def one_file(folder, pattern, where):
    found = sorted(folder.glob(pattern))
    if len(found) != 1:
        raise LessonError(f"{where}: '{pattern}' 파일이 {len(found)}개")
    return found[0]


def read_script(lesson_dir):
    """(원고, DB 코드)"""
    script = json.loads((lesson_dir / "자료" / "음원 원고.json").read_text(encoding="utf-8"))
    return script, db_code(script["회차ID"])


# --- 자료 찾기(여백 측정 measure_margins.py도 씀) -----------------------------------------------

def find_lessons(source):
    """레벨 폴더(숫자로 시작) 아래 폴더를 모두 회차 폴더로 본다. 이름 규칙 검사는 부르는 쪽이 한다(조용히 건너뛰지 않게)"""
    return sorted(d for level in source.iterdir() if level.is_dir() and level.name[:1].isdigit()
                  for d in level.iterdir() if d.is_dir())


def passage_dirs(lesson_dir):
    """{지문 번호: 지문 폴더}"""
    found = {}
    for d in sorted(lesson_dir.iterdir()):
        if not d.is_dir():
            continue
        pm = re.match(r"^지문(\d+) · ", d.name)
        if pm:
            no = int(pm.group(1))
        elif d.name == CORE_PASSAGE_DIR:
            no = 1  # 네이비: 번호 없는 폴더가 지문 1
        elif em := EXERCISE_PASSAGE_DIR.match(d.name):
            no = int(em.group(1)) + 1  # 네이비 나중 판: 유형 연습 n = 지문 n + 1(원고의 지문ID 순서, ADR 0060)
        else:
            continue
        if no in found:  # 어느 폴더를 쓸지 이름 순서에 맡기지 않는다
            raise LessonError(f"{lesson_dir.name}: 지문 {no} 폴더가 둘 — {found[no].name}, {d.name}")
        found[no] = d
    return found


def _by_number(passages, what):
    """원고의 지문 목록 → {지문 번호: 지문}. 같은 번호가 두 번이면 LessonError(뒤 항목이 앞 항목을 조용히 덮지 않게)"""
    numbers = [int(p["지문ID"].rsplit("-P", 1)[1]) for p in passages]
    twice = sorted({n for n in numbers if numbers.count(n) > 1})
    if twice:
        raise LessonError(f"{what}에 지문 {twice}이 두 번")
    return dict(zip(numbers, passages))


def check_extra_root(source, extra):
    """추가 지문 폴더는 있어야 하고 자료 폴더 아래여야 한다(여백 측정이 자료 폴더만 docker에 붙인다). 아니면 ValueError"""
    if extra is None:
        return
    if not extra.is_dir():
        raise ValueError(f"추가 지문 폴더가 없다: {extra}")
    if source.resolve() not in extra.resolve().parents:
        raise ValueError(f"추가 지문 폴더는 자료 폴더 아래여야 한다: {extra} (자료 폴더 {source})")


def extra_lesson_dir(extra, lesson_dir):
    """자료 폴더의 회차에 짝이 되는 추가 폴더의 회차({레벨}/{회차} 같은 이름). extra가 None이면 None"""
    return None if extra is None else extra / lesson_dir.parent.name / lesson_dir.name


def lesson_passages(lesson_dir, script, code, extra_dir=None):
    """(지문 번호순 원고 지문 목록, {지문 번호: 지문 폴더}). 여백 측정도 같은 함수로 지문을 찾는다.

    extra_dir(ADR 0060): 다른 판의 같은 회차 폴더. 자료 폴더 원고에 없는 지문 번호만 가져온다.
    가져오는 지문이 있으면 두 원고가 함께 가진 지문의 문장(번호·영어)이 같아야 한다(다른 회차·다른 판을 잘못 짝지은 입력을 막는다).
    가져오는 지문의 원고 제목이 `유형 연습 n`이면 n + 1이 지문 번호여야 한다(폴더는 그 규칙으로 찾으므로 어긋나면 다른 지문의 음원이 붙는다).
    추가 폴더에 합친 원고에 없는 번호의 지문 폴더가 있으면 실패(추가 폴더의 원고가 옛 것).
    """
    passages = _by_number(script["지문"], f"{code}: 원고")
    dirs = passage_dirs(lesson_dir)
    if extra_dir is not None:
        script_path = extra_dir / "자료" / "음원 원고.json"
        if not script_path.is_file():
            raise LessonError(f"{code}: 추가 폴더에 원고가 없다({extra_dir})")
        try:
            extra_script = json.loads(script_path.read_text(encoding="utf-8"))
            extra_code = db_code(extra_script["회차ID"])
            extra_passages = _by_number(extra_script["지문"], f"{code}: 추가 폴더 원고")
        except LessonError:
            raise
        except (ValueError, KeyError, IndexError, TypeError) as e:  # 자료 폴더 원고의 오류와 구분되게
            raise LessonError(f"{code}: 추가 폴더 원고를 읽지 못함({script_path}): {type(e).__name__}: {e}") from e
        if extra_code != code:
            raise LessonError(f"{code}: 추가 폴더의 회차ID가 다르다({extra_script['회차ID']})")
        added = sorted(set(extra_passages) - set(passages))
        extra_dirs = passage_dirs(extra_dir)
        unscripted = sorted(set(extra_dirs) - set(extra_passages) - set(passages))
        if unscripted:
            raise LessonError(f"{code}: 추가 폴더에 원고에 없는 지문 폴더 {unscripted}({extra_dir})")
        if added:
            text = lambda p: [(s["번호"], s["영어"]) for s in p["문장"]]  # noqa: E731
            for no in sorted(set(extra_passages) & set(passages)):
                if text(extra_passages[no]) != text(passages[no]):
                    raise LessonError(f"{code} 지문 {no}: 추가 폴더의 문장이 자료 폴더와 다르다")
            for no in added:
                em = EXERCISE_TITLE.match(extra_passages[no]["제목"])
                if em and int(em.group(1)) + 1 != no:
                    raise LessonError(f"{code} 지문 {no}: 원고 제목이 유형 연습 {em.group(1)}(지문 {int(em.group(1)) + 1}이어야 한다)")
                passages[no] = extra_passages[no]
                if no in extra_dirs:
                    dirs[no] = extra_dirs[no]
                else:
                    dirs.pop(no, None)  # 자료 폴더에 같은 번호의 폴더가 있어도 쓰지 않는다
    return [passages[no] for no in sorted(passages)], dirs


def sentence_files(pdir, voice_name, count, where):
    """한 목소리의 문장 파일을 번호순으로. 번호가 정확히 1..count가 아니면 ValueError(메시지 앞에 where)"""
    files = sorted((pdir / "2_문장별").glob(f"*번 문장*· 영어 · {voice_name}.mp3"),
                   key=lambda f: int(f.name.split("번", 1)[0]))
    # 개수만 보면 빠진 번호와 겹친 번호("3번 문장 수정")가 서로 가려진다 → 번호가 정확히 1..n인지
    numbers = [int(f.name.split("번", 1)[0]) for f in files]
    if numbers != list(range(1, count + 1)):
        raise ValueError(f"{where}: 문장 파일 번호 {numbers} ≠ 1~{count}")
    return files


def passage_key(code, no, voice):
    return f"audio/{code}/{code}_p{no}_{voice}.mp3"


# --- 여백 표(measure_margins.py 출력, ADR 0046) ------------------------------------------------

def read_margins(path):
    """여백 표 → ({키: (길이, lead, tail)}, 측정 조건 줄). 머리·측정 조건 줄이 다르거나 키가 겹치면 ValueError"""
    conditions, rows, header = [], {}, None
    for n, line in enumerate(path.read_text(encoding="utf-8-sig").splitlines(), start=1):
        if line.startswith("# "):
            conditions.append(line[2:])
        elif header is None:
            header = line.split("\t")
            if header != MARGIN_HEADER:
                raise ValueError(f"{path}: 머리 줄이 {MARGIN_HEADER}가 아니다: {header}")
        elif line:
            cols = line.split("\t")
            if len(cols) != 4:
                raise ValueError(f"{path} {n}행: 칸이 {len(cols)}개다(4개여야 한다)")
            if cols[0] in rows:
                raise ValueError(f"{path} {n}행: {cols[0]}가 두 번 있다")
            try:
                rows[cols[0]] = (int(cols[1]), int(cols[2]), int(cols[3]))
            except ValueError:
                raise ValueError(f"{path} {n}행: 숫자가 아닌 칸이 있다: {cols[1:]}") from None
    if header is None:
        raise ValueError(f"{path}: 머리 줄이 없다")
    keys = [c.split(" ", 1)[0] for c in conditions]
    missing = [k for k in MARGIN_CONDITION_KEYS if k not in keys]
    if missing:
        # 어떤 조건으로 잰 표인지 모르면 나중에 다시 재거나 비교할 수 없다
        raise ValueError(f"{path}: 측정 조건 줄이 없다: {missing}")
    return rows, conditions


def passage_gap(track):
    """여백을 뺀 문장 사이 간격(ms). 문장이 하나면 None"""
    n = len(track["sentenceMs"])
    if n < 2:
        return None
    return (track["durationMs"] - track["leadMs"] - track["tailMs"] - sum(track["sentenceMs"])) / (n - 1)


def passage_track(code, no, voice, duration_ms, sentence_ms, margin):
    """지문 트랙 manifest 칸. margin = 표의 (길이, lead, tail) 또는 None. import(PassageTimings)가 거부할 값은 ValueError"""
    key = passage_key(code, no, voice)
    if margin is None:
        raise ValueError(f"여백 표에 없다: {key}")
    table_ms, lead, tail = margin
    if table_ms != duration_ms:
        raise ValueError(f"여백 표의 길이 {table_ms}ms ≠ 지금 음원 {duration_ms}ms — 음원이 바뀌었으면 다시 잰다")
    if not (0 <= lead <= MARGIN_MAX_MS and 0 <= tail <= MARGIN_MAX_MS):
        raise ValueError(f"앞뒤 여백 {lead}·{tail}ms가 0~{MARGIN_MAX_MS}ms 밖")
    if not sentence_ms:
        raise ValueError("문장이 없다")
    track = {"voice": voice, "fileKey": key, "durationMs": duration_ms, "sentenceMs": sentence_ms,
             "leadMs": lead, "tailMs": tail}
    gap = passage_gap(track)
    if gap is None:
        if lead + sentence_ms[0] + tail != duration_ms:
            raise ValueError(f"문장 하나인데 앞 여백 + 문장 + 뒤 여백 {lead}+{sentence_ms[0]}+{tail} ≠ {duration_ms}ms")
    elif not GAP_MIN_MS <= gap <= GAP_MAX_MS:
        raise ValueError(f"여백을 뺀 문장 사이 간격 {gap:.0f}ms가 범위 밖")
    return track


def build_lesson(lesson_dir, script, code, book_dir, out, gaps, link, margins, word_tests=None, extra_dir=None,
                 labels=None, labels_given=False):
    """margins: 여백 표 {키: (길이, lead, tail)}. 쓴 키는 표에서 꺼내 남은 행을 부르는 쪽이 셀 수 있게 한다.
    extra_dir: 추가 지문을 읽을 다른 판의 같은 회차 폴더(lesson_passages).
    labels: 이 회차의 {지문 번호: 교재 문항 번호}. 주어지면 회차의 지문과 정확히 맞아야 한다.
    labels_given: 제목 표 옵션을 줬는가. 줬는데 추가 폴더에서 지문을 가져온 회차가 표에 없으면 실패"""
    m = LESSON_DIR.match(lesson_dir.name)
    if not m:
        raise LessonError(f"회차 폴더 이름 규칙이 아니다: {lesson_dir.name}")
    errors = []

    script_passages, pdirs = lesson_passages(lesson_dir, script, code, extra_dir)
    if labels is None and labels_given and len(script_passages) > len(script["지문"]):
        errors.append(f"{code}: 추가 폴더에서 지문을 가져왔는데 제목 표에 이 회차가 없다")
    if labels is not None:
        numbers = {int(p["지문ID"].rsplit("-P", 1)[1]) for p in script_passages}
        unknown = sorted(set(labels) - numbers)
        if unknown:
            errors.append(f"{code}: 제목 표에 회차에 없는 지문 {unknown}")
        repeated = sorted({b for b in labels.values() if list(labels.values()).count(b) > 1})
        if repeated:
            errors.append(f"{code}: 제목 표의 교재 번호가 겹친다 {repeated}")
    passages = []
    files = []  # (원본, 키)
    for p in script_passages:
        no = int(p["지문ID"].rsplit("-P", 1)[1])
        where = f"{code} 지문 {no}"
        pdir = pdirs.get(no)
        if pdir is None:
            raise LessonError(f"{where}: 지문 폴더 없음")
        if labels is not None and no not in labels:
            errors.append(f"{where}: 제목 표에 없다")
        title = passage_title(code, p["제목"], where, errors, None if labels is None else labels.get(no))
        check_len(errors, "passage title", title, where)
        sentences = []
        for s in sorted(p["문장"], key=lambda x: x["번호"]):
            speaker = None if s["화자"] in ("", NARRATOR) else s["화자"]
            check_len(errors, "sentence", s["영어"], f"{where} 문장 {s['번호']}")
            check_len(errors, "speaker", speaker, f"{where} 문장 {s['번호']}")
            sentences.append({"no": s["번호"], "text": s["영어"], "speaker": speaker})
        if [s["no"] for s in sentences] != list(range(1, len(sentences) + 1)):
            errors.append(f"{where}: 문장 번호가 1부터 이어지지 않는다")
        tracks = []
        for voice, name in VOICES.items():
            full = one_file(pdir / "1_지문 전체", f"* 전체 · 영어 · {name}.mp3", where)
            try:
                files_of_voice = sentence_files(pdir, name, len(sentences), f"{where} {voice}")
            except ValueError as e:
                errors.append(str(e))
                continue
            duration = mp3_ms(full)
            sentence_ms = [mp3_ms(f) for f in files_of_voice]
            try:
                # import(PassageTimings)가 거부할 값은 여기서 그 회차를 실패시킨다
                track = passage_track(code, no, voice, duration, sentence_ms,
                                      margins.pop(passage_key(code, no, voice), None))
            except ValueError as e:
                errors.append(f"{where} {voice}: {e}")
                continue
            gap = passage_gap(track)
            if gap is not None:
                gaps.append((gap, f"{where} {voice}"))
            files.append((full, track["fileKey"]))
            tracks.append(track)
        passages.append({
            "no": no,
            "title": title,
            "wordCount": sum(len(s["text"].split()) for s in sentences),
            "sentences": sentences,
            "tracks": tracks,
        })
    if [p["no"] for p in passages] != list(range(1, len(passages) + 1)):
        errors.append(f"{code}: 지문 번호가 1부터 이어지지 않는다")

    words = merge_words(read_book_words(book_dir, code, errors), build_words(lesson_dir, script, code, errors),
                        code, errors, files)
    tests = None if word_tests is None else build_word_tests(word_tests, code, errors)
    if errors:
        raise LessonError("\n  ".join(errors))

    # 음원을 다 둔 뒤 manifest를 쓴다: 중간에 실패하면 manifest가 없어 import되지 않는다
    size = 0
    for src, key in files:
        dst = out / key
        dst.parent.mkdir(parents=True, exist_ok=True)
        if dst.exists():
            dst.unlink()
        link(src, dst)
        size += src.stat().st_size
    # 회차 제목은 넣지 않는다: 폴더 이름의 제목은 문법 주제이고, 학생 화면 제목은 기준 데이터의 Reading Day n이다
    manifest = {"code": code, "passages": passages, "words": words}
    if tests is not None:
        manifest["wordTests"] = tests
    target = manifest_path(out, code)
    tmp = target.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(manifest, ensure_ascii=False, indent=1), encoding="utf-8")
    os.replace(tmp, target)
    return len(passages), len(files), size


def manifest_path(out, code):
    return out / "manifest" / f"{code}.json"


def build_words(lesson_dir, script, code, errors):
    """회차 어휘(옛 자료 폴더) → 단어 목록. 음원은 파일 경로만(키·번호는 merge_words가 매긴다)"""
    translations = {}
    for line in (lesson_dir / "단어" / "단어 목록.txt").read_text(encoding="utf-8-sig").splitlines():
        if re.match(r"^\d+ \| ", line):
            cols = line.split(" | ")
            translations[int(cols[0])] = cols[5].strip()
    word_dir = lesson_dir / "단어"
    name = VOICES[WORD_VOICE]
    words = []
    for index, w in enumerate(script["어휘"], start=1):
        no = int(w["어휘ID"].rsplit("-V", 1)[1])
        where = f"{code} 회차 어휘 {no}"
        if no != index:
            errors.append(f"{where}: 단어 번호가 1부터 이어지지 않는다")
        pos = POS.get(w["품사"])
        if pos is None:
            errors.append(f"{where}: 품사 '{w['품사']}'를 모른다")
        example_ko = translations.get(no)
        if not example_ko:
            errors.append(f"{where}: 단어 목록.txt에 예문 해석이 없다")
        for what, value in (("english", w["단어·표현"]), ("korean", w["뜻"]), ("example", w["교재 예문"]),
                            ("example ko", example_ko)):
            check_len(errors, what, value, where)
        try:
            word_file = one_file(word_dir, f"{no:02d} * · 단어 · 영어 · {name}.mp3", where)
            example_file = one_file(word_dir, f"{no:02d} * · 예문 · 영어 · {name}.mp3", where)
        except LessonError as e:
            errors.append(str(e))
            continue
        words.append({"english": w["단어·표현"], "pos": pos, "korean": w["뜻"], "exampleEn": w["교재 예문"],
                      "exampleKo": example_ko, "wordFile": word_file, "exampleFile": example_file})
    return words


BOOK_ITEM = re.compile(r"^(?:(\d{2})|(\d{2})-\d+|숙어 (\d{2}))$")
BOOK_HEADER = ["책 번호", "영어", "품사", "뜻", "책 쪽", "예문(책)", "관련어"]


def read_book_words(word_dir, code, errors):
    """새 어휘책 판 `단어 목록.txt`(책 번호 | 영어 | 품사 | 뜻 | 책 쪽 | 예문(책) | 관련어) → 책 단어 목록.
    순서: 단어(NN) → 숙어(숙어 NN). 하위 표현(NN-k)은 예문이 없어 넣지 않는다(이슈 #88).
    음원은 단어 음원 하나(미국 여자), 예문 음원·예문 해석 없음.
    |가 없는 줄(제목·빈 줄)만 건너뛴다. 머리 줄이 다르거나 없고, 번호 형식을 모르는 줄이 있거나, 책 단어가 0개면 오류"""
    if not (word_dir / "단어 목록.txt").is_file():
        raise LessonError(f"{code}: 새 어휘책 단어 목록이 없다: {word_dir / '단어 목록.txt'}")
    names = [f.name for f in word_dir.iterdir()]
    items = {"단어": [], "숙어": []}
    header = False
    for line in (word_dir / "단어 목록.txt").read_text(encoding="utf-8-sig").splitlines():
        if "|" not in line:
            continue  # 제목·빈 줄
        cols = [c.strip() for c in line.split("|")]
        if cols[0] == BOOK_HEADER[0]:
            if cols != BOOK_HEADER:
                errors.append(f"{code} 새 어휘책: 머리 줄이 {BOOK_HEADER}가 아니다: {cols}")
            header = True
            continue
        m = BOOK_ITEM.match(cols[0])
        if not m:
            errors.append(f"{code} 새 어휘책: 번호 칸 '{cols[0]}'를 모른다(NN, NN-k, 숙어 NN)")
            continue
        if m.group(2):
            continue  # 하위 표현
        if len(cols) != 7:  # 칸 안에 |가 있으면 칸이 밀린다 — 건너뛰지 않고 알린다
            errors.append(f"{code} 새 어휘책 {cols[0]}: 칸이 {len(cols)}개다(7개여야 한다)")
            continue
        kind = "단어" if m.group(1) else "숙어"
        items[kind].append((cols[0], int(m.group(1) or m.group(3)), cols))
    if not header:
        errors.append(f"{code} 새 어휘책: 머리 줄({' | '.join(BOOK_HEADER)})이 없다")
    if not items["단어"] and not items["숙어"]:
        errors.append(f"{code} 새 어휘책: 책 단어가 0개다")
    words = []
    for kind in ("단어", "숙어"):
        if [no for _, no, _ in items[kind]] != list(range(1, len(items[kind]) + 1)):
            errors.append(f"{code} 새 어휘책 {kind}: 번호가 1부터 이어지지 않는다")
        for label, _, (_, english, pos_text, korean, _, example, _) in items[kind]:
            where = f"{code} 새 어휘책 {label}" if kind == "숙어" else f"{code} 새 어휘책 단어 {label}"
            if kind == "숙어":
                pos = "phr"
            else:
                pos = BOOK_POS.get(pos_text.split("·")[0].strip())
                if pos is None:
                    errors.append(f"{where}: 품사 '{pos_text}'를 모른다")
            for what, value in (("english", english), ("korean", korean), ("example", example)):
                if not value:
                    errors.append(f"{where}: {what}이(가) 비었다")
                check_len(errors, what, value, where)
            # 번호와 영어가 모두 같은 파일만(번호로만 찾으면 목록이 밀렸을 때 다른 단어 발음이 붙는다)
            audio = f"{label} {english}{BOOK_WORD_AUDIO}"
            if audio not in names:
                same_no = [n for n in names if n.startswith(f"{label} ") and n.endswith(BOOK_WORD_AUDIO)]
                errors.append(f"{where}: 음원 '{audio}'이 없다(같은 번호 파일: {same_no})")
                continue
            words.append({"english": english, "source": "book", "pos": pos, "korean": korean, "exampleEn": example,
                          "exampleKo": None, "wordFile": word_dir / audio, "exampleFile": None})
    return words


WORD_TEST_COLUMNS = ["lesson_code", "section", "no", "book_page", "prompt", "answer", "hint", "accepted"]


def accepted_answers(cell):
    """허용 답 칸 → 목록. | 로 나누고 원소마다 앞뒤 공백 정리(뜻 정답에 쉼표가 들어가 구분자는 |). 빈 칸이면 빈 목록"""
    raw = cell.strip()
    return [text.strip() for text in raw.split("|")] if raw else []


def accepted_problems(item, cell):
    """허용 답 검사(앱 LessonManifest.WordTestItem과 같은 기준). 빈 원소는 버리지 않고 실패 — 끝 | 는 추출 누락의 흔적이다"""
    problems, seen = [], set()
    for text in item["accepted"]:
        if not text:
            problems.append(f"허용 답에 빈 원소가 있다: {cell.strip()}")
        elif len(text) > TEST_LIMITS["answer"]:
            problems.append(f"허용 답 {len(text)}자 > {TEST_LIMITS['answer']}: {text[:20]}…")
        elif text == item["answer"]:
            problems.append(f"허용 답이 정답과 같다: {text}")
        elif text in seen:
            problems.append(f"허용 답이 겹친다: {text}")
        seen.add(text)
    return problems


D_HINT = re.compile(r"^([A-Za-z]) \((\S.*) · (" + "|".join(BOOK_POS) + r")\)$")
# 채점 정규화(앱 SpellingJudge)가 지우는 폭 없는 문자와 NBSP. 있으면 검사와 채점이 hint 글자 수를 다르게 센다
HINT_INVISIBLE = re.compile("[​‌‍⁠﻿ ]")


def hint_problem(item):
    """hint 검사. 문제 문구 또는 None.

    모든 영역: 보이지 않는 문자 금지. A 빈칸·품사 한 글자(BOOK_POS) / C 빈칸 / D 'x (뜻 · 품사)'이고 x가 정답 첫 글자 /
    B 한 글자면 정답 첫 글자, 정답이 한 낱말이면 빈칸이거나 한 글자. 첫 글자는 대소문자 무시.
    B 숙어 hint(b… w… ~ing)는 자리표시가 섞여 보지 않는다. 앱 LessonManifest.WordTestItem은 보이지 않는 문자와
    B·C·D 한 글자 첫 글자만 다시 본다(C는 여기서 빈칸 검사로 먼저 끝난다)
    """
    section, hint, answer = item["section"], item["hint"], item["answer"]
    if hint is not None and HINT_INVISIBLE.search(hint):
        return f"hint에 보이지 않는 문자가 있다: {hint!r}"
    if section == "B" and hint is not None and len(hint) != 1 and " " not in answer:
        return f"B 영역 한 낱말 정답의 hint는 빈칸이거나 한 글자여야 한다: {hint}"
    if section == "A":
        return None if hint is None or hint in BOOK_POS else f"A 영역 hint가 품사 한 글자가 아니다: {hint}"
    if section == "C" and hint is not None:
        return f"C 영역 hint는 빈칸이어야 한다: {hint}"
    first = hint if hint is not None and len(hint) == 1 else None
    if section == "D":
        match = D_HINT.match(hint or "")
        if not match:
            return f"D 영역 hint 형식이 'x (뜻 · 품사)'가 아니다: {hint or '(빈칸)'}"
        first = match.group(1)
    if first is not None and answer[:1].lower() != first.lower():
        return f"한 글자 hint {first}가 정답의 첫 글자가 아니다"
    return None


def read_word_tests(paths):
    """단어시험 문항 TSV 여러 개 → {DB 코드: [행]}. 칸이 밀리거나 모자란 행은 파일·행 번호와 함께 ValueError.

    따옴표 규칙을 끈다(QUOTE_NONE): 기본값이면 "로 시작하는 칸의 따옴표가 사라지고, 닫히지 않은 따옴표는 여러 행을 한 칸으로 합친다.
    같은 (회차, 영역, 번호)가 두 파일에 있으면 build_word_tests의 번호 검사가 겹침으로 잡는다.
    """
    tests = {}
    for path in paths:
        with open(path, encoding="utf-8-sig", newline="") as f:
            reader = csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE)
            header = next(reader, None)
            if header != WORD_TEST_COLUMNS:
                raise ValueError(f"{path}: 머리 행이 {WORD_TEST_COLUMNS}가 아니다: {header}")
            for line, cells in enumerate(reader, start=2):
                if not cells:
                    continue
                if len(cells) != len(WORD_TEST_COLUMNS):
                    raise ValueError(f"{path} {line}행: 칸이 {len(cells)}개다({len(WORD_TEST_COLUMNS)}개여야 한다)")
                r = dict(zip(WORD_TEST_COLUMNS, cells))
                tests.setdefault(r["lesson_code"].strip(), []).append(r)
    return tests


def build_word_tests(rows, code, errors):
    """TSV 행 → manifest wordTests(영역 순 A~D, 번호 순). 영역마다 번호가 1부터 이어지는지 본다"""
    items = []
    for r in rows:
        where = f"{code} 단어시험 {r['section']} {r['no']}"
        section = r["section"].strip()
        if section not in TEST_SECTIONS:
            errors.append(f"{where}: 모르는 영역")
            continue
        try:
            no = int(r["no"])
        except ValueError:
            errors.append(f"{where}: 번호가 숫자가 아니다")
            continue
        item = {"section": section, "no": no, "prompt": r["prompt"].strip(), "answer": r["answer"].strip(),
                "hint": r["hint"].strip() or None, "accepted": accepted_answers(r["accepted"])}
        for what, limit in TEST_LIMITS.items():
            value = item[what]
            if what != "hint" and not value:
                errors.append(f"{where}: {what}이(가) 비었다")
            elif value is not None and len(value) > limit:
                errors.append(f"{where}: {what} {len(value)}자 > {limit}")
        if problem := hint_problem(item):
            errors.append(f"{where}: {problem}")
        errors.extend(f"{where}: {problem}" for problem in accepted_problems(item, r["accepted"]))
        items.append(item)
    items.sort(key=lambda i: (i["section"], i["no"]))
    for section in TEST_SECTIONS:
        nos = [i["no"] for i in items if i["section"] == section]
        if nos and nos != list(range(1, len(nos) + 1)):
            missing = sorted(set(range(1, max(nos) + 1)) - set(nos))
            twice = sorted({n for n in nos if nos.count(n) > 1})
            errors.append(f"{code} 단어시험 {section}: 번호가 1부터 이어지지 않는다(빠짐 {missing}, 겹침 {twice})")
    return items


def norm_term(s):
    return " ".join(s.lower().replace("~", "").split())


def merge_words(book_words, lesson_words, code, errors, files):
    """단어 = 새 어휘책 단어 → 숙어 + 새 판에 없는 회차 어휘(ADR 0027 결정 6, 이슈 #88).
    두 쪽에 다 있으면 새 판 내용만 쓴다(화면 = 책). no는 1부터, 음원 키 번호(w{nn})도 no와 같다
    (책 단어와 회차 어휘가 모두 음원을 가져 회차 어휘 번호로는 겹친다). files에 (원본, 키)를 더한다.
    source(ADR 0029): 새 어휘책 단어·숙어 book, 새 판에 없는 회차 어휘 extra"""
    in_book = {norm_term(w["english"]) for w in book_words}
    merged = list(book_words) + [{**w, "source": "extra"} for w in lesson_words
                                 if norm_term(w["english"]) not in in_book]
    if len(merged) > 127:
        errors.append(f"{code}: 단어 {len(merged)}개 > 127(word.sort_order TINYINT)")
    words = []
    for no, w in enumerate(merged, start=1):
        track = example_track = None
        if w["wordFile"] is not None:
            key = f"audio/{code}/{code}_w{no:02d}_{WORD_VOICE}.mp3"
            files.append((w["wordFile"], key))
            track = {"fileKey": key, "durationMs": mp3_ms(w["wordFile"])}
        if w["exampleFile"] is not None:
            key = f"audio/{code}/{code}_w{no:02d}_ex_{WORD_VOICE}.mp3"
            files.append((w["exampleFile"], key))
            example_track = {"fileKey": key, "durationMs": mp3_ms(w["exampleFile"])}
        # 칸 순서: no, english, source, 나머지(manifest를 눈으로 볼 때 출처가 단어 옆에)
        words.append({"no": no, "english": w["english"], "source": w["source"], "pos": w["pos"],
                      "korean": w["korean"], "exampleEn": w["exampleEn"], "exampleKo": w["exampleKo"],
                      "track": track, "exampleTrack": example_track})
    return words


def link_or_copy(src, dst):
    try:
        os.link(src, dst)
    except OSError:
        shutil.copy2(src, dst)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("source", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--book-words", type=Path, required=True,
                        help="새 어휘책 판 단어 음원 결과물 폴더({레벨}/{회차}/단어/단어 목록.txt, 이슈 #88)")
    parser.add_argument("--margins", type=Path, required=True,
                        help="measure_margins.py가 만든 여백 표(ADR 0046). 표에 없는 트랙이 있는 회차는 실패")
    parser.add_argument("--word-test", type=Path, action="append", default=[],
                        help="단어시험 문항 TSV(여러 번 줄 수 있음). 행이 있는 회차만 wordTests를 넣고, 그 회차의 전체 목록이 된다")
    parser.add_argument("--extra-passages", type=Path,
                        help="지문을 더 읽을 다른 판 결과물 폴더(자료 폴더 아래, ADR 0060). 자료 폴더 원고에 없는 지문 번호만 가져온다")
    parser.add_argument("--passage-labels", type=Path,
                        help="교재 문항 번호 표 TSV(lessonCode no bookNo, ADR 0060). 표가 준 회차는 지문 제목이 `교재 n번`")
    parser.add_argument("--only", default="", help="회차 코드(DB 코드) 쉼표 목록")
    args = parser.parse_args(argv)
    only = {c.strip() for c in args.only.split(",") if c.strip()}
    try:
        check_extra_root(args.source, args.extra_passages)
    except ValueError as e:  # 여백 측정이 볼 수 없는 폴더면 회차를 하나도 만들지 않는다
        print(f"추가 지문 폴더 오류: {e}", file=sys.stderr)
        sys.exit(1)
    try:
        labels = {} if args.passage_labels is None else read_passage_labels(args.passage_labels)
    except (OSError, ValueError) as e:  # 표 전체를 믿을 수 없으면 회차를 하나도 만들지 않는다
        print(f"교재 문항 번호 표 오류: {e}", file=sys.stderr)
        sys.exit(1)
    try:
        margins, conditions = read_margins(args.margins)
    except (OSError, ValueError) as e:  # 표 전체가 쓸 수 없으면 회차를 하나도 만들지 않는다
        print(f"여백 표 오류: {e}", file=sys.stderr)
        sys.exit(1)
    print(f"여백 표 {args.margins}: 트랙 {len(margins)}개")
    for c in conditions:
        print(f"  {c}")
    (args.out / "manifest").mkdir(parents=True, exist_ok=True)

    # 레벨 폴더 아래 폴더는 모두 회차 폴더여야 한다. 이름 규칙이 다르면 조용히 건너뛰지 않고 실패로 보고한다
    lessons = find_lessons(args.source)
    try:
        word_tests = read_word_tests(args.word_test)
    except ValueError as e:  # 파일이 깨졌으면 회차별로 모을 이유가 없다
        print(f"단어시험 TSV 오류: {e}", file=sys.stderr)
        sys.exit(1)
    gaps, failed, seen = [], [], set()
    done = passages = files = size = 0
    for lesson_dir in lessons:
        label = f"{lesson_dir.parent.name}/{lesson_dir.name}"
        code = None
        try:
            if not LESSON_DIR.match(lesson_dir.name):
                raise LessonError(f"회차 폴더 이름 규칙이 아니다: {lesson_dir.name}")
            script, code = read_script(lesson_dir)
            if only and code not in only:
                continue
            seen.add(code)
            book_dir = args.book_words / lesson_dir.parent.name / lesson_dir.name / "단어"
            p, f, s = build_lesson(lesson_dir, script, code, book_dir, args.out, gaps, link_or_copy, margins,
                                   word_tests.get(code), extra_lesson_dir(args.extra_passages, lesson_dir),
                                   labels.get(code), args.passage_labels is not None)
            # 이 회차의 여백 행이 남았다 = 표를 잰 때보다 지문이 적다(예: 측정에만 --extra-passages를 줌)
            unused = [k for k in margins if k.startswith(f"audio/{code}/")]
            if unused:
                raise LessonError(f"{code}: 여백 표에 이 회차의 쓰이지 않은 행 {len(unused)}개(예: {sorted(unused)[:2]}) — "
                                  "여백을 잴 때와 같은 --extra-passages를 줬는지 확인")
            done, passages, files, size = done + 1, passages + p, files + f, size + s
        except Exception as e:  # 회차 하나의 오류가 다른 회차를 막지 않는다
            if only and code is None:
                label += " (--only 판별 전)"
            failed.append(f"{label}\n  {type(e).__name__}: {e}")
            if code:
                # 지난 실행의 manifest가 남아 있으면 옛 내용이 import된다
                manifest_path(args.out, code).unlink(missing_ok=True)
    for code in sorted(only - seen):
        failed.append(f"--only {code}: 그런 회차가 없다")
    for code in sorted(c for c in word_tests if c not in seen and (not only or c in only)):
        failed.append(f"단어시험 TSV {code}: 자료에 그런 회차가 없다")
    for code in sorted(c for c in labels if c not in seen and (not only or c in only)):
        failed.append(f"교재 문항 번호 표 {code}: 자료에 그런 회차가 없다")
    if done == 0:
        failed.append("만든 회차가 0개다(자료 폴더·--only 확인)")
    # 단어시험 영역 구성: manifest의 wordTests는 회차 전체 목록이라, 빠진 영역이 있으면 import가 그 영역 문항을 지운다
    for code in sorted(c for c in word_tests if c in seen):
        if manifest_path(args.out, code).exists():
            counts = {}
            for r in word_tests[code]:
                counts[r["section"].strip()] = counts.get(r["section"].strip(), 0) + 1
            print(f"단어시험 {code}: " + " ".join(f"{s}{counts[s]}" for s in sorted(counts))
                  + " (이 영역 밖의 문항은 import 때 지워진다)")

    print(f"회차 {done}개 · 지문 {passages}개 · 음원 {files}개 · {size / 1024 / 1024:.1f}MB")
    if margins:  # 경고만: --only로 일부만 만들면 남는다(만든 회차의 행이 남으면 위에서 그 회차 실패)
        print(f"여백 표에서 쓰이지 않은 행 {len(margins)}개(예: {sorted(margins)[:3]})")
    # 여백을 뺀 간격. 문장이 2개 이상인 지문 × 목소리만(간격 0 포함)
    values = sorted(g for g, _ in gaps)
    if values:
        median = statistics.median(values)
        print(f"문장 사이 간격(지문 × 목소리 {len(values)}개): 최소 {values[0]:.0f} · 중앙 "
              f"{median:.0f} · 최대 {values[-1]:.0f}ms")
        far = sorted(((g, w) for g, w in gaps if abs(g - median) > 100), key=lambda x: -abs(x[0] - median))
        print(f"중앙값에서 100ms 넘게 벗어난 것: {len(far)}개(먼 것부터)")
        for g, w in far[:20]:
            print(f"  {g:.0f}ms {w}")
        if len(far) > 20:
            print(f"  … {len(far) - 20}개 더")
    if failed:
        print(f"\n실패 {len(failed)}개", file=sys.stderr)
        for f in failed:
            print(f, file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    main()
