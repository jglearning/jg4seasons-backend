# -*- coding: utf-8 -*-
"""알림식과 promtool 시험 파일을 만든다.

python render.py          파일 생성
python render.py --check  커밋된 파일이 이 스크립트의 결과와 다르면 1로 끝난다(아무것도 쓰지 않는다)

만드는 파일
- queries/<알림 이름>.promql  Grafana에 입력할 식. 늘 값 하나(0이나 1)를 반환하고, Grafana 조건은 "0보다 큼"이다
- rules.yaml                 promtool용. Prometheus는 값이 0이어도 결과가 있으면 알림을 보내므로 같은 식에 > 0을 붙인다
- rules_test.yaml, values_test.yaml  cases.py의 상황으로 만든 시험
"""
import sys
from pathlib import Path

import cases

HERE = Path(__file__).resolve().parent

# 앱이 만든 라벨(MetricsEndpointTest가 실제 앱에서 확인한다)과 슬롯. 수집 설정이 붙인 라벨은 넣지 않는다
GROUP_LABELS = ("slot", "method", "uri", "status", "outcome", "exception", "error")


def metric(name, *conditions):
    return "%s{%s}" % (name, ",".join((cases.TARGET,) + conditions))


def requests(*conditions):
    return metric("http_server_requests_seconds_count", *conditions)


def count(counter):
    """1분 전까지 6분 동안 늘어난 수. 늘 값 하나를 반환한다.

    increase()를 쓰지 않는 이유: 새로 생긴 시계열의 첫 값을 세지 않고, 재시작 뒤 값이 더 크면 재시작한 것을 알 수 없다.
    """
    # 앱이 시작한 시각. 수집 라벨이 바뀌어 같은 슬롯에 값이 둘이어도 하나로 묶는다
    started = "max by (slot) (%s)" % metric("process_start_time_seconds")
    # 시작 시각을 run 라벨로 붙여, 재시작 전후의 값을 서로 빼지 않게 한다
    run = 'count_values by (slot) ("run", %s)' % started
    # 지금 앱이 시작하기 전에 수집한 값은 뺀다(서버 재부팅 뒤 이전 앱의 마지막 값이 잠시 남는다)
    current = "%s and (timestamp(%s) >= on (slot) group_left () %s)" % (counter, counter, started)
    value = "(max by (%s) (%s)) * on (slot) group_left (run) %s" % (", ".join(GROUP_LABELS), current, run)
    # 1분 전 또는 그보다 앞선 마지막 값. 수집이 잠깐 끊겨도 이어서 센다
    before = "last_over_time((%s)[5m:1m] offset 1m)" % value
    run_before = "last_over_time((%s)[5m:1m] offset 1m)" % run
    # 1분 동안 늘어난 수: 전 값이 있으면 차이, 이미 수집하던 앱의 새 시계열이거나 5분 안에 시작한 앱이면 값 전체.
    # 수집이 오래 끊겼다가 다시 시작된 앱의 값은 언제 늘었는지 알 수 없어 세지 않는다
    added = "\n".join([
        "  (%s) - %s" % (value, before),
        "  or ((%s) unless %s) and on (slot, run) %s" % (value, before, run_before),
        "  or ((%s) unless %s) and on (slot) (%s > time() - 300)" % (value, before, started),
    ])
    # 마지막 1분은 아직 도착하지 않은 값이 있을 수 있어 계산하지 않는다
    return "(sum_over_time((sum(\n%s\n))[6m:1m] offset 1m) or vector(0))" % added


def own(name, *conditions):
    """Alloy 자신의 지표."""
    return "%s{%s}" % (name, ",".join((cases.SELF,) + conditions))


def grew(counter):
    """10분 안에 늘었거나 새로 생긴 값이 있으면 1, 아니면 0.

    increase()는 재시작으로 0부터 다시 센 값도 맞게 보지만 새 시계열의 첫 값은 세지 않는다.
    처음 버릴 때·매시 새 파일이 생길 때 시계열이 생기므로 10분 전에 없던 시계열의 값도 본다.
    사라진 시계열(지운 파일)은 어느 쪽에도 들어가지 않는다.
    """
    return "\n".join([
        "(count(",
        "  (sum(increase(%s[10m])) > 0)" % counter,
        "  or (sum(%s unless %s offset 10m) > 0)" % (counter, counter),
        ") or vector(0))",
    ])


def usage(name):
    """사용량 exporter의 지표(#107). 5분마다 수집해 마지막 값을 12분 범위에서 찾는다."""
    return "%s{%s}[%s]" % (name, cases.USAGE, cases.USAGE_WINDOW)


