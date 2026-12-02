# -*- coding: utf-8 -*-
"""check_compose.py의 규칙 시험. 서버 폴더는 전송용 로그(ADR 0044) 하나만 읽기 전용으로 연결할 수 있다.
실행: python3 -m unittest discover -s infra/monitoring/test
"""
import copy
import unittest

import check_compose

LOGS = {"type": "bind", "source": "/opt/jg4seasons/nginx/ship", "target": "/logs", "read_only": True,
        "bind": {"create_host_path": True}}

# docker compose config --format json의 모양(필요한 칸만)
GOOD = {
    "services": {
        "alloy": {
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
        }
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


if __name__ == "__main__":
    unittest.main()
