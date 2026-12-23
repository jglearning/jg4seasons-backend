# -*- coding: utf-8 -*-
"""build_manifest.py 단어 부분 테스트(이슈 #88). 실행:
    python -B -I -X utf8 -m unittest discover -s scripts/content -p "test_*.py" -v
자료는 임시 폴더에 만든다. 교재 원문은 쓰지 않는다(지어낸 단어·문장)."""
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build_manifest as bm  # noqa: E402

BOOK_HEADER = "그린 05회 · 시험 — ③ 어휘 단어장\n\n책 번호 | 영어 | 품사 | 뜻 | 책 쪽 | 예문(책) | 관련어\n"
LESSON_HEADER = "그린 05회 · 시험 — 회차 어휘\n\n번호 | 단어 | 품사 | 뜻 | 예문 | 예문 해석 | 어휘 ID\n"


def mp3(path, frames=10):
    """MPEG1 Layer III 128kbps 44.1kHz 프레임(417바이트)을 frames개. 길이 = frames × 1152 / 44100초"""
    path.parent.mkdir(parents=True, exist_ok=True)
    frame = bytes([0xFF, 0xFB, 0x90, 0x00]) + bytes(413)
    path.write_bytes(frame * frames)
    return path


class BookWordsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.book_dir = self.root / "새" / "단어"
        self.errors = []

    def tearDown(self):
        self.tmp.cleanup()

    def book(self, rows, audio=True):
        """rows: (번호, 영어, 품사, 뜻, 예문). 음원은 번호마다 '{번호} {영어} · 영어 · 미국 여자.mp3'"""
        self.book_dir.mkdir(parents=True, exist_ok=True)
        lines = [f"{no} | {en} | {pos} | {ko} | 32 | {ex} | " for no, en, pos, ko, ex in rows]
        (self.book_dir / "단어 목록.txt").write_text(BOOK_HEADER + "\n".join(lines) + "\n", encoding="utf-8-sig")
        if audio:
            for no, en, *_ in rows:
                mp3(self.book_dir / f"{no} {en} · 영어 · 미국 여자.mp3")
                mp3(self.book_dir / f"{no} {en} · 영어 · 미국 남자.mp3")
                mp3(self.book_dir / f"{no} {en} · 뜻 · 한국어 여자.mp3")

    def read(self):
        return bm.read_book_words(self.book_dir, "X", self.errors)

    def test_책_단어_순서는_단어_다음_숙어(self):
        self.book([("숙어 01", "far from", "", "결코 ~이 아닌", "It is far from done."),
                   ("01", "aloud", "부", "소리 내어", "Read it aloud."),
                   ("02", "remain", "동", "남다", "Few leaves remain.")])
        words = self.read()
        self.assertEqual([], self.errors)
        self.assertEqual(["aloud", "remain", "far from"], [w["english"] for w in words])

    def test_하위_표현은_넣지_않는다(self):
        self.book([("01", "deal", "명", "거래", "It is a good deal."),
                   ("01-1", "a great deal", "", "많은 양", ""),
                   ("01-2", "deal with", "", "다루다", "")])
        words = self.read()
        self.assertEqual([], self.errors)
        self.assertEqual(["deal"], [w["english"] for w in words])

    def test_품사_여럿이면_첫_품사(self):
        self.book([("01", "post", "명 · 동", "우편 / 올리다", "It came by post."),
                   ("02", "they", "대", "그들", "They are here."),
                   ("숙어 01", "far from", "", "결코 ~이 아닌", "It is far from done.")])
        self.assertEqual(["n", "pron", "phr"], [w["pos"] for w in self.read()])
        self.assertEqual([], self.errors)

    def test_책_단어는_단어_음원만(self):
        self.book([("01", "aloud", "부", "소리 내어", "Read it aloud.")])
        w = self.read()[0]
        self.assertEqual("book", w["source"])
        self.assertEqual("소리 내어", w["korean"])
        self.assertEqual("Read it aloud.", w["exampleEn"])
        self.assertIsNone(w["exampleKo"])
        self.assertEqual("01 aloud · 영어 · 미국 여자.mp3", w["wordFile"].name)
        self.assertIsNone(w["exampleFile"])

    def test_책_음원이_없으면_오류(self):
        self.book([("01", "aloud", "부", "소리 내어", "Read it aloud."),
                   ("02", "remain", "동", "남다", "Few leaves remain.")])
        (self.book_dir / "02 remain · 영어 · 미국 여자.mp3").unlink()
        self.read()
        self.assertTrue(any("단어 02" in e for e in self.errors), self.errors)

    def test_음원_이름의_단어가_목록과_다르면_오류(self):
        # 리뷰 3: 목록만 고쳐 번호가 밀리면 같은 번호의 다른 단어 음원이 붙는다 — 번호와 영어가 모두 같은 파일만
        self.book([("01", "aloud", "부", "소리 내어", "Read it aloud."),
                   ("02", "remain", "동", "남다", "Few leaves remain.")])
        (self.book_dir / "02 remain · 영어 · 미국 여자.mp3").rename(self.book_dir / "02 term · 영어 · 미국 여자.mp3")
        words = self.read()
        self.assertTrue(any("단어 02" in e and "02 remain" in e for e in self.errors), self.errors)
        self.assertEqual(["aloud"], [w["english"] for w in words])

    def test_단어와_숙어는_각자_자기_번호_음원(self):
        # 리뷰 7: 숙어 01이 단어 01 음원을 집으면 숙어 카드에서 다른 발음이 난다
        self.book([("01", "aloud", "부", "소리 내어", "Read it aloud."),
                   ("01-1", "out loud", "", "소리 내어", ""),
                   ("숙어 01", "far from", "", "결코 ~이 아닌", "It is far from done.")])
        words = self.read()
        self.assertEqual([], self.errors)
        self.assertEqual(["01 aloud · 영어 · 미국 여자.mp3", "숙어 01 far from · 영어 · 미국 여자.mp3"],
                         [w["wordFile"].name for w in words])

    def test_숙어_번호가_이어지지_않으면_오류(self):
        self.book([("01", "aloud", "부", "소리 내어", "Read it aloud."),
                   ("숙어 01", "far from", "", "결코 ~이 아닌", "It is far from done."),
                   ("숙어 03", "over the years", "", "수년에 걸쳐", "It grew over the years.")])
        self.read()
        self.assertTrue(any("숙어: 번호가 1부터" in e for e in self.errors), self.errors)

    def test_책_번호가_이어지지_않으면_오류(self):
        self.book([("01", "aloud", "부", "소리 내어", "Read it aloud."),
                   ("03", "term", "명", "학기", "The term starts.")])
        self.read()
        self.assertTrue(any("이어지지" in e for e in self.errors), self.errors)

    def test_모르는_품사는_오류(self):
        self.book([("01", "the", "관", "그", "The cat sat.")])
        self.read()
        self.assertTrue(any("품사" in e for e in self.errors), self.errors)

    def test_칸이_밀린_항목은_건너뛰지_않고_오류(self):
        self.book([("01", "aloud", "부", "소리 | 내어", "Read it aloud.")])
        self.read()
        self.assertTrue(any("01: 칸이 8개" in e for e in self.errors), self.errors)

    def write_list(self, text):
        self.book_dir.mkdir(parents=True, exist_ok=True)
        (self.book_dir / "단어 목록.txt").write_text(text, encoding="utf-8-sig")
        mp3(self.book_dir / "01 aloud · 영어 · 미국 여자.mp3")

    def test_번호_형식을_모르는_줄은_건너뛰지_않고_오류(self):
        # 리뷰 2: 한 자리 번호·공백 없는 숙어 번호가 조용히 빠지면 단어가 사라진다
        self.write_list(BOOK_HEADER + "01 | aloud | 부 | 소리 내어 | 32 | Read it aloud. | \n"
                        + "2 | remain | 동 | 남다 | 32 | Few leaves remain. | \n"
                        + "숙어01 | far from |  | 결코 ~이 아닌 | 32 | It is far from done. | \n")
        self.read()
        self.assertTrue(any("번호 칸 '2'" in e for e in self.errors), self.errors)
        self.assertTrue(any("번호 칸 '숙어01'" in e for e in self.errors), self.errors)

    def test_책_단어가_0개면_오류(self):
        self.write_list(BOOK_HEADER)
        self.read()
        self.assertTrue(any("책 단어가 0개" in e for e in self.errors), self.errors)

    def test_머리_줄_칸_순서가_다르면_오류(self):
        # 리뷰 4: 칸 순서가 바뀐 판이면 쪽 번호가 예문 칸에 들어간다
        self.write_list("제목\n\n책 번호 | 영어 | 품사 | 뜻 | 예문(책) | 책 쪽 | 관련어\n"
                        "01 | aloud | 부 | 소리 내어 | Read it aloud. | 32 | \n")
        self.read()
        self.assertTrue(any("머리 줄" in e for e in self.errors), self.errors)

    def test_머리_줄이_없으면_오류(self):
        self.write_list("01 | aloud | 부 | 소리 내어 | 32 | Read it aloud. | \n")
        self.read()
        self.assertTrue(any("머리 줄" in e for e in self.errors), self.errors)

    def test_새_폴더에_회차가_없으면_찾던_경로와_함께_실패(self):
        missing = self.root / "없는 회차" / "단어"
        with self.assertRaisesRegex(bm.LessonError, "새 어휘책 단어 목록이 없다.*없는 회차"):
            bm.read_book_words(missing, "X", self.errors)


class MergeWordsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.errors = []
        self.files = []

    def tearDown(self):
        self.tmp.cleanup()

    def book_word(self, en):
        return {"english": en, "source": "book", "pos": "n", "korean": "뜻", "exampleEn": f"{en} here.",
                "exampleKo": None, "wordFile": mp3(self.root / "새" / f"{en}.mp3", 10), "exampleFile": None}

    def lesson_word(self, en):
        return {"english": en, "pos": "n", "korean": "회차 뜻", "exampleEn": f"New {en}.", "exampleKo": "해석",
                "wordFile": mp3(self.root / "옛" / f"{en}.mp3", 12),
                "exampleFile": mp3(self.root / "옛" / f"{en} ex.mp3", 20)}

    def merge(self, book, lesson):
        return bm.merge_words([self.book_word(w) for w in book], [self.lesson_word(w) for w in lesson],
                              "X", self.errors, self.files)

    def test_겹치는_회차_어휘는_빼고_나머지는_뒤에(self):
        words = self.merge(["aloud", "remain", "far from"], ["remain", "glacier"])
        self.assertEqual([], self.errors)
        self.assertEqual(["aloud", "remain", "far from", "glacier"], [w["english"] for w in words])
        self.assertEqual([1, 2, 3, 4], [w["no"] for w in words])
        self.assertEqual(["book", "book", "book", "extra"], [w["source"] for w in words])
        # 겹친 단어는 새 판 내용만(뜻·예문·음원)
        self.assertEqual("뜻", words[1]["korean"])
        self.assertIsNone(words[1]["exampleTrack"])
        last = words[3]
        self.assertEqual("audio/X/X_w04_us_w.mp3", last["track"]["fileKey"])
        self.assertEqual("audio/X/X_w04_ex_us_w.mp3", last["exampleTrack"]["fileKey"])
        self.assertEqual("해석", last["exampleKo"])

    def test_음원_키_번호는_단어_순서(self):
        words = self.merge(["aloud", "remain"], ["glacier"])
        self.assertEqual(["audio/X/X_w01_us_w.mp3", "audio/X/X_w02_us_w.mp3", "audio/X/X_w03_us_w.mp3"],
                         [w["track"]["fileKey"] for w in words])
        self.assertEqual(round(10 * 1152 * 1000 / 44100), words[0]["track"]["durationMs"])
        self.assertEqual(round(20 * 1152 * 1000 / 44100), words[2]["exampleTrack"]["durationMs"])
        self.assertEqual(4, len(self.files))  # 책 2(단어) + 회차 어휘 1(단어·예문)
        self.assertEqual("audio/X/X_w03_ex_us_w.mp3", self.files[-1][1])

    def test_원본_파일과_키가_단어마다_맞다(self):
        # 리뷰 7: 키 이름·길이가 맞아도 원본 짝이 틀리면 S3에 다른 단어 음원이 올라간다
        self.merge(["aloud", "remain"], ["remain", "glacier"])
        self.assertEqual({"audio/X/X_w01_us_w.mp3": "aloud.mp3",
                          "audio/X/X_w02_us_w.mp3": "remain.mp3",
                          "audio/X/X_w03_us_w.mp3": "glacier.mp3",
                          "audio/X/X_w03_ex_us_w.mp3": "glacier ex.mp3"},
                         {key: path.name for path, key in self.files})
        self.assertEqual(["새", "새", "옛", "옛"], [path.parent.name for path, _ in self.files])

    def test_한쪽이_더_긴_표현은_다른_단어(self):
        words = self.merge(["keep away"], ["keep away from"])
        self.assertEqual(["keep away", "keep away from"], [w["english"] for w in words])

    def test_대소문자와_물결표는_같은_단어(self):
        words = self.merge(["Look forward to ~ing"], ["look forward to ing"])
        self.assertEqual(["Look forward to ~ing"], [w["english"] for w in words])

    def test_단어가_127개를_넘으면_오류(self):
        self.merge([f"w{i}" for i in range(100)], [f"x{i}" for i in range(28)])
        self.assertTrue(any("127" in e for e in self.errors), self.errors)

    def test_manifest_칸_순서(self):
        words = self.merge(["aloud"], [])
        self.assertEqual(["no", "english", "source", "pos", "korean", "exampleEn", "exampleKo", "track",
                          "exampleTrack"], list(words[0]))


class LessonWordsTest(unittest.TestCase):
    """옛 자료 폴더의 회차 어휘 읽기: 음원 파일 경로만 돌려주고 키는 merge가 만든다"""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.lesson = Path(self.tmp.name) / "05회 · 시험"
        self.errors = []

    def tearDown(self):
        self.tmp.cleanup()

    def test_회차_어휘는_단어_예문_음원_경로를_돌려준다(self):
        d = self.lesson / "단어"
        d.mkdir(parents=True)
        (d / "단어 목록.txt").write_text(
            LESSON_HEADER + "01 | glacier | n. | 빙하 | The glacier moved. | 빙하가 움직였다. | X-V01\n",
            encoding="utf-8-sig")
        mp3(d / "01 glacier · 단어 · 영어 · 미국 여자.mp3")
        mp3(d / "01 glacier · 예문 · 영어 · 미국 여자.mp3")
        script = {"어휘": [{"어휘ID": "X-V01", "단어·표현": "glacier", "품사": "n.", "뜻": "빙하",
                          "교재 예문": "The glacier moved."}]}
        words = bm.build_words(self.lesson, script, "X", self.errors)
        self.assertEqual([], self.errors)
        self.assertEqual("빙하가 움직였다.", words[0]["exampleKo"])
        self.assertEqual("01 glacier · 단어 · 영어 · 미국 여자.mp3", words[0]["wordFile"].name)
        self.assertEqual("01 glacier · 예문 · 영어 · 미국 여자.mp3", words[0]["exampleFile"].name)
        self.assertNotIn("track", words[0])


