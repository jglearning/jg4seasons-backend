# -*- coding: utf-8 -*-
"""measure_margins.py 테스트(이슈 #110, ADR 0046). 실행:
    python -B -I -X utf8 -m unittest discover -s scripts/content -p "test_*.py" -v
무음 목록은 지어낸 값. ffmpeg·docker 없이 돈다(측정 부분은 바꿔 끼움)."""
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import measure_margins as mm  # noqa: E402
from test_build_manifest import mp3  # noqa: E402

# 문장 3개(각 1000ms). 문장 파일은 앞 무음 100ms, 말소리 100~900, 끝 무음 100ms.
# 지문 음원: 앞 여백 400 + 문장 + 간격 740 + 문장 + 간격 740 + 문장 + 뒤 여백 350 = 5230ms
SENTENCES = [1000, 1000, 1000]
TOTAL = 5230
SENTENCE_FILE = [(0.0, 100.0), (900.0, None)]
FULL = [(0.0, 500.0), (1300.0, 2240.0), (3040.0, 3980.0), (4780.0, None)]


class MarginsTest(unittest.TestCase):
    def test_lead는_지문_음원_첫_말소리_빼기_문장1_파일_첫_말소리(self):
        lead, tail = mm.margins(FULL, SENTENCE_FILE, SENTENCE_FILE, TOTAL, SENTENCES)
        self.assertEqual((400, 350), (lead, tail))

    def test_문장1_파일에_앞_무음이_없으면_그_앞_무음은_0(self):
        first = [(900.0, None)]  # 첫 무음이 0에서 시작하지 않음 = 앞 무음이 검출 길이(50ms)보다 짧음
        lead, _ = mm.margins(FULL, first, SENTENCE_FILE, TOTAL, SENTENCES)
        self.assertEqual(500, lead)

    def test_지문_음원에_앞_무음이_없으면_오류(self):
        full = [(1300.0, 2240.0), (3040.0, 3980.0), (4780.0, None)]
        with self.assertRaises(ValueError) as e:
            mm.margins(full, SENTENCE_FILE, SENTENCE_FILE, TOTAL, SENTENCES)
        self.assertIn("앞 무음", str(e.exception))

    def test_tail은_마지막_문장_말소리_시작에서_역산(self):
        # 마지막 문장 파일의 끝 무음을 200ms로 잘못 재도(끝 무음 방식이면 tail 250) 실제 시작으로 350
        last = [(0.0, 100.0), (800.0, None)]
        _, tail = mm.margins(FULL, SENTENCE_FILE, last, TOTAL, SENTENCES)
        self.assertEqual(350, tail)

    def test_마지막_문장_파일에_끝_무음이_없으면_0으로_보고_실제_시작에서_역산(self):
        # 파일이 소리로 끝난다(끝 무음이 검출 길이보다 짧음). 끝 무음은 예상 위치를 잡는 데만 쓰므로 0으로 본다:
        # 예상 위치 3880, 가장 가까운 말소리 시작 3980(100ms) → tail 350
        # 무음이 하나도 잡히지 않은 파일은 여기까지 오지 않는다(main이 "무음 기록 없는 파일"로 먼저 실패 — RunTest)
        for last in ([(0.0, 100.0)], [(0.0, 100.0), (400.0, 600.0)]):
            self.assertEqual((400, 350), mm.margins(FULL, SENTENCE_FILE, last, TOTAL, SENTENCES), last)
        self.assertFalse(mm.has_end_silence([(0.0, 100.0), (400.0, 600.0)], 1000))
        self.assertTrue(mm.has_end_silence(SENTENCE_FILE, 1000))

    def test_마지막_문장_파일에_끝_무음이_없어도_예상_위치_검사는_그대로(self):
        full = [(0.0, 500.0), (1300.0, 2240.0), (3040.0, 4600.0), (4780.0, None)]
        with self.assertRaises(ValueError) as e:
            mm.margins(full, SENTENCE_FILE, [(0.0, 100.0)], TOTAL, SENTENCES)
        self.assertIn("250ms", str(e.exception))

    def test_문장_안_쉼이_있어도_예상_위치에_가까운_시작을_고름(self):
        full = [(0.0, 500.0), (1300.0, 2240.0), (3040.0, 3980.0), (4150.0, 4230.0), (4780.0, None)]
        last = [(0.0, 100.0), (800.0, None)]  # 예상 위치 4080: 3980(100ms)과 4230(150ms) 중 3980
        self.assertEqual((400, 350), mm.margins(full, SENTENCE_FILE, last, TOTAL, SENTENCES))

    def test_예상_위치_250ms_안에_말소리_시작이_없으면_오류(self):
        full = [(0.0, 500.0), (1300.0, 2240.0), (3040.0, 4600.0), (4780.0, None)]
        last = [(0.0, 100.0), (800.0, None)]  # 예상 4080, 가장 가까운 시작 4600(520ms)
        with self.assertRaises(ValueError) as e:
            mm.margins(full, SENTENCE_FILE, last, TOTAL, SENTENCES)
        self.assertIn("250ms", str(e.exception))

    def test_지문_음원_끝_무음이_없으면_오류(self):
        full = [(0.0, 500.0), (1300.0, 2240.0), (3040.0, 3980.0)]
        with self.assertRaises(ValueError) as e:
            mm.margins(full, SENTENCE_FILE, SENTENCE_FILE, TOTAL, SENTENCES)
        self.assertIn("끝 무음", str(e.exception))

    def test_문장이_하나면_tail은_길이_빼기_lead_빼기_문장(self):
        full = [(0.0, 500.0), (1300.0, None)]
        self.assertEqual((400, 350), mm.margins(full, SENTENCE_FILE, SENTENCE_FILE, 1750, [1000]))

    def test_문장이_하나면_반올림해도_lead_문장_tail_합이_길이(self):
        # lead 400.5(.5는 짝수 쪽으로): 따로 반올림하면 400 + 1000 + 350 = 1750 ≠ 1751 → manifest 단계에서 회차 실패
        full = [(0.0, 500.5), (1300.0, None)]
        lead, tail = mm.margins(full, SENTENCE_FILE, SENTENCE_FILE, 1751, [1000])
        self.assertEqual(1751, lead + 1000 + tail)

    def test_여백이_200부터_700ms_밖이면_오류(self):
        # lead 150: 지문 음원 첫 말소리 250
        full = [(0.0, 250.0), (1050.0, 1990.0), (2790.0, 3730.0), (4530.0, None)]
        with self.assertRaises(ValueError) as e:
            mm.margins(full, SENTENCE_FILE, SENTENCE_FILE, TOTAL - 250, SENTENCES)
        self.assertIn("200~700", str(e.exception))
        # tail 750: 지문 음원 길이만 400 늘림
        with self.assertRaises(ValueError):
            mm.margins(FULL, SENTENCE_FILE, SENTENCE_FILE, TOTAL + 400, SENTENCES)

    def test_tail이_200보다_작거나_lead가_700보다_크면_오류(self):
        # tail 150: 지문 음원 길이만 200 줄임(끝 무음으로 잡은 예상 위치는 그대로 맞음)
        with self.assertRaises(ValueError) as e:
            mm.margins(FULL, SENTENCE_FILE, SENTENCE_FILE, TOTAL - 200, SENTENCES)
        self.assertIn("tail 150", str(e.exception))
        # lead 750: 지문 음원 전체를 350 뒤로
        late = [(0.0, 850.0), (1650.0, 2590.0), (3390.0, 4330.0), (5130.0, None)]
        with self.assertRaises(ValueError) as e:
            mm.margins(late, SENTENCE_FILE, SENTENCE_FILE, TOTAL + 350, SENTENCES)
        self.assertIn("lead 750", str(e.exception))

    def test_여백_경계_200과_700은_통과(self):
        full = [(0.0, 300.0), (1100.0, 2040.0), (2840.0, 3780.0), (4580.0, None)]  # lead 200
        self.assertEqual((200, 700), mm.margins(full, SENTENCE_FILE, SENTENCE_FILE, TOTAL - 200 + 350, SENTENCES))