def queries():
    """{알림 이름: 식}. 모든 식은 늘 값 하나(0이나 1)를 반환한다."""
    flush = 'uri="%s"' % cases.FLUSH_URI
    flush_errors = count(requests(flush, 'status=~"5.."'))
    flush_total = count(requests(flush, 'status!="401"'))
    other_errors = count(requests('status=~"5.."', 'uri!~"/actuator.*"', 'uri!="%s"' % cases.FLUSH_URI))
    texts = {
        cases.API: ("flush 외 API의 5xx가 5분 동안 3건 이상(계산 범위는 6분). 주소를 모르는 요청(UNKNOWN)도 포함",
                    other_errors + " >= bool 3"),
        # 5% 이상은 20 * 오류 수 >= 전체 수, 3건 이상은 20 * 오류 수 >= 60과 같아서 둘 중 큰 값과 한 번만 비교한다.
        # 나누지 않아 요청이 없어도 값이 나온다
        cases.FLUSH: ("flush의 5xx가 5분 동안 3건 이상(계산 범위는 6분)이고 5% 이상. 전체 수에서 401은 뺀다",
                      "20 * %s\n>= bool clamp_min(%s, 60)" % (flush_errors, flush_total)),
        cases.IP_MISSING: ("클라이언트 IP 헤더가 빠졌다는 WARN. 요청 수가 아니다(앱마다 1분에 최대 1번)",
                           count(metric(cases.IP_METRIC)) + " > bool 0"),
        cases.CODE_LIMIT: ("코드 입력 한도에 도달했다는 WARN. 동시에 요청하면 한 번 도달해도 여러 번 늘 수 있다",
                           count(metric(cases.CODE_METRIC)) + " > bool 0"),
        cases.DOWN: ("두 슬롯 모두 앱 지표를 수집하지 못했거나 수집 상태가 없음. 정상 0, 장애와 데이터 없음 1",
                     "1 - (max(%s) or vector(0))" % metric("up")),
        cases.LOGS_DROPPED: ("전송용 요청 로그를 Loki가 거부해(401·403·400 등) Alloy가 버렸음. 10분 안에 늘었으면 1",
                             grew(own(cases.DROPPED_METRIC))),
        cases.LOGS_MALFORMED: ("전송용 요청 로그에 한 줄 JSON 모양이 아닌 줄(잘린 줄 등)이 있어 버렸음. 10분 안에 늘었으면 1",
                               grew(own(cases.MALFORMED_METRIC, 'reason="malformed"'))),
        # 파일 읽기 오류(권한 등)로는 unhealthy가 되지 않는다(12/2 로컬 시험). 그 경우는 4s-logs-missing이 잡는다
        cases.LOGS_UNHEALTHY: ("Alloy 구성 요소 중 정상(healthy)이 아닌 것이 있음(설정 값 오류 등으로 구성 요소가 멈춤). "
                               "5분 넘게 이어지면 알림",
                                "(max(%s > 0) or vector(0)) > bool 0" % own(cases.HEALTH_METRIC, 'health_type!="healthy"')),
        # Alloy가 멈추면 앱 요청 수도 없어 0이다(4s-metrics-down이 알린다)
        cases.LOGS_MISSING: ("10분 동안 앱 요청(Nginx를 거치지 않는 /actuator 제외)이 10건 이상인데 Alloy가 읽은 줄이 늘지 않음. "
                             "폴더 연결·권한·Nginx 설정 문제나 파일 읽기 오류, 또는 Loki 전송이 오래 막혀 읽기까지 멈춤"
                             "(4s-logs-stalled가 먼저 옴). 읽은 줄 지표가 없어도 1",
                             "((sum(increase(%s[10m])) or vector(0)) >= bool 10)\n* (1 - %s)"
                             % (requests('uri!~"/actuator.*"'), grew(own(cases.READ_METRIC)))),
        # Loki가 막히면(연결 오류·5xx·429) 버리지 않고 계속 다시 보내 dropped는 늘지 않고, 읽기는 약 3만 5천 줄까지
        # 계속된다(12/2 Task 5). 지금 사용량이면 2주 넘게 다른 알림이 조용해 이 알림이 잡는다.
        # 요청이 끊긴 밤에도 막힌 동안은 다시 보내기가 최대 5분 간격으로 늘어 알림이 유지된다(읽은 줄만 보면 풀림).
        # 누적 차이(읽은 줄 - 보낸 줄)는 지운 파일의 읽은 줄 시계열이 사라져 줄어들므로 쓰지 않는다(12/2 확인)
        cases.LOGS_STALLED: ("10분 동안 Alloy가 읽은 줄이나 다시 보내기가 늘었는데 Loki로 보낸 줄은 늘지 않음"
                             "(연결 오류·5xx·429로 다시 보내는 중). 보낸 줄 지표가 아예 없어도 1. "
                             "울리는 동안 감시 컨테이너를 다시 시작하면 못 보낸 줄이 전송에서 빠짐",
                             "clamp_max(%s\n+ %s, 1)\n* (1 - %s)"
                             % (grew(own(cases.READ_METRIC)), grew(own(cases.RETRIES_METRIC)),
                                grew(own(cases.SENT_METRIC)))),
        # DB가 멈춰도 exporter는 200으로 지표 없이 응답하고 수집 자체의 up은 1이다. 그래서 up이 아니라 지표가 있는지 본다(설계 6.1).
        # 오늘 값과 일별 값은 뷰가 달라 하나만 사라질 수 있다(뷰 권한). 정지된 학원은 뷰에서 빠져도 다른 학원이 있으면 조용하다
        cases.USAGE_DOWN: ("사용량 지표(재원 학생 수, 마지막 저장 날짜) 중 하나라도 12분 동안 없음. "
                           "DB 조회·exporter·Alloy·서버 중단. 5분 수집이라 10분 범위면 한 번 실패에도 울린다",
                           "max(\n  absent_over_time(%s)\n  or absent_over_time(%s)\n  or vector(0)\n)"
                           % (usage(cases.ENROLLED_METRIC), usage(cases.LATEST_METRIC))),
        cases.USAGE_LATE: ("가장 늦은 학원의 마지막 저장 날짜(한국 0시)부터 %d시간이 지남. 정상이면 최대 약 48시간 10분이라 "
                           "전날 값이 아침 6시까지 없으면 1. 지표가 없으면 0(4s-usage-down이 알린다)" % cases.USAGE_LATE_HOURS,
                           "(time() - min(last_over_time(%s)) > bool %d * 3600)\nor vector(0)"
                           % (usage(cases.LATEST_METRIC), cases.USAGE_LATE_HOURS)),
    }
    # 같은 식을 12시간 대기로 장애 채널에 보낸다(cases.FOR). 며칠 방치되어 재부팅·OOM에 줄을 잃는 것을 막는다
    texts[cases.LOGS_STALLED_LONG] = ("4s-logs-stalled와 같은 조건이 12시간 이어짐. 72시간 안에 복구 절차를 해야 하므로 장애 채널",
                                      texts[cases.LOGS_STALLED][1])
    return {name: "# %s: %s\n# 생성 파일(render.py). Grafana 조건은 0보다 큼\n%s\n" % (name, note, body)
            for name, (note, body) in texts.items()}


