# -*- coding: utf-8 -*-
"""alloy-status.py의 판단. 가짜 Alloy 관리 화면에 실제 Alloy v1.22.0과 같은 모양의 응답을 넣는다.

실행(저장소 최상위 폴더): python3 -m unittest discover -s infra/monitoring/test
"""
import http.server
import importlib.util
import json
import os
import subprocess
import sys
import threading
import unittest

SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "bin", "alloy-status.py")
SECRET = "SECRET-IN-ERROR"


def metrics(in_total="302", pending="0", failed="0"):
    """None이면 그 지표가 없다."""
    label = '{component_id="prometheus.remote_write.metrics",component_path="/",remote_name="x",url="https://%s/push"}' % SECRET
    lines = ["# HELP prometheus_remote_storage_samples_total x",
             "prometheus_remote_storage_samples_total%s 99999" % label]
    for name, value in (("in_total", in_total), ("pending", pending), ("failed_total", failed)):
        if value is not None:
            # in_total에는 전송 주소 라벨이 없다
            lines.append("prometheus_remote_storage_samples_%s%s %s" % (name, "" if name == "in_total" else label, value))
    return "\n".join(lines) + "\n"


def target(slot, health):
    def attr(name, value):
        return {"name": name, "type": "attr", "value": {"type": "string", "value": value}}
    labels = [{"key": k, "value": {"type": "string", "value": v}} for k, v in (("env", "prod"), ("slot", slot))]
    return {"name": "target", "type": "block", "body": [
        attr("job", "jg4seasons-app"), attr("url", "http://app-%s:8080/actuator/prometheus" % slot), attr("health", health),
        {"name": "labels", "type": "attr", "value": {"type": "object", "value": labels}},
        attr("last_error", SECRET)]}


def component(blue="up", green="down"):
    return json.dumps({"name": "prometheus.scrape", "debugInfo": [target("blue", blue), target("green", green)]})


# 전송용 요청 로그(ADR 0044)를 읽고·거르고·보내는 구성 요소. 스크립트의 목록을 그대로 쓴다
_SPEC = importlib.util.spec_from_file_location("alloy_status", SCRIPT)
ALLOY_STATUS = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(ALLOY_STATUS)
LOG_COMPONENTS = ALLOY_STATUS.LOG_COMPONENTS
CONFIG = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "image", "config.alloy")
NOT_FOUND = object()  # 응답 404


def log_component(state):
    """실제 응답처럼 arguments에 전송 주소가 있다. None이면 그 구성 요소가 없다(500)"""
    if state is None:
        return None
    return json.dumps({"localID": "x", "arguments": [{"name": "url", "value": "https://%s/push" % SECRET}],
                       "health": {"state": state, "message": SECRET, "updatedTime": "2026-12-02T09:03:00Z"}})