class PassageTitleTest(unittest.TestCase):
    """블루 지문 제목의 문제 번호·유형·난이도 제거(이슈 #92). 규칙은 11/26 운영 SQL과 같다"""

    def setUp(self):
        self.errors = []

    def title(self, raw, code="L3-B1-01"):
        return bm.passage_title(code, raw, "L3-B1-01 지문 4", self.errors)

    def test_번호와_유형을_뺀다(self):
        self.assertEqual("같은 울음, 나라마다 다른 소리", self.title("4번 제목 · 같은 울음, 나라마다 다른 소리"))
        self.assertEqual([], self.errors)

    def test_난이도도_함께_뺀다(self):
        self.assertEqual("할 수 있다고 해서", self.title("8번 빈칸(중) · (중) 할 수 있다고 해서"))
        self.assertEqual("두 자리", self.title("12번 요지 · (상) 두 자리"))

    def test_규칙에_맞지_않으면_그대로(self):
        for raw in ["같은 울음", "4번 같은 울음", "(중) 할 수 있다", "제목 · 4번 문제"]:
            self.assertEqual(raw, self.title(raw))
        self.assertEqual([], self.errors)

    def test_블루가_아닌_레벨은_그대로(self):
        self.assertEqual("4번 제목 · 같은 울음", self.title("4번 제목 · 같은 울음", code="L2-B1-01"))

    def test_빼고_나서_비면_오류(self):
        self.title("4번 제목 · (하) ")
        self.assertEqual(1, len(self.errors), self.errors)
        self.assertIn("L3-B1-01 지문 4", self.errors[0])


class FindFilesTest(unittest.TestCase):
    """자료 찾기 함수(이슈 #110 — 여백 측정 스크립트와 함께 씀). 출력은 떼기 전과 같다"""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def test_레벨_폴더_아래_폴더는_모두_회차로_정렬해_찾는다(self):
        (self.root / "2_그린 Green" / "02회 · 둘").mkdir(parents=True)
        (self.root / "2_그린 Green" / "01회 · 하나").mkdir(parents=True)
        (self.root / "1_민트 Mint" / "보충1회 · 보충").mkdir(parents=True)
        (self.root / "2_그린 Green" / "메모.txt").write_text("x", encoding="utf-8")
        (self.root / "최종결과물" / "01회 · 아님").mkdir(parents=True)  # 숫자로 시작하지 않는 폴더는 레벨이 아니다
        (self.root / "_목록.json").write_text("{}", encoding="utf-8")
        found = [f"{d.parent.name}/{d.name}" for d in bm.find_lessons(self.root)]
        self.assertEqual(["1_민트 Mint/보충1회 · 보충", "2_그린 Green/01회 · 하나", "2_그린 Green/02회 · 둘"], found)

    def test_지문_폴더는_번호로_찾고_번호_없는_핵심_지문은_1번(self):
        lesson = self.root / "01회 · 하나"
        (lesson / "지문1 · 첫째").mkdir(parents=True)
        (lesson / "지문2 · 둘째").mkdir()
        (lesson / "단어").mkdir()
        (lesson / "지문3 · 파일").write_text("x", encoding="utf-8")  # 폴더가 아니면 지문이 아니다
        self.assertEqual({1: "지문1 · 첫째", 2: "지문2 · 둘째"},
                         {no: d.name for no, d in bm.passage_dirs(lesson).items()})
        navy = self.root / "01회 · 네이비"
        (navy / bm.CORE_PASSAGE_DIR).mkdir(parents=True)
        self.assertEqual({1: bm.CORE_PASSAGE_DIR}, {no: d.name for no, d in bm.passage_dirs(navy).items()})

    def sentence(self, pdir, name):
        mp3(pdir / "2_문장별" / name)

    def test_문장_파일은_목소리별로_번호순(self):
        pdir = self.root / "지문1 · 첫째"
        for no in range(10, 0, -1):  # 글자순이면 10이 2보다 앞선다
            self.sentence(pdir, f"{no}번 문장 · 영어 · 미국 여자.mp3")
            self.sentence(pdir, f"{no}번 문장 · 영어 · 영국 남자.mp3")
        files = bm.sentence_files(pdir, "미국 여자", 10, "X 지문 1 us_w")
        self.assertEqual([], [f for f in files if "미국 여자" not in f.name])
        self.assertEqual(list(range(1, 11)), [int(f.name.split("번")[0]) for f in files])

    def test_문장_파일_번호가_빠지거나_겹치면_오류(self):
        pdir = self.root / "지문1 · 첫째"
        self.sentence(pdir, "1번 문장 · 영어 · 미국 여자.mp3")
        self.sentence(pdir, "3번 문장 · 영어 · 미국 여자.mp3")
        with self.assertRaises(ValueError) as e:
            bm.sentence_files(pdir, "미국 여자", 2, "X 지문 1 us_w")
        self.assertEqual("X 지문 1 us_w: 문장 파일 번호 [1, 3] ≠ 1~2", str(e.exception))
        self.sentence(pdir, "2번 문장 · 영어 · 미국 여자.mp3")
        self.sentence(pdir, "3번 문장 수정 · 영어 · 미국 여자.mp3")
        with self.assertRaises(ValueError) as e:
            bm.sentence_files(pdir, "미국 여자", 3, "X 지문 1 us_w")
        self.assertIn("[1, 2, 3, 3]", str(e.exception))

    def test_지문_음원_키(self):
        self.assertEqual("audio/L2-B1-05/L2-B1-05_p1_us_w.mp3", bm.passage_key("L2-B1-05", 1, "us_w"))


