# -*- coding: utf-8 -*-
"""감시 컨테이너 설정(infra/monitoring/compose.yaml)의 권한·네트워크 값을 확인한다. CI(infra-checks.yml)가 실행한다.
실행: python3 infra/monitoring/test/check_compose.py <docker compose config --format json 결과 파일>
- 문법 검사만으로는 read_only·cap_drop·gw_priority가 빠지거나 ports가 생겨도 통과한다. 실제 차단은 로컬 guard.sh가 본다
- 브리지 이름은 차단 규칙(guard/imds.nft)과 확인 스크립트(bin/guard-check.sh)의 iifname과 같아야 한다
- 사용량 exporter(#107): 외부 통신 네트워크에만(앱 네트워크 금지), 볼륨·서버 폴더 없음, 비밀값은 전용 파일(없어도 compose가 멈추지 않게 required: false),
  이미지는 Alloy와 같은 레지스트리·태그(deploy.sh가 ALLOY_TAG 하나로 둘을 함께 바꾼다)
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
EXPORTER_ENV = "/opt/jg4seasons-monitoring/runtime/usage-exporter.env"
IMAGE = re.compile(r"^(?P<registry>[^/]+)/jg4seasons-monitoring-(?P<name>alloy|sql-exporter):(?P<tag>[^:/]+)$")


def bridge_names(path):
    return set(re.findall(r'iifname "([^"]+)"', path.read_bytes().decode("utf-8")))


def problems(config):
    found = []

    def need(ok, text):
        if not ok:
            found.append(text)

    def hardened(service, prefix, user, mem_mb):
        need(service.get("user") == user, "%suser must be %s" % (prefix, user))
        need(service.get("read_only") is True, "%sread_only must be true" % prefix)
        need(service.get("cap_drop") == ["ALL"], "%scap_drop must be [ALL]" % prefix)
        need("no-new-privileges:true" in (service.get("security_opt") or []),
             "%ssecurity_opt needs no-new-privileges:true" % prefix)
        need(service.get("mem_limit") == str(mem_mb * 1024 * 1024), "%smem_limit must be %dm" % (prefix, mem_mb))
        need(not service.get("ports"), "%sports must not exist" % prefix)
        for key in ("privileged", "network_mode", "pid", "cap_add", "devices"):
            need(not service.get(key), "%s%s must not be set" % (prefix, key))

    services = config.get("services", {})
    need(set(services) == {"alloy", "usage-exporter"}, "services must be alloy and usage-exporter: %s" % sorted(services))
    alloy = services.get("alloy", {})
    hardened(alloy, "", "473:473", 256)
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

    exporter = services.get("usage-exporter", {})
    hardened(exporter, "usage-exporter ", "65534:65534", 64)
    # 앱 컨테이너에 닿지 않고, RDS로 가는 길이 메타데이터 차단 규칙을 지나게(#107 계획 정해야 할 것 4)
    need(set(exporter.get("networks") or {}) == {"egress"},
         "usage-exporter networks must be egress only: %s" % sorted(exporter.get("networks") or {}))
    need(not exporter.get("volumes"), "usage-exporter volumes must not exist")
    alloy_image = IMAGE.match(alloy.get("image") or "")
    exporter_image = IMAGE.match(exporter.get("image") or "")
    need(bool(alloy_image) and alloy_image.group("name") == "alloy", "alloy image must be <registry>/jg4seasons-monitoring-alloy:<tag>")
    need(bool(exporter_image) and exporter_image.group("name") == "sql-exporter" and bool(alloy_image)
         and exporter_image.group("registry", "tag") == alloy_image.group("registry", "tag"),
         "usage-exporter image must be <registry>/jg4seasons-monitoring-sql-exporter:<tag> with alloy's registry and tag")

    declared = config.get("networks", {})
    app = declared.get("app", {})
    need(app.get("name") == "jg4seasons_default" and app.get("external") is True,
         "app network must be the external jg4seasons_default")
    bridge = (declared.get("egress", {}).get("driver_opts") or {}).get("com.docker.network.bridge.name")
    for path in (ROOT / "guard/imds.nft", ROOT / "bin/guard-check.sh"):
        names = bridge_names(path)
        need(names == {bridge}, "egress bridge %s must match iifname in %s: %s" % (bridge, path.name, sorted(names)))
    return found


def service_block(raw, name):
    """compose.yaml 글자에서 services 아래 name 서비스의 줄들(다음 서비스·최상위 키 전까지)"""
    lines = raw.replace("\r\n", "\n").split("\n")
    start = None
    for i, line in enumerate(lines):
        if line == "  %s:" % name:
            start = i + 1
            break
    if start is None:
        return []
    block = []
    for line in lines[start:]:
        if line and not line.startswith("   ") and not line.lstrip().startswith("#"):
            break
        block.append(line)
    return block


def env_file_problems(raw):
    """exporter 비밀값 파일 규칙. compose config 결과에는 env_file이 남지 않아(내용이 environment로 바뀐다) 글자로 본다.
    전용 파일 하나, required: false(exporter가 없는 이전 태그로 되돌리면 파일을 지운다)"""
    block = [line.strip() for line in service_block(raw, "usage-exporter")]
    want = ["env_file:", "- path: %s" % EXPORTER_ENV, "required: false"]
    for i in range(len(block)):
        if block[i:i + 3] == want and (i + 3 == len(block) or not block[i + 3].startswith("- ")):
            return []
    return ["usage-exporter env_file must be only %s with required: false" % EXPORTER_ENV]


def main():
    config = json.loads(Path(sys.argv[1]).read_bytes().decode("utf-8"))
    found = problems(config) + env_file_problems((ROOT / "compose.yaml").read_bytes().decode("utf-8"))
    for text in found:
        print("FAILED: " + text)
    print("COMPOSE OK" if not found else "COMPOSE FAILED (%d)" % len(found))
    sys.exit(1 if found else 0)


if __name__ == "__main__":
    main()
