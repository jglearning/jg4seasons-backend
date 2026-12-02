#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Alloy가 요청을 받는 슬롯의 지표를 수집하고 외부로 보냈는지, 요청 로그 구성 요소가 정상인지 본다. 읽기만 한다.

alloy-status.py <blue|green> [관리 화면 주소]

관리 화면은 컨테이너 안의 127.0.0.1에서만 열리므로 deploy.sh가 nsenter로 컨테이너의 네트워크에서 실행한다.
출력은 한 줄이고 숫자와 상태만 있다. 응답에는 전송 주소가 있어서 그대로 출력하지 않는다.
종료 코드: 0 = OK, 1 = WAIT(아직이거나 알 수 없음), 2 = FAILED(거부된 값이 있어 기다려도 성공하지 않음), 3 = 잘못된 입력

- 수집: 컴포넌트 정보에서 그 슬롯의 health가 up. 실행 중이 아닌 슬롯은 늘 down이라 보지 않는다
- 전송: in_total - pending - failed_total이 MIN_SENT 이상이고 failed_total이 0.
  samples_total은 재시도까지 세어, 모두 실패해도 늘어나므로 쓰지 않는다
- 수집이 실패해도 up 같은 값은 전송되므로 둘을 따로 본다
- 요청 로그(ADR 0044): 읽기·거르기·보내기 구성 요소 3개의 health가 모두 healthy. 실제로 보냈는지는 보지 않는다
  (배포 순간 요청이 없을 수 있고, Loki에 닿지 않아도 healthy다. 전송 실패는 로그 알림이 잡는다).
  셋 다 없으면(404) #105 이전 이미지로 보고 통과(absent). 새 이미지에서 셋 다 빠지는 실수는 image.sh가 잡는다
"""
import json
import re
import sys
import urllib.error
import urllib.request

# 실제 앱을 켠 직후 수집 1회는 151개(앱 146 + 꺼진 슬롯 5, Alloy v1.22.0)이고 그 80%다.
# 두 슬롯의 수집이 모두 실패하면 1분에 10개뿐이라 180초 안에 넘지 못한다(deploy.sh의 FLOW_TIMEOUT_SECONDS와 함께 본다)
MIN_SENT = 120
METRICS = "/metrics"
SCRAPE = "/api/v0/web/components/prometheus.scrape.app"
LOG_COMPONENTS = ("loki.source.file.nginx", "loki.process.nginx", "loki.write.logs")
LINE = re.compile(r"^prometheus_remote_storage_samples_(in_total|pending|failed_total)(?:\{.*\})? (\S+)$")


def get(base, path):
    # 프록시 설정을 따르지 않는다
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with opener.open(base + path, timeout=5) as response:
        return response.read().decode("utf-8")


def read_sent(text):
    """(전송에 성공한 수, 거부된 수). 하나라도 알 수 없으면 (None, None)"""
    found = {}
    for line in text.splitlines():
        match = LINE.match(line)
        if not match:
            continue
        if match.group(1) in found:
            return None, None  # 전송 대상이 둘 이상이다
        value = float(match.group(2))
        if not 0 <= value < float("inf"):  # NaN도 걸러진다
            return None, None
        found[match.group(1)] = int(value)
    if len(found) != 3:
        return None, None
    sent = found["in_total"] - found["pending"] - found["failed_total"]
    return (sent, found["failed_total"]) if sent >= 0 else (None, None)


def read_health(text, slot):
    """그 슬롯의 health. 대상이 정확히 하나가 아니면 unknown"""
    url = "http://app-%s:8080/actuator/prometheus" % slot
    found = []
    for block in json.loads(text)["debugInfo"]:
        values = {item["name"]: item["value"]["value"] for item in block["body"]}
        if values.get("url") == url:
            found.append(values.get("health"))
    return found[0] if len(found) == 1 and found[0] in ("up", "down") else "unknown"


def read_logs(base):
    """healthy, unhealthy(하나라도 정상이 아님), unknown(하나라도 읽지 못함), absent(셋 다 없음).

    absent: #105 이전 이미지로 되돌린 경우. 이 스크립트는 서버 파일이라 이미지와 함께 되돌아가지 않는다.
    일부만 없으면 이전 이미지가 아니라 설정이 잘못된 것이라 unknown. 응답에는 전송 주소가 있어 값만 본다
    """
    states = []
    for name in LOG_COMPONENTS:
        try:
            state = json.loads(get(base, "/api/v0/web/components/" + name))["health"]["state"]
        except urllib.error.HTTPError as error:
            if error.code != 404:
                return "unknown"
            state = None
        except Exception:
            return "unknown"
        if state is not None and not isinstance(state, str):
            return "unknown"
        states.append(state)
    if all(state is None for state in states):
        return "absent"
    if any(state is None for state in states):
        return "unknown"
    return "healthy" if all(state == "healthy" for state in states) else "unhealthy"


def main(args):
    if len(args) not in (1, 2) or args[0] not in ("blue", "green"):
        print("usage: alloy-status.py <blue|green> [address]")
        return 3
    base = args[1] if len(args) == 2 else "http://127.0.0.1:12345"
    # 어떤 오류든 성공으로 보지 않는다. 오류 문구에는 응답 내용이 들어갈 수 있어 출력하지 않는다
    try:
        sent, failed = read_sent(get(base, METRICS))
    except Exception:
        sent, failed = None, None
    try:
        health = read_health(get(base, SCRAPE), args[0])
    except Exception:
        health = "unknown"
    logs = read_logs(base)

    if failed:
        word, code = "FAILED", 2
    elif health == "up" and sent is not None and sent >= MIN_SENT and logs in ("healthy", "absent"):
        word, code = "OK", 0
    else:
        word, code = "WAIT", 1
    print("%s: scrape=%s sent=%s failed=%s logs=%s" % (
        word, health, "unknown" if sent is None else sent, "unknown" if failed is None else failed, logs))
    return code


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
