#!/usr/bin/env bash
# 운영 Alloy 이미지의 시험. 이미지를 만들고 시험용 컨테이너로만 확인한 뒤 모두 지운다. 실제 전송 주소와 토큰은 쓰지 않는다.
# 실행(저장소 최상위 폴더): bash infra/monitoring/test/image.sh   (사용량 5분 수집의 첫 수집을 기다려 4~7분 걸린다)
# 1) 비밀값이 비면 시작하지 않는다  2) 설정 검사, 로컬 설정과 같은 규칙  3) 운영과 같은 제한으로 실행
# 4) 가짜 앱 두 개를 실제로 수집해 알림식이 쓰는 라벨로 보낸다
# 5) 전송용 요청 로그(ADR 0044)를 읽기 전용 폴더에서 읽어 로컬 Loki로 보낸다. 깨진 줄은 세고 버리며, 로그 알림에 쓰는 자신의 지표만 보낸다
# 6) 가짜 사용량 exporter를 5분 수집으로 읽어 사용량 지표와 up만 보낸다(#107). 첫 수집을 기다려 최대 7분쯤 걸린다
set -uo pipefail
export MSYS_NO_PATHCONV=1 # Windows의 Git Bash가 컨테이너 경로를 바꾸지 않게 한다

cd "$(dirname "$0")/../../.." || exit 1
readonly ID="jg4s-image-test-$$"
readonly IMAGE="$ID:test"
readonly PROMETHEUS=prom/prometheus@sha256:efd719c99d83b060d9daefdcf00360461adf279f45ef5391f8d111892118753e
readonly LOKI=grafana/loki@sha256:466037ae704c3c4403eeb3b7223e26711e7b55b06b0c0f7dcf6edcbe552419fb # 3.6.21
readonly PY=python:3.12-slim
readonly SECRETS=(REMOTE_WRITE_URL REMOTE_WRITE_USER REMOTE_WRITE_TOKEN LOKI_URL LOKI_USER LOKI_TOKEN)
readonly LOCAL=infra/monitoring/alloy/config.alloy
readonly PROD=infra/monitoring/image/config.alloy
readonly SECRET=SECRET-TOKEN-VALUE
FAILS=0
TMP="$(mktemp -d)"

cleanup() {
	docker ps -aq --filter "name=^$ID" | xargs -r docker rm -fv >/dev/null 2>&1
	docker volume rm "$ID-data" >/dev/null 2>&1
	docker network rm "$ID" >/dev/null 2>&1
	docker image rm "$IMAGE" >/dev/null 2>&1
	rm -rf "$TMP"
}
trap cleanup EXIT
trap 'exit 130' INT TERM # 중간에 멈춰도 EXIT에서 정리한다

# check <이름> <명령...>: 명령이 성공하면 통과
check() {
	local name="$1"
	shift
	if "$@"; then
		echo "ok   $name"
	else
		echo "FAIL $name"
		FAILS=$((FAILS + 1))
	fi
}
equal() {
	[[ $1 == "$2" ]] && return 0
	echo "     기대: $(printf %q "$2") / 실제: $(printf %q "$1")"
	return 1
}

echo "== 이미지 만들기"
docker build -q -t "$IMAGE" infra/monitoring/image >"$TMP/build" 2>&1 || {
	tail -5 "$TMP/build"
	echo "FAIL 이미지를 만들지 못했다"
	exit 1
}

echo "== 1. 비밀값"
# start <변수 이름> <값> | start: 변수 하나만 바꿔 실행하고, 결과는 $OUT과 $RC에 둔다. 값이 UNSET이면 변수를 주지 않는다
start() {
	local name value args=()
	for name in "${SECRETS[@]}"; do
		value="$SECRET"
		if [[ $name == "$1" ]]; then value="$2"; fi
		[[ $value == UNSET ]] || args+=(-e "$name=$value")
	done
	OUT="$(timeout 10 docker run --rm --name "$ID-env" --network none "${args[@]}" "$IMAGE" 2>&1)"
	RC=$?
	docker rm -f "$ID-env" >/dev/null 2>&1
}
for name in "${SECRETS[@]}"; do
	for value in "" " " $'\t\n ' UNSET; do
		start "$name" "$value"
		check "$name=$(printf '%q' "$value"): 1로 끝난다" equal "$RC" 1
		check "$name=$(printf '%q' "$value"): 빠진 이름만 출력한다" equal "$OUT" "FAILED: $name is empty"
	done