class OnsetErrorsTest(unittest.TestCase):
    def test_650ms_넘는_쉼의_끝을_실제_시작으로_문장_2부터_오차(self):
        starts = mm.starts(SENTENCES, TOTAL, 400, 350)  # 400, 2140, 3880
        self.assertEqual([400.0, 2140.0, 3880.0], starts)
        # 실제 시작(쉼 끝) 2240·3980, 계산 + 문장 1 앞 무음 100 → 오차 0
        self.assertEqual([0.0, 0.0], mm.onset_errors(FULL, starts, 100.0, TOTAL))
        # 지금 식(여백 0)이면 여백 750이 간격에 섞여 뒤로 갈수록 늦음: 문장 2 −25, 문장 3 +350
        self.assertEqual([-25.0, 350.0], mm.onset_errors(FULL, mm.starts(SENTENCES, TOTAL, 0, 0), 100.0, TOTAL))

    def test_쉼_개수가_문장_수와_다르면_None(self):
        full = [(0.0, 500.0), (1300.0, 2240.0), (3040.0, 3980.0), (4100.0, 4800.0), (4900.0, None)]
        self.assertIsNone(mm.onset_errors(full, mm.starts(SENTENCES, TOTAL, 400, 350), 100.0, TOTAL))

    def test_짧은_쉼은_문장_사이로_세지_않음(self):
        full = [(0.0, 500.0), (1300.0, 2240.0), (2500.0, 2600.0), (3040.0, 3980.0), (4780.0, None)]
        self.assertEqual([0.0, 0.0], mm.onset_errors(full, mm.starts(SENTENCES, TOTAL, 400, 350), 100.0, TOTAL))


