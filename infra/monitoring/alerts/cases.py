# -*- coding: utf-8 -*-
"""알림식을 시험할 상황과 예상 결과. 예상 결과는 사람이 직접 적는다.

render.py가 이 파일로 promtool용 rules_test.yaml·values_test.yaml을 만든다.

값 표기(promtool): `5x10` = 5가 11번, `_` = 수집하지 못함, `_x10` = 10번 수집하지 못함,
`stale` = 수집이 끊겼다는 표시. 1분마다 수집하면 첫 값이 0분, 다음 값이 1분이다.
5xx 식은 1분 전까지만 계산하므로 새 값이 들어온 1분 뒤부터 결과가 바뀐다.
"""

API = "4s-api-5xx"
FLUSH = "4s-flush-5xx"
IP_MISSING = "4s-client-ip-missing"
CODE_LIMIT = "4s-code-limit"
DOWN = "4s-metrics-down"
# 전송용 요청 로그(ADR 0044). 모두 정보용
LOGS_DROPPED = "4s-logs-dropped"
LOGS_MALFORMED = "4s-logs-malformed"
LOGS_UNHEALTHY = "4s-logs-component-unhealthy"
LOGS_MISSING = "4s-logs-missing"
LOGS_STALLED = "4s-logs-stalled"
# 같은 조건이 12시간 이어지면 장애 채널로. 재부팅·OOM은 배포 전 확인을 거치지 않아 며칠 방치를 막는다(72시간 복구 범위 안)
LOGS_STALLED_LONG = "4s-logs-stalled-long"
# 학원별 사용량(#107). 모두 정보용
USAGE_DOWN = "4s-usage-down"
USAGE_LATE = "4s-usage-daily-late"
CHANNELS = {API: "prod", FLUSH: "prod", IP_MISSING: "prod", CODE_LIMIT: "prod", DOWN: "info",
            LOGS_DROPPED: "info", LOGS_MALFORMED: "info", LOGS_UNHEALTHY: "info", LOGS_MISSING: "info",
            LOGS_STALLED: "info", LOGS_STALLED_LONG: "prod", USAGE_DOWN: "info", USAGE_LATE: "info"}
# 이 시간 동안 계속 조건이 맞아야 알림이 온다
FOR = {DOWN: "5m", LOGS_UNHEALTHY: "5m", LOGS_STALLED_LONG: "12h"}

FLUSH_URI = "/api/v1/listening/flush"
IP_METRIC = "jg4seasons_auth_client_ip_header_missing_total"
CODE_METRIC = "jg4seasons_auth_code_guess_limit_reached_total"
TARGET = 'job="jg4seasons-app",service="jg4seasons",env="prod"'
# Alloy 자신의 지표(image/config.alloy가 job을 다시 정한다)
SELF = 'job="jg4seasons-alloy",service="jg4seasons",env="prod"'
DROPPED_METRIC = "loki_write_dropped_entries_total"
MALFORMED_METRIC = "loki_process_dropped_lines_total"
READ_METRIC = "loki_source_file_read_lines_total"
SENT_METRIC = "loki_write_sent_entries_total"
RETRIES_METRIC = "loki_write_batch_retries_total"
HEALTH_METRIC = "alloy_component_controller_running_components"
# 사용량 exporter(image/config.alloy의 prometheus.scrape "usage", 5분마다). 지표마다 academy_id·target 라벨이 있다
USAGE = 'job="jg4seasons-usage",service="jg4seasons",env="prod"'
ENROLLED_METRIC = "jg4seasons_usage_enrolled_students"
LATEST_METRIC = "jg4seasons_usage_daily_latest_date_timestamp_seconds"
# 5분 수집에서 한 번 실패해도 울리지 않는 범위와 저장 지연 기준(전날 값이 아침 6시까지 없으면)
USAGE_WINDOW = "12m"
USAGE_LATE_HOURS = 54

LONG_AGO = "-3600"  # 오래전에 시작한 앱의 시작 시각(초)


def start(slot, values, extra=""):
    """앱이 시작한 시각. 앱이 재시작하면 값이 바뀐다."""
    return ('process_start_time_seconds{%s,slot="%s"%s}' % (TARGET, slot, extra), values)


def req(slot, values, uri="/a", status="500", exception="none", extra=""):
    """HTTP 요청 수(누적)."""
    outcome = {"2": "SUCCESS", "4": "CLIENT_ERROR", "5": "SERVER_ERROR"}[status[0]]
    labels = '%s,slot="%s",method="POST",uri="%s",status="%s",outcome="%s",exception="%s",error="none"%s'
    return ("http_server_requests_seconds_count{" + labels % (TARGET, slot, uri, status, outcome, exception, extra) + "}",
            values)


def counter(metric, slot, values):
    return ('%s{%s,slot="%s"}' % (metric, TARGET, slot), values)