done
OUT="$(timeout 10 docker run --rm --name "$ID-env" --network none -e REMOTE_WRITE_USER="$SECRET" "$IMAGE" 2>&1)"
docker rm -f "$ID-env" >/dev/null 2>&1
check "여럿이 빠지면 모두 알린다" equal "$OUT" "FAILED: REMOTE_WRITE_URL is empty
FAILED: REMOTE_WRITE_TOKEN is empty
FAILED: LOKI_URL is empty
FAILED: LOKI_USER is empty
FAILED: LOKI_TOKEN is empty"

echo "== 2. 설정"
alloy() { docker run --rm --network none --entrypoint /bin/alloy "$IMAGE" "$@" >"$TMP/alloy" 2>&1; }
check "alloy validate" alloy validate /etc/alloy/config.alloy
check "alloy fmt --test" alloy fmt --test /etc/alloy/config.alloy
# 시계열을 줄이는 규칙은 로컬에서 시험한 것과 같아야 한다
relabel() { tr -d '\r' <"$1" | sed -n '/^prometheus.relabel "app" {$/,/^}$/p'; }
relabel "$LOCAL" >"$TMP/local"
relabel "$PROD" >"$TMP/prod"
check "relabel 블록을 찾았다" test -s "$TMP/local"
check "relabel 블록이 로컬 설정과 같다" diff "$TMP/local" "$TMP/prod"
# 사용량(#107): 거르는 규칙은 같고, 수집 블록은 env 값만 다르다
block() { tr -d '\r' <"$1" | sed -n "/^$2 {\$/,/^}\$/p"; }
block "$LOCAL" 'prometheus.relabel "usage"' >"$TMP/local-usage"
block "$PROD" 'prometheus.relabel "usage"' >"$TMP/prod-usage"
check "사용량 relabel 블록을 찾았다" test -s "$TMP/prod-usage"
check "사용량 relabel 블록이 로컬 설정과 같다" diff "$TMP/local-usage" "$TMP/prod-usage"
block "$LOCAL" 'prometheus.scrape "usage"' | sed 's/"env" *= "local"/"env" = "X"/' >"$TMP/local-usage"
block "$PROD" 'prometheus.scrape "usage"' | sed 's/"env" *= "prod"/"env" = "X"/' >"$TMP/prod-usage"
check "사용량 수집 블록을 찾았다" test -s "$TMP/prod-usage"
check "사용량 수집 블록은 env 값만 로컬 설정과 다르다" diff "$TMP/local-usage" "$TMP/prod-usage"
check "이 태그에 사용량 exporter가 있다는 라벨" equal \
	"$(docker image inspect -f '{{index .Config.Labels "org.jg4seasons.usage-exporter"}}' "$IMAGE")" 1
base_of() { grep -oE 'grafana/alloy:v[0-9.]+@sha256:[0-9a-f]{64}' "$1" | sort -u; }
check "베이스 이미지가 로컬 Alloy와 같다" equal "$(base_of infra/monitoring/image/Dockerfile)" "$(base_of compose.yaml)"
check "이미지의 사용자는 473이다" equal "$(docker image inspect -f '{{.Config.User}}' "$IMAGE")" "473:473"
no_secret_names() { ! docker image inspect -f '{{json .Config.Env}}' "$IMAGE" | grep -qE 'REMOTE_WRITE|LOKI_'; }
check "이미지에 비밀값 변수가 없다" no_secret_names

echo "== 3. 운영과 같은 제한으로 실행하고 수집·전송"
# 4xx 구간, Spring 내부 지표, 디스크 지표는 빼고 나머지는 보내야 한다
cat >"$TMP/prometheus" <<'EOF'
process_start_time_seconds 1.796056227777E9
http_server_requests_seconds_count{error="none",exception="none",method="GET",outcome="SERVER_ERROR",status="500",uri="/a"} 3
http_server_requests_seconds_bucket{error="none",exception="none",method="GET",outcome="SUCCESS",status="200",uri="/a",le="5.0"} 1
http_server_requests_seconds_bucket{error="none",exception="none",method="GET",outcome="CLIENT_ERROR",status="404",uri="/a",le="5.0"} 1
http_server_requests_seconds_count{error="none",exception="none",method="GET",outcome="CLIENT_ERROR",status="404",uri="/a"} 1
jg4seasons_auth_client_ip_header_missing_total 0
jg4seasons_auth_code_guess_limit_reached_total 0
spring_security_filterchains_seconds_count 1
disk_free_bytes{path="/app"} 1
EOF
cat >"$TMP/nginx.conf" <<'EOF'
events {}
http { server { listen 8080; listen 9399; default_type text/plain;
  location = /actuator/prometheus { alias /data/prometheus; } location = /metrics { alias /data/usage; } } }
