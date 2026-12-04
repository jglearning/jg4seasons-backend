#!/usr/bin/env bash
# 감시 배포(bin/deploy.sh)를 격리된 서버의 실제 Docker·systemd·nftables·Alloy로 확인한다. 로컬에서만 실행한다.
# 실행(저장소 최상위 폴더): bash infra/monitoring/test/deploy-e2e.sh   (1분마다 수집하고 실패할 때까지 기다려 15분쯤 걸린다)
#
# 시험용 서버와 가짜 메타데이터 서버는 lib/test-server.sh에 있다. 이미지는 시험용 서버 안의 저장소에서 실제로 받는다.
# 가짜는 aws 명령(파라미터), 메타데이터 서버, 앱, 지표를 받는 서버, 사용량 exporter다. 실패하는 상황만 짧게 기다린다(100초).
# 사용량 exporter(#107)는 DB 없이 지표 이름만 흉내 내는 가짜 이미지다(실제 exporter와 DB는 usage-exporter.sh가 본다).
set -uo pipefail
export MSYS_NO_PATHCONV=1

cd "$(dirname "$0")/../../.." || exit 1
readonly ID="jg4s-deploy-test-$$"
readonly REGISTRY=127.0.0.1:5000
readonly REPO=$REGISTRY/jg4seasons-monitoring-alloy
readonly EXP_REPO=$REGISTRY/jg4seasons-monitoring-sql-exporter
readonly REGISTRY_IMAGE=registry:2.8.3
readonly GOOD=1111111111111111111111111111111111111111
readonly GOOD2=2222222222222222222222222222222222222222
readonly BROKEN=3333333333333333333333333333333333333333    # 설정 문법이 틀렸다
readonly NO_SCRAPE=4444444444444444444444444444444444444444 # 설정은 맞지만 수집이 실패한다
readonly MISSING=5555555555555555555555555555555555555555   # 저장소에 없다
readonly NO_USAGE=6666666666666666666666666666666666666666  # exporter가 DB에 닿지 못한다(사용량 지표 없음)
readonly OLD105=7777777777777777777777777777777777777777    # exporter가 없는 #105 이미지(라벨 없음, exporter 이미지 없음)
readonly DB_SECRET=DBPW-E2E-ONLY
readonly IMAGES=("$REPO:$GOOD" "$REPO:$GOOD2" "$REPO:$BROKEN" "$REPO:$NO_SCRAPE" "$REPO:$NO_USAGE" "$REPO:$OLD105"
	"$EXP_REPO:$GOOD" "$EXP_REPO:$GOOD2" "$EXP_REPO:$NO_SCRAPE" "$EXP_REPO:$NO_USAGE")
# shellcheck source=infra/monitoring/test/lib/test-server.sh
source infra/monitoring/test/lib/test-server.sh

echo "== 이미지와 시험용 서버 만들기"
docker build -q -t "$REPO:$GOOD" infra/monitoring/image >"$TMP/alloy" 2>&1 || stop_test "Alloy 이미지를 만들지 못했다"
# 원래 이미지에 설정 한 줄만 바꾼다. 셋째 인자는 Dockerfile에 더할 줄
variant() { # <태그> <sed 식> [Dockerfile 줄]
	mkdir -p "$TMP/$1"
	sed "$2" infra/monitoring/image/config.alloy >"$TMP/$1/config.alloy"
	! cmp -s "$TMP/$1/config.alloy" infra/monitoring/image/config.alloy || stop_test "$1의 설정이 바뀌지 않았다"
	printf 'FROM %s\nCOPY --chmod=0444 config.alloy /etc/alloy/config.alloy\n%s\n' "$REPO:$GOOD" "${3:-}" >"$TMP/$1/Dockerfile"
	# 폴더로 이동해서 만든다(Windows의 Docker는 Git Bash의 임시 폴더 경로를 찾지 못한다)
	(cd "$TMP/$1" && docker build -q -t "$REPO:$1" .) >>"$TMP/alloy" 2>&1 || {
		tail -3 "$TMP/alloy"
		stop_test "$1 이미지를 만들지 못했다"
	}
}
# shellcheck disable=SC2016 # sed의 $는 마지막 줄이다
variant "$GOOD2" '$a // second version'
# shellcheck disable=SC2016
variant "$BROKEN" '$a this is not a valid line {'
# 주소는 그대로 두고 수집만 실패하게 한다(지표가 1개보다 많으면 실패). 주소를 바꾸면 down이 아니라 unknown이 된다
variant "$NO_SCRAPE" '/^prometheus.scrape "app" {$/a sample_limit = 1'
# shellcheck disable=SC2016
variant "$NO_USAGE" '$a // exporter without database'
# shellcheck disable=SC2016
variant "$OLD105" '$a // before the usage exporter' 'LABEL org.jg4seasons.usage-exporter=""'