class PassageTrackTest(unittest.TestCase):
    """지문 트랙 한 개 manifest 칸(이슈 #110, ADR 0046). 문장 3개 × 1000ms, 지문 5230ms, 여백 400·350 → 간격 740"""

    def track(self, duration=5230, sentence_ms=(1000, 1000, 1000), margin=(5230, 400, 350)):
        return bm.passage_track("X", 1, "us_w", duration, list(sentence_ms), margin)

    def test_여백을_넣고_칸_순서는_목소리_키_길이_문장_여백(self):
        track = self.track()
        self.assertEqual(["voice", "fileKey", "durationMs", "sentenceMs", "leadMs", "tailMs"], list(track))
        self.assertEqual({"voice": "us_w", "fileKey": "audio/X/X_p1_us_w.mp3", "durationMs": 5230,
                          "sentenceMs": [1000, 1000, 1000], "leadMs": 400, "tailMs": 350}, track)
        self.assertEqual(740, bm.passage_gap(track))

    def test_여백_표에_없으면_오류(self):
        with self.assertRaises(ValueError) as e:
            self.track(margin=None)
        self.assertIn("여백 표에 없다", str(e.exception))

    def test_표의_길이가_지금_음원_길이와_다르면_오류(self):
        with self.assertRaises(ValueError) as e:
            self.track(margin=(5200, 400, 350))  # 측정 뒤 음원을 다시 만든 경우
        self.assertIn("5200", str(e.exception))
        self.assertIn("5230", str(e.exception))

    def test_여백이_0부터_1000ms_밖이면_오류(self):
        for margin in ((5230, -1, 350), (5230, 400, 1001)):
            with self.assertRaises(ValueError) as e:
                self.track(margin=margin)
            self.assertIn("0~1000", str(e.exception))

    def test_여백_경계_0과_1000은_통과(self):
        self.assertEqual(0, self.track(duration=4000, margin=(4000, 0, 1000))["leadMs"])

    def test_여백을_뺀_간격이_0부터_3000ms_밖이면_오류(self):
        with self.assertRaises(ValueError) as e:
            self.track(sentence_ms=(1500, 1500, 1500))  # (5230 - 750 - 4500) / 2 < 0
        self.assertIn("간격", str(e.exception))
        with self.assertRaises(ValueError):
            self.track(duration=8000, sentence_ms=(100, 100), margin=(8000, 400, 350))  # 간격 7050
        # 여백을 빼지 않으면 범위 안(615)인 것도 여백을 빼면 음수
        with self.assertRaises(ValueError):
            self.track(duration=4230, margin=(4230, 1000, 1000))

    def test_문장이_하나면_여백과_문장의_합이_길이와_같아야_한다(self):
        self.assertEqual(350, self.track(duration=1750, sentence_ms=[1000], margin=(1750, 400, 350))["tailMs"])
        self.assertIsNone(bm.passage_gap(self.track(duration=1000, sentence_ms=[1000], margin=(1000, 0, 0))))
        with self.assertRaises(ValueError):
            self.track(duration=1750, sentence_ms=[1000], margin=(1750, 400, 300))


def write_margins(path, rows, conditions=None, header="fileKey\tdurationMs\tleadMs\ttailMs"):
    """여백 표(measure_margins.py 출력 모양). rows: (키, 길이, lead, tail)"""
    import measure_margins as mm
    lines = mm.conditions("measure", "img@sha256:abc", "ffmpeg version 시험", "2026-12-05T00:00:00Z")
    if conditions is not None:
        lines = conditions
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines + [header] + ["\t".join(map(str, r)) for r in rows]) + "\n", encoding="utf-8")
    return path


class MarginTableTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = Path(self.tmp.name) / "margins.tsv"

    def tearDown(self):
        self.tmp.cleanup()

    def test_키별_길이와_여백과_측정_조건을_읽는다(self):
        write_margins(self.path, [("audio/X/X_p1_us_w.mp3", 5230, 400, 350), ("audio/X/X_p1_us_m.mp3", 5100, 0, 0)])
        table, conditions = bm.read_margins(self.path)
        self.assertEqual({"audio/X/X_p1_us_w.mp3": (5230, 400, 350), "audio/X/X_p1_us_m.mp3": (5100, 0, 0)}, table)
        self.assertEqual(list(bm.MARGIN_CONDITION_KEYS), [c.split(" ", 1)[0] for c in conditions])

    def test_머리_줄이_다르면_오류(self):
        write_margins(self.path, [], header="fileKey\tleadMs\ttailMs")
        with self.assertRaises(ValueError) as e:
            bm.read_margins(self.path)
        self.assertIn("머리", str(e.exception))

    def test_측정_조건_줄이_하나라도_없으면_오류(self):
        import measure_margins as mm
        full = mm.conditions("measure", "img", "ffmpeg", "t")
        for i, key in enumerate(bm.MARGIN_CONDITION_KEYS):
            write_margins(self.path, [], conditions=full[:i] + full[i + 1:])
            with self.assertRaises(ValueError) as e:
                bm.read_margins(self.path)
            self.assertIn(key, str(e.exception))

    def test_숫자가_아닌_칸은_줄_번호와_함께_오류(self):
        write_margins(self.path, [("audio/X/X_p1_us_w.mp3", 5230, 400, 350), ("audio/X/X_p1_us_m.mp3", 5100, "400ms", 0)])
        rows = self.path.read_text(encoding="utf-8").splitlines()
        n = next(i for i, line in enumerate(rows, start=1) if "400ms" in line)
        with self.assertRaises(ValueError) as e:
            bm.read_margins(self.path)
        self.assertIn(f"{n}행", str(e.exception))
        self.assertIn("400ms", str(e.exception))

    def test_같은_키가_두_번이면_오류(self):
        write_margins(self.path, [("audio/X/X_p1_us_w.mp3", 5230, 400, 350)] * 2)
        with self.assertRaises(ValueError) as e:
            bm.read_margins(self.path)
        self.assertIn("audio/X/X_p1_us_w.mp3", str(e.exception))


class MainMarginsTest(unittest.TestCase):
    """main 전체: 회차 둘(05·06회, 각 지문 1개·문장 2개). 표 값이 범위 밖인 회차만 실패"""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.source, self.book, self.out = root / "자료", root / "새", root / "출력"
        self.table = root / "margins.tsv"
        self.keys = {}
        for no in (5, 6):
            self.lesson(no)

    def tearDown(self):
        self.tmp.cleanup()

    def lesson(self, no):
        import json
        folder = f"{no:02d}회 · 시험"
        code = f"L2-B1-{no:02d}"
        lesson = self.source / "2_그린 Green" / folder
        (lesson / "자료").mkdir(parents=True)
        script = {"회차ID": code, "어휘": [],
                  "지문": [{"지문ID": f"{code}-P1", "제목": "Kites",
                           "문장": [{"번호": i, "영어": "It flies.", "화자": ""} for i in (1, 2)]}]}
        (lesson / "자료" / "음원 원고.json").write_text(json.dumps(script, ensure_ascii=False), encoding="utf-8")
        (lesson / "단어").mkdir()
        (lesson / "단어" / "단어 목록.txt").write_text(LESSON_HEADER, encoding="utf-8-sig")
        pdir = lesson / "지문1 · 시험"
        for voice, name in bm.VOICES.items():
            full = mp3(pdir / "1_지문 전체" / f"1 전체 · 영어 · {name}.mp3", frames=120)
            for i in (1, 2):
                mp3(pdir / "2_문장별" / f"{i}번 문장 · 영어 · {name}.mp3", frames=40)
            self.keys[bm.passage_key(code, 1, voice)] = bm.mp3_ms(full)
        book = self.book / "2_그린 Green" / folder / "단어"
        book.mkdir(parents=True)
        (book / "단어 목록.txt").write_text(BOOK_HEADER + "01 | kite | 명 | 연 | 32 | A red kite. | \n",
                                          encoding="utf-8-sig")
        mp3(book / "01 kite · 영어 · 미국 여자.mp3")

    def run_main(self):
        bm.main([str(self.source), str(self.out), "--book-words", str(self.book), "--margins", str(self.table)])

    def manifest(self, code):
        import json
        return json.loads((self.out / "manifest" / f"{code}.json").read_text(encoding="utf-8"))

    def test_표의_여백이_manifest_트랙에_들어간다(self):
        write_margins(self.table, [(k, d, 400, 350) for k, d in self.keys.items()])
        self.run_main()
        tracks = self.manifest("L2-B1-05")["passages"][0]["tracks"]
        self.assertEqual([(400, 350)] * 4, [(t["leadMs"], t["tailMs"]) for t in tracks])

    def test_표_값이_범위_밖인_회차만_실패하고_다른_회차는_만들어진다(self):
        write_margins(self.table, [(k, d, 400, 1001 if "L2-B1-06_p1_uk_m" in k else 350)
                                   for k, d in self.keys.items()])
        (self.out / "manifest").mkdir(parents=True)
        (self.out / "manifest" / "L2-B1-06.json").write_text("{}", encoding="utf-8")  # 지난 실행의 manifest
        with self.assertRaises(SystemExit) as e:
            self.run_main()
        self.assertEqual(1, e.exception.code)
        self.assertEqual(400, self.manifest("L2-B1-05")["passages"][0]["tracks"][0]["leadMs"])
        self.assertFalse((self.out / "manifest" / "L2-B1-06.json").exists())

    def test_표에_없는_트랙이_있는_회차는_실패(self):
        write_margins(self.table, [(k, d, 400, 350) for k, d in self.keys.items() if "L2-B1-06_p1_us_m" not in k])
        with self.assertRaises(SystemExit) as e:
            self.run_main()
        self.assertEqual(1, e.exception.code)
        self.assertTrue((self.out / "manifest" / "L2-B1-05.json").exists())
        self.assertFalse((self.out / "manifest" / "L2-B1-06.json").exists())

    def test_측정_조건_줄이_없는_표는_회차를_하나도_만들지_않는다(self):
        write_margins(self.table, [(k, d, 400, 350) for k, d in self.keys.items()], conditions=[])
        with self.assertRaises(SystemExit) as e:
            self.run_main()
        self.assertEqual(1, e.exception.code)
        self.assertFalse((self.out / "manifest" / "L2-B1-05.json").exists())