def up(slot, values):
    return ('up{%s,slot="%s"}' % (TARGET, slot), values)


def own(metric, values, extra=""):
    """Alloy 자신의 지표."""
    return ("%s{%s%s}" % (metric, SELF, extra), values)


def dropped(values, extra=',host="logs.example",reason="ingester_error",tenant=""'):
    return own(DROPPED_METRIC, values, extra)


def malformed(values):
    return own(MALFORMED_METRIC, values, ',component_id="loki.process.nginx",component_path="/",reason="malformed"')


def read(values, hour="08"):
    """그 시간 파일에서 읽은 줄 수(파일마다 시계열이 따로다)."""
    return own(READ_METRIC, values,
               ',component_id="loki.source.file.nginx",component_path="/",path="/logs/access-2026-12-02T%s.log"' % hour)


def health(state, values):
    return own(HEALTH_METRIC, values, ',controller_id="",controller_path="/",health_type="%s"' % state)


OTHER = ('other_metric{env="prod"}', "1x40")  # 알림과 관계없는 값


class Case:
    """이름, 시계열, 확인할 것 [(분, 알림 이름, 알림이 와야 하는지)]."""

    def __init__(self, name, series, checks, interval="1m", start_timestamp=None):
        self.name = name
        self.series = series
        self.checks = checks
        self.interval = interval
        self.start_timestamp = start_timestamp


OLD = start("blue", LONG_AGO + "x40")  # 재시작하지 않은 앱


def api(name, series, checks, **kw):
    return Case(name, series, [(minute, API, fires) for minute, fires in checks], **kw)


def gap(mark, missed):
    """기존 값 5에서 missed번 수집하지 못하고, 그동안 3건이 생긴 상황."""
    blank = " ".join([mark] * missed)
    return [start("blue", "%sx10 %s %sx20" % (LONG_AGO, blank, LONG_AGO)), req("blue", "5x10 %s 8x20" % blank)]


# 사전 시험에서 확인한 20개 상황(A~T)
BASE = [
    # 10분의 3건은 16분까지 세고 17분부터 뺀다. 계산 범위(1분 전까지 6분)의 양쪽 끝을 모두 고정한다
    api("A_first_sample_already_3", [OLD, req("blue", "_x10 3x20")],
        [(10, False), (11, True), (15, True), (16, True), (17, False), (18, False)]),
    api("B_new_series_2_errors", [OLD, req("blue", "_x10 2x20")], [(11, False), (15, False)]),
    api("C_new_series_1_2_3", [OLD, req("blue", "_x10 1 2 3x18")], [(11, False), (12, False), (13, True)]),
    api("D_three_new_series_1_each",
        [OLD, req("blue", "_x10 1x20"), req("blue", "_x10 1x20", uri="/b"),
         req("blue", "_x10 1x20", exception="X")], [(11, True)]),
    api("E_existing_5_to_8", [OLD, req("blue", "5x10 8x18")], [(11, False), (12, True), (19, False)]),
    api("F_existing_5_to_7", [OLD, req("blue", "5x10 7x18")], [(12, False)]),
    api("G_same_slot_restart_1_to_3", [start("blue", LONG_AGO + "x10 660x18"), req("blue", "1x10 3x18")],
        [(11, False), (12, True)]),
    api("H_restart_2_before_1_after", [start("blue", LONG_AGO + "x10 660x18"), req("blue", "0x8 2 2 1x18")],
        [(11, False), (12, True)]),
    api("I_deploy_2_on_blue_1_on_green",
        [start("blue", LONG_AGO + "x10 stale"), req("blue", "0x8 2 2 stale"),
         start("green", "_x10 580x18"), req("green", "_x12 1x16")], [(11, False), (13, True)]),
    api("J_new_app_3_before_first_scrape", [start("green", "_x10 560x18"), req("green", "_x10 3x18")], [(11, True)]),
    api("K_10_min_gap_keeps_old_10_out",
        [start("blue", "%sx10 stale _x9 %sx15" % (LONG_AGO, LONG_AGO)), req("blue", "10x10 stale _x9 10x15")],
        [(11, False), (22, False), (24, False)]),
    api("L_new_errors_after_gap",
        [start("blue", "%sx10 stale _x9 %sx15" % (LONG_AGO, LONG_AGO)), req("blue", "10x10 stale _x9 10 13x14")],
        [(22, False), (23, True)]),
    api("M_2_failed_scrapes_3_errors_inside",
        [start("blue", "%sx10 stale _ %sx15" % (LONG_AGO, LONG_AGO)), req("blue", "5x10 stale _ 8x15")], [(14, True)]),
    api("N_no_5xx", [OLD], [(11, False)]),
    api("O_3_errors_almost_5_min_apart", [OLD, req("blue", "5x9 6 6 6 7 7 8x15")], [(16, True)]),
    api("P_10_min_gap_errors_inside_not_counted",
        [start("blue", "%sx10 stale _x9 %sx15" % (LONG_AGO, LONG_AGO)), req("blue", "10x10 stale _x9 13x15")],
        [(22, False)]),
    api("Q_first_error_3_min_after_restart",
        [start("blue", LONG_AGO + "x10 660x18"), req("blue", "0x8 2 2 stale _x2 1x14")],
        [(11, False), (14, False), (15, True)]),
    api("R_reboot_without_marker_keeps_old_10_out",
        [start("blue", LONG_AGO + "x10 _ 690x18"), req("blue", "10x10 _x20")], [(13, False), (15, False)]),
    api("S_new_app_failed_scrape_not_counted_twice",
        [start("green", "_x10 560 560 stale 560x15"), req("green", "_x10 2 2 stale 2x15")],
        [(12, False), (14, False), (16, False)]),
    api("T_reboot_without_marker_then_3_new",
        [start("blue", LONG_AGO + "x10 _ 690x18"), req("blue", "10x10 _x2 3x16")], [(13, False), (14, True)]),
]