# 가짜 exporter: 실제와 같은 포트(9399)와 지표 이름. DB 접속 정보 환경 변수를 받았을 때만 사용량 지표를 낸다
mkdir -p "$TMP/exporter"
cat >"$TMP/exporter/exporter.py" <<'EOF'
import http.server, os
NAMES = ("enrolled_students", "today_listened_students", "today_listened_tracks", "today_completed_lessons",
         "daily_latest_date_timestamp_seconds")
class Exporter(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        ok = os.environ.get("MODE") == "ok" and os.environ.get("SQLEXPORTER_TARGET_DSN", "").startswith("mysql://")
        lines = ['jg4seasons_usage_%s{academy_id="1"} 3' % n for n in NAMES] if ok else []
        lines.append('up{target="usage"} %d' % ok)
        self.send_response(200); self.end_headers(); self.wfile.write("".join(l + chr(10) for l in lines).encode())
    def log_message(self, *a): pass
http.server.ThreadingHTTPServer(("0.0.0.0", 9399), Exporter).serve_forever()
EOF
exporter_image() { # <태그> <ok|nodb>
	printf 'FROM %s\nENV MODE=%s\nCOPY --chmod=0444 exporter.py /exporter.py\nUSER 65534:65534\nENTRYPOINT ["python3", "/exporter.py"]\n' \
		"$CLIENT" "$2" >"$TMP/exporter/Dockerfile"
	(cd "$TMP/exporter" && docker build -q -t "$EXP_REPO:$1" .) >>"$TMP/alloy" 2>&1 || stop_test "exporter 이미지 $1을 만들지 못했다"
}
docker image inspect "$CLIENT" >/dev/null 2>&1 || docker pull -q "$CLIENT" >/dev/null
for tag in $GOOD $GOOD2 $NO_SCRAPE; do exporter_image "$tag" ok; done
exporter_image "$NO_USAGE" nodb
docker image inspect "$REGISTRY_IMAGE" >/dev/null 2>&1 || docker pull -q "$REGISTRY_IMAGE" >/dev/null
start_server "$REGISTRY_IMAGE" "${IMAGES[@]}"
install_files infra/monitoring/compose.yaml
put infra/monitoring/bin/deploy.sh $DIR/bin/deploy.sh 755
put infra/monitoring/bin/alloy-status.py $DIR/bin/alloy-status.py 755

sh_on <<OUTER || stop_test "배포 환경을 만들지 못했다"
set -e
docker run -d --name registry --restart unless-stopped -p 127.0.0.1:5000:5000 $REGISTRY_IMAGE >/dev/null
for _ in 1 2 3 4 5 6 7 8 9 10; do curl -fsS -o /dev/null http://$REGISTRY/v2/ && break; sleep 1; done
# 저장소에 올린 뒤 지워서, 배포할 때 실제로 받게 한다
for image in ${IMAGES[*]}; do
	docker push -q \$image >/dev/null
	docker image rm \$image >/dev/null
done
umask 077
printf 'ECR_REGISTRY=$REGISTRY\nALLOY_TAG=\n' >$DIR/runtime/compose.env
mkdir -p /opt/jg4seasons/nginx/upstream
echo 'server app-blue:8080;' >/opt/jg4seasons/nginx/upstream/active.conf
cat >/usr/local/bin/aws <<'EOF'
#!/bin/sh
printf '/jg4seasons/monitoring/REMOTE_WRITE_URL\thttp://10.99.0.2:9090/api/v1/write\n'
printf '/jg4seasons/monitoring/REMOTE_WRITE_USER\tuser\n'
printf '/jg4seasons/monitoring/REMOTE_WRITE_TOKEN\t$TOKEN\n'
printf '/jg4seasons/monitoring/LOKI_URL\thttp://10.99.0.2:3100/loki/api/v1/push\n'
printf '/jg4seasons/monitoring/LOKI_USER\tuser\n'
printf '/jg4seasons/monitoring/LOKI_TOKEN\t$TOKEN\n'
printf '/jg4seasons/monitoring/USAGE_DB_DSN\tmysql://jg4s_usage:$DB_SECRET@db.test:3306/jg4seasons?tls=custom&tls-ca=/etc/rds-ca.pem\n'
EOF
# 전송용 로그 폴더(/opt/jg4seasons/nginx/ship)는 만들지 않는다. 없어도 Alloy가 켜지고 지표 배포가 성공해야 한다
chmod 755 /usr/local/bin/aws
systemctl daemon-reload
systemctl enable -q --now jg4s-imds-guard.service jg4s-imds-guard-check.timer
systemctl start jg4s-imds-guard-check.service
OUTER

app_state() { on docker inspect -f '{{.State.Running}} {{.State.StartedAt}} {{.RestartCount}}' jg4seasons-app-blue-1; }
service_state() { # <서비스>: 실행 중인 컨테이너의 이미지 태그와 시작 시각. 없으면 빈칸
	on docker ps -q --filter label=com.docker.compose.project=jg4seasons-monitoring --filter "label=com.docker.compose.service=$1" |
		while read -r id; do on docker inspect -f '{{.Config.Image}} {{.State.StartedAt}}' "$id" </dev/null; done | sed 's/^[^ ]*://'
}
alloy_state() { service_state alloy; }
alloy_tag() { alloy_state | cut -d' ' -f1; }
exporter_state() { service_state usage-exporter; }
exporter_tag() { exporter_state | cut -d' ' -f1; }
no_usage_env() { on test ! -e $DIR/runtime/usage-exporter.env; }
file_tag() { on sed -n 's/^ALLOY_TAG=//p' $DIR/runtime/compose.env; }
APP_BEFORE="$(app_state)"
readonly APP_BEFORE
[[ $APP_BEFORE == true* ]] || stop_test "앱 역할 컨테이너가 켜지지 않았다"

# deploy <이름> <태그> <마지막 줄의 앞부분> [환경 변수...]: 끝날 때마다 앱과 비밀값을 확인한다
deploy() {
	local name="$1" tag="$2" expected="$3" rc=0 began=$SECONDS out last
	shift 3
	out="$(on env JG4S_TEST_ALLOW_HTTP=1 "$@" $DIR/bin/deploy.sh "$tag" 2>&1)" || rc=$?
	last="$(tail -n 1 <<<"$out")"
	echo "     $name: $((SECONDS - began))초, 종료 코드 $rc, $last"
	check "$name: 결과" test "${last#"$expected"}" != "$last"
	if [[ $expected == deployed* ]]; then
		check "$name: 종료 코드 0" equal "$rc" 0
	else
		check "$name: 종료 코드 1" equal "$rc" 1
	fi
	check "$name: 출력은 한 줄이고 비밀값과 주소가 없다" test \
		"$(wc -l <<<"$out") $(grep -cE "$TOKEN|$DB_SECRET|db\.test|10\.99\.0\.2|$REGISTRY" <<<"$out")" = "1 0"
	check "$name: 앱은 다시 시작하지 않았다" equal "$(app_state)" "$APP_BEFORE"
	check "$name: 비밀값의 사본이 남지 않는다" equal \
		"$(on sh -c "ls $DIR/runtime | grep -vxE 'alloy.env|compose.env|usage-exporter.env' | wc -l")" 0
	check "$name: exporter는 Alloy와 같은 태그이거나 없다" same_tag
}
same_tag() {
	local exporter
	exporter="$(exporter_tag)"
	[[ -z $exporter || $exporter == "$(alloy_tag)" ]] && return 0
	echo "     exporter: $exporter / Alloy: $(alloy_tag)"
	return 1
}
# 차단 확인이 다시 성공할 때까지 기다린다(배포하려면 필요하다)
recover_guard() {
	on systemctl restart jg4s-imds-guard.service
	on systemctl start jg4s-imds-guard-check.service
}

echo "== 1. 첫 설치인데 전송이 실패한다"
on sh -c 'echo 503 >/run/sink-code'
deploy "첫 설치 실패" $GOOD "kept none: " FLOW_TIMEOUT_SECONDS=100
check "Alloy가 켜져 있지 않다" equal "$(alloy_tag)" ""
check "exporter가 켜져 있지 않다" equal "$(exporter_tag)" ""
check "태그와 비밀값을 남기지 않는다" on sh -c "grep -qx 'ALLOY_TAG=' $DIR/runtime/compose.env && ! test -e $DIR/runtime/alloy.env"
check "exporter의 비밀값 파일을 남기지 않는다" no_usage_env
on rm /run/sink-code

echo "== 2. 정상 배포"
deploy "정상 배포" $GOOD "deployed $GOOD"
check "새 이미지가 실행 중이다" equal "$(alloy_tag) $(file_tag)" "$GOOD $GOOD"
check "exporter도 같은 SHA로 실행 중이다" equal "$(exporter_tag)" "$GOOD"
check "비밀값 파일의 권한은 600이다" equal "$(on stat -c '%a %U' $DIR/runtime/alloy.env)" "600 root"
check "exporter 비밀값 파일의 권한은 600이고 DB 접속 정보만 있다" equal \
	"$(on sh -c "stat -c '%a %U' $DIR/runtime/usage-exporter.env; cut -d= -f1 $DIR/runtime/usage-exporter.env" | paste -sd' ' -)" \
	"600 root SQLEXPORTER_TARGET_DSN"
check "Alloy의 비밀값 파일에는 DB 접속 정보가 없다" on sh -c "! grep -q '$DB_SECRET' $DIR/runtime/alloy.env"
check "실제로 지표를 받았다" on test -s /run/sink

echo "== 3. 바꾸기 전에 멈추는 경우(실행 중인 컨테이너를 건드리지 않는다)"
before="$(alloy_state) / $(exporter_state)"
deploy "잘못된 설정" $BROKEN "kept $GOOD: 새 이미지의 설정 검사"
deploy "없는 이미지" $MISSING "kept $GOOD: 이미지를 받지 못했다"
on sh -c 'nohup flock /run/lock/jg4seasons-deploy sleep 30 >/dev/null 2>&1 & sleep 1'
deploy "앱 배포 중" $GOOD2 "kept $GOOD: 앱 배포가"
on pkill -f 'flock /run/lock/jg4seasons-deploy'
on pkill -x sleep
check "앱 배포 잠금을 잡고 있지 않다" on flock -n /run/lock/jg4seasons-deploy true
on systemctl stop jg4s-imds-guard-check.timer
deploy "타이머 꺼짐" $GOOD2 "kept $GOOD: 1분마다"
on systemctl start jg4s-imds-guard-check.timer
check "컨테이너가 그대로다" equal "$(alloy_state) / $(exporter_state)" "$before"
check "태그가 그대로다" equal "$(file_tag)" "$GOOD"

echo "== 4. 새 이미지가 앱을 수집하지 못하면 이전 이미지로 되돌린다"
deploy "수집 실패" $NO_SCRAPE "kept $GOOD: 수집·전송·요청 로그 구성 요소를 확인하지 못했다(WAIT: scrape=down" FLOW_TIMEOUT_SECONDS=100
check "이전 이미지가 실행 중이다" equal "$(alloy_tag) $(file_tag)" "$GOOD $GOOD"
check "실패한 컨테이너의 로그를 권한 600으로 남긴다" equal \
	"$(on sh -c "stat -c %a $DIR/state/failed-alloy.log; test -s $DIR/state/failed-alloy.log && echo saved" | paste -sd' ' -)" "600 saved"

echo "== 4b. exporter가 DB에 닿지 못하면(사용량 지표 없음) 두 컨테이너를 이전 이미지로 되돌린다"
deploy "사용량 지표 없음" $NO_USAGE "kept $GOOD: 사용량 지표를 읽지 못했다"
check "이전 이미지가 실행 중이다" equal "$(alloy_tag) $(exporter_tag) $(file_tag)" "$GOOD $GOOD $GOOD"

echo "== 5. 외부 저장소가 503이면 되돌린 뒤에도 실패하고, Alloy는 켜 둔다"
on sh -c 'echo 503 >/run/sink-code'
deploy "외부 장애" $GOOD2 "failed $GOOD: " FLOW_TIMEOUT_SECONDS=100
check "이전 이미지를 켜 두었다" equal "$(alloy_tag)" "$GOOD"
on rm /run/sink-code

echo "== 6. 새 이미지로 바꾸고, 같은 명령으로 이전 SHA로 되돌린다"
deploy "두 번째 배포" $GOOD2 "deployed $GOOD2"
deploy "이전 SHA로 되돌리기" $GOOD "deployed $GOOD"
check "이전 이미지가 실행 중이다" equal "$(alloy_tag) $(file_tag)" "$GOOD $GOOD"

echo "== 6b. exporter가 없는 #105 이미지로 되돌리고, 다시 exporter가 있는 이미지로 배포한다"
deploy "#105 이미지로 되돌리기" $OLD105 "deployed $OLD105"
check "#105 이미지가 실행 중이다" equal "$(alloy_tag) $(file_tag)" "$OLD105 $OLD105"
check "exporter를 지웠다" equal "$(on docker ps -aq --filter label=com.docker.compose.service=usage-exporter)" ""
check "exporter의 비밀값 파일을 지웠다" no_usage_env
deploy "다시 새 이미지" $GOOD "deployed $GOOD"
check "exporter가 다시 실행 중이다" equal "$(alloy_tag) $(exporter_tag)" "$GOOD $GOOD"

echo "== 7. 앱이 메타데이터를 쓰지 못하면 Alloy만 멈춘다"
bridge="br-$(on docker network inspect -f '{{.Id}}' jg4seasons_default | cut -c1-12)"
on nft add table inet test_app
on nft 'add chain inet test_app prerouting { type filter hook prerouting priority raw; }'
on nft add rule inet test_app prerouting iifname "$bridge" ip daddr 169.254.169.254 drop
deploy "앱의 메타데이터 접근 실패" $GOOD2 "failed none: 앱의 메타데이터"
check "Alloy와 exporter를 멈췄다" equal "$(alloy_tag)|$(exporter_tag)" "|"
check "시험에서 넣은 규칙을 바꾸지 않았다" on sh -c 'nft list table inet test_app | grep -q 169.254.169.254'
on nft delete table inet test_app

echo "== 8. 멈춰 있던 Alloy도 정상 배포로 다시 켤 수 있다"
deploy "다시 배포" $GOOD "deployed $GOOD"
check "새로 배포한 이미지가 실행 중이다" equal "$(alloy_tag) $(exporter_tag) $(file_tag)" "$GOOD $GOOD $GOOD"

echo "== 9. 차단 규칙이 없으면 배포하지 않고 Alloy를 멈춘다"
on nft flush table inet jg4s_imds_guard
deploy "차단 규칙 없음" $GOOD2 "failed none: 메타데이터 차단 규칙"
check "Alloy와 exporter가 멈췄다" equal "$(alloy_tag)|$(exporter_tag)" "|"
recover_guard
check "다시 배포할 수 있게 차단을 복구했다" on $DIR/bin/guard-check.sh

echo "FAILS=$FAILS"
[[ $FAILS == 0 ]]
