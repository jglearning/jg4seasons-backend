# -*- coding: utf-8 -*-
"""render.py 시험. 실행: python -m unittest discover -s infra/monitoring/alerts"""
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
sys.path.insert(0, str(HERE))

import cases  # noqa: E402
import render  # noqa: E402


class CheckTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, str(self.tmp))
        self.dir = self.tmp / "alerts"
        shutil.copytree(str(HERE), str(self.dir), ignore=shutil.ignore_patterns("__pycache__"))

    def run_render(self, *args):
        result = subprocess.run([sys.executable, str(self.dir / "render.py")] + list(args),
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        return result.returncode, result.stdout.decode("utf-8")

    def test_committed_files_are_current(self):
        code, out = self.run_render("--check")
        self.assertEqual(0, code, out)

    def test_changed_query_fails_and_is_named(self):
        path = self.dir / "queries" / "4s-api-5xx.promql"
        path.write_bytes(path.read_bytes().replace(b">= bool 3", b">= bool 1"))
        code, out = self.run_render("--check")
        self.assertEqual(1, code)
        self.assertIn("4s-api-5xx.promql", out)

    def test_missing_file_fails(self):
        (self.dir / "rules.yaml").unlink()
        code, out = self.run_render("--check")
        self.assertEqual(1, code)
        self.assertIn("rules.yaml", out)

    def test_leftover_query_fails(self):
        (self.dir / "queries" / "4s-old.promql").write_bytes(b"1\n")
        code, out = self.run_render("--check")
        self.assertEqual(1, code)
        self.assertIn("4s-old.promql", out)

    def test_crlf_file_fails(self):
        path = self.dir / "rules.yaml"
        path.write_bytes(path.read_bytes().replace(b"\n", b"\r\n"))
        self.assertEqual(1, self.run_render("--check")[0])

    def test_check_writes_nothing(self):
        path = self.dir / "rules.yaml"
        path.write_bytes(b"changed\n")
        self.run_render("--check")
        self.assertEqual(b"changed\n", path.read_bytes())

    def test_render_restores_files_with_lf(self):
        shutil.rmtree(str(self.dir / "queries"))
        (self.dir / "rules.yaml").unlink()
        self.assertEqual(0, self.run_render()[0])
        self.assertNotIn(b"\r", (self.dir / "rules.yaml").read_bytes())
        self.assertEqual(0, self.run_render("--check")[0])

    def test_unknown_option_fails(self):
        self.assertEqual(2, self.run_render("--chekc")[0])


class QueryTest(unittest.TestCase):
    def test_thirteen_alerts(self):
        self.assertEqual(13, len(cases.CHANNELS))
        self.assertEqual(set(cases.CHANNELS), set(render.queries()))

    def test_every_selector_is_limited_to_our_app_our_alloy_or_our_usage_exporter(self):
        for name, query in render.queries().items():
            selectors = re.findall(r"\w+\{([^}]*)\}", query)
            self.assertTrue(selectors, name)
            for selector in selectors:
                self.assertTrue(any(job in selector for job in (cases.TARGET, cases.SELF, cases.USAGE)), (name, selector))

    def test_usage_alerts_are_info_without_waiting(self):
        # 설계 6.1: 대기 시간 0, 정보용. 5분 수집이라 12분 범위(한 번 실패해도 울리지 않음)
        queries = render.queries()
        for name in (cases.USAGE_DOWN, cases.USAGE_LATE):
            self.assertEqual("info", cases.CHANNELS[name])
            self.assertNotIn(name, cases.FOR)
            self.assertIn("[%s]" % cases.USAGE_WINDOW, queries[name])
        self.assertEqual("12m", cases.USAGE_WINDOW)
        self.assertEqual(54, cases.USAGE_LATE_HOURS)
        self.assertIn("> bool %d * 3600" % cases.USAGE_LATE_HOURS, queries[cases.USAGE_LATE])
        for metric in (cases.ENROLLED_METRIC, cases.LATEST_METRIC):
            self.assertIn(metric, queries[cases.USAGE_DOWN])

    def test_usage_metrics_are_the_ones_the_exporter_and_alloy_send(self):
        # exporter 설정의 지표 이름, Alloy의 수집 이름(job)·거르기와 알림식이 같아야 한다
        exporter = (REPO / "infra/monitoring/sql-exporter/sql_exporter.yml").read_bytes().decode("utf-8")
        config = (REPO / "infra/monitoring/image/config.alloy").read_bytes().decode("utf-8")
        for metric in (cases.ENROLLED_METRIC, cases.LATEST_METRIC):
            self.assertIn("metric_name: " + metric, exporter)
        self.assertIn('job_name        = "jg4seasons-usage"', config)
        self.assertIn('regex         = "jg4seasons_usage_.*|up"', config)
        self.assertIn('job="jg4seasons-usage"', cases.USAGE)

    def test_log_alerts_are_info(self):
        for name in (cases.LOGS_DROPPED, cases.LOGS_MALFORMED, cases.LOGS_UNHEALTHY, cases.LOGS_MISSING,
                     cases.LOGS_STALLED):
            self.assertEqual("info", cases.CHANNELS[name])

    def test_long_stall_goes_to_prod_after_12_hours_with_the_same_query(self):
        queries = render.queries()
        self.assertEqual("prod", cases.CHANNELS[cases.LOGS_STALLED_LONG])
        self.assertEqual("12h", cases.FOR[cases.LOGS_STALLED_LONG])
        body = lambda name: queries[name].split("\n", 2)[2]  # 설명 두 줄 뒤의 식
        self.assertEqual(body(cases.LOGS_STALLED), body(cases.LOGS_STALLED_LONG))

    def test_retry_interval_is_shorter_than_the_stall_window(self):
        # 막힌 동안 다시 보내기가 10분 창 안에 한 번은 있어야 밤에도 알림이 유지된다
        config = (REPO / "infra/monitoring/image/config.alloy").read_bytes().decode("utf-8")
        self.assertIn('max_backoff_period = "5m"', config)
        self.assertIn("[10m]", render.queries()[cases.LOGS_STALLED])

    def test_component_alert_does_not_claim_read_errors(self):
        # 파일 읽기 오류로는 구성 요소가 unhealthy가 되지 않는다(12/2 로컬 시험). 읽기 오류는 4s-logs-missing이 잡는다
        self.assertEqual("4s-logs-component-unhealthy", cases.LOGS_UNHEALTHY)
        self.assertNotIn("4s-logs-read-error", cases.CHANNELS)
        queries = render.queries()
        self.assertNotIn("읽기 오류 등", queries[cases.LOGS_UNHEALTHY])
        self.assertIn("읽기 오류", queries[cases.LOGS_MISSING])

    def test_own_metrics_are_the_ones_alloy_sends(self):
        # image/config.alloy가 지표 경로로 보내는 자신의 지표 목록과 알림식이 쓰는 이름이 같아야 한다
        config = (REPO / "infra/monitoring/image/config.alloy").read_bytes().decode("utf-8")
        for metric in (cases.DROPPED_METRIC, cases.MALFORMED_METRIC, cases.READ_METRIC, cases.HEALTH_METRIC,
                       cases.SENT_METRIC, cases.RETRIES_METRIC):
            # 보낸 줄·버린 줄은 config.alloy의 keep 정규식에 한 덩어리로 있다
            together = "loki_write_(sent|dropped)_entries_total"
            together_ones = (cases.SENT_METRIC, cases.DROPPED_METRIC)
            self.assertIn(together if metric in together_ones else metric, config)
        self.assertIn('replacement  = "jg4seasons-alloy"', config)
        self.assertIn('job="jg4seasons-alloy"', cases.SELF)

    def test_rule_is_the_query_above_zero(self):
        rules = render.outputs()["rules.yaml"]
        for name, query in render.queries().items():
            body = "".join("            " + line + "\n" for line in query.rstrip("\n").split("\n"))
            self.assertIn("      - alert: %s\n        expr: |\n          (\n%s          ) > 0\n" % (name, body), rules)

    def test_grouping_labels_match_the_app_metric_test(self):
        # 앱 지표에 라벨이 생기면 MetricsEndpointTest가 실패하고, 그 목록을 고치면 이 테스트가 알림식도 고치게 한다
        path = REPO / "src/test/java/com/jglearning/jg4seasons/infra/MetricsEndpointTest.java"
        source = path.read_bytes().decode("utf-8")
        method = source[source.index("요청_수_지표의_라벨은_정해진_6개뿐이다"):]
        listed = re.search(r"containsExactlyInAnyOrder\(([^)]*)\)", method).group(1)
        self.assertEqual(set(re.findall(r'"(\w+)"', listed)) | {"slot"}, set(render.GROUP_LABELS))
        self.assertIn("max by (%s)" % ", ".join(render.GROUP_LABELS), render.queries()[cases.API])


    def test_flush_uri_matches_the_controller(self):
        # 경로가 바뀌면 flush 오류가 다른 API 알림(3건 기준, 비율 없음)으로 넘어간다
        path = REPO / "src/main/java/com/jglearning/jg4seasons/listening/web/FlushController.java"
        source = path.read_bytes().decode("utf-8")
        self.assertTrue('value = "%s"' % cases.FLUSH_URI in source, "FlushController에 %s 경로가 없다" % cases.FLUSH_URI)


if __name__ == "__main__":
    unittest.main()