MORE_API = [
    # Alloy 설정을 바꿔 수집 라벨만 달라짐. 앱은 그대로이고 새 오류는 없음
    api("label_change_ignores_old_total",
        [start("blue", LONG_AGO + "x10"), start("blue", "_x11 %sx15" % LONG_AGO, extra=',pod="b"'),
         req("blue", "10x10"), req("blue", "_x11 10x15", extra=',pod="b"')],
        [(minute, False) for minute in range(11, 20)]),
    api("two_start_times_no_query_error",
        [start("blue", LONG_AGO + "x10"), start("blue", "_x11 -3500x15", extra=',pod="b"'),
         req("blue", "10x10"), req("blue", "_x11 10x15", extra=',pod="b"')],
        [(minute, False) for minute in range(11, 20)]),
    api("real_start_time_3_errors", [start("blue", "1796056227.777x30"), req("blue", "_x10 3x18")],
        [(10, False), (11, True), (18, False)], start_timestamp="2026-12-01T12:00:00Z"),
    api("unknown_uri_counts", [OLD, req("blue", "0x10 3x15", uri="UNKNOWN")], [(12, True)]),
    api("actuator_503_ignored", [OLD, req("blue", "0x10 5x15", uri="/actuator/health/readiness", status="503")],
        [(12, False)]),
    api("only_5xx_counts", [OLD, req("blue", "0x10 9x15", status="404"), req("blue", "0x10 9x15", status="200")],
        [(12, False)]),
    # 수집이 끊긴 동안의 오류. 끊겼다는 표시가 있으면 4번, 없으면 8번까지 센다(정각마다 수집할 때)
    api("gap_4_with_marker_counts", gap("stale", 4), [(17, True)]),
    api("gap_5_with_marker_not_counted", gap("stale", 5), [(18, False), (20, False)]),
    api("gap_8_without_marker_counts", gap("_", 8), [(21, True)]),
    api("gap_9_without_marker_not_counted", gap("_", 9), [(22, False), (24, False)]),
    # 10·13·16분의 3건: 처음과 끝이 6분 떨어져 5분 안에 들지 않는다. 계산 범위가 7분으로 늘면 알림이 생긴다
    api("three_errors_6_min_apart_never_fire", [OLD, req("blue", "5x9 6x2 7x2 8x15")],
        [(minute, False) for minute in range(10, 26)]),
    # 앱의 시작 시각 지표가 없으면 오류를 세지 않는다(식이 시작 시각으로 재시작을 나누기 때문).
    # 이 지표가 앱에서 빠지지 않는지는 MetricsEndpointTest가 본다
    api("no_start_time_metric_counts_nothing", [req("blue", "0x10 5x15")],
        [(minute, False) for minute in range(10, 26)]),
]


def flush_case(name, errors, others, fires, denied=0):
    series = [OLD, req("blue", "0x10 %dx15" % errors, uri=FLUSH_URI)]
    if others:
        series.append(req("blue", "0x10 %dx15" % others, uri=FLUSH_URI, status="200"))
    if denied:
        series.append(req("blue", "0x10 %dx15" % denied, uri=FLUSH_URI, status="401"))
    return Case(name, series, [(12, FLUSH, fires), (12, API, False)])


FLUSH_CASES = [
    flush_case("flush_3_of_60_fires", 3, 57, True),
    flush_case("flush_3_of_61_silent", 3, 58, False),
    flush_case("flush_2_of_2_silent", 2, 0, False),
    flush_case("flush_401_not_in_total", 3, 57, True, denied=100),
    flush_case("flush_not_in_api_rule", 3, 0, True),
    Case("api_5xx_not_in_flush_rule", [OLD, req("blue", "0x10 3x15")], [(12, API, True), (12, FLUSH, False)]),
]