EOF
# 가짜 사용량 exporter(#107). sql_exporter처럼 지표마다 target 라벨, DB 연결 실패를 뜻하는 up{target="usage"} 0, 자신의 go_·process_ 지표
cat >"$TMP/usage" <<'EOF'
jg4seasons_usage_enrolled_students{academy_id="9001",target="usage"} 3
jg4seasons_usage_daily_latest_date_timestamp_seconds{academy_id="9001",target="usage"} 1.7960508e+09
up{target="usage"} 0
go_goroutines 7
process_resident_memory_bytes 1.2e+07
EOF
printf 'global: {evaluation_interval: 1m}\n' >"$TMP/prom.yml"
# 전송용 로그 두 파일. 각 파일에 깨진 줄 하나(JSON이 아닌 줄, 중간에 잘린 줄)
# Alloy의 로그를 저장하는 $TMP/logs(파일)와 이름이 겹치지 않게 ship
mkdir "$TMP/ship"
STAMP="$(date -u -d '-20 minutes' +%Y-%m-%dT%H:%M:%S+00:00)"
LINE_NS="$(date -u -d "$STAMP" +%s)000000000"
ship() { printf '{"time":"%s","status":200,"method":"GET","route":"/api/v1/me","request_time":0.001,"upstream_time":"0.001","upstream_status":"200","bytes":2,"rid":"%s"}\n' "$STAMP" "$1"; }
{ ship r1; ship r2; echo NOT-JSON-LINE; } >"$TMP/ship/access-2026-12-01T08.log"
{ ship r3; printf '{"time":"%s","rid":"half\n' "$STAMP"; ship r4; } >"$TMP/ship/access-2026-12-01T09.log"
cat >"$TMP/loki.yaml" <<'EOF'
auth_enabled: false
server: {http_listen_port: 3100}
common:
  path_prefix: /loki
  replication_factor: 1
  ring: {kvstore: {store: inmemory}}
  storage: {filesystem: {chunks_directory: /loki/chunks, rules_directory: /loki/rules}}
schema_config:
  configs: [{from: 2024-01-01, store: tsdb, object_store: filesystem, schema: v13, index: {prefix: index_, period: 24h}}]
EOF
chmod -R a+rX "$TMP"
# Windows에서는 Docker가 읽을 수 있는 경로로 바꾼다
MOUNT="$(cd "$TMP" && { pwd -W 2>/dev/null || pwd; })"
docker network create --internal "$ID" >/dev/null
docker volume create "$ID-data" >/dev/null
for slot in blue green; do
	docker run -d --name "$ID-$slot" --network "$ID" --network-alias "app-$slot" \
		-v "$MOUNT/nginx.conf:/etc/nginx/nginx.conf:ro" -v "$MOUNT/prometheus:/data/prometheus:ro" nginx:1.28 >/dev/null
done
docker run -d --name "$ID-usage" --network "$ID" --network-alias usage-exporter \
	-v "$MOUNT/nginx.conf:/etc/nginx/nginx.conf:ro" -v "$MOUNT/usage:/data/usage:ro" nginx:1.28 >/dev/null
docker run -d --name "$ID-prom" --network "$ID" --network-alias receiver \
	-v "$MOUNT/prom.yml:/etc/prometheus/prometheus.yml:ro" "$PROMETHEUS" \
	--config.file=/etc/prometheus/prometheus.yml --web.enable-remote-write-receiver >/dev/null
docker run -d --name "$ID-loki" --network "$ID" --network-alias loki \
	-v "$MOUNT/loki.yaml:/etc/loki/config.yaml:ro" "$LOKI" -config.file=/etc/loki/config.yaml >/dev/null
# 로그를 받을 준비가 될 때까지(처음에는 "Ingester not ready")
for _ in $(seq 1 40); do
	docker run --rm --network "$ID" "$PY" python -c "import urllib.request; urllib.request.urlopen('http://loki:3100/ready')" \
		>/dev/null 2>&1 && break
	sleep 2