class ParseTest(unittest.TestCase):
    def test_silencedetect_출력을_파일별_목록으로(self):
        text = ("#a/1.mp3\nsilence_start: 0\nsilence_end: 0.4\nsilence_start: 1.25\n"
                "#a/2.mp3\nsilence_start: 0\nsilence_end: 0.1\n#a/3.mp3\n")
        self.assertEqual({"a/1.mp3": [(0.0, 400.0), (1250.0, None)], "a/2.mp3": [(0.0, 100.0)], "a/3.mp3": []},
                         mm.parse_silences(text))

    def test_음수_시작은_0으로(self):
        # mp3 앞 지연으로 첫 무음 시작이 음수로 찍혀도 앞 무음으로 본다(버리면 앞 무음 0으로 계산됨)
        text = "#a/1.mp3\nsilence_start: -0.0013\nsilence_end: 0.1\n"
        self.assertEqual({"a/1.mp3": [(0.0, 100.0)]}, mm.parse_silences(text))

    def test_시작_없는_끝이나_끝_없이_다시_시작하면_오류(self):
        for text in ("#a/1.mp3\nsilence_end: 0.1\n",
                     "#a/1.mp3\nsilence_start: 0\nsilence_end: 0.1\nsilence_end: 0.3\n",
                     "#a/1.mp3\nsilence_start: 0\nsilence_start: 0.5\n"):
            with self.assertRaises(ValueError) as e:
                mm.parse_silences(text)
            self.assertIn("a/1.mp3", str(e.exception))

    def test_grep_식은_음수와_지수_표기도_잡는다(self):
        import re
        lines = ["[Parsed_silencedetect_0 @ 0x1] silence_start: -0.0013",
                 "[Parsed_silencedetect_0 @ 0x1] silence_end: 1.5e-05 | silence_duration: 1.5e-05",
                 "[Parsed_silencedetect_0 @ 0x1] silence_start: 1.641208"]
        found = [re.search(mm.SILENCE_GREP, line).group(0) for line in lines]
        self.assertEqual(["silence_start: -0.0013", "silence_end: 1.5e-05", "silence_start: 1.641208"], found)
        (s1, e1), (s2, e2) = mm.parse_silences("#a\n" + "\n".join(found))["a"]
        self.assertEqual((0.0, 1641.208, None), (s1, s2, e2))
        self.assertAlmostEqual(0.015, e1)