def counter_cases(alert, metric):
    name = alert[3:].replace("-", "_")
    return [
        Case(name + "_0_to_1", [OLD, counter(metric, "blue", "0x10 1x15")], [(11, alert, False), (12, alert, True)]),
        Case(name + "_new_app_first_value_1",
             [start("green", "_x10 560x15"), counter(metric, "green", "_x10 1x15")], [(11, alert, True)]),
        Case(name + "_first_after_restart",
             [start("blue", LONG_AGO + "x10 660x18"), counter(metric, "blue", "5x10 0 1x15")],
             [(12, alert, False), (13, alert, True)]),
        Case(name + "_unchanged_silent", [OLD, counter(metric, "blue", "5x30")], [(12, alert, False), (20, alert, False)]),
        Case(name + "_gap_keeps_old_5_out",
             [start("blue", "%sx10 stale _x9 %sx15" % (LONG_AGO, LONG_AGO)), counter(metric, "blue", "5x10 stale _x9 5x15")],
             [(22, alert, False), (24, alert, False)]),
    ]


DOWN_CASES = [
    Case("down_both_slots_5_min", [up("blue", "1x9 0x20"), up("green", "0x30")],
         [(9, DOWN, False), (14, DOWN, False), (15, DOWN, True)]),
    Case("down_4_min_then_recovers", [up("blue", "1x9 0x3 1x20"), up("green", "0x30")],
         [(13, DOWN, False), (15, DOWN, False), (20, DOWN, False)]),
    Case("down_one_slot_is_normal", [up("blue", "1x30"), up("green", "0x30")], [(20, DOWN, False)]),
    Case("down_no_up_series", [OTHER], [(4, DOWN, False), (5, DOWN, True)]),
    # Alloy가 멈추면 끊겼다는 표시 없이 마지막 값이 최대 5분 남는다
    Case("down_alloy_stopped", [up("blue", "1x10"), up("green", "0x10"), OTHER], [(14, DOWN, False), (25, DOWN, True)]),
]

def grew_cases(alert, make):
    """10분 안에 늘었거나 새로 생긴 값이 있으면 알린다."""
    name = alert[3:].replace("-", "_")
    return [
        Case(name + "_absent_is_silent", [OTHER], [(5, alert, False), (20, alert, False)]),
        Case(name + "_zero_is_silent", [make("0x30")], [(20, alert, False)]),
        # 11분에 0에서 5로. 10분 범위에 0이 남아 있는 19분까지 알리고, 21분에는 그친다
        Case(name + "_increase", [make("0x10 5x20")], [(10, alert, False), (11, alert, True), (19, alert, True),
                                                       (21, alert, False)]),
        # 처음 버릴 때 시계열이 생긴다(10분에 첫 값 3). 첫 값도 세고, 10분 뒤 그 값이 범위 밖으로 나가면 그친다
        Case(name + "_new_series_first_value", [OTHER, make("_x10 3x20")], [(9, alert, False), (10, alert, True),
                                                                             (19, alert, True), (20, alert, False)]),
        # Alloy가 재시작해 0부터 다시 센다
        Case(name + "_after_alloy_restart", [make("5x10 0 2x10")], [(10, alert, False), (12, alert, True)]),
    ]


def busy(values="0+2x30", uri="/api/v1/student/home"):
    """앱 요청 수(누적). 기본은 1분에 2건."""
    return req("blue", values, uri=uri, status="200")


MISSING_CASES = [
    Case("logs_missing_requests_without_lines", [OLD, busy()], [(12, LOGS_MISSING, True)]),
    Case("logs_missing_lines_read_is_normal", [OLD, busy(), read("0+2x30")], [(12, LOGS_MISSING, False),
                                                                             (25, LOGS_MISSING, False)]),
    # 10분에 마지막으로 늘었다. 10분 범위(왼쪽 끝 제외)에 9분→10분 증가가 남은 18분까지 조용하고 19분에 알린다
    Case("logs_missing_reading_stopped", [OLD, busy(), read("0+2x10 20x20")], [(18, LOGS_MISSING, False),
                                                                               (19, LOGS_MISSING, True)]),
    # 매시 새 파일: 옛 파일은 멈추고 새 파일 시계열이 생긴다
    Case("logs_missing_new_hour_file_counts", [OLD, busy(), read("0+2x10 20x20"), read("_x10 0+2x19", "09")],
         [(21, LOGS_MISSING, False), (25, LOGS_MISSING, False)]),
    # 새 파일의 첫 값이 이미 있어도 센다
    Case("logs_missing_new_file_first_value", [OLD, busy(), read("0+2x10 20x20"), read("_x15 7x14", "09")],
         [(21, LOGS_MISSING, False)]),
    # 삭제 타이머가 옛 파일을 지워 시계열이 사라져도 새 파일이 늘면 조용하다
    Case("logs_missing_deleted_file_is_not_missing", [OLD, busy(), read("500x10"), read("0+2x30", "09")],
         [(15, LOGS_MISSING, False), (25, LOGS_MISSING, False)]),
    Case("logs_missing_quiet_night_is_silent", [OLD, busy("0x5 1x5 2x5 3x15")], [(12, LOGS_MISSING, False),
                                                                                 (25, LOGS_MISSING, False)]),
    # Alloy의 수집과 /api/health는 Nginx 전송용 로그에 남지 않는다
    Case("logs_missing_actuator_only_is_silent",
         [OLD, busy("0+5x30", "/actuator/prometheus"), busy("0+5x30", "/actuator/health/readiness")],
         [(12, LOGS_MISSING, False)]),
    # Alloy가 멈추면 앱 요청 수도 없다. 4s-metrics-down이 알린다
    Case("logs_missing_alloy_stopped_is_silent", [OTHER], [(12, LOGS_MISSING, False)]),
    # 경계: 10분 동안 요청 정확히 10건이면 알리고 9건이면 조용하다(>= 10)
    Case("logs_missing_exactly_10_requests_fires", [OLD, busy("0+1x30")], [(12, LOGS_MISSING, True)]),
    Case("logs_missing_9_requests_is_silent", [OLD, busy("0+0.9x30")], [(12, LOGS_MISSING, False)]),
]


