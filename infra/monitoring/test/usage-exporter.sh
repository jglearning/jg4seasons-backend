#!/usr/bin/env bash
# 사용량 exporter 이미지(infra/monitoring/sql-exporter)의 시험. 임시 MySQL(자체 CA로 서명한 TLS)과 조회 전용 계정으로만 확인하고 모두 지운다.
# 실행(저장소 최상위 폴더): bash infra/monitoring/test/usage-exporter.sh   (약 2분)
# 1) 이미지: 베이스 digest 고정, RDS CA 묶음이 저장소 파일과 같음  2) 지표 5개와 값, 라벨  3) 캐시 없음(수집마다 조회)
# 4) 뷰 하나만 권한이 없으면 그 지표만 없음  5) DB 중단·복구  6) TLS 검증(다른 CA나 인증서에 없는 이름이면 실패), 계정은 표를 못 읽음
# 7) 운영과 같은 제한(read_only·cap_drop·메모리 64MB)으로 실행, 로그에 비밀번호 없음
set -uo pipefail
export MSYS_NO_PATHCONV=1 # Windows의 Git Bash가 컨테이너 경로를 바꾸지 않게 한다

cd "$(dirname "$0")/../../.." || exit 1
readonly ID="jg4s-usage-test-$$"
readonly IMAGE="$ID:test"
readonly NET="$ID" DB="$ID-db" EXP="$ID-exp" CERTS="$ID-certs"
readonly MYSQL=mysql:8.4
readonly CURL=curlimages/curl:8.10.1
readonly PW="UsageTest$$Password0Only0Local"
readonly NAMES="jg4seasons_usage_daily_latest_date_timestamp_seconds jg4seasons_usage_enrolled_students jg4seasons_usage_today_completed_lessons jg4seasons_usage_today_listened_students jg4seasons_usage_today_listened_tracks"
FAILS=0
TMP="$(mktemp -d)"