class AlloyStatusTest(unittest.TestCase):
    def run_tool(self, metrics_body, component_body, slot="blue", logs=None):
        """logs: {구성 요소: 응답}. 주지 않은 구성 요소는 healthy"""
        answers = {"/metrics": metrics_body, "/api/v0/web/components/prometheus.scrape.app": component_body}
        for name in LOG_COMPONENTS:
            answers["/api/v0/web/components/" + name] = (logs or {}).get(name, log_component("healthy"))

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                body = answers.get(self.path)
                if body is NOT_FOUND:  # 없는 구성 요소(실제 Alloy: 404 page not found)
                    self.send_response(404)
                    self.end_headers()
                    self.wfile.write(b"404 page not found\n")
                    return
                self.send_response(200 if body is not None else 500)
                self.end_headers()
                self.wfile.write((body or SECRET).encode("utf-8"))

            def log_message(self, *args):
                pass

        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=server.serve_forever, kwargs={"poll_interval": 0.01}, daemon=True).start()
        try:
            return self.run_url("http://127.0.0.1:%d" % server.server_port, slot)
        finally:
            server.shutdown()
            server.server_close()

    def run_url(self, url, slot="blue"):
        result = subprocess.run([sys.executable, SCRIPT, slot, url], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30)
        out = result.stdout.decode("utf-8")
        self.assertNotIn(SECRET, out)  # 전송 주소와 오류 내용은 공개 로그에 남을 수 있다
        self.assertNotIn("Traceback", out)
        return result.returncode, out.strip()

    def test_scraped_and_sent(self):
        # 실제 앱을 켠 직후의 값: 수집 1회 151개(앱 146 + 꺼진 슬롯 5)
        self.assertEqual((0, "OK: scrape=up sent=151 failed=0 logs=healthy"), self.run_tool(metrics("151"), component()))

    def test_only_the_active_slot_matters(self):
        self.assertEqual(0, self.run_tool(metrics(), component("down", "up"), "green")[0])
        self.assertEqual((1, "WAIT: scrape=down sent=302 failed=0 logs=healthy"), self.run_tool(metrics(), component("down", "up"), "blue"))

    def test_not_scraped_yet(self):
        self.assertEqual((1, "WAIT: scrape=unknown sent=302 failed=0 logs=healthy"), self.run_tool(metrics(), component("unknown", "unknown")))

    def test_scrape_fail_send_ok_is_not_success(self):
        # 실제 값: 약 80초 동안 up 같은 값만 15개를 보냈다
        self.assertEqual((1, "WAIT: scrape=down sent=15 failed=0 logs=healthy"), self.run_tool(metrics("15"), component("down")))

    def test_scrape_up_with_too_few_samples_is_not_success(self):
        self.assertEqual(1, self.run_tool(metrics("119"), component())[0])
        self.assertEqual(0, self.run_tool(metrics("120"), component())[0])

    def test_scrape_and_send_503_is_not_success(self):
        self.assertEqual((1, "WAIT: scrape=down sent=0 failed=0 logs=healthy"), self.run_tool(metrics("15", "15"), component("down")))

    def test_send_503_is_not_success(self):
        # 실제 값: 115개가 모두 대기 중이고, 재시도는 samples_total에만 더해진다
        self.assertEqual((1, "WAIT: scrape=up sent=0 failed=0 logs=healthy"), self.run_tool(metrics("115", "115"), component()))

    def test_send_400_is_not_success(self):
        # 거부된 값은 다시 보내지 않으므로 더 기다리지 않는다
        self.assertEqual((2, "FAILED: scrape=up sent=0 failed=1890 logs=healthy"), self.run_tool(metrics("1890", "0", "1890"), component()))

    def test_one_rejected_sample_is_a_failure(self):
        self.assertEqual((2, "FAILED: scrape=up sent=499 failed=1 logs=healthy"), self.run_tool(metrics("500", "0", "1"), component()))

    def test_missing_or_bad_metric_is_unknown(self):
        for body in (metrics(None), metrics(pending=None), metrics(failed=None), metrics("NaN"), metrics("+Inf"), metrics("x"),
                     metrics("-5"), metrics("10", "20"), ""):
            code, out = self.run_tool(body, component())
            self.assertEqual(1, code, out)
            self.assertIn("sent=unknown", out)

    def test_more_than_one_queue_is_unknown(self):
        # 전송 대상이 둘이면 어느 쪽이 성공했는지 알 수 없다
        self.assertIn("sent=unknown", self.run_tool(metrics() + metrics(), component())[1])

    def test_bad_component_answer_is_unknown(self):
        duplicate = json.dumps({"debugInfo": [target("blue", "up"), target("blue", "up")]})
        for body in ("", "<html>", "[]", "{}", json.dumps({"debugInfo": None}), json.dumps({"debugInfo": [{"body": 1}]}),
                     json.dumps({"debugInfo": [target("green", "up")]}), duplicate, None):
            code, out = self.run_tool(metrics(), body)
            self.assertEqual(1, code, out)
            self.assertIn("scrape=unknown", out)

    def test_log_component_not_healthy_is_not_success(self):
        # 수집·전송이 성공해도 로그 구성 요소 하나가 정상이 아니면 기다린다(기다려도 안 되면 deploy.sh가 되돌린다)
        for name in LOG_COMPONENTS:
            for state in ("unhealthy", "exited", "unknown"):
                self.assertEqual((1, "WAIT: scrape=up sent=302 failed=0 logs=unhealthy"),
                                 self.run_tool(metrics(), component(), logs={name: log_component(state)}), (name, state))

    def test_bad_log_component_answer_is_unknown(self):
        for body in (None, "", "<html>", "[]", "{}", json.dumps({"health": None}), json.dumps({"health": {"state": 1}})):
            code, out = self.run_tool(metrics(), component(), logs={"loki.write.logs": body})
            self.assertEqual(1, code, out)
            self.assertIn("logs=unknown", out)

    def test_log_component_names_match_image_config(self):
        # 설정에서 이름을 바꾸면 셋 다 404가 되어 absent(이전 이미지)로 조용히 통과한다. 이름이 설정에 있는지 묶어 둔다
        with open(CONFIG, encoding="utf-8") as f:
            config = f.read()
        self.assertEqual(3, len(LOG_COMPONENTS))
        for name in LOG_COMPONENTS:
            kind, label = name.rsplit(".", 1)
            self.assertIn('\n%s "%s" {' % (kind, label), config, name)

    def test_image_without_log_components_is_absent_and_ok(self):
        # #105 이전 이미지로 되돌릴 때: 세 구성 요소 모두 404(실제 Alloy v1.22.0 응답)면 로그 확인을 건너뛴다
        absent = {name: NOT_FOUND for name in LOG_COMPONENTS}
        self.assertEqual((0, "OK: scrape=up sent=302 failed=0 logs=absent"),
                         self.run_tool(metrics(), component(), logs=absent))

    def test_some_log_components_missing_is_not_success(self):
        # 일부만 없으면 이전 이미지가 아니라 설정이 잘못된 것
        for name in LOG_COMPONENTS:
            code, out = self.run_tool(metrics(), component(), logs={name: NOT_FOUND})
            self.assertEqual((1, "WAIT: scrape=up sent=302 failed=0 logs=unknown"), (code, out), name)

    def test_rejected_metrics_still_fail_when_logs_are_unknown(self):
        self.assertEqual((2, "FAILED: scrape=up sent=0 failed=1890 logs=unknown"),
                         self.run_tool(metrics("1890", "0", "1890"), component(), logs={"loki.write.logs": None}))

    def test_alloy_is_not_listening(self):
        self.assertEqual((1, "WAIT: scrape=unknown sent=unknown failed=unknown logs=unknown"), self.run_url("http://127.0.0.1:1"))

    def test_bad_arguments(self):
        for args in ([], ["red"], ["blue", "http://127.0.0.1:1", "x"]):
            result = subprocess.run([sys.executable, SCRIPT] + args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30)
            self.assertEqual(3, result.returncode)


if __name__ == "__main__":
    unittest.main()
