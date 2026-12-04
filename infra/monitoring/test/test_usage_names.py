"""사용량 지표 이름과 감시 compose의 이미지가 여러 파일에서 서로 맞는지 본다(#107 리뷰).

- 지표 이름은 exporter 설정, 배포 확인(deploy.sh), exporter 시험, 대시보드 네 곳에 있다.
  한 곳만 바꾸면 배포가 매번 되돌려지거나 패널이 오류 없이 "데이터 없음"이 된다.
- 대시보드에 학원 id 기본값이나 데이터 소스 uid가 들어가지 않는다(가져올 때 고르게 한다).
- 감시 compose를 실제로 켜는 로컬 시험(guard.sh, deploy-e2e.sh)이 compose의 모든 이미지를 준비한다.
  서비스가 늘었는데 시험을 고치지 않으면 CI 밖에서 조용히 깨진다.
"""

import json
import re
import unittest
from pathlib import Path

MON = Path(__file__).resolve().parent.parent
PREFIX = "jg4seasons_usage_"


def read(path):
    return (MON / path).read_text(encoding="utf-8")


def exporter_names():
    return set(re.findall(r"^\s*- metric_name:\s*(\S+)\s*$", read("sql-exporter/sql_exporter.yml"), re.M))


def deploy_names():
    m = re.search(r"^readonly USAGE_METRICS=\(([^)]*)\)", read("bin/deploy.sh"), re.M)
    assert m, "deploy.sh에 USAGE_METRICS가 없다"
    return {PREFIX + n for n in m.group(1).split()}


def exporter_test_names():
    m = re.search(r'^readonly NAMES="([^"]*)"', read("test/usage-exporter.sh"), re.M)
    assert m, "usage-exporter.sh에 NAMES가 없다"
    return set(m.group(1).split())


def walk(node):
    yield node
    if isinstance(node, dict):
        for v in node.values():
            yield from walk(v)
    elif isinstance(node, list):
        for v in node:
            yield from walk(v)


class UsageNamesTest(unittest.TestCase):
    def test_exporter_has_five_metrics(self):
        self.assertEqual(len(exporter_names()), 5)

    def test_deploy_checks_the_exporter_metrics(self):
        self.assertEqual(deploy_names(), exporter_names())

    def test_exporter_test_checks_the_exporter_metrics(self):
        self.assertEqual(exporter_test_names(), exporter_names())

    def test_dashboard_uses_only_exporter_metrics(self):
        used = set(re.findall(PREFIX + r"[a-z_]+", read("grafana/usage.json")))
        self.assertTrue(used, "대시보드에 사용량 지표가 없다")
        self.assertLessEqual(used, exporter_names())


class UsageDashboardTest(unittest.TestCase):
    def setUp(self):
        self.board = json.loads(read("grafana/usage.json"))

    def test_no_default_values_in_variables(self):
        for var in self.board["templating"]["list"]:
            with self.subTest(var=var["name"]):
                self.assertFalse(var.get("current"), "기본값(학원 id 등)을 저장하지 않는다")
                self.assertFalse(var.get("options"))

    def test_datasource_is_chosen_on_import(self):
        uids = {n["uid"] for n in walk(self.board) if isinstance(n, dict) and "uid" in n and "type" in n}
        self.assertEqual(uids, {"${datasource}"})


class ComposeImagesInLocalTestsTest(unittest.TestCase):
    def test_tests_that_start_monitoring_compose_prepare_every_image(self):
        repos = re.findall(r"^\s*image:.*/([a-z0-9-]+):\$\{", read("compose.yaml"), re.M)
        self.assertEqual(len(repos), 2, repos)
        scripts = [p for p in sorted((MON / "test").glob("*.sh")) if "infra/monitoring/compose.yaml" in p.read_text(encoding="utf-8")]
        self.assertEqual({p.name for p in scripts}, {"guard.sh", "deploy-e2e.sh"})
        for script in scripts:
            text = script.read_text(encoding="utf-8")
            for repo in repos:
                with self.subTest(script=script.name, image=repo):
                    self.assertIn(repo, text)


if __name__ == "__main__":
    unittest.main()