def sent(values):
    """Loki로 보낸 줄 수(누적). 처음 보낼 때 시계열이 생긴다."""
    return own(SENT_METRIC, values, ',host="logs.example"')


def retries(values):
    """다시 보낸 묶음 수(누적). 막힌 동안은 새로 읽은 줄이 없어도 최대 5분 간격으로 는다(12/2 확인)."""
    return own(RETRIES_METRIC, values, ',host="logs.example"')


# Loki 전송이 막혀도(연결 오류·5xx·429) 버리지 않고 계속 다시 보내 dropped는 늘지 않는다.
# 읽기는 약 3만 5천 줄이 쌓일 때까지 계속되어(12/2 Task 5) 지금 사용량이면 2주 넘게 4s-logs-missing도 조용하다
STALLED_CASES = [
    Case("logs_stalled_sending_is_silent", [read("0+2x30"), sent("0+2x30")], [(12, LOGS_STALLED, False),
                                                                             (25, LOGS_STALLED, False)]),
    # 10분에 보내기가 멈췄다. 9분→10분 증가가 남은 18분까지 조용하고 19분에 알린다
    Case("logs_stalled_sending_stops", [read("0+2x30"), sent("0+2x10 20x20")], [(18, LOGS_STALLED, False),
                                                                               (19, LOGS_STALLED, True)]),
    # Alloy가 켜질 때부터 Loki에 닿지 않으면 보낸 줄 시계열이 아예 없다
    Case("logs_stalled_never_sent", [read("0+2x30")], [(12, LOGS_STALLED, True)]),
    # 요청이 없어 읽은 줄도 늘지 않으면 조용하다
    Case("logs_stalled_quiet_is_silent", [read("20x30"), sent("20x30")], [(20, LOGS_STALLED, False)]),
    # Alloy 재시작: 둘 다 0부터 다시 늘면 조용하다
    Case("logs_stalled_alloy_restart_is_silent", [read("10x10 0 2 4 6 8 10 12 14 16 18 20 22 24 26 28 30 32 34 36 38"),
                                                  sent("10x10 0 2 4 6 8 10 12 14 16 18 20 22 24 26 28 30 32 34 36 38")],
         [(12, LOGS_STALLED, False), (20, LOGS_STALLED, False)]),
    # 막힌 뒤 요청이 끊겨(밤) 읽은 줄이 늘지 않아도 다시 보내기가 늘어 알림이 유지된다
    Case("logs_stalled_stays_when_quiet",
         [read("0+2x10 20x30"), sent("0+2x5 10x35"), retries("0x5 1+1x35")],
         # 보낸 줄의 마지막 증가(4→5분)가 창에 남은 13분까지 조용하고, 읽은 줄이 멈춘(10분) 뒤에도 14·25·35분에 계속 알린다
         [(13, LOGS_STALLED, False), (14, LOGS_STALLED, True), (25, LOGS_STALLED, True), (35, LOGS_STALLED, True)]),
    # 정상 중 가끔 429로 다시 보내도 보낸 줄이 늘면 조용하다
    Case("logs_stalled_retry_while_sending_is_silent", [read("0+2x30"), sent("0+2x30"), retries("0+1x30")],
         [(12, LOGS_STALLED, False), (25, LOGS_STALLED, False)]),
    # 요청도 없고 다시 보낼 것도 없으면 조용하다(재시작으로 못 보낸 줄을 잃은 뒤도 이렇다)
    Case("logs_stalled_nothing_pending_is_silent", [read("20x30"), sent("10x30"), retries("5x30")],
         [(20, LOGS_STALLED, False)]),
    # 12시간 이어지면 장애 채널: 14분부터 참 → 12시간 14분(734분)에 알림
    Case("logs_stalled_long_after_12_hours",
         [read("0+2x10 20x800"), sent("0+2x5 10x800"), retries("0x5 1+1x800")],
         [(733, LOGS_STALLED_LONG, False), (734, LOGS_STALLED_LONG, True), (100, LOGS_STALLED, True)]),
    # 11시간 막혔다가 풀리면 장애 채널로 가지 않는다
    Case("logs_stalled_long_11_hours_then_recovers_is_silent",
         [read("0+2x800"), sent("0+2x5 10x660 12+2x140"), retries("0x5 1+1x660 661x140")],
         [(760, LOGS_STALLED_LONG, False)]),
    # 매시 새 파일로 읽은 줄 시계열이 바뀌어도 보내고 있으면 조용하다
    Case("logs_stalled_new_hour_file_is_silent",
         [read("0+2x10 20x20"), read("_x10 0+2x19", "09"), sent("0+2x30")], [(21, LOGS_STALLED, False)]),
]

