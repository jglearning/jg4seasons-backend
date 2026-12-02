# -*- coding: utf-8 -*-
"""mem-summary.py 시험. 실행: python -m unittest discover -s infra/monitoring/test"""
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

TOOL = Path(__file__).resolve().parents[1] / "bin" / "mem-summary.py"
HEADER = "time,mem_available_kb,swap_used_kb,pswpin,pswpout,oom_kill,psi_full_avg10,containers"
MB = 1024 * 1024


def app(slot, current, peak, swap=0, oom=0, anon=None):
    """anon이 없으면 첫 측정(4f7cef0)의 형식이다."""
    text = "jg4seasons-app-%s-1=%d/%d/%d/%d" % (slot, current * MB, peak * MB, swap * MB, oom)
    return text if anon is None else text + "/%d" % (anon * MB)


class SummaryTest(unittest.TestCase):
    def run_tool(self, text, *args):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        path = Path(tmp.name) / "m.csv"
        path.write_bytes(text.encode("utf-8"))
        result = subprocess.run([sys.executable, str(TOOL), str(path)] + list(args),
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        return result.returncode, result.stdout.decode("utf-8")

    def deploy(self):
        rows = [
            ("00", 800 * 1024, 60 * 1024, 100, 200, 0, "0.00", app("blue", 500, 700)),
            ("05", 790 * 1024, 60 * 1024, 100, 200, 0, "0.00", app("blue", 510, 700)),
            ("10", 300 * 1024, 90 * 1024, 110, 260, 0, "1.50", app("blue", 500, 700, 20) + ";" + app("green", 400, 420)),
            ("15", 250 * 1024, 120 * 1024, 120, 300, 1, "2.25", app("blue", 490, 700, 30) + ";" + app("green", 600, 640, 10, 1)),
            ("20", 700 * 1024, 100 * 1024, 130, 300, 1, "0.10", app("green", 610, 645, 10, 1)),
        ]
        lines = ["2026-12-02T01:00:%sZ,%d,%d,%d,%d,%d,%s,%s" % row for row in rows]
        return HEADER + "\n" + "\n".join(lines) + "\n"

    def test_whole_period(self):
        code, out = self.run_tool(self.deploy())
        self.assertEqual(0, code, out)
        self.assertIn("rows=5 from=2026-12-02T01:00:00Z to=2026-12-02T01:00:20Z longest_gap_s=5", out)
        self.assertIn("all: rows=5 mem_available_min_mb=250.0 at=2026-12-02T01:00:15Z "
                      "swap_used_max_mb=120.0 psi_full_avg10_max=2.25", out)
        self.assertIn("all: pswpin_pages=+30 pswpout_pages=+100 oom_kill=+1", out)

    def test_one_app_and_two_app_periods_are_separate(self):
        code, out = self.run_tool(self.deploy())
        self.assertEqual(0, code, out)
        self.assertIn("one_app: rows=3 mem_available_min_mb=700.0 at=2026-12-02T01:00:20Z", out)
        self.assertIn("two_apps: rows=2 mem_available_min_mb=250.0 at=2026-12-02T01:00:15Z", out)
        self.assertIn("two_apps: from=2026-12-02T01:00:10Z to=2026-12-02T01:00:15Z", out)

    def test_containers_show_start_and_end_peaks(self):
        code, out = self.run_tool(self.deploy())
        self.assertEqual(0, code, out)
        self.assertIn("jg4seasons-app-blue-1: rows=4 from=2026-12-02T01:00:00Z to=2026-12-02T01:00:15Z "
                      "current_max_mb=510.0 peak_mb=700.0->700.0 swap_max_mb=30.0 oom_kill=0->0", out)
        self.assertIn("jg4seasons-app-green-1: rows=3 from=2026-12-02T01:00:10Z to=2026-12-02T01:00:20Z "
                      "current_max_mb=610.0 peak_mb=420.0->645.0 swap_max_mb=10.0 oom_kill=0->1", out)

    def test_process_memory_is_separate_from_the_file_cache(self):
        # 현재·최대에는 파일 캐시가 들어 있다. anon은 컨테이너의 프로세스가 쓴 메모리다
        rows = ["2026-12-02T01:00:00Z,1,1,1,1,0,0.00," + app("blue", 240, 246, anon=38),
                "2026-12-02T01:00:05Z,1,1,1,1,0,0.00," + app("blue", 230, 246, anon=55)]
        code, out = self.run_tool(HEADER + "\n" + "\n".join(rows) + "\n")
        self.assertEqual(0, code, out)
        self.assertIn("current_max_mb=240.0 peak_mb=246.0->246.0 swap_max_mb=0.0 oom_kill=0->0 anon_max_mb=55.0", out)

    def test_first_measurement_without_anon_still_works(self):
        code, out = self.run_tool(self.deploy())
        self.assertEqual(0, code, out)
        self.assertIn("current_max_mb=510.0 peak_mb=700.0->700.0 swap_max_mb=30.0 oom_kill=0->0 anon_max_mb=unknown", out)

    def test_missing_values_are_unknown_not_zero(self):
        text = HEADER + "\n2026-12-02T01:00:00Z,,,,,,,jg4seasons-app-blue-1=500///\n2026-12-02T01:00:05Z,,,,,,,\n"
        code, out = self.run_tool(text)
        self.assertEqual(0, code, out)
        self.assertIn("all: rows=2 mem_available_min_mb=unknown at=unknown swap_used_max_mb=unknown "
                      "psi_full_avg10_max=unknown", out)
        self.assertIn("all: pswpin_pages=unknown pswpout_pages=unknown oom_kill=unknown", out)
        self.assertIn("peak_mb=unknown->unknown swap_max_mb=unknown oom_kill=unknown->unknown", out)
        self.assertIn("no_app: rows=1", out)

    def test_no_app_container_at_all_is_a_warning(self):
        # cgroup 경로가 달라 컨테이너를 하나도 못 찾으면 "배포가 없던 기간"처럼 보인다
        text = HEADER + "\n2026-12-02T01:00:00Z,800,0,1,1,0,0.00,\n2026-12-02T01:00:05Z,800,0,1,1,0,0.00,\n"
        code, out = self.run_tool(text)
        self.assertEqual(0, code, out)
        self.assertIn("no_app: rows=2", out)
        self.assertIn("WARNING: no app container (jg4seasons-app-blue-1/green-1) was seen", out)

    def test_app_seen_means_no_container_warning(self):
        code, out = self.run_tool(self.deploy())
        self.assertNotIn("no app container", out)
        self.assertNotIn("WARNING", out)

    def test_partly_missing_container_values_are_reported(self):
        text = self.deploy().replace(app("green", 600, 640, 10, 1), "jg4seasons-app-green-1=//10485760/1")
        code, out = self.run_tool(text)
        self.assertEqual(0, code, out)
        self.assertIn("WARNING: jg4seasons-app-green-1 current is missing in 1 of 3 rows", out)
        self.assertIn("WARNING: jg4seasons-app-green-1 peak is missing in 1 of 3 rows", out)

    def test_partly_missing_values_are_reported(self):
        text = self.deploy().replace("01:00:15Z,256000", "01:00:15Z,")
        code, out = self.run_tool(text)
        self.assertEqual(0, code, out)
        self.assertIn("WARNING: mem_available_kb is missing in 1 of 5 rows", out)

    def test_counter_going_down_is_not_a_negative_number(self):
        # 서버가 재부팅되면 누적값이 0부터 다시 시작한다
        text = self.deploy().replace(",130,300,1,0.10", ",5,300,1,0.10")
        code, out = self.run_tool(text)
        self.assertEqual(0, code, out)
        self.assertIn("pswpin_pages=unknown", out)
        self.assertIn("WARNING: pswpin went down", out)

    def test_long_gap_is_a_warning(self):
        text = self.deploy().replace("01:00:20Z", "01:01:40Z")
        code, out = self.run_tool(text)
        self.assertEqual(0, code, out)
        self.assertIn("longest_gap_s=85", out)
        self.assertIn("WARNING: longest gap is 85 s", out)

    def test_cut_off_last_row_is_dropped_with_a_warning(self):
        code, out = self.run_tool(self.deploy() + "2026-12-02T01:00:25Z,700")
        self.assertEqual(0, code, out)
        self.assertIn("rows=5 ", out)
        self.assertIn("WARNING: the last row is not complete", out)

    def test_bad_rows_fail(self):
        good = self.deploy()
        broken = [good.replace("808960", "SECRET", 1),
                  good.replace("2026-12-02T01:00:05Z,", "2026-12-02T01:00:05Z,1,2,", 1),
                  good.replace("2026-12-02T01:00:05Z", "bad-time"),
                  good.replace("=524288000", "=SECRET", 1)]
        for text in broken:
            self.assertNotEqual(good, text)
        for text in ["", HEADER + "\n", "time,x\n"] + broken:
            code, out = self.run_tool(text)
            self.assertEqual(1, code, out)
            self.assertIn("FAILED", out)
            self.assertNotIn("SECRET", out)

    def test_usage(self):
        code, out = self.run_tool(self.deploy(), "extra")
        self.assertEqual(2, code)
        self.assertIn("usage: mem-summary.py <csv>", out)


if __name__ == "__main__":
    unittest.main()