def rules_yaml(all_queries):
    lines = cases.header("Grafana에는 queries/*.promql을 입력한다.")
    lines += ["groups:", "  - name: jg4seasons", "    interval: 1m", "    rules:"]
    for name, query in all_queries.items():
        lines += ["      - alert: " + name, "        expr: |", "          ("]
        lines += ["            " + line for line in query.rstrip("\n").split("\n")]
        lines.append("          ) > 0")
        if name in cases.FOR:
            lines.append("        for: " + cases.FOR[name])
        lines.append("        labels: {channel: %s}" % cases.CHANNELS[name])
    return "\n".join(lines) + "\n"


def outputs():
    """{파일 경로(이 폴더 기준): 내용}"""
    all_queries = queries()
    files = {"queries/%s.promql" % name: query for name, query in all_queries.items()}
    files["rules.yaml"] = rules_yaml(all_queries)
    files["rules_test.yaml"] = cases.rules_test_yaml()
    files["values_test.yaml"] = cases.values_test_yaml(all_queries)
    return files


def check(files):
    problems = []
    for name, text in files.items():
        path = HERE / name
        if not path.is_file():
            problems.append("없음: " + name)
        elif path.read_bytes() != text.encode("utf-8"):
            problems.append("다름: " + name)
    for path in sorted((HERE / "queries").glob("*")):
        name = "queries/" + path.name
        if name not in files:
            problems.append("만들지 않는 파일: " + name)
    return problems


def main(args):
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    if args not in ([], ["--check"]):
        print("사용법: python render.py [--check]")
        return 2
    files = outputs()
    if args:
        problems = check(files)
        for problem in problems:
            print(problem)
        if problems:
            print("python infra/monitoring/alerts/render.py를 실행하고 바뀐 파일을 함께 커밋한다")
            return 1
        print("생성 파일 %d개가 최신이다" % len(files))
        return 0
    for name, text in files.items():
        path = HERE / name
        path.parent.mkdir(exist_ok=True)
        path.write_bytes(text.encode("utf-8"))
    print("파일 %d개를 만들었다" % len(files))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