class RunTest(unittest.TestCase):
    """main 전체: 자료 폴더는 지어낸 회차 하나(지문 1개, 문장 3개, 목소리 4개)"""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.source = root / "자료"
        self.table = root / "out" / "margins.tsv"
        lesson = self.source / "2_그린 Green" / "05회 · 시험"
        (lesson / "자료").mkdir(parents=True)
        script = {"회차ID": "L2-B1-05",
                  "지문": [{"지문ID": "L2-B1-05-P1", "제목": "t",
                           "문장": [{"번호": i, "영어": "x", "화자": ""} for i in (1, 2, 3)]}]}
        (lesson / "자료" / "음원 원고.json").write_text(json.dumps(script, ensure_ascii=False), encoding="utf-8")
        pdir = lesson / "지문1 · 시험"
        for name in mm.VOICES.values():
            mp3(pdir / "1_지문 전체" / f"1 전체 · 영어 · {name}.mp3", frames=200)
            for i in (1, 2, 3):
                mp3(pdir / "2_문장별" / f"{i}번 문장 · 영어 · {name}.mp3", frames=38)
        self.measured = None
        self.orig = mm.run_ffmpeg

    def tearDown(self):
        mm.run_ffmpeg = self.orig
        self.tmp.cleanup()

    def run_main(self, *extra):
        return mm.main([str(self.source), str(self.table), *extra])

    def fake_ffmpeg(self, full):
        def run(source, paths):
            self.measured = paths
            sil = {}
            for p in paths:
                sil[p] = full if "전체" in p else SENTENCE_FILE
            return sil, "ffmpeg version 9.0.2 시험", "linuxserver/ffmpeg@sha256:abc"
        mm.run_ffmpeg = run

    def lines(self):
        return self.table.read_text(encoding="utf-8").splitlines()

    def test_zero는_docker를_부르지_않고_모든_트랙_0(self):
        def fail(*_):
            raise AssertionError("docker를 불렀다")
        mm.run_ffmpeg = fail
        self.assertEqual(0, self.run_main("--zero"))
        lines = self.lines()
        self.assertIn("# mode zero", lines)
        rows = [line.split("\t") for line in lines if not line.startswith("#")]
        self.assertEqual(["fileKey", "durationMs", "leadMs", "tailMs"], rows[0])
        self.assertEqual(4, len(rows) - 1)
        self.assertEqual({("0", "0")}, {(r[2], r[3]) for r in rows[1:]})
        self.assertEqual("audio/L2-B1-05/L2-B1-05_p1_us_w.mp3", rows[1][0])
        self.assertEqual(str(mm.mp3_ms(next((self.source).rglob("1 전체 · 영어 · 미국 여자.mp3")))), rows[1][1])

    def extra_lesson(self, root):
        """다른 판의 같은 회차: 지문 1(자료 폴더와 같은 문장) + 지문 2"""
        lesson = root / "2_그린 Green" / "05회 · 시험"
        (lesson / "자료").mkdir(parents=True)
        sentences = [{"번호": i, "영어": "x", "화자": ""} for i in (1, 2, 3)]
        script = {"회차ID": "L2-B1-05",
                  "지문": [{"지문ID": f"L2-B1-05-P{no}", "제목": "t", "문장": sentences} for no in (1, 2)]}
        (lesson / "자료" / "음원 원고.json").write_text(json.dumps(script, ensure_ascii=False), encoding="utf-8")
        for name in mm.VOICES.values():
            mp3(lesson / "지문2 · 추가" / "1_지문 전체" / f"2 전체 · 영어 · {name}.mp3", frames=200)
            for i in (1, 2, 3):
                mp3(lesson / "지문2 · 추가" / "2_문장별" / f"{i}번 문장 · 영어 · {name}.mp3", frames=38)

    def test_추가_폴더의_지문도_표에_들어간다(self):
        extra = self.source / "나중 판"
        self.extra_lesson(extra)
        self.assertEqual(0, self.run_main("--zero", "--extra-passages", str(extra)))
        keys = [line.split("\t")[0] for line in self.lines() if line.startswith("audio/")]
        self.assertEqual(8, len(keys))
        self.assertIn("audio/L2-B1-05/L2-B1-05_p2_uk_m.mp3", keys)

    def test_추가_폴더_파일은_자료_폴더_기준_상대_경로로_측정_목록에_들어간다(self):
        extra = self.source / "나중 판"
        self.extra_lesson(extra)
        sms = mm.mp3_ms(next(self.source.rglob("1번 문장 · 영어 · 미국 여자.mp3")))
        s2, s3 = 400 + sms + 740, 400 + 2 * (sms + 740)
        self.fake_ffmpeg([(0.0, 500.0), (400.0 + sms, s2 + 100.0), (s2 + sms, s3 + 100.0), (s3 + sms - 100.0, None)])
        self.assertEqual(0, self.run_main("--extra-passages", str(extra)))
        self.assertEqual(24, len(self.measured))
        self.assertIn("나중 판/2_그린 Green/05회 · 시험/지문2 · 추가/1_지문 전체/2 전체 · 영어 · 미국 여자.mp3", self.measured)
        self.assertIn("2_그린 Green/05회 · 시험/지문1 · 시험/1_지문 전체/1 전체 · 영어 · 미국 여자.mp3", self.measured)

    def test_추가_폴더가_자료_폴더_밖이면_지난_표를_둔_채_시작_때_실패(self):
        outside = Path(self.tmp.name) / "밖"
        self.extra_lesson(outside)
        self.table.parent.mkdir(parents=True)
        self.table.write_text("지난 표", encoding="utf-8")
        def fail(*_):
            raise AssertionError("docker를 불렀다")
        mm.run_ffmpeg = fail
        self.assertEqual(1, self.run_main("--extra-passages", str(outside)))
        self.assertEqual("지난 표", self.table.read_text(encoding="utf-8"))

    def test_측정_조건_줄을_모두_쓴다(self):
        self.assertEqual(0, self.run_main("--zero"))
        keys = [line[2:].split(" ", 1)[0] for line in self.lines() if line.startswith("# ")]
        self.assertEqual(list(mm.CONDITION_KEYS), keys)

    def test_측정하면_지문_음원과_문장_1_마지막_문장_파일만_잰다(self):
        # 지어낸 mp3: 지문 200프레임(5224ms), 문장 38프레임(993ms). 말소리 시작을 lead 400·간격 740에 맞춤
        sms = mm.mp3_ms(next(self.source.rglob("1번 문장 · 영어 · 미국 여자.mp3")))
        total = mm.mp3_ms(next(self.source.rglob("1 전체 · 영어 · 미국 여자.mp3")))
        s2, s3 = 400 + sms + 740, 400 + 2 * (sms + 740)
        full = [(0.0, 500.0), (400.0 + sms, s2 + 100.0), (s2 + sms, s3 + 100.0), (s3 + sms - 100.0, None)]
        self.fake_ffmpeg(full)
        self.assertEqual(0, self.run_main())
        self.assertEqual(12, len(self.measured))
        lines = self.lines()
        self.assertIn("# mode measure", lines)
        self.assertIn("# image linuxserver/ffmpeg@sha256:abc", lines)
        self.assertIn("# ffmpeg ffmpeg version 9.0.2 시험", lines)
        tail = total - s3 - sms
        self.assertIn(f"audio/L2-B1-05/L2-B1-05_p1_uk_m.mp3\t{total}\t400\t{tail}", lines)
        self.assertEqual(4, sum(1 for p in self.measured if "1번 문장" in p))
        self.assertEqual(4, sum(1 for p in self.measured if "3번 문장" in p))

    def test_마지막_문장_파일이_소리로_끝난_트랙도_재고_그_수를_알린다(self):
        import contextlib
        import io
        sms = mm.mp3_ms(next(self.source.rglob("1번 문장 · 영어 · 미국 여자.mp3")))
        total = mm.mp3_ms(next(self.source.rglob("1 전체 · 영어 · 미국 여자.mp3")))
        s2, s3 = 400 + sms + 740, 400 + 2 * (sms + 740)
        full = [(0.0, 500.0), (400.0 + sms, s2 + 100.0), (s2 + sms, s3 + 100.0), (s3 + sms - 100.0, None)]

        def run(source, paths):
            sil = {p: full if "전체" in p else SENTENCE_FILE for p in paths}
            sil[next(p for p in paths if "3번 문장" in p and "영국 남자" in p)] = [(0.0, 100.0)]  # 끝 무음 없음
            return sil, "ffmpeg version 9.0.2 시험", "linuxserver/ffmpeg@sha256:abc"
        mm.run_ffmpeg = run
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            self.assertEqual(0, self.run_main())
        self.assertIn("마지막 문장 파일 끝 무음을 0으로 본 트랙 1개", out.getvalue())
        self.assertIn(f"audio/L2-B1-05/L2-B1-05_p1_uk_m.mp3\t{total}\t400\t{total - s3 - sms}", self.lines())

    def test_하나라도_실패하면_표를_쓰지_않고_지난_표를_지운다(self):
        self.assertEqual(0, self.run_main("--zero"))
        self.assertTrue(self.table.exists())
        self.fake_ffmpeg([(1300.0, None)])  # 앞 무음 없음 → 모든 트랙 실패
        self.assertEqual(1, self.run_main())
        self.assertFalse(self.table.exists())

    def test_한_목소리만_실패해도_표를_쓰지_않는다(self):
        # 나머지 세 목소리는 정상: 실패 조건이 "남은 행이 없을 때"로 바뀌면 이 시험이 잡는다
        sms = mm.mp3_ms(next(self.source.rglob("1번 문장 · 영어 · 미국 여자.mp3")))
        s2, s3 = 400 + sms + 740, 400 + 2 * (sms + 740)
        good = [(0.0, 500.0), (400.0 + sms, s2 + 100.0), (s2 + sms, s3 + 100.0), (s3 + sms - 100.0, None)]

        def run(source, paths):
            sil = {p: (([(1300.0, None)] if "영국 남자" in p else good) if "전체" in p else SENTENCE_FILE)
                   for p in paths}
            return sil, "ffmpeg version 시험", "x@sha256:abc"
        self.assertEqual(0, self.run_main("--zero"))
        mm.run_ffmpeg = run
        self.assertEqual(1, self.run_main())
        self.assertFalse(self.table.exists())

    def test_only는_그_회차만_재고_없는_코드면_실패(self):
        self.assertEqual(0, self.run_main("--only", "L2-B1-05", "--zero"))
        self.assertEqual(4, sum(1 for line in self.lines() if line.startswith("audio/")))
        self.assertEqual(1, self.run_main("--only", "L2-B1-05,L2-B1-99", "--zero"))
        self.assertFalse(self.table.exists())

    def test_측정_중_예외가_나도_지난_표를_지운다(self):
        # docker가 꺼졌거나 깨진 mp3: 실패 목록이 아니라 예외로 끝나도 지난 표로 manifest를 만들면 안 된다
        self.assertEqual(0, self.run_main("--zero"))
        self.assertTrue(self.table.exists())

        def down(*_):
            raise FileNotFoundError("docker")
        mm.run_ffmpeg = down
        with self.assertRaises(FileNotFoundError):
            self.run_main()
        self.assertFalse(self.table.exists())

    def test_마지막_문장_파일에_무음이_하나도_없으면_0으로_보지_않고_실패(self):
        def run(source, paths):
            sil = {p: [(0.0, 500.0), (4780.0, None)] if "전체" in p else SENTENCE_FILE for p in paths}
            sil[next(p for p in paths if "3번 문장" in p and "영국 남자" in p)] = []
            return sil, "ffmpeg version 시험", "x@sha256:abc"
        mm.run_ffmpeg = run
        self.assertEqual(1, self.run_main())
        self.assertFalse(self.table.exists())

    def test_자료_폴더는_상대_경로_추가_폴더는_절대_경로여도_잰다(self):
        import os
        extra = self.source / "나중 판"
        self.extra_lesson(extra)
        sms = mm.mp3_ms(next(self.source.rglob("1번 문장 · 영어 · 미국 여자.mp3")))
        s2, s3 = 400 + sms + 740, 400 + 2 * (sms + 740)
        self.fake_ffmpeg([(0.0, 500.0), (400.0 + sms, s2 + 100.0), (s2 + sms, s3 + 100.0), (s3 + sms - 100.0, None)])
        before = os.getcwd()
        os.chdir(self.source.parent)
        try:
            code = mm.main([self.source.name, str(self.table), "--extra-passages", str(extra.resolve())])
        finally:
            os.chdir(before)
        self.assertEqual(0, code)
        self.assertEqual(24, len(self.measured))

    def test_무음_기록이_빠진_파일이_있으면_실패(self):
        def run(source, paths):
            return {p: [(0.0, 100.0)] for p in paths[1:]}, "ffmpeg version 시험", "x@sha256:abc"
        mm.run_ffmpeg = run
        self.assertEqual(1, self.run_main())
        self.assertFalse(self.table.exists())


if __name__ == "__main__":
    unittest.main()