done
docker run -d --name "$ID-alloy" --network "$ID" --read-only --cap-drop ALL --security-opt no-new-privileges \
	-m 256m -v "$ID-data:/var/lib/alloy/data" -v "$MOUNT/ship:/logs:ro" -e REMOTE_WRITE_URL=http://receiver:9090/api/v1/write \
	-e REMOTE_WRITE_USER=user -e REMOTE_WRITE_TOKEN="$SECRET" -e LOKI_URL=http://loki:3100/loki/api/v1/push \
	-e LOKI_USER=user -e LOKI_TOKEN="$SECRET" "$IMAGE" >/dev/null

query() {
	docker exec "$ID-prom" promtool query instant -o json http://127.0.0.1:9090 "$1" 2>/dev/null
}
# 두 슬롯의 up이 들어올 때까지(최대 100초) 기다린다
for _ in $(seq 1 50); do
	[[ "$(query 'count(up{job="jg4seasons-app"} == 1)')" == *'"2"'* ]] && break
	sleep 2
done
value_is() { # <식> <값>
	local out
	out="$(query "$1")"
	[[ $out == *"\"$2\""* ]] && return 0
	echo "     결과: ${out:-없음}"
	return 1
}
empty() {
	local out
	out="$(query "$1")"
	[[ $out == '[]' ]] && return 0
	echo "     결과: ${out:-조회 실패}"
	return 1
}
readonly TARGET='job="jg4seasons-app",service="jg4seasons",env="prod"'
check "두 슬롯을 모두 수집한다" value_is "count(up{$TARGET} == 1)" 2
for slot in blue green; do
	check "$slot: 앱 시작 시각이 알림식의 라벨로 들어온다" \
		value_is "count(process_start_time_seconds{$TARGET,slot=\"$slot\"})" 1
	check "$slot: 5xx가 알림식의 라벨로 들어온다" \
		value_is "sum(http_server_requests_seconds_count{$TARGET,slot=\"$slot\",status=~\"5..\"})" 3
done
check "2xx 구간은 보낸다" value_is 'count(http_server_requests_seconds_bucket{outcome="SUCCESS"})' 2
check "4xx는 요청 수만 보내고 구간은 뺀다" empty 'http_server_requests_seconds_bucket{outcome="CLIENT_ERROR"}'
check "4xx 요청 수는 보낸다" value_is 'count(http_server_requests_seconds_count{outcome="CLIENT_ERROR"})' 2
check "Spring 내부 지표와 디스크 지표는 뺀다" empty '{__name__=~"spring_.*|disk_.*"}'

echo "== 4. 전송용 요청 로그"
# 자신의 지표(1분마다)가 들어올 때까지 기다린다
readonly SELF='job="jg4seasons-alloy",service="jg4seasons",env="prod"'
for _ in $(seq 1 50); do
	[[ "$(query "count(loki_write_sent_entries_total{$SELF})")" == *'"1"'* ]] && break
	sleep 2
done
loki() { # <경로와 쿼리> → JSON
	docker run --rm --network "$ID" "$PY" python -c "import sys,urllib.request; print(urllib.request.urlopen('http://loki:3100'+sys.argv[1]).read().decode())" "$1"
}
lines() {
	loki "/loki/api/v1/query_range?query=%7Bsource%3D%22nginx%22%7D&limit=100&since=2h" |
		docker run --rm -i "$PY" python -c "
import json,sys; d=json.load(sys.stdin)['data']['result']
for s in d:
    for ts,line in s['values']: print(ts, json.loads(line)['rid'], ','.join(sorted(s['stream'])))" | sort -k2
}
lines >"$TMP/lines"
check "깨진 줄을 뺀 4줄이 Loki에 들어온다" equal "$(awk '{print $2}' "$TMP/lines" | tr '\n' ' ')" "r1 r2 r3 r4 "
# Loki가 스스로 더하는 service_name·detected_level 외에는 정한 라벨만. 요청 ID·경로·상태는 라벨이 아니다
check "라벨은 service·env·source·파일 이름뿐이다" equal \
	"$(awk '{print $3}' "$TMP/lines" | sort -u | tr ',' '\n' | grep -vE '^(service_name|detected_level)$' | tr '\n' ' ')" "env filename service source "
# Nginx 시각은 초 단위. 같은 줄기에서 같은 시각의 줄은 Loki가 1ns씩 밀어 모두 남기므로 초까지만 본다
check "Loki 시각은 줄의 time이다(초)" equal "$(awk '{print substr($1, 1, 10)}' "$TMP/lines" | sort -u)" "${LINE_NS:0:10}"
check "파일마다 따로 줄기가 생긴다" equal \
	"$(loki '/loki/api/v1/label/filename/values' | grep -o 'access-2026-12-01T0[89].log' | sort -u | tr '\n' ' ')" \
	"access-2026-12-01T08.log access-2026-12-01T09.log "