class WordTestTsvTest(unittest.TestCase):
    """단어시험 문항 TSV(8칸, 허용 답은 | 구분). 값은 지어낸 것"""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = Path(self.tmp.name) / "items.tsv"
        self.errors = []

    def tearDown(self):
        self.tmp.cleanup()

    def tsv(self, *rows, header=None):
        """rows: 칸 목록. 머리 행 기본값은 bm.WORD_TEST_COLUMNS"""
        lines = ["\t".join(header or bm.WORD_TEST_COLUMNS)] + ["\t".join(r) for r in rows]
        self.path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        return bm.read_word_tests([self.path])

    def build(self, accepted, answer="사과", section="A", prompt="apple", hint="명"):
        tests = self.tsv(["L1-B1-01", section, "1", "8", prompt, answer, hint, accepted])
        return bm.build_word_tests(tests["L1-B1-01"], "L1-B1-01", self.errors)

    def hint_errors(self, section, answer, hint):
        """그 hint 하나로 만든 문항의 오류 목록"""
        self.errors = []
        self.build("", section=section, prompt="뜻", answer=answer, hint=hint)
        return self.errors

    def test_뜻_영역_hint는_빈칸이나_품사_한_글자(self):
        self.assertEqual([], self.hint_errors("A", "사과", "명"))
        self.assertEqual([], self.hint_errors("A", "사과", ""))
        for hint in ("x", "명사"):
            with self.subTest(hint=hint):
                errors = self.hint_errors("A", "사과", hint)
                self.assertEqual(1, len(errors))
                self.assertIn("품사", errors[0])
                self.assertIn("L1-B1-01 단어시험 A 1", errors[0])

    def test_철자_영역의_한_글자_hint가_정답_첫_글자가_아니면_회차_실패(self):
        errors = self.hint_errors("B", "apple", "s")
        self.assertEqual(1, len(errors))
        self.assertIn("첫 글자", errors[0])

    def test_철자_영역_첫_글자는_대소문자를_가리지_않고_숙어_hint는_검사하지_않는다(self):
        self.assertEqual([], self.hint_errors("B", "apple", "A"))
        self.assertEqual([], self.hint_errors("B", "point to", "p… t…"))
        self.assertEqual([], self.hint_errors("B", "be worth ~ing", "x… y… ~ing"))
        self.assertEqual([], self.hint_errors("B", "apple", ""))

    def test_C_영역_hint는_빈칸(self):
        self.assertEqual([], self.hint_errors("C", "apple", ""))
        for hint in ("a", "x"):
            with self.subTest(hint=hint):
                errors = self.hint_errors("C", "apple", hint)
                self.assertEqual(1, len(errors), "첫 글자 오류가 겹쳐 나오지 않는다")
                self.assertIn("빈칸", errors[0])

    def test_철자_영역_한_낱말_정답의_hint는_한_글자(self):
        for hint in ("s…", "ap"):
            with self.subTest(hint=hint):
                errors = self.hint_errors("B", "apple", hint)
                self.assertEqual(1, len(errors))
                self.assertIn("한 글자", errors[0])

    def test_hint에_보이지_않는_문자가_있으면_회차_실패(self):
        # 채점 정규화는 지우고 한 글자로 보는데 검사는 두 글자로 세어 틀린 첫 글자가 지나가던 길
        for section, answer, hint in (("B", "apple", "s​"), ("B", "apple", "﻿s"),
                                      ("A", "사과", "명⁠"), ("D", "apples", "a‍ (사과들 · 명)")):
            with self.subTest(section=section, hint=hint):
                errors = self.hint_errors(section, answer, hint)
                self.assertEqual(1, len(errors))
                self.assertIn("보이지 않는 문자", errors[0])

    def test_D_영역_hint는_첫_글자와_뜻_품사_형식(self):
        self.assertEqual([], self.hint_errors("D", "apples", "a (사과들 · 명)"))
        self.assertEqual([], self.hint_errors("D", "Apples", "a (사과, 능금 · 명)"))
        self.assertEqual([], self.hint_errors("D", "apples", "A (사과들 · 명)"))
        cases = {"z (사과들 · 명)": "첫 글자", "a 사과들": "형식", "a (사과들 · 명사)": "형식",
                 "ab (사과들 · 명)": "형식", "": "형식", "a (사과들 · 명)x": "형식", "a (  · 명)": "형식"}
        for hint, part in cases.items():
            with self.subTest(hint=hint):
                errors = self.hint_errors("D", "apples", hint)
                self.assertEqual(1, len(errors))
                self.assertIn(part, errors[0])

    def test_허용_답은_세로줄로_나누고_공백을_정리한다(self):
        items = self.build(" 사과나무 | 능금 ")
        self.assertEqual(["사과나무", "능금"], items[0]["accepted"])
        self.assertEqual([], self.errors)

    def test_세로줄이_없으면_한_개(self):
        self.assertEqual(["능금"], self.build("능금")[0]["accepted"])

    def test_빈_칸이면_빈_목록(self):
        self.assertEqual([], self.build("")[0]["accepted"])
        self.assertEqual([], self.errors)

    def test_7칸_머리_행은_거부(self):
        with self.assertRaises(ValueError) as e:
            self.tsv(["L1-B1-01", "A", "1", "8", "apple", "사과", "명"], header=bm.WORD_TEST_COLUMNS[:7])
        self.assertIn("머리 행", str(e.exception))

    def test_칸이_7개인_행은_거부(self):
        with self.assertRaises(ValueError) as e:
            self.tsv(["L1-B1-01", "A", "1", "8", "apple", "사과", "명"])
        self.assertIn("2행", str(e.exception))

    def test_빈_원소는_회차_실패(self):
        for accepted in ("능금|", "능금||사과나무", "| 능금"):
            with self.subTest(accepted=accepted):
                self.errors = []
                self.build(accepted)
                self.assertEqual(1, len(self.errors))
                self.assertIn("허용 답", self.errors[0])

    def test_정답과_같은_허용_답은_회차_실패(self):
        self.build("사과|능금")
        self.assertEqual(1, len(self.errors))
        self.assertIn("허용 답", self.errors[0])
        self.assertIn("L1-B1-01 단어시험 A 1", self.errors[0])

    def test_정답_칸에_공백이_있어도_같은_허용_답은_회차_실패(self):
        self.build(" 사과 |능금", answer=" 사과 ")
        self.assertEqual(1, len(self.errors))
        self.assertIn("정답과 같다", self.errors[0])

    def test_영역_안_번호가_빠지거나_겹치면_회차_실패(self):
        tests = self.tsv(*[["L1-B1-01", "A", no, "8", f"word{no}", f"뜻{no}", "", ""] for no in ("1", "3", "3")])
        bm.build_word_tests(tests["L1-B1-01"], "L1-B1-01", self.errors)
        self.assertEqual(1, len(self.errors))
        self.assertIn("빠짐 [2]", self.errors[0])
        self.assertIn("겹침 [3]", self.errors[0])

    def test_같은_문항_안_중복은_회차_실패(self):
        self.build("능금| 능금")
        self.assertEqual(1, len(self.errors))
        self.assertIn("허용 답", self.errors[0])

    def test_허용_답_100자는_통과_101자는_실패(self):
        self.build("가" * 100)
        self.assertEqual([], self.errors)
        self.build("가" * 101)
        self.assertEqual(1, len(self.errors))
        self.assertIn("허용 답", self.errors[0])

    def test_따옴표가_있어도_칸이_합쳐지지_않는다(self):
        tests = self.tsv(["L1-B1-01", "A", "1", "8", "apple", "사과", "명", '"사과" 나무|(능금)'],
                         ["L1-B1-01", "A", "2", "8", "pear", "배", "명", ""])
        items = bm.build_word_tests(tests["L1-B1-01"], "L1-B1-01", self.errors)
        self.assertEqual(2, len(items))
        self.assertEqual(['"사과" 나무', "(능금)"], items[0]["accepted"])
        self.assertEqual([], self.errors)