cleanup() {
	docker ps -aq --filter "name=^$ID" | xargs -r docker rm -fv >/dev/null 2>&1
	docker volume rm "$CERTS" >/dev/null 2>&1
	docker network rm "$NET" >/dev/null 2>&1
	docker image rm "$IMAGE" >/dev/null 2>&1
	rm -rf "$TMP"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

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

root() { docker exec -i -e MYSQL_PWD=pre "$DB" mysql -uroot -N -B jg4seasons "$@" 2>&1 | grep -v "Using a password"; }

# exporter <CA 경로> [DB 호스트, 기본 db]: 시험용 DSN으로 운영과 같은 제한에서 켠다
exporter() {
	docker rm -f "$EXP" >/dev/null 2>&1
	docker run -d --name "$EXP" --network "$NET" --read-only --cap-drop ALL --security-opt no-new-privileges -m 64m \
		-e "SQLEXPORTER_TARGET_DSN=mysql://jg4s_usage:$PW@${2:-db}:3306/jg4seasons?tls=custom&tls-ca=$1" \
		-v "$CERTS:/certs:ro" "$IMAGE" >/dev/null
	sleep 3
}
# 응답 본문은 $TMP/metrics에 두고 HTTP 코드를 출력한다(curl은 컨테이너 안에서 돌아 파일을 직접 쓰지 못한다)
scrape() {
	docker run --rm --network "$NET" "$CURL" -s -w '\n%{http_code}' "http://$EXP:9399/metrics" >"$TMP/raw"
	tail -n 1 "$TMP/raw"
	sed '$d' "$TMP/raw" >"$TMP/metrics"
}
# 사용량 지표를 "이름 학원 값" 줄로(값은 정수로)
usage() { awk '/^jg4seasons_usage_/ { split($1, a, "{"); match($1, /academy_id="[0-9]+"/); id = substr($1, RSTART + 12, RLENGTH - 13); printf "%s %s %.0f\n", a[1], id, $2 }' "$TMP/metrics" | sort; }
names() { awk '/^jg4seasons_usage_/ { split($1, a, "{"); print a[1] }' "$TMP/metrics" | sort -u | tr '\n' ' ' | sed 's/ $//'; }
up_value() { awk '/^up\{/ { print $2 }' "$TMP/metrics"; }
# 사용량 지표의 라벨 이름(학원 id 외에는 exporter가 붙이는 target뿐이어야 한다)
label_names() { grep '^jg4seasons_usage_' "$TMP/metrics" | grep -oE '[a-z_]+="' | tr -d '="' | sort -u | tr '\n' ' ' | sed 's/ $//'; }
executions() { root -e "select coalesce(sum(count_execute),0) from performance_schema.prepared_statements_instances where sql_text like '%FROM $1%'"; }

echo "== 이미지 만들기"
docker build -q -t "$IMAGE" infra/monitoring/sql-exporter >"$TMP/build" 2>&1 || {
	tail -5 "$TMP/build"
	echo "FAIL 이미지를 만들지 못했다"
	exit 1
}

echo "== 1. 이미지"
from_pinned() { grep -qE '^FROM [^ ]+:[0-9.]+@sha256:[0-9a-f]{64}$' infra/monitoring/sql-exporter/Dockerfile; }
check "베이스 이미지를 버전과 digest로 고정한다" from_pinned
docker create --name "$ID-copy" "$IMAGE" >/dev/null
# 표준 출력(tar)으로 받는다. Windows의 Git Bash에서도 같은 경로 문제 없이 돈다
docker cp "$ID-copy:/etc/rds-ca.pem" - 2>/dev/null | tar -xOf - >"$TMP/rds-ca.pem"
docker rm "$ID-copy" >/dev/null
check "이미지의 RDS CA 묶음이 저장소 파일과 같다" cmp -s "$TMP/rds-ca.pem" infra/monitoring/sql-exporter/rds-ca.pem
check "RDS CA 묶음에 루트 인증서 3개" equal "$(grep -c 'BEGIN CERTIFICATE' infra/monitoring/sql-exporter/rds-ca.pem)" 3

echo "== 준비: 자체 CA로 서명한 TLS MySQL, V1~, 조회 전용 계정"
docker network create "$NET" >/dev/null
docker volume create "$CERTS" >/dev/null
docker run --rm -v "$CERTS:/c" -w /c --entrypoint bash "$MYSQL" -c '
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=test-ca -keyout ca-key.pem -out ca.pem 2>/dev/null &&
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=other-ca -keyout other-key.pem -out other-ca.pem 2>/dev/null &&
openssl req -newkey rsa:2048 -nodes -subj /CN=db -keyout server-key.pem -out server.csr 2>/dev/null &&
echo subjectAltName=DNS:db >ext &&
openssl x509 -req -in server.csr -CA ca.pem -CAkey ca-key.pem -CAcreateserial -days 1 -extfile ext -out server-cert.pem 2>/dev/null &&
chmod 644 ./*.pem' || {
	echo "FAIL 시험용 인증서를 만들지 못했다"
	exit 1
}
docker run -d --name "$DB" --network "$NET" --network-alias db -v "$CERTS:/certs:ro" \
	-e MYSQL_ROOT_PASSWORD=pre -e MYSQL_DATABASE=jg4seasons "$MYSQL" \
	--ssl-ca=/certs/ca.pem --ssl-cert=/certs/server-cert.pem --ssl-key=/certs/server-key.pem --default-time-zone=+00:00 >/dev/null
db_ready() {
	for _ in $(seq 1 60); do
		docker exec -e MYSQL_PWD=pre "$DB" mysql -uroot -e 'select 1' >/dev/null 2>&1 && return 0
		sleep 2
	done
	return 1
}
db_ready || {
	echo "FAIL MySQL이 켜지지 않았다"
	exit 1
}
for f in $(find src/main/resources/db/migration -name "V*.sql" | sort -V); do
	out="$(root <"$f")" || true
	[[ -z $out ]] || {
		echo "$f: $out" | head -3
		echo "FAIL 마이그레이션"
		exit 1
	}
done
root <infra/monitoring/test/usage-fixture.sql
# 운영 계정과 같은 모양: 뷰 2개만, TLS 필수, 동시 접속 2
root -e "create user jg4s_usage identified by '$PW' require ssl with max_user_connections 2;
grant select on jg4seasons.usage_today to jg4s_usage;
grant select on jg4seasons.usage_daily_latest to jg4s_usage;"

echo "== 2. 지표 5개와 값"
exporter /certs/ca.pem
check "HTTP 200" equal "$(scrape)" 200
check "사용량 지표 이름 5개" equal "$(names)" "$NAMES"
expected="jg4seasons_usage_daily_latest_date_timestamp_seconds 9001 1796050800
jg4seasons_usage_daily_latest_date_timestamp_seconds 9002 $(root -e "select latest_date_timestamp_seconds from usage_daily_latest where academy_id=9002")
jg4seasons_usage_enrolled_students 9001 3
jg4seasons_usage_enrolled_students 9002 1
jg4seasons_usage_today_completed_lessons 9001 1
jg4seasons_usage_today_completed_lessons 9002 0
jg4seasons_usage_today_listened_students 9001 2
jg4seasons_usage_today_listened_students 9002 1
jg4seasons_usage_today_listened_tracks 9001 3
jg4seasons_usage_today_listened_tracks 9002 1"
check "학원별 값(시험 데이터의 예상값)" equal "$(usage)" "$expected"
check "라벨은 academy_id와 exporter의 target뿐" equal "$(label_names)" "academy_id target"
check "up{target=usage} = 1" equal "$(up_value)" 1
running() { [[ $(docker inspect -f '{{.State.Running}} {{.HostConfig.ReadonlyRootfs}} {{.HostConfig.Memory}}' "$EXP") == "true true 67108864" ]]; }
check "읽기 전용·메모리 64MB로 실행 중" running

echo "== 3. 캐시 없음: 수집마다 뷰를 한 번씩 조회"
t0="$(executions usage_today)" l0="$(executions usage_daily_latest)"
scrape >/dev/null
scrape >/dev/null
check "수집 2번에 usage_today 2번" equal "$(($(executions usage_today) - t0))" 2
check "수집 2번에 usage_daily_latest 2번" equal "$(($(executions usage_daily_latest) - l0))" 2

echo "== 4. usage_daily_latest 권한만 없음"
root -e "revoke select on jg4seasons.usage_daily_latest from jg4s_usage"
check "HTTP 200" equal "$(scrape)" 200
check "일별 지표만 없음" equal "$(names)" "jg4seasons_usage_enrolled_students jg4seasons_usage_today_completed_lessons jg4seasons_usage_today_listened_students jg4seasons_usage_today_listened_tracks"
check "연결은 되므로 up = 1(up으로는 알 수 없다)" equal "$(up_value)" 1
root -e "grant select on jg4seasons.usage_daily_latest to jg4s_usage"

echo "== 5. DB 중단·복구"
docker stop "$DB" >/dev/null
check "중단: HTTP 200" equal "$(scrape)" 200
check "중단: 사용량 지표 없음" equal "$(names)" ""
check "중단: up = 0" equal "$(up_value)" 0
docker start "$DB" >/dev/null
db_ready >/dev/null
sleep 3
scrape >/dev/null
check "복구: 지표 5개" equal "$(names)" "$NAMES"

echo "== 6. TLS 검증과 계정 권한"
docker logs "$EXP" >"$TMP/logs" 2>&1
exporter /etc/rds-ca.pem
scrape >/dev/null
check "이미지의 RDS CA로는 시험 DB 인증서를 믿지 않는다(지표 없음)" equal "$(names)" ""
check "그때 up = 0" equal "$(up_value)" 0
x509_logged() { docker logs "$EXP" 2>&1 | grep -q 'x509'; }
check "로그에 인증서 검증 실패" x509_logged
docker logs "$EXP" >>"$TMP/logs" 2>&1
# 같은 CA로 서명했어도 인증서에 없는 이름(여기서는 IP)으로 접속하면 거부한다(운영 DSN은 엔드포인트 이름이어야 한다)
db_ip="$(docker inspect -f "{{(index .NetworkSettings.Networks \"$NET\").IPAddress}}" "$DB")"
exporter /certs/ca.pem "$db_ip"
scrape >/dev/null
check "인증서에 없는 이름(IP)으로 접속하면 지표 없음" equal "$(names)" ""
check "그때 up = 0" equal "$(up_value)" 0
check "로그에 인증서 이름 검증 실패" x509_logged
docker logs "$EXP" >>"$TMP/logs" 2>&1
# as_usage <ssl-mode> <SQL>: 조회 전용 계정으로 실행한 결과(오류 포함) 한 줄
as_usage() {
	docker exec -e MYSQL_PWD="$PW" "$DB" mysql -h db -ujg4s_usage "--ssl-mode=$1" --ssl-ca=/certs/ca.pem -N -e "$2" 2>&1 |
		grep -vE "Using a password|^WARNING:" | head -n 1
}
# expect_error <코드> <ssl-mode> <SQL>
expect_error() {
	local out
	out="$(as_usage "$2" "$3")"
	[[ $out == "ERROR $1 "* ]] && return 0
	echo "     기대: ERROR $1 / 실제: $out"
	return 1
}
check "조회 전용 계정으로 뷰는 읽는다(TLS·인증서 이름 확인)" equal "$(as_usage VERIFY_IDENTITY 'select count(*) from jg4seasons.usage_today')" 2
check "조회 전용 계정은 usage_daily 표를 읽지 못한다(1142)" expect_error 1142 VERIFY_IDENTITY 'select count(*) from jg4seasons.usage_daily'
check "TLS 없이는 접속 거부(1045)" expect_error 1045 DISABLED 'select 1'

echo "== 7. 로그"
no_secret() { [[ -s $TMP/logs ]] && ! grep -q "$PW" "$TMP/logs"; }
check "로그에 비밀번호가 없다(정상·DB 중단·TLS 실패)" no_secret

echo "FAILS=$FAILS"
[[ $FAILS == 0 ]]