UNHEALTHY_CASES = [
    Case("logs_unhealthy_healthy_is_silent", [health("healthy", "13x30")], [(20, LOGS_UNHEALTHY, False)]),
    Case("logs_unhealthy_unhealthy_5_min", [health("healthy", "12x30"), health("unhealthy", "1x30")],
         [(4, LOGS_UNHEALTHY, False), (5, LOGS_UNHEALTHY, True)]),
    Case("logs_unhealthy_short_blip_is_silent", [health("unhealthy", "0x5 1x3 0x20")], [(10, LOGS_UNHEALTHY, False)]),
    Case("logs_unhealthy_exited_counts", [health("exited", "1x30")], [(6, LOGS_UNHEALTHY, True)]),
    Case("logs_unhealthy_zero_is_silent", [health("unhealthy", "0x30"), health("unknown", "0x30")],
         [(20, LOGS_UNHEALTHY, False)]),
]

def scrapes(times, value, until=4200, stale_at=None):
    """20초 간격 값 표기. times(초)에만 값이 있고, stale_at에는 끊겼다는 표시, 나머지는 수집 없음."""
    marks = []
    for second in range(0, until + 1, 20):
        if second in times:
            marks.append(str(value))
        elif second == stale_at:
            marks.append("stale")
        else:
            marks.append("_")
    return " ".join(marks)


EVERY_5_MIN = list(range(0, 4201, 300))
UNTIL_10_MIN = [0, 300, 600]  # 10분에 마지막으로 수집하고 멈춤
FRESH = -3600  # 마지막 저장 날짜(0시). 1시간 전
HOUR = 3600


def usage(metric, times, value, academy="1", stale_at=None):
    return ('%s{%s,academy_id="%s",target="usage"}' % (metric, USAGE, academy), scrapes(times, value, stale_at=stale_at))


def usage_both(times, stale_at=None):
    return [usage(ENROLLED_METRIC, times, 3, stale_at=stale_at), usage(LATEST_METRIC, times, FRESH, stale_at=stale_at)]


def usage_case(name, series, checks):
    return Case(name, series, checks, interval="20s")


