# -*- coding: utf-8 -*-
"""감시 컨테이너 설정(infra/monitoring/compose.yaml)의 권한·네트워크 값을 확인한다. CI(infra-checks.yml)가 실행한다.
실행: python3 infra/monitoring/test/check_compose.py <docker compose config --format json 결과 파일>
- 문법 검사만으로는 read_only·cap_drop·gw_priority가 빠지거나 ports가 생겨도 통과한다. 실제 차단은 로컬 guard.sh가 본다
- 브리지 이름은 차단 규칙(guard/imds.nft)과 확인 스크립트(bin/guard-check.sh)의 iifname과 같아야 한다
마지막 줄: "COMPOSE OK" 또는 "COMPOSE FAILED (n)"
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
# Nginx가 쓰는 전송용 로그 폴더(infra/app/compose.yaml)와 Alloy가 읽는 위치(image/config.alloy)
LOGS_SOURCE = "/opt/jg4seasons/nginx/ship"
LOGS_TARGET = "/logs"


def bridge_names(path):
    return set(re.findall(r'iifname "([^"]+)"', path.read_bytes().decode("utf-8")))


def problems(config):
    found = []

    def need(ok, text):
        if not ok:
            found.append(text)

    services = config.get("services", {})
    need(set(services) == {"alloy"}, "services must be alloy only: %s" % sorted(services))
    alloy = services.get("alloy", {})
    need(alloy.get("user") == "473:473", "user must be 473:473")
    need(alloy.get("read_only") is True, "read_only must be true")
    need(alloy.get("cap_drop") == ["ALL"], "cap_drop must be [ALL]")
    need("no-new-privileges:true" in (alloy.get("security_opt") or []), "security_opt needs no-new-privileges:true")
    need(alloy.get("mem_limit") == str(256 * 1024 * 1024), "mem_limit must be 256m")
    need(not alloy.get("ports"), "ports must not exist")
    for key in ("privileged", "network_mode", "pid", "cap_add", "devices"):
        need(not alloy.get(key), "%s must not be set" % key)
    # 서버 폴더는 전송용 로그(ADR 0044) 하나만, 읽기 전용으로. docker.sock 같은 다른 경로는 안 된다
    binds = []
    for volume in alloy.get("volumes") or []:
        if volume.get("type") == "bind" and volume.get("target") == LOGS_TARGET:
            binds.append(volume)
            continue
        need(volume.get("type") == "volume", "only named volumes (no host paths or docker.sock): %s" % volume.get("source"))
    need(len(binds) == 1, "%s must be mounted exactly once: %d" % (LOGS_TARGET, len(binds)))
    for bind in binds:
        need(bind.get("source") == LOGS_SOURCE and bind.get("read_only") is True,
             "%s must be %s read only" % (LOGS_TARGET, LOGS_SOURCE))

    nets = alloy.get("networks") or {}
    need(set(nets) == {"app", "egress"}, "networks must be app and egress: %s" % sorted(nets))
    app_priority = (nets.get("app") or {}).get("gw_priority", 0)
    egress_priority = (nets.get("egress") or {}).get("gw_priority", 0)
    need(egress_priority == 1 and app_priority == 0, "default route must be egress (gw_priority egress 1, app 0)")

    declared = config.get("networks", {})
    app = declared.get("app", {})
    need(app.get("name") == "jg4seasons_default" and app.get("external") is True,
         "app network must be the external jg4seasons_default")
    bridge = (declared.get("egress", {}).get("driver_opts") or {}).get("com.docker.network.bridge.name")
    for path in (ROOT / "guard/imds.nft", ROOT / "bin/guard-check.sh"):
        names = bridge_names(path)
        need(names == {bridge}, "egress bridge %s must match iifname in %s: %s" % (bridge, path.name, sorted(names)))
    return found


def main():
    config = json.loads(Path(sys.argv[1]).read_bytes().decode("utf-8"))
    found = problems(config)
    for text in found:
        print("FAILED: " + text)
    print("COMPOSE OK" if not found else "COMPOSE FAILED (%d)" % len(found))
    sys.exit(1 if found else 0)


if __name__ == "__main__":
    main()