class ExtraFixture:
    """추가 지문 폴더 테스트의 자료(TestCase와 함께 상속): 자료 폴더에 지문 1, 추가 폴더에 지문 1·2인 회차 하나"""

    LEVEL, FOLDER, CODE = "4_가짜 Fake", "01회 · 시험", "L4-B1-01"

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.source, self.book, self.out = root / "자료", root / "새", root / "출력"
        self.extra = self.source / "나중 판"  # 자료 폴더 아래(숫자로 시작하지 않아 레벨 폴더가 아니다)
        self.table = root / "margins.tsv"
        self.keys = {}
        self.main_dir = self.source / self.LEVEL / self.FOLDER
        self.extra_dir = self.extra / self.LEVEL / self.FOLDER
        self.write_lesson(self.main_dir, {1: "핵심 지문"}, frames=120)
        (self.main_dir / "단어").mkdir()
        (self.main_dir / "단어" / "단어 목록.txt").write_text(LESSON_HEADER, encoding="utf-8-sig")
        self.write_lesson(self.extra_dir, {1: "핵심 지문", 2: "유형 연습 1 · 가짜"}, frames=130)
        book = self.book / self.LEVEL / self.FOLDER / "단어"
        book.mkdir(parents=True)
        (book / "단어 목록.txt").write_text(BOOK_HEADER + "01 | kite | 명 | 연 | 32 | A red kite. | \n",
                                          encoding="utf-8-sig")
        mp3(book / "01 kite · 영어 · 미국 여자.mp3")

    def tearDown(self):
        self.tmp.cleanup()

    def write_lesson(self, lesson, folders, frames, text="It flies.", code=None, scripted=None, titles=None,
                     speaker=""):
        """folders = {지문 번호: 폴더 이름}. 지문 전체 음원 길이는 frames(판마다 다르게 줘서 어느 판 파일인지 가린다).
        scripted: 원고에 넣을 지문 번호 목록(기본은 폴더가 있는 번호 그대로, 같은 번호를 두 번 줄 수 있다).
        titles: {지문 번호: 원고 제목}(기본은 폴더 이름의 앞부분)"""
        import json
        code = code or self.CODE
        (lesson / "자료").mkdir(parents=True, exist_ok=True)
        title = lambda no: (titles or {}).get(no) or folders.get(no, f"지문 {no}").split(" · ")[0]  # noqa: E731
        script = {"회차ID": code, "어휘": [],
                  "지문": [{"지문ID": f"{code}-P{no}", "제목": title(no),
                           "문장": [{"번호": i, "영어": text, "화자": speaker} for i in (1, 2)]}
                          for no in (list(folders) if scripted is None else scripted)]}
        (lesson / "자료" / "음원 원고.json").write_text(json.dumps(script, ensure_ascii=False), encoding="utf-8")
        for no, name in folders.items():
            for voice, voice_name in bm.VOICES.items():
                full = mp3(lesson / name / "1_지문 전체" / f"{name.split(' · ')[0]} 전체 · 영어 · {voice_name}.mp3",
                           frames=frames)
                for i in (1, 2):
                    mp3(lesson / name / "2_문장별" / f"{i:02d}번 문장 · 영어 · {voice_name}.mp3", frames=40)
                if lesson == self.main_dir or no != 1:
                    self.keys[bm.passage_key(code, no, voice)] = bm.mp3_ms(full)

    def run_main(self, *extra, measured_extra=None):
        """measured_extra: 여백 표에 추가 폴더 지문(지문 2~)의 행이 있는가. 기본은 --extra-passages를 줄 때만"""
        if measured_extra is None:
            measured_extra = "--extra-passages" in extra
        write_margins(self.table, [(k, d, 400, 350) for k, d in self.keys.items()
                                   if measured_extra or "_p1_" in k])
        bm.main([str(self.source), str(self.out), "--book-words", str(self.book), "--margins", str(self.table),
                 *extra])

    def main_fails(self, *extra, **kwargs):
        """main이 종료 코드 1로 끝난다 → 표준 오류 글"""
        import contextlib
        import io
        err = io.StringIO()
        with self.assertRaises(SystemExit) as e, contextlib.redirect_stderr(err):
            self.run_main(*extra, **kwargs)
        self.assertEqual(1, e.exception.code)
        return err.getvalue()

    def manifest(self):
        import json
        return json.loads((self.out / "manifest" / f"{self.CODE}.json").read_text(encoding="utf-8"))

    def audio(self, no):
        return (self.out / bm.passage_key(self.CODE, no, "us_w")).read_bytes()