USAGE_CASES = [
    usage_case("usage_down_every_5_min_is_silent", usage_both(EVERY_5_MIN),
               [(minute, USAGE_DOWN, False) for minute in (12, 30, 55)] + [(30, USAGE_LATE, False)]),
    # 15분 수집이 20초 늦게 저장됨
    usage_case("usage_down_scrape_20s_late_is_silent", usage_both([0, 300, 600, 920] + list(range(1220, 4201, 300))),
               [(minute, USAGE_DOWN, False) for minute in range(10, 26)]),
    # 15분 수집 실패, 20분 수집은 20초 늦음. 20분에는 10분 값만 남는다(10분 범위였다면 빠져서 울린다)
    usage_case("usage_down_one_failed_scrape_then_20s_late_is_silent",
               usage_both(UNTIL_10_MIN + list(range(1220, 4201, 300))),
               [(minute, USAGE_DOWN, False) for minute in range(10, 30)]),
    # 10분에 마지막으로 수집. 범위의 왼쪽 끝은 들어가지 않아 22분에 알린다
    usage_case("usage_down_stopped_12_min_after_last_scrape", usage_both(UNTIL_10_MIN),
               [(21, USAGE_DOWN, False), (22, USAGE_DOWN, True), (50, USAGE_DOWN, True)]),
    # DB가 멈추면 exporter는 200으로 지표 없이 응답하고 Alloy가 끊겼다는 표시를 남긴다
    usage_case("usage_down_db_down_with_stale_marker", usage_both(UNTIL_10_MIN, stale_at=900),
               [(21, USAGE_DOWN, False), (22, USAGE_DOWN, True)]),
    usage_case("usage_down_zero_value_is_normal",
               [usage(ENROLLED_METRIC, EVERY_5_MIN, 0), usage(LATEST_METRIC, EVERY_5_MIN, FRESH)],
               [(30, USAGE_DOWN, False)]),
    # 일별 뷰 권한만 빠지면 그 지표만 사라진다(test/usage-exporter.sh 4번 시험)
    usage_case("usage_down_daily_metric_only_missing",
               [usage(ENROLLED_METRIC, EVERY_5_MIN, 3), usage(LATEST_METRIC, UNTIL_10_MIN, FRESH)],
               [(21, USAGE_DOWN, False), (22, USAGE_DOWN, True)]),
    usage_case("usage_down_today_metric_only_missing",
               [usage(ENROLLED_METRIC, UNTIL_10_MIN, 3), usage(LATEST_METRIC, EVERY_5_MIN, FRESH)],
               [(21, USAGE_DOWN, False), (22, USAGE_DOWN, True)]),
    # 정지된 학원은 뷰에서 빠진다. 다른 학원이 있으면 알리지 않는다
    usage_case("usage_down_one_academy_disappears_is_silent",
               usage_both(EVERY_5_MIN) + [usage(ENROLLED_METRIC, UNTIL_10_MIN, 2, academy="2"),
                                          usage(LATEST_METRIC, UNTIL_10_MIN, FRESH, academy="2")],
               [(minute, USAGE_DOWN, False) for minute in (22, 40)]),
    Case("usage_down_no_series", [OTHER], [(1, USAGE_DOWN, True), (20, USAGE_DOWN, True), (20, USAGE_LATE, False)]),
    # 0분에 53시간 → 60분에 정확히 54시간(아직 아님) → 65분에 54시간 5분
    usage_case("usage_late_54_hours_boundary",
               [usage(ENROLLED_METRIC, EVERY_5_MIN, 3), usage(LATEST_METRIC, EVERY_5_MIN, -53 * HOUR)],
               [(10, USAGE_LATE, False), (60, USAGE_LATE, False), (65, USAGE_LATE, True), (65, USAGE_DOWN, False)]),
    usage_case("usage_late_one_of_two_academies",
               [usage(ENROLLED_METRIC, EVERY_5_MIN, 3), usage(LATEST_METRIC, EVERY_5_MIN, FRESH),
                usage(LATEST_METRIC, EVERY_5_MIN, -55 * HOUR, academy="2")],
               [(10, USAGE_LATE, True)]),
    # 수집이 멈추면 12분 뒤 값이 없어 0이 되고 수집 실패 알림이 대신한다
    usage_case("usage_late_value_gone_then_down_fires",
               [usage(ENROLLED_METRIC, EVERY_5_MIN, 3), usage(LATEST_METRIC, UNTIL_10_MIN, -55 * HOUR)],
               [(21, USAGE_LATE, True), (22, USAGE_LATE, False), (22, USAGE_DOWN, True)]),
]

CASES = (BASE + MORE_API + FLUSH_CASES + counter_cases(IP_MISSING, IP_METRIC)
         + counter_cases(CODE_LIMIT, CODE_METRIC) + DOWN_CASES
         + grew_cases(LOGS_DROPPED, dropped) + grew_cases(LOGS_MALFORMED, malformed)
         + UNHEALTHY_CASES + MISSING_CASES + STALLED_CASES + USAGE_CASES)


def late_series():
    """매분 58초에 수집하고 17분 2초에 계산. 16분 58초 값은 아직 도착하지 않아 뺀다.

    10분 57초부터 15분 50초까지(293초 사이) 오류 3건.
    """
    known = {10: 6, 11: 6, 12: 6, 13: 7, 14: 7, 15: 8}
    starts, counts = [], []
    for second in range(0, 16 * 60 + 56 + 1, 2):
        if second % 60 != 58:
            starts.append("_")
            counts.append("_")
            continue
        minute = second // 60
        starts.append(LONG_AGO)
        counts.append("5" if minute < 10 else str(known.get(minute, 8)))
    return [start("blue", " ".join(starts)), req("blue", " ".join(counts))]