check "깨진 줄 2개를 세고 버린다" value_is "sum(loki_process_dropped_lines_total{$SELF,reason=\"malformed\"})" 2
check "읽은 줄 6개를 센다" value_is "sum(loki_source_file_read_lines_total{$SELF})" 6
check "보낸 줄 4개를 센다" value_is "sum(loki_write_sent_entries_total{$SELF})" 4
check "버린 전송은 0이다" value_is "sum(loki_write_dropped_entries_total{$SELF})" 0
check "Alloy 구성 요소의 상태가 들어온다" value_is "count(alloy_component_controller_running_components{$SELF,health_type=\"healthy\"})" 1
# 로그 알림에 쓰는 것 말고는 보내지 않는다(시계열 수)
check "자신의 지표는 정한 6가지뿐이다" empty \
	"{$SELF,__name__!~\"loki_write_sent_entries_total|loki_write_dropped_entries_total|loki_write_batch_retries_total|loki_source_file_read_lines_total|loki_process_dropped_lines_total|alloy_component_controller_running_components\"}"
query "count({$SELF})" >"$TMP/self-count"
echo "     자신의 지표 시계열 수: $(grep -oE '"[0-9]+"\]' "$TMP/self-count" | tr -d '"]')"

inside() { docker exec "$ID-alloy" "$@"; }
check "실행 중이고 다시 시작하지 않았다" equal \
	"$(docker inspect -f '{{.State.Running}} {{.RestartCount}} {{.State.OOMKilled}}' "$ID-alloy")" "true 0 false"
check "1번 프로세스가 alloy다" equal "$(inside cat /proc/1/comm)" alloy
check "uid 473으로 실행한다" equal "$(inside id -u)" 473
check "WAL을 볼륨에 쓴다" inside sh -c 'test -d /var/lib/alloy/data/prometheus.remote_write.metrics/wal'
check "볼륨 밖에는 쓸 수 없다" inside sh -c '! (: >/etc/alloy/x) 2>/dev/null && ! (: >/tmp/x) 2>/dev/null'
check "전송용 로그 폴더에는 쓸 수 없다" inside sh -c '! (: >/logs/x) 2>/dev/null'
# /proc/net/tcp의 주소는 16진수다. 0100007F:3039 = 127.0.0.1:12345, 상태 0A = 듣는 중
listen() {
	inside sh -c 'cat /proc/net/tcp /proc/net/tcp6 2>/dev/null' |
		awk '$4 == "0A" && $2 ~ /:3039$/ {print $2}' | sort -u
}
check "관리 화면은 컨테이너 안의 127.0.0.1에서만 듣는다" equal "$(listen)" "0100007F:3039"
echo "== 5. 사용량 수집(5분마다, 첫 수집은 0~5분 사이라 기다린다)"
readonly USAGE='job="jg4seasons-usage",service="jg4seasons",env="prod"'
for _ in $(seq 1 110); do
	[[ "$(query "count(up{$USAGE})")" == *'"2"'* ]] && break
	sleep 3
done
check "사용량 지표가 알림식의 라벨로 들어온다" \
	value_is "count(jg4seasons_usage_enrolled_students{$USAGE,academy_id=\"9001\",target=\"usage\"})" 1
check "일별 최신 날짜도 들어온다" value_is "count(jg4seasons_usage_daily_latest_date_timestamp_seconds{$USAGE})" 1
check "exporter의 DB 연결 up{target=usage}을 보낸다" value_is "up{$USAGE,target=\"usage\"}" 0
check "수집 자체의 up은 따로 남는다" value_is "up{$USAGE,target=\"\"}" 1
check "exporter 자신의 지표와 수집 부가 지표는 뺀다" empty "{$USAGE,__name__!~\"jg4seasons_usage_.*|up\"}"
check "target 라벨이 바뀌지 않는다(exported_target 없음)" empty '{exported_target=~".+"}'

docker logs "$ID-alloy" >"$TMP/logs" 2>&1
no_secret_in_logs() { [[ -s $TMP/logs ]] && ! grep -q "$SECRET" "$TMP/logs"; }
check "로그에 토큰이 없다" no_secret_in_logs

echo "FAILS=$FAILS"
[[ $FAILS == 0 ]]