class ExtraPassagesTest(ExtraFixture, unittest.TestCase):
    """추가 지문 폴더(--extra-passages, ADR 0060): 자료 폴더 원고에 없는 지문 번호만 다른 판에서 가져온다"""

    def passages(self, extra_dir="기본"):
        script, code = bm.read_script(self.main_dir)
        return bm.lesson_passages(self.main_dir, script, code, self.extra_dir if extra_dir == "기본" else extra_dir)

    def test_유형_연습_폴더는_번호에_1을_더한_지문이다(self):
        lesson = Path(self.tmp.name) / "01회 · 폴더"
        for name in (bm.CORE_PASSAGE_DIR, "유형 연습 1 · 가짜", "유형 연습 11 · 가짜"):
            (lesson / name).mkdir(parents=True)
        (lesson / "유형 연습 2 · 파일").write_text("x", encoding="utf-8")  # 폴더가 아니면 지문이 아니다
        self.assertEqual({1: bm.CORE_PASSAGE_DIR, 2: "유형 연습 1 · 가짜", 12: "유형 연습 11 · 가짜"},
                         {no: d.name for no, d in bm.passage_dirs(lesson).items()})

    def test_추가_폴더가_없으면_자료_폴더만_읽는다(self):
        passages, dirs = self.passages(extra_dir=None)
        self.assertEqual([f"{self.CODE}-P1"], [p["지문ID"] for p in passages])
        self.assertEqual({1: self.main_dir / "핵심 지문"}, dirs)

    def test_자료_폴더에_있는_번호는_추가_폴더_것을_쓰지_않는다(self):
        passages, dirs = self.passages()
        self.assertEqual([f"{self.CODE}-P1", f"{self.CODE}-P2"], [p["지문ID"] for p in passages])
        self.assertEqual(self.main_dir / "핵심 지문", dirs[1])
        self.assertEqual(self.extra_dir / "유형 연습 1 · 가짜", dirs[2])

    def test_함께_가진_지문의_문장이_다르면_회차_실패(self):
        self.write_lesson(self.extra_dir, {1: "핵심 지문", 2: "유형 연습 1 · 가짜"}, frames=130, text="It flied.")
        with self.assertRaises(bm.LessonError) as e:
            self.passages()
        self.assertIn(f"{self.CODE} 지문 1", str(e.exception))
        self.assertIn("추가 폴더의 문장이 자료 폴더와 다르다", str(e.exception))

    def test_늘어나는_지문이_없으면_비교하지_않는다(self):
        import shutil
        shutil.rmtree(self.extra_dir / "유형 연습 1 · 가짜")  # 추가 폴더에도 지문 1뿐인 회차(지문 수가 같은 레벨)
        self.write_lesson(self.extra_dir, {1: "핵심 지문"}, frames=130, text="It flied.")
        passages, dirs = self.passages()
        self.assertEqual([f"{self.CODE}-P1"], [p["지문ID"] for p in passages])
        self.assertEqual("It flies.", passages[0]["문장"][0]["영어"])
        self.assertEqual({1: self.main_dir / "핵심 지문"}, dirs)

    def test_추가_폴더의_회차ID가_다르면_실패(self):
        self.write_lesson(self.extra_dir, {1: "핵심 지문", 2: "유형 연습 1 · 가짜"}, frames=130, code="L4-B1-02")
        with self.assertRaises(bm.LessonError) as e:
            self.passages()
        self.assertIn("회차ID", str(e.exception))

    def test_추가_폴더가_없으면_실패(self):
        with self.assertRaises(bm.LessonError) as e:
            self.passages(extra_dir=self.extra / self.LEVEL / "02회 · 없음")
        self.assertIn("추가 폴더", str(e.exception))

    def test_원고에_같은_지문이_두_번이면_회차_실패(self):
        # 번호로 묶을 때 뒤 항목이 조용히 앞 항목을 덮지 않게
        self.write_lesson(self.main_dir, {1: "핵심 지문"}, frames=120, scripted=[1, 1])
        with self.assertRaises(bm.LessonError) as e:
            self.passages(extra_dir=None)
        self.assertIn(f"{self.CODE}: 원고에 지문 [1]이 두 번", str(e.exception))
        self.write_lesson(self.main_dir, {1: "핵심 지문"}, frames=120)
        self.write_lesson(self.extra_dir, {1: "핵심 지문", 2: "유형 연습 1 · 가짜"}, frames=130, scripted=[1, 2, 2])
        with self.assertRaises(bm.LessonError) as e:
            self.passages()
        self.assertIn("추가 폴더 원고에 지문 [2]이 두 번", str(e.exception))

    def test_함께_가진_지문은_원고_내용도_자료_폴더_것이다(self):
        # 문장 글자는 같고 제목·화자만 다른 추가 원고: 지문 1의 어떤 칸도 추가 폴더에서 오지 않는다
        self.write_lesson(self.extra_dir, {1: "핵심 지문", 2: "유형 연습 1 · 가짜"}, frames=130,
                          titles={1: "다른 제목"}, speaker="A")
        passages, _ = self.passages()
        self.assertEqual(("핵심 지문", ""), (passages[0]["제목"], passages[0]["문장"][0]["화자"]))
        self.assertEqual("A", passages[1]["문장"][0]["화자"])
        self.run_main()
        alone = self.manifest()
        self.run_main("--extra-passages", str(self.extra))
        both = self.manifest()
        self.assertEqual(alone["passages"][0], both["passages"][0])
        self.assertEqual(alone["words"], both["words"])

    def test_자료_폴더에_같은_번호의_폴더가_있어도_추가_지문은_추가_폴더_음원이다(self):
        self.write_lesson(self.main_dir, {1: "핵심 지문", 2: "유형 연습 1 · 옛"}, frames=110, scripted=[1])
        _, dirs = self.passages()
        self.assertEqual(self.extra_dir / "유형 연습 1 · 가짜", dirs[2])
        self.keys = {k: v for k, v in self.keys.items() if "_p2_" not in k}
        self.write_lesson(self.extra_dir, {1: "핵심 지문", 2: "유형 연습 1 · 가짜"}, frames=130)
        self.run_main("--extra-passages", str(self.extra))
        self.assertEqual(len(self.audio(2)), 417 * 130)

    def test_추가_폴더에_지문_폴더가_없으면_자료_폴더의_같은_번호_폴더를_쓰지_않고_실패(self):
        import shutil
        self.write_lesson(self.main_dir, {1: "핵심 지문", 2: "유형 연습 1 · 옛"}, frames=110, scripted=[1])
        shutil.rmtree(self.extra_dir / "유형 연습 1 · 가짜")
        self.assertIn(f"{self.CODE} 지문 2: 지문 폴더 없음", self.main_fails("--extra-passages", str(self.extra)))
        self.assertFalse((self.out / "manifest" / f"{self.CODE}.json").exists())

    def test_추가_폴더에_원고에_없는_지문_폴더가_있으면_회차_실패(self):
        # 추가 폴더의 원고가 옛 것(지문 1만)인데 새 지문 폴더가 있다 → 조용히 지문 1개로 만들지 않는다
        self.write_lesson(self.extra_dir, {1: "핵심 지문", 2: "유형 연습 1 · 가짜"}, frames=130, scripted=[1])
        with self.assertRaises(bm.LessonError) as e:
            self.passages()
        self.assertIn(f"{self.CODE}: 추가 폴더에 원고에 없는 지문 폴더 [2]", str(e.exception))

    def test_같은_지문_번호의_폴더가_둘이면_실패(self):
        (self.extra_dir / "지문2 · 또").mkdir()
        with self.assertRaises(bm.LessonError) as e:
            bm.passage_dirs(self.extra_dir)
        self.assertIn("지문 2 폴더가 둘", str(e.exception))

    def test_추가_지문의_원고_제목이_폴더_번호와_다르면_회차_실패(self):
        # 원고 제목은 `유형 연습 5`인데 지문 2(폴더 `유형 연습 1`) → 다른 지문의 음원이 붙는 입력
        self.write_lesson(self.extra_dir, {1: "핵심 지문", 2: "유형 연습 1 · 가짜"}, frames=130,
                          titles={2: "유형 연습 5 · 가짜"})
        with self.assertRaises(bm.LessonError) as e:
            self.passages()
        self.assertIn(f"{self.CODE} 지문 2: 원고 제목이 유형 연습 5", str(e.exception))

    def test_추가_폴더_원고를_읽지_못하면_어느_원고인지_알린다(self):
        path = self.extra_dir / "자료" / "음원 원고.json"
        path.write_text("{", encoding="utf-8")
        with self.assertRaises(bm.LessonError) as e:
            self.passages()
        self.assertIn(f"{self.CODE}: 추가 폴더 원고를 읽지 못함({path})", str(e.exception))
        path.write_text('{"지문": []}', encoding="utf-8")
        with self.assertRaises(bm.LessonError) as e:
            self.passages()
        self.assertIn("추가 폴더 원고를 읽지 못함", str(e.exception))

    def test_만든_회차의_여백_행이_남으면_그_회차_실패(self):
        # 여백은 --extra-passages로 쟀는데 manifest는 옵션 없이 만든다 → 지문 1개짜리 manifest를 남기지 않는다
        err = self.main_fails(measured_extra=True)
        self.assertIn(f"{self.CODE}: 여백 표에 이 회차의 쓰이지 않은 행 4개", err)
        self.assertFalse((self.out / "manifest" / f"{self.CODE}.json").exists())

    def test_main은_지문_1은_자료_폴더_지문_2는_추가_폴더_파일로_만든다(self):
        self.run_main("--extra-passages", str(self.extra))
        self.assertEqual([1, 2], [p["no"] for p in self.manifest()["passages"]])
        self.assertEqual(len(self.audio(1)), 417 * 120)  # 자료 폴더의 지문 전체 음원
        self.assertEqual(len(self.audio(2)), 417 * 130)  # 추가 폴더의 지문 전체 음원
        self.assertEqual(4, len(self.manifest()["passages"][1]["tracks"]))

    def test_옵션이_없으면_지문은_자료_폴더_것뿐이다(self):
        self.run_main()
        self.assertEqual([1], [p["no"] for p in self.manifest()["passages"]])

    def test_추가_폴더가_자료_폴더_밖이면_한_회차도_만들지_않는다(self):
        outside = Path(self.tmp.name) / "밖"
        outside.mkdir()
        with self.assertRaises(SystemExit) as e:
            self.run_main("--extra-passages", str(outside))
        self.assertEqual(1, e.exception.code)
        self.assertFalse((self.out / "manifest" / f"{self.CODE}.json").exists())