# 식의 값: 이름, 시계열, 간격, [(시각, 알림 이름, 값)]. 빈 결과가 나오면 실패한다
VALUES = [
    ("normal", [OLD, req("blue", "5x20"), req("blue", "5x20", uri=FLUSH_URI),
                req("blue", "90x20", uri=FLUSH_URI, status="200"), counter(IP_METRIC, "blue", "5x20"),
                counter(CODE_METRIC, "blue", "5x20"), up("blue", "1x20"), up("green", "0x20"),
                dropped("0x20"), malformed("0x20"), health("healthy", "13x20"), busy("0+2x20"), read("0+2x20"), sent("0+2x20")], "1m",
     [("12m", API, 0), ("12m", FLUSH, 0), ("12m", IP_MISSING, 0), ("12m", CODE_LIMIT, 0), ("12m", DOWN, 0),
      ("12m", LOGS_DROPPED, 0), ("12m", LOGS_MALFORMED, 0), ("12m", LOGS_UNHEALTHY, 0), ("12m", LOGS_MISSING, 0),
      ("12m", LOGS_STALLED, 0)]),
    ("fault", [OLD, req("blue", "5x10 8x10"), req("blue", "5x10 8x10", uri=FLUSH_URI),
               req("blue", "0x10 10x10", uri=FLUSH_URI, status="200"), counter(IP_METRIC, "blue", "0x10 1x10"),
               counter(CODE_METRIC, "blue", "0x10 1x10"), up("blue", "0x20"), up("green", "0x20"),
               dropped("0x10 4x10"), malformed("0x10 2x10"), health("unhealthy", "1x20"), busy("0+2x20")], "1m",
     [("12m", API, 1), ("12m", FLUSH, 1), ("12m", IP_MISSING, 1), ("12m", CODE_LIMIT, 1), ("12m", DOWN, 1),
      ("12m", LOGS_DROPPED, 1), ("12m", LOGS_MALFORMED, 1), ("12m", LOGS_UNHEALTHY, 1), ("12m", LOGS_MISSING, 1),
      ("12m", LOGS_STALLED, 0)]),
    ("no_data", [OTHER], "1m",
     [("12m", API, 0), ("12m", FLUSH, 0), ("12m", IP_MISSING, 0), ("12m", CODE_LIMIT, 0), ("12m", DOWN, 1),
      ("12m", LOGS_DROPPED, 0), ("12m", LOGS_MALFORMED, 0), ("12m", LOGS_UNHEALTHY, 0), ("12m", LOGS_MISSING, 0),
      ("12m", LOGS_STALLED, 0), ("12m", USAGE_DOWN, 1), ("12m", USAGE_LATE, 0)]),
    ("usage_normal", usage_both(EVERY_5_MIN), "20s", [("30m", USAGE_DOWN, 0), ("30m", USAGE_LATE, 0)]),
    ("usage_late", [usage(ENROLLED_METRIC, EVERY_5_MIN, 3), usage(LATEST_METRIC, EVERY_5_MIN, -55 * HOUR)], "20s",
     [("30m", USAGE_DOWN, 0), ("30m", USAGE_LATE, 1)]),
    ("app_running_without_requests", [OLD, up("blue", "1x40")], "1m",
     [("12m", API, 0), ("12m", FLUSH, 0), ("12m", DOWN, 0)]),
    # 읽은 줄은 느는데 보낸 줄이 없음(Loki 막힘). fault에는 읽은 줄이 없어 따로 본다
    ("logs_stalled", [read("0+2x20")], "1m", [("12m", LOGS_STALLED, 1), ("12m", LOGS_STALLED_LONG, 1),
                                           ("12m", LOGS_MISSING, 0)]),
    ("late_sample_still_fires", late_series(), "2s", [("17m2s", API, 1)]),
]


def quote(text):
    return "'" + text.replace("'", "''") + "'"


def header(note):
    return ["# 생성 파일(render.py). 직접 고치지 않는다. " + note]


def series_lines(series):
    lines = ["    input_series:"]
    for name, values in series:
        lines += ["      - series: " + quote(name), "        values: " + quote(values)]
    return lines


def rules_test_yaml():
    """rules.yaml의 알림이 와야 할 때와 오면 안 될 때."""
    lines = header("상황과 예상 결과는 cases.py에 있다.")
    lines += ["rule_files: [rules.yaml]", "evaluation_interval: 1m", "tests:"]
    for case in CASES:
        lines += ["  - name: " + case.name, "    interval: " + case.interval]
        if case.start_timestamp:
            lines.append("    start_timestamp: " + case.start_timestamp)
        lines += series_lines(case.series) + ["    alert_rule_test:"]
        for minute, alert, fires in case.checks:
            lines += ["      - eval_time: %dm" % minute, "        alertname: " + alert]
            if fires:
                lines += ["        exp_alerts:", "          - exp_labels: {channel: %s}" % CHANNELS[alert]]
            else:
                lines.append("        exp_alerts: []")
    return "\n".join(lines) + "\n"


def values_test_yaml(queries):
    """queries/*.promql이 늘 값 하나(0이나 1)를 반환하는지. queries = {알림 이름: 식}."""
    lines = header("상황과 예상 값은 cases.py에 있다.")
    lines += ["evaluation_interval: 1m", "tests:"]
    for name, series, interval, checks in VALUES:
        lines += ["  - name: " + name, "    interval: " + interval]
        lines += series_lines(series) + ["    promql_expr_test:"]
        for at, alert, value in checks:
            lines.append("      - expr: |")
            lines += ["          " + line for line in queries[alert].rstrip("\n").split("\n")]
            lines += ["        eval_time: " + at, "        exp_samples:", "          - labels: '{}'",
                      "            value: %d" % value]
    return "\n".join(lines) + "\n"
