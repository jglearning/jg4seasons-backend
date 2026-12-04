# -*- coding: utf-8 -*-
"""check_compose.py의 규칙 시험. 서버 폴더는 전송용 로그(ADR 0044) 하나만 읽기 전용으로 연결할 수 있다.
사용량 exporter는 외부 통신 네트워크에만 붙고, 서버 폴더·볼륨 없이 Alloy와 같은 태그로 실행한다.
실행: python3 -m unittest discover -s infra/monitoring/test
"""
import copy
import unittest

import check_compose

EXPORTER = {
    "image": "registry.test/jg4seasons-monitoring-sql-exporter:ci",
    "user": "65534:65534",
    "read_only": True,
    "cap_drop": ["ALL"],
    "security_opt": ["no-new-privileges:true"],
    "mem_limit": str(64 * 1024 * 1024),
    "networks": {"egress": None},
}

# compose.yaml에서 exporter 부분의 모양(PATH·REQUIRED만 바꿔 쓴다). 뒤에 다른 서비스가 있어도 exporter 부분만 본다
ENV_FILE_YAML = """services:
  usage-exporter:
    image: x
    env_file:
      - path: PATH
        required: REQUIRED
    user: "65534:65534"
  other:
    env_file:
      - path: /opt/jg4seasons-monitoring/runtime/usage-exporter.env
        required: false
"""

LOGS = {"type": "bind", "source": "/opt/jg4seasons/nginx/ship", "target": "/logs", "read_only": True,
        "bind": {"create_host_path": True}}

# docker compose config --format json의 모양(필요한 칸만)
GOOD = {
    "services": {
        "alloy": {
            "image": "registry.test/jg4seasons-monitoring-alloy:ci",
            "user": "473:473",
            "read_only": True,
            "cap_drop": ["ALL"],
            "security_opt": ["no-new-privileges:true"],
            "mem_limit": str(256 * 1024 * 1024),
            "volumes": [
                {"type": "volume", "source": "alloy-data", "target": "/var/lib/alloy/data", "volume": {}},
                LOGS,
            ],
            "networks": {"app": {"gw_priority": 0}, "egress": {"gw_priority": 1}},
        },
        "usage-exporter": EXPORTER,
    },
    "networks": {
        "app": {"name": "jg4seasons_default", "external": True},
        "egress": {"driver_opts": {"com.docker.network.bridge.name": "br-jg4smon"}},
    },
}


def with_volumes(*extra, logs=True):
    config = copy.deepcopy(GOOD)
    volumes = config["services"]["alloy"]["volumes"]
    if not logs:
        volumes.remove(LOGS)
    volumes.extend(extra)
    return config


def exporter(**fields):
    """exporter 칸을 바꾼 설정. 값이 None이면 그 칸을 지운다"""
    config = copy.deepcopy(GOOD)
    service = config["services"]["usage-exporter"]
    for key, value in fields.items():
        if value is None:
            service.pop(key, None)
        else:
            service[key] = value
    return config


def changed_logs(**fields):
    bind = dict(LOGS, **fields)
    return with_volumes(bind, logs=False)


class CheckComposeTest(unittest.TestCase):
    def assert_problem(self, config, word):
        found = check_compose.problems(config)
        self.assertTrue(any(word in text for text in found), found)

    def test_정상_설정은_통과한다(self):
        self.assertEqual(check_compose.problems(GOOD), [])

    def test_전송용_로그_폴더가_없으면_실패한다(self):
        self.assert_problem(with_volumes(logs=False), "/logs")

    def test_쓰기_가능하면_실패한다(self):
        self.assert_problem(changed_logs(read_only=False), "/logs")
        no_flag = dict(LOGS)
        del no_flag["read_only"]
        self.assert_problem(with_volumes(no_flag, logs=False), "/logs")

    def test_다른_서버_폴더나_다른_위치면_실패한다(self):
        self.assert_problem(changed_logs(source="/opt/jg4seasons"), "/logs")
        self.assert_problem(changed_logs(target="/var/log"), "/logs")

    def test_서버_폴더를_더_연결하면_실패한다(self):
        sock = {"type": "bind", "source": "/var/run/docker.sock", "target": "/var/run/docker.sock", "read_only": True}
        self.assert_problem(with_volumes(sock), "docker.sock")
        self.assert_problem(with_volumes(dict(LOGS)), "/logs")

    def test_exporter가_없으면_실패한다(self):
        config = copy.deepcopy(GOOD)
        del config["services"]["usage-exporter"]
        self.assert_problem(config, "services")

    def test_exporter가_앱_네트워크에_붙으면_실패한다(self):
        self.assert_problem(exporter(networks={"app": None, "egress": None}), "usage-exporter networks")
        self.assert_problem(exporter(networks={"app": None}), "usage-exporter networks")

    def test_exporter의_권한_제한이_빠지면_실패한다(self):
        self.assert_problem(exporter(read_only=None), "usage-exporter read_only")
        self.assert_problem(exporter(cap_drop=None), "usage-exporter cap_drop")
        self.assert_problem(exporter(security_opt=None), "usage-exporter security_opt")
        self.assert_problem(exporter(user="0:0"), "usage-exporter user")
        self.assert_problem(exporter(mem_limit=str(128 * 1024 * 1024)), "usage-exporter mem_limit")
        self.assert_problem(exporter(ports=[{"target": 9399, "published": "9399"}]), "usage-exporter ports")
        self.assert_problem(exporter(privileged=True), "usage-exporter privileged")

    def test_exporter에_볼륨이나_서버_폴더를_연결하면_실패한다(self):
        self.assert_problem(exporter(volumes=[dict(LOGS)]), "usage-exporter volumes")
        self.assert_problem(exporter(volumes=[{"type": "volume", "source": "x", "target": "/x"}]), "usage-exporter volumes")

    # env_file은 compose config 결과에 남지 않아(파일 내용을 environment로 바꾼다) compose.yaml 글자로 본다
    def test_저장소의_compose_yaml은_exporter_비밀값_파일_규칙을_지킨다(self):
        raw = (check_compose.ROOT / "compose.yaml").read_bytes().decode("utf-8")
        self.assertEqual(check_compose.env_file_problems(raw), [])

    def test_exporter_비밀값_파일은_전용_파일이고_없어도_된다(self):
        def problems(path, required):
            raw = ENV_FILE_YAML.replace("PATH", path).replace("REQUIRED", required)
            return check_compose.env_file_problems(raw)

        self.assertEqual(problems("/opt/jg4seasons-monitoring/runtime/usage-exporter.env", "false"), [])
        self.assertTrue(problems("/opt/jg4seasons-monitoring/runtime/alloy.env", "false"))
        self.assertTrue(problems("/opt/jg4seasons-monitoring/runtime/usage-exporter.env", "true"))
        self.assertTrue(check_compose.env_file_problems(ENV_FILE_YAML.split("    env_file:")[0] + "    user: x\n"))

    def test_exporter_이미지는_Alloy와_같은_레지스트리와_태그(self):
        self.assert_problem(exporter(image="registry.test/jg4seasons-monitoring-sql-exporter:other"), "usage-exporter image")
        self.assert_problem(exporter(image="other.test/jg4seasons-monitoring-sql-exporter:ci"), "usage-exporter image")
        self.assert_problem(exporter(image="registry.test/burningalchemist/sql_exporter:ci"), "usage-exporter image")


if __name__ == "__main__":
    unittest.main()