class PassageLabelsTest(ExtraFixture, unittest.TestCase):
    """교재 문항 번호 표(--passage-labels, ADR 0060): 표가 준 회차는 지문 제목이 `교재 n번`"""

    HEADER = "lessonCode\tno\tbookNo\n"

    def setUp(self):
        super().setUp()
        self.labels = Path(self.tmp.name) / "labels.tsv"
        self.code = self.CODE

    def write(self, *rows, header=None):
        self.labels.write_text((self.HEADER if header is None else header)
                               + "".join("\t".join(map(str, r)) + "\n" for r in rows), encoding="utf-8")

    def args(self):
        return ("--extra-passages", str(self.extra), "--passage-labels", str(self.labels))

    def titles(self):
        self.run_main(*self.args())
        return [p["title"] for p in self.manifest()["passages"]]

    def assert_lesson_fails(self, message):
        self.assertIn(message, self.main_fails(*self.args()))
        self.assertFalse((self.out / "manifest" / f"{self.code}.json").exists())

    def test_표를_읽으면_회차별_지문_번호와_교재_번호(self):
        self.write((self.code, 1, 3), (self.code, 2, 1), ("L4-B1-02", 1, 3))
        self.assertEqual({self.code: {1: 3, 2: 1}, "L4-B1-02": {1: 3}}, bm.read_passage_labels(self.labels))

    def test_표가_준_회차는_제목이_교재_번호다(self):
        self.write((self.code, 1, 3), (self.code, 2, 1))
        self.assertEqual(["교재 3번", "교재 1번"], self.titles())

    def test_표에_없고_지문도_늘지_않는_회차는_제목이_그대로다(self):
        # --only 밖 회차의 행은 무시한다(전체 표를 둔 채 한 회차만 다시 만드는 실행)
        self.write(("L4-B1-02", 1, 3))
        self.run_main("--passage-labels", str(self.labels), "--only", self.code)
        self.assertEqual(["핵심 지문"], [p["title"] for p in self.manifest()["passages"]])

    def test_표의_회차가_자료에_없으면_실패(self):
        self.write(("L4-B1-02", 1, 3))
        err = self.main_fails("--passage-labels", str(self.labels))
        self.assertIn("교재 문항 번호 표 L4-B1-02: 자료에 그런 회차가 없다", err)

    def test_지문을_가져온_회차가_표에_없으면_실패(self):
        # 표에서 회차가 통째로 빠지면 그 회차만 원고 제목(`유형 연습 n`)으로 나간다 → 막는다
        self.write(("L4-B1-02", 1, 3))
        err = self.main_fails(*self.args(), "--only", self.code)
        self.assertIn(f"{self.code}: 추가 폴더에서 지문을 가져왔는데 제목 표에 이 회차가 없다", err)
        self.assertFalse((self.out / "manifest" / f"{self.code}.json").exists())

    def test_행이_없는_표는_전체_실패(self):
        self.write()
        self.assert_table_fails("행이 없다")

    def test_표가_없으면_블루_제목_규칙도_그대로다(self):
        errors = []
        self.assertEqual("가짜 제목", bm.passage_title("L3-B1-01", "4번 제목 · 가짜 제목", "X", errors))
        self.assertEqual("교재 4번", bm.passage_title("L3-B1-01", "4번 제목 · 가짜 제목", "X", errors, book_no=4))
        self.assertEqual([], errors)

    def test_회차의_지문_일부만_표에_있으면_실패(self):
        self.write((self.code, 1, 3))
        self.assert_lesson_fails(f"{self.code} 지문 2: 제목 표에 없다")

    def test_회차에_없는_지문의_행이_있으면_실패(self):
        self.write((self.code, 1, 3), (self.code, 2, 1), (self.code, 3, 2))
        self.assert_lesson_fails(f"{self.code}: 제목 표에 회차에 없는 지문 [3]")

    def test_교재_번호가_겹치면_실패(self):
        self.write((self.code, 1, 3), (self.code, 2, 3))
        self.assert_lesson_fails(f"{self.code}: 제목 표의 교재 번호가 겹친다 [3]")

    def assert_table_fails(self, message):
        with self.assertRaises(ValueError) as e:
            bm.read_passage_labels(self.labels)
        self.assertIn(message, str(e.exception))
        with self.assertRaises(SystemExit) as e:  # main은 한 회차도 만들지 않는다
            self.titles()
        self.assertEqual(1, e.exception.code)
        self.assertFalse((self.out / "manifest" / f"{self.code}.json").exists())

    def test_머리_행이_다르면_전체_실패(self):
        self.write((self.code, 1, 3), header="code\tno\tbookNo\n")
        self.assert_table_fails("머리 행")

    def test_칸_수가_다르면_전체_실패(self):
        self.write((self.code, 1, 3), (self.code, 2))
        self.assert_table_fails("3행")

    def test_숫자가_아니거나_범위_밖이면_전체_실패(self):
        self.write((self.code, 1, 3), (self.code, 2, "x"))
        self.assert_table_fails("3행")
        self.write((self.code, 1, 0))
        self.assert_table_fails("2행")
        self.write((self.code, 1, 100))
        self.assert_table_fails("2행")

    def test_같은_지문이_두_번이면_전체_실패(self):
        self.write((self.code, 1, 3), (self.code, 1, 4))
        self.assert_table_fails("3행")


if __name__ == "__main__":
    unittest.main()
