#!/usr/bin/env bats
# 감시 배포(deploy.sh)의 성공·실패·복구. docker·aws·flock·nsenter·systemctl·sleep과 규칙 확인은 가짜이고, /opt 대신 임시 폴더를 쓴다.
# 실제 Docker와 Alloy로 하는 시험은 deploy.sh의 짝인 deploy-e2e.sh에 있다.

bats_require_minimum_version 1.5.0

NEW=0123456789abcdef0123456789abcdef01234567
OLD=89abcdef0123456789abcdef0123456789abcdef
TOKEN=SECRET-TOKEN-VALUE
# 사용량 exporter의 DB 접속 정보(#107). 비밀번호는 출력과 Alloy의 비밀값 파일에 나오면 안 된다
DSN='mysql://jg4s_usage:DBPASS-SECRET@db.example:3306/jg4seasons?tls=custom&tls-ca=/etc/rds-ca.pem'
USAGE_ENV_NAME=usage-exporter.env

setup() {
	export FAKE="$BATS_TEST_TMPDIR/fake" JG4S_MON_BASE="$BATS_TEST_TMPDIR/mon" JG4S_APP_BASE="$BATS_TEST_TMPDIR/app"
	export JG4S_MON_LOCK="$BATS_TEST_TMPDIR/mon.lock" JG4S_APP_LOCK="$BATS_TEST_TMPDIR/app.lock" FLOW_TIMEOUT_SECONDS=0
	mkdir -p "$FAKE/bin" "$JG4S_MON_BASE"/{bin,runtime,state} "$JG4S_APP_BASE/nginx/upstream"
	printf 'ECR_REGISTRY=registry.example\nALLOY_TAG=\n' >"$JG4S_MON_BASE/runtime/compose.env"
	echo 'server app-green:8080;' >"$JG4S_APP_BASE/nginx/upstream/active.conf"
	: >"$FAKE/calls"
	: >"$FAKE/running"     # 실행 중인 Alloy의 태그
	: >"$FAKE/exp-running" # 실행 중인 사용량 exporter의 태그
	params "https://push.example/api" 12345 "$TOKEN"
	fakes
	export PATH="$FAKE/bin:$PATH"
	SCRIPT="$BATS_TEST_DIRNAME/../bin/deploy.sh"
}

# 파라미터 저장소의 응답(이름<TAB>값). 지표용 3개 + 로그용 3개(ADR 0044) + 사용량 DB 1개(#107).
# 넷째부터 주지 않으면 정상 값. 일곱째가 ABSENT면 그 파라미터가 없다
params() {
	{
		printf '/jg4seasons/monitoring/REMOTE_WRITE_URL\t%s\n' "$1"
		printf '/jg4seasons/monitoring/REMOTE_WRITE_USER\t%s\n' "$2"
		printf '/jg4seasons/monitoring/REMOTE_WRITE_TOKEN\t%s\n' "$3"
		printf '/jg4seasons/monitoring/LOKI_URL\t%s\n' "${4-https://logs.example/push}"
		printf '/jg4seasons/monitoring/LOKI_USER\t%s\n' "${5-67890}"
		printf '/jg4seasons/monitoring/LOKI_TOKEN\t%s\n' "${6-$TOKEN}"
		[[ ${7-$DSN} == ABSENT ]] || printf '/jg4seasons/monitoring/USAGE_DB_DSN\t%s\n' "${7-$DSN}"
	} >"$FAKE/params"
}

# 이전 이미지(Alloy와 사용량 exporter)가 실행 중인 상태
serving_old() {
	sed -i "s/^ALLOY_TAG=.*/ALLOY_TAG=$OLD/" "$JG4S_MON_BASE/runtime/compose.env"
	echo "$OLD" >"$FAKE/running"
	echo "OLD-ENV" >"$JG4S_MON_BASE/runtime/alloy.env"
	chmod 600 "$JG4S_MON_BASE/runtime/alloy.env"
	echo "$OLD" >"$FAKE/exp-running"
	echo "OLD-DSN" >"$JG4S_MON_BASE/runtime/$USAGE_ENV_NAME"
	chmod 600 "$JG4S_MON_BASE/runtime/$USAGE_ENV_NAME"
}

# 사용량 exporter가 없는 #105 이미지(라벨 없음)가 실행 중인 상태
serving_105() {
	serving_old
	: >"$FAKE/exp-running"
	rm "$JG4S_MON_BASE/runtime/$USAGE_ENV_NAME"
	touch "$FAKE/no-label-$OLD"
}

# 파일로 실패를 만든다. 이름이 "<종류>-<태그>"면 그 태그의 컨테이너가 실행 중일 때만 실패한다
break_it() { touch "$FAKE/$1"; }

fakes() {
	cat >"$FAKE/bin/docker" <<'EOF'
#!/usr/bin/env bash
echo "docker $*" >>"$FAKE/calls"
running="$(cat "$FAKE/running")"
exp="$(cat "$FAKE/exp-running")"
id="${*: -1}" # 컨테이너 id나 이미지는 마지막 인자다
# 공개 로그에 남으면 안 되는 내용. deploy.sh는 이것을 출력하지 않아야 한다
echo "DOCKER-STDERR 123456789012.dkr.ecr" >&2
case "$1" in
ps)
	if [[ "$*" == *"com.docker.compose.project=jg4seasons-monitoring"* && "$*" == *"com.docker.compose.service=alloy"* ]]; then
		[[ -f $FAKE/ps-fails ]] && exit 1
		[[ -z $running ]] || echo alloy-id
	elif [[ "$*" == *"com.docker.compose.project=jg4seasons-monitoring"* && "$*" == *"com.docker.compose.service=usage-exporter"* ]]; then
		[[ -f $FAKE/ps-fails ]] && exit 1
		# 새 컨테이너를 켠 뒤부터 exporter 목록만 읽지 못한다
		[[ -f $FAKE/exp-ps-fails-after-up ]] && grep -q '^UP ' "$FAKE/calls" && exit 1
		[[ -z $exp ]] || echo exp-id
	elif [[ "$*" == *"com.docker.compose.project=jg4seasons "* && "$*" == *"com.docker.compose.service=app-"* ]]; then
		[[ "$*" =~ service=(app-[a-z]+) ]] && echo "${BASH_REMATCH[1]}-id"
	fi ;;
inspect)
	if [[ $id == exp-id ]]; then
		tag="$exp" name=jg4seasons-monitoring-sql-exporter pid=300 ip=172.20.0.3 crash="crash-exp-$exp"
	else
		tag="$running" name=jg4seasons-monitoring-alloy pid=100 ip=172.20.0.2 crash="crash-$running"
	fi
	case "$*" in
	*Config.Image*) echo "registry.example/$name:$tag" ;;
	*RestartCount*) if [[ -f $FAKE/$crash ]]; then echo "false true 3"; else echo "true false 0"; fi ;;
	*State.Pid*app-*) echo 200 ;;
	*State.Pid*) echo "$pid" ;;
	*IPAddress*) echo "$ip" ;;
	esac ;;
image)
	# 이미지의 사용량 exporter 라벨(#107). #107 이전 이미지(예: #105)에는 없다
	[[ -f $FAKE/label-fails ]] && exit 1
	[[ -f $FAKE/no-label-${id##*:} ]] || echo 1 ;;
pull)
	[[ -f $FAKE/pull-fails ]] && exit 1
	[[ $id == *sql-exporter* && -f $FAKE/exp-pull-fails ]] && exit 1 ;;
run) [[ -f $FAKE/validate-fails ]] && exit 1 ;;
logs) echo "ALLOY-LOG $TOKEN_IN_LOG" ;;
stop | kill | rm)
	[[ -f $FAKE/$1-fails ]] && exit 1
	if [[ $id == exp-id ]]; then : >"$FAKE/exp-running"; elif [[ $id == alloy-id ]]; then : >"$FAKE/running"; fi ;;
compose)
	tag="$(grep '^ALLOY_TAG=' "$JG4S_MON_BASE/runtime/compose.env" | cut -d= -f2)"
	case " $* " in
	*" up "*)
		if [[ " $* " == *" usage-exporter "* ]]; then
			cat "$JG4S_MON_BASE/runtime/usage-exporter.env" >"$FAKE/env-used-exp-$tag" 2>/dev/null || echo NONE >"$FAKE/env-used-exp-$tag"
			echo "UP-EXP $tag" >>"$FAKE/calls"
			echo "$tag" >"$FAKE/exp-running"
		fi
		if [[ " $* " == *" alloy "* ]]; then
			cat "$JG4S_MON_BASE/runtime/alloy.env" >"$FAKE/env-used-$tag"
			echo "UP $tag" >>"$FAKE/calls"
			[[ -f $FAKE/up-fails-$tag ]] && { [[ -f $FAKE/up-leaves-old ]] || : >"$FAKE/running"; exit 1; }
			echo "$tag" >"$FAKE/running"
		fi ;;
	esac ;;
esac
exit 0
EOF
	cat >"$FAKE/bin/aws" <<'EOF'
#!/usr/bin/env bash
echo "aws $*" >>"$FAKE/calls"
echo "AWS-STDERR arn:aws:sts::123456789012:role" >&2
[[ -f $FAKE/aws-fails ]] && exit 1
cat "$FAKE/params"
EOF
	# 자기 잠금은 파일 번호로, 앱 잠금은 경로로 잡는다
	cat >"$FAKE/bin/flock" <<'EOF'
#!/usr/bin/env bash
echo "flock $*" >>"$FAKE/calls"
if [[ "$*" == *"$JG4S_APP_LOCK"* ]]; then
	n=$(($(cat "$FAKE/app-locks" 2>/dev/null || echo 0) + 1)); echo "$n" >"$FAKE/app-locks"
	[[ $n == "${FAKE_APP_BUSY_ON:-0}" ]] && exit 1
	exit 0
fi
[[ -f $FAKE/mon-busy ]] && exit 1
exit 0
EOF
	cat >"$FAKE/bin/nsenter" <<'EOF'
#!/usr/bin/env bash
echo "nsenter $*" >>"$FAKE/calls"
running="$(cat "$FAKE/running")"
exp="$(cat "$FAKE/exp-running")"
case "$*" in
*"-t 200 "*curl*)
	[[ -f $FAKE/app-meta-fails ]] && { printf '000 0.000000'; exit 28; }
	printf '200 0.000200' ;;
*"http://172.20.0.3:9399/metrics"*)
	# 사용량 exporter의 지표. DB에 닿지 못하면 up 0만 있다. exporter에 연결하지 못하면 curl의 7
	[[ -f $FAKE/usage-unreachable-$exp ]] && { echo "curl: (7) Failed to connect" >&2; exit 7; }
	[[ -f $FAKE/usage-fails-$exp ]] && { echo 'up{target="usage"} 0'; exit 0; }
	for name in enrolled_students today_listened_students today_listened_tracks today_completed_lessons daily_latest_date_timestamp_seconds; do
		[[ -f $FAKE/usage-without-$name-$exp ]] || echo "jg4seasons_usage_$name{academy_id=\"ACADEMY-7\"} 3"
	done
	echo 'up{target="usage"} 1' ;;
*"-t 300 "*curl*)
	[[ -f $FAKE/meta-open-exp-$exp ]] && { printf '401 0.000200'; exit 0; }
	printf '000 0.000000'; exit 28 ;;
*"-t 300 "*"route get"*)
	if [[ -f $FAKE/route-app-exp-$exp ]]; then
		echo "169.254.169.254 via 172.19.0.1 dev eth1 src 172.19.0.4 uid 0"
	else
		echo "169.254.169.254 via 172.20.0.1 dev eth0 src 172.20.0.3 uid 0"
	fi ;;
*curl*)
	[[ -f $FAKE/probe-broken-$running ]] && exit 127
	[[ -f $FAKE/meta-open-$running ]] && { printf '401 0.000200'; exit 0; }
	[[ -f $FAKE/meta-connects-$running ]] && { printf '000 0.000200'; exit 28; }
	printf '000 0.000000'; exit 28 ;;
*"route get"*)
	if [[ -f $FAKE/route-app-$running ]]; then
		echo "169.254.169.254 via 172.19.0.1 dev eth1 src 172.19.0.3 uid 0"
	else
		echo "169.254.169.254 via 172.20.0.1 dev eth0 src 172.20.0.2 uid 0"
	fi ;;
*alloy-status.py*)
	# 요청을 받는 슬롯(active.conf)을 물어야 OK를 준다
	active="$(sed -n 's/^server app-\([a-z]*\):8080;$/\1/p' "$JG4S_APP_BASE/nginx/upstream/active.conf")"
	[[ "$*" == *" $active" ]] || { echo "WAIT: scrape=unknown sent=0 failed=0 logs=healthy"; exit 1; }
	# 켠 직후처럼 처음 몇 번은 아직 수집 전이다
	if [[ -f $FAKE/waits-left ]] && (( $(cat "$FAKE/waits-left") > 0 )); then
		echo $(($(cat "$FAKE/waits-left") - 1)) >"$FAKE/waits-left"
		echo "WAIT: scrape=unknown sent=0 failed=0 logs=healthy"; exit 1
	fi
	[[ -f $FAKE/rejected-$running ]] && { echo "FAILED: scrape=up sent=0 failed=1890 logs=healthy"; exit 2; }
	[[ -f $FAKE/flow-fails-$running ]] && { echo "WAIT: scrape=down sent=15 failed=0 logs=healthy"; exit 1; }
	[[ -f $FAKE/logs-fail-$running ]] && { echo "WAIT: scrape=up sent=151 failed=0 logs=unhealthy"; exit 1; }
	[[ -f $FAKE/rules-vanish-$running ]] && touch "$FAKE/no-rules"
	echo "OK: scrape=up sent=151 failed=0 logs=healthy" ;;
esac
exit 0
EOF
	cat >"$FAKE/bin/systemctl" <<'EOF'
#!/usr/bin/env bash
echo "systemctl $*" >>"$FAKE/calls"
case "$*" in
*is-active*) [[ ! -f $FAKE/timer-off ]]; exit ;;
*"-p Result"*) if [[ -f $FAKE/last-check-failed ]]; then echo exit-code; else echo success; fi ;;
*ExecMainExitTimestamp*)
	[[ -f $FAKE/never-checked ]] && { echo; exit 0; }
	[[ -f $FAKE/old-check ]] && { echo "@$(($(date +%s) - 200))"; exit 0; }
	echo "@$(($(date +%s) - 30))" ;;
esac
exit 0
EOF
	printf '#!/bin/sh\nexit 0\n' >"$FAKE/bin/sleep"
	# 실제 guard-check.sh처럼 규칙이 없으면 Alloy를 멈춘다
	cat >"$JG4S_MON_BASE/bin/guard-check.sh" <<'EOF'
#!/usr/bin/env bash
echo "guard-check" >>"$FAKE/calls"
[[ -f $FAKE/no-rules ]] || { echo "OK"; exit 0; }
echo "FAILED"
[[ -f $FAKE/stop-fails ]] || : >"$FAKE/running"
[[ -f $FAKE/stop-fails ]] || : >"$FAKE/exp-running"
exit 1
EOF
	: >"$JG4S_MON_BASE/bin/alloy-status.py"
	chmod +x "$FAKE/bin/"* "$JG4S_MON_BASE/bin/guard-check.sh"
	export TOKEN_IN_LOG="$TOKEN"
}

deploy() {
	run bash "$SCRIPT" "$@"
	# 어떤 경우에도 공개 로그에 남으면 안 되는 것
	[[ $output != *"$TOKEN"* && $output != *push.example* && $output != *STDERR* && $output != *123456789012* ]]
	# DB 비밀번호와 exporter 지표의 학원 id도 남기지 않는다
	[[ $output != *DBPASS* && $output != *db.example* && $output != *ACADEMY-7* ]]
	# 어떤 경우에도 앱의 컨테이너를 바꾸지 않는다
	run_count="$(grep -cE '^docker (compose.* -p jg4seasons |(stop|kill|rm|restart|start|update).*app-)' "$FAKE/calls" || true)"
	[ "$run_count" = 0 ]
	# 이전 비밀값의 사본과 임시 파일이 남지 않는다(compose.env, alloy.env, usage-exporter.env)
	[ "$(find "$JG4S_MON_BASE/runtime" -type f | wc -l)" -le 3 ]
}

last_line() { printf '%s\n' "$output" | tail -n 1; }
running() { cat "$FAKE/running"; }
exp_running() { cat "$FAKE/exp-running"; }
usage_env() { cat "$JG4S_MON_BASE/runtime/$USAGE_ENV_NAME"; }
all_stopped() { # Alloy와 사용량 exporter 모두 멈췄다
	[ -z "$(running)" ]
	[ -z "$(exp_running)" ]
}
tag() { grep '^ALLOY_TAG=' "$JG4S_MON_BASE/runtime/compose.env" | cut -d= -f2; }
not_swapped() { run ! grep -qE '^(UP|docker (stop|kill|rm -f exp-id))' "$FAKE/calls"; }
old_is_kept() { # 이전 컨테이너, 태그, 비밀값이 그대로다. #105 이미지면 exporter와 그 비밀값 파일이 없다
	[ "$(running)" = "$OLD" ]
	[ "$(tag)" = "$OLD" ]
	[ "$(cat "$JG4S_MON_BASE/runtime/alloy.env")" = OLD-ENV ]
	if [[ -f $FAKE/no-label-$OLD ]]; then
		[ -z "$(exp_running)" ]
		[ ! -e "$JG4S_MON_BASE/runtime/$USAGE_ENV_NAME" ]
	else
		[ "$(exp_running)" = "$OLD" ]
		[ "$(usage_env)" = OLD-DSN ]
	fi
}

@test "첫 배포: 비밀값을 권한 600으로 만들고 새 이미지를 켠다" {
	deploy "$NEW"
	[ "$status" -eq 0 ]
	[ "$(last_line)" = "deployed $NEW" ]
	[ "$(running)" = "$NEW" ]
	[ "$(tag)" = "$NEW" ]
	[ "$(stat -c %a "$JG4S_MON_BASE/runtime/alloy.env")" = 600 ]
	grep -qx "REMOTE_WRITE_TOKEN=$TOKEN" "$JG4S_MON_BASE/runtime/alloy.env"
	grep -qx "LOKI_TOKEN=$TOKEN" "$JG4S_MON_BASE/runtime/alloy.env"
	[ "$(wc -l <"$JG4S_MON_BASE/runtime/alloy.env")" -eq 6 ]
	grep -q '^ECR_REGISTRY=registry.example$' "$JG4S_MON_BASE/runtime/compose.env"
}

@test "첫 배포: 사용량 exporter도 같은 SHA로 켜고 DB 접속 정보는 exporter의 파일에만 둔다" {
	deploy "$NEW"
	[ "$(last_line)" = "deployed $NEW" ]
	[ "$(exp_running)" = "$NEW" ]
	grep -q "^docker pull --quiet registry.example/jg4seasons-monitoring-sql-exporter:$NEW$" "$FAKE/calls"
	[ "$(stat -c %a "$JG4S_MON_BASE/runtime/$USAGE_ENV_NAME")" = 600 ]
	[ "$(usage_env)" = "SQLEXPORTER_TARGET_DSN=$DSN" ]
	run ! grep -qE 'USAGE_DB_DSN|DBPASS' "$JG4S_MON_BASE/runtime/alloy.env"
	run ! grep -qF "$TOKEN" "$JG4S_MON_BASE/runtime/$USAGE_ENV_NAME"
	# exporter의 지표를 Alloy의 네트워크에서 직접 읽어 본다
	grep -qE '^nsenter -t 100 -n curl .*http://172.20.0.3:9399/metrics' "$FAKE/calls"
}

@test "다음 배포: 이전 이미지를 새 이미지로 바꾼다. 이전 SHA로 되돌릴 때도 같은 명령이다" {
	serving_old
	deploy "$NEW"
	[ "$(last_line)" = "deployed $NEW" ]
	[ "$(running)" = "$NEW" ]
	[ "$(exp_running)" = "$NEW" ]
	deploy "$OLD"
	[ "$status" -eq 0 ]
	[ "$(last_line)" = "deployed $OLD" ]
	[ "$(running)" = "$OLD" ]
	[ "$(exp_running)" = "$OLD" ]
}

@test "사용량 DB 접속 정보가 없거나 비었거나 인증서를 확인하지 않으면 바꾸지 않는다" {
	serving_old
	local value
	for value in ABSENT "" "mysql://jg4s_usage:DBPASS-SECRET@db.example:3306/jg4seasons" \
		"mysql://jg4s_usage:DBPASS-SECRET@db.example:3306/jg4seasons?tls=skip-verify" \
		"mysql://jg4s_usage:DBPASS-SECRET@db.example:3306/jg4seasons?tls=preferred&x=tls=custom" \
		"postgres://jg4s_usage:DBPASS-SECRET@db.example/jg4seasons?tls=custom"; do
		params "https://push.example/api" 12345 "$TOKEN" https://logs.example/push 67890 "$TOKEN" "$value"
		deploy "$NEW"
		[ "$status" -eq 1 ]
		[[ "$(last_line)" == "kept $OLD: "*USAGE_DB_DSN* ]]
	done
	not_swapped
	old_is_kept
}

@test "사용량 exporter 이미지를 받지 못하거나 라벨을 읽지 못하면 바꾸지 않는다" {
	serving_old
	break_it exp-pull-fails
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "*"사용량 exporter 이미지"* ]]
	rm "$FAKE/exp-pull-fails"
	break_it label-fails
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "*"라벨"* ]]
	not_swapped
	old_is_kept
}

@test "사용량 지표를 읽지 못하면 두 컨테이너를 이전 이미지로 되돌린다" {
	local problem
	for problem in "usage-fails-$NEW" "usage-without-today_listened_tracks-$NEW"; do
		serving_old
		break_it "$problem"
		deploy "$NEW"
		[ "$status" -eq 1 ]
		[[ "$(last_line)" == "kept $OLD: "*"사용량 지표"* ]]
		grep -q "^UP-EXP $NEW$" "$FAKE/calls"
		old_is_kept
		[ "$(cat "$FAKE/env-used-exp-$OLD")" = OLD-DSN ]
		rm "$FAKE/$problem" "$FAKE/env-used-exp-$OLD"
		: >"$FAKE/calls"
	done
}

# 리뷰(#107): 원인마다 확인할 곳이 달라 출력에서 나눈다(값과 학원 id는 출력하지 않는다)
@test "사용량 지표 확인 실패는 원인을 나눠 알린다" {
	local item problem want
	for item in "usage-unreachable-$NEW|exporter에 연결하지 못함(curl 7)" "usage-fails-$NEW|exporter가 DB에 연결하지 못함" \
		"usage-without-today_listened_tracks-$NEW|없는 지표 1개"; do
		problem="${item%%|*}" want="${item#*|}"
		serving_old
		break_it "$problem"
		deploy "$NEW"
		[ "$status" -eq 1 ]
		[[ "$(last_line)" == "kept $OLD: "*"사용량 지표"*"$want"* ]]
		rm "$FAKE/$problem"
		: >"$FAKE/calls"
	done
}

@test "되돌린 exporter의 사용량 지표도 없으면 켜 둔 채 failed로 끝낸다(DB 쪽 문제일 수 있다)" {
	serving_old
	break_it "usage-fails-$NEW"
	break_it "usage-fails-$OLD"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "failed $OLD: "*"사용량 지표"* ]]
	old_is_kept
}

@test "exporter가 없던 상태에서 실패하면 새 exporter와 그 비밀값 파일을 지운다" {
	serving_105
	break_it "usage-fails-$NEW"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "* ]]
	grep -q '^docker rm -f exp-id$' "$FAKE/calls"
	old_is_kept
}

@test "exporter가 없는 이미지(#105)로 되돌리면 exporter와 그 비밀값 파일을 지우고 배포한다" {
	serving_old
	touch "$FAKE/no-label-$NEW"
	deploy "$NEW"
	[ "$status" -eq 0 ]
	[ "$(last_line)" = "deployed $NEW" ]
	# 라벨은 Alloy 이미지에서 읽는다(가짜 docker는 태그만 보므로 여기서 이미지 이름을 확인한다)
	grep -q "^docker image inspect .*jg4seasons-monitoring-alloy:$NEW$" "$FAKE/calls"
	[ "$(running)" = "$NEW" ]
	[ -z "$(exp_running)" ]
	[ ! -e "$JG4S_MON_BASE/runtime/$USAGE_ENV_NAME" ]
	run ! grep -q 'sql-exporter' "$FAKE/calls"
	run ! grep -q '^UP-EXP' "$FAKE/calls"
	# DB 접속 정보 파라미터가 없어도 된다
	serving_old
	params "https://push.example/api" 12345 "$TOKEN" https://logs.example/push 67890 "$TOKEN" ABSENT
	deploy "$NEW"
	[ "$(last_line)" = "deployed $NEW" ]
	[ -z "$(exp_running)" ]
}

@test "exporter가 없는 이미지에서 exporter가 있는 이미지로 배포한다" {
	serving_105
	deploy "$NEW"
	[ "$status" -eq 0 ]
	[ "$(last_line)" = "deployed $NEW" ]
	[ "$(exp_running)" = "$NEW" ]
	[ "$(usage_env)" = "SQLEXPORTER_TARGET_DSN=$DSN" ]
}

@test "새 exporter의 차단이나 기본 경로가 잘못되거나 재시작하면 두 컨테이너를 되돌린다" {
	local problem
	for problem in meta-open-exp route-app-exp crash-exp; do
		serving_old
		break_it "$problem-$NEW"
		deploy "$NEW"
		[ "$status" -eq 1 ]
		[[ "$(last_line)" == "kept $OLD: "*"사용량 exporter"* ]]
		grep -q "^UP-EXP $NEW$" "$FAKE/calls"
		old_is_kept
		rm "$FAKE/$problem-$NEW"
		: >"$FAKE/calls"
	done
}

@test "되돌린 exporter의 차단을 확인하지 못하면 둘 다 멈추고 failed none으로 끝낸다" {
	serving_old
	break_it "flow-fails-$NEW"
	break_it "meta-open-exp-$OLD"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "failed none: "*"사용량 exporter"* ]]
	all_stopped
}

@test "실행 중인 exporter의 태그가 Alloy와 다르면 시작하지 않는다" {
	serving_old
	echo "$NEW" >"$FAKE/exp-running"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "*"exporter"* ]]
	not_swapped
}

@test "태그가 커밋 SHA가 아니면 아무것도 하지 않는다" {
	serving_old
	for bad in "" latest "${NEW:1}" "${NEW}0" "${NEW^^}" "$NEW;id"; do
		deploy "$bad"
		[ "$status" -eq 1 ]
		[[ "$(last_line)" == "kept "* ]]
	done
	run ! grep -qE '^(aws|UP|docker (compose|run|stop|kill))' "$FAKE/calls"
	old_is_kept
}

@test "다른 감시 배포가 실행 중이면 시작하지 않는다" {
	serving_old
	break_it mon-busy
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "* ]]
	run ! grep -q '^aws' "$FAKE/calls"
	old_is_kept
}

@test "앱 배포가 실행 중이면 시작하지 않는다" {
	serving_old
	FAKE_APP_BUSY_ON=1 deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "*"앱 배포"* ]]
	run ! grep -q '^aws' "$FAKE/calls"
	old_is_kept
}

@test "바꾸기 직전에 앱 배포가 시작됐으면 기존 컨테이너를 그대로 둔다" {
	serving_old
	FAKE_APP_BUSY_ON=2 deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "*"앱 배포"* ]]
	not_swapped
	old_is_kept
}

@test "앱 배포 잠금은 확인한 뒤 바로 놓는다" {
	deploy "$NEW"
	[ "$(grep -c "^flock -n $JG4S_APP_LOCK true$" "$FAKE/calls")" -eq 2 ]
	[ "$(grep -c "$JG4S_APP_LOCK" "$FAKE/calls")" -eq 2 ]
}

@test "compose.env나 active.conf를 알 수 없으면 시작하지 않는다" {
	serving_old
	echo 'server somewhere:8080;' >"$JG4S_APP_BASE/nginx/upstream/active.conf"
	deploy "$NEW"
	[[ "$(last_line)" == "kept $OLD: active.conf"* ]]
	echo 'server app-green:8080;' >"$JG4S_APP_BASE/nginx/upstream/active.conf"
	sed -i '/ECR_REGISTRY/d' "$JG4S_MON_BASE/runtime/compose.env"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: compose.env"* ]]
	not_swapped
}

@test "실행 중인 Alloy를 조회하지 못하면 시작하지 않는다" {
	serving_old
	break_it ps-fails
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept "* ]]
	not_swapped
}

@test "확인 타이머가 꺼져 있거나 최근 확인이 실패했거나 오래됐으면 시작하지 않는다" {
	serving_old
	for problem in timer-off last-check-failed never-checked old-check; do
		break_it "$problem"
		deploy "$NEW"
		[ "$status" -eq 1 ]
		[[ "$(last_line)" == "kept $OLD: "*"확인"* ]]
		rm "$FAKE/$problem"
	done
	not_swapped
	old_is_kept
}

@test "차단 규칙이 없으면 새 이미지를 켜지 않는다(첫 배포는 kept none)" {
	break_it no-rules
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept none: "*"차단"* ]]
	run ! grep -q '^UP' "$FAKE/calls"
}

@test "차단 규칙이 없어 실행 중이던 Alloy가 멈췄으면 failed none으로 알린다" {
	serving_old
	break_it no-rules
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "failed none: "*"차단"* ]]
	all_stopped
	run ! grep -q '^UP' "$FAKE/calls"
}

@test "파라미터가 빠졌거나 비었거나 쓸 수 없는 글자가 있으면 기존 alloy.env를 유지한다" {
	serving_old
	local value
	# shellcheck disable=SC2016 # 글자 그대로 넣어야 한다
	for value in "" " " "$TOKEN b" "$TOKEN\"b" "$TOKEN'b" "$TOKEN\$b" "$TOKEN\`b" "$TOKEN\\b" "$TOKEN#b"; do
		params "https://push.example/api" 12345 "$value"
		deploy "$NEW"
		[ "$status" -eq 1 ]
		[[ "$(last_line)" == "kept $OLD: "*REMOTE_WRITE_TOKEN* ]]
	done
	params "https://push.example/api" 12345 "$TOKEN"
	sed -i '/REMOTE_WRITE_USER/d' "$FAKE/params"
	deploy "$NEW"
	[[ "$(last_line)" == "kept $OLD: "*REMOTE_WRITE_USER* ]]
	not_swapped
	old_is_kept
}

@test "로그용 파라미터가 빠졌거나 비었거나 쓸 수 없는 글자가 있으면 기존 alloy.env를 유지한다" {
	serving_old
	local name
	for name in LOKI_URL LOKI_USER LOKI_TOKEN; do
		params "https://push.example/api" 12345 "$TOKEN"
		sed -i "/\/$name\t/d" "$FAKE/params"
		deploy "$NEW"
		[ "$status" -eq 1 ]
		[[ "$(last_line)" == "kept $OLD: "*"$name"* ]]
	done
	params "https://push.example/api" 12345 "$TOKEN" https://logs.example/push 67890 ""
	deploy "$NEW"
	[[ "$(last_line)" == "kept $OLD: "*LOKI_TOKEN* ]]
	params "https://push.example/api" 12345 "$TOKEN" https://logs.example/push 67890 "$TOKEN#b"
	deploy "$NEW"
	[[ "$(last_line)" == "kept $OLD: "*LOKI_TOKEN* ]]
	[[ "$output" != *"$TOKEN"* ]]
	not_swapped
	old_is_kept
}

@test "파라미터의 줄바꿈, 모르는 이름, 겹친 이름은 거부하고 값을 출력하지 않는다" {
	serving_old
	printf '%s\n' "$TOKEN" >>"$FAKE/params"
	deploy "$NEW"
	[[ "$(last_line)" == "kept $OLD: "*"줄바꿈"* ]]
	params "https://push.example/api" 12345 "$TOKEN"
	printf '/jg4seasons/monitoring/OTHER\tx\n' >>"$FAKE/params"
	deploy "$NEW"
	[[ "$(last_line)" == "kept $OLD: "*OTHER* ]]
	params "https://push.example/api" 12345 "$TOKEN"
	printf '/jg4seasons/monitoring/REMOTE_WRITE_USER\tx\n' >>"$FAKE/params"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "*REMOTE_WRITE_USER* ]]
	not_swapped
	old_is_kept
}

@test "https가 아닌 전송 주소는 거부한다" {
	serving_old
	params "http://push.example/api" 12345 "$TOKEN"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "*REMOTE_WRITE_URL* ]]
	params "https://push.example/api" 12345 "$TOKEN" http://logs.example/push
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "*LOKI_URL* ]]
	old_is_kept
}

@test "파라미터를 읽지 못하면 시작하지 않는다" {
	serving_old
	break_it aws-fails
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "* ]]
	old_is_kept
}

@test "이미지를 받지 못하거나 설정 검사에 실패하면 실행 중인 컨테이너를 유지한다" {
	serving_old
	for problem in pull-fails validate-fails; do
		break_it "$problem"
		deploy "$NEW"
		[ "$status" -eq 1 ]
		[[ "$(last_line)" == "kept $OLD: "* ]]
		rm "$FAKE/$problem"
		not_swapped
		old_is_kept
	done
}

@test "설정 검사는 비밀값과 네트워크 없이 실행한다" {
	deploy "$NEW"
	grep -E '^docker run ' "$FAKE/calls" | grep -q -- '--network none'
	run ! grep -E '^docker run .*(--env-file|-e )' "$FAKE/calls"
}

@test "새 컨테이너의 차단이나 기본 경로가 잘못되면 이전 이미지로 되돌린다" {
	local problem
	for problem in meta-open meta-connects probe-broken route-app; do
		serving_old
		break_it "$problem-$NEW"
		deploy "$NEW"
		[ "$status" -eq 1 ]
		[[ "$(last_line)" == "kept $OLD: "* ]]
		grep -q "^UP $NEW$" "$FAKE/calls"
		old_is_kept
		[ "$(cat "$FAKE/env-used-$OLD")" = OLD-ENV ]
		if [[ $problem == route-app ]]; then
			[[ "$(last_line)" == *"기본 경로"* ]]
		else
			[[ "$(last_line)" == *"메타데이터 차단을 확인하지 못했다"* ]]
		fi
		# 고장을 하나씩만 넣는다. 남겨 두면 다음 고장 대신 앞의 고장을 잡는다
		rm "$FAKE/$problem-$NEW" "$FAKE/env-used-$OLD"
		: >"$FAKE/calls"
	done
}

@test "수집이나 전송이 실패하면 이전 이미지로 되돌리고 다시 확인한다" {
	serving_old
	break_it "flow-fails-$NEW"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "*"scrape=down sent=15"* ]]
	old_is_kept
	# 되돌린 뒤에도 차단, 기본 경로, 수집·전송을 다시 본다
	sed -n "/^UP $OLD$/,\$p" "$FAKE/calls" >"$FAKE/after"
	grep -q guard-check "$FAKE/after"
	grep -q 'route get' "$FAKE/after"
	grep -q 'curl' "$FAKE/after"
	grep -q 'alloy-status.py' "$FAKE/after"
}

@test "로그 구성 요소가 정상이 아니면 이전 이미지로 되돌린다" {
	serving_old
	break_it "logs-fail-$NEW"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "*"logs=unhealthy"* ]]
	old_is_kept
}

@test "처음에는 수집 전이어도 기다렸다가 성공하면 배포한다" {
	serving_old
	echo 2 >"$FAKE/waits-left"
	FLOW_TIMEOUT_SECONDS=9999 deploy "$NEW"
	[ "$status" -eq 0 ]
	[ "$(last_line)" = "deployed $NEW" ]
	# WAIT 두 번 뒤 OK(처음 확인), 마지막 확인은 하지 않는다
	[ "$(grep -c 'alloy-status.py' "$FAKE/calls")" -ge 3 ]
	[ "$(cat "$FAKE/waits-left")" = 0 ]
}

@test "요청을 받는 슬롯이 blue면 blue의 수집을 본다" {
	serving_old
	echo 'server app-blue:8080;' >"$JG4S_APP_BASE/nginx/upstream/active.conf"
	deploy "$NEW"
	[ "$status" -eq 0 ]
	[ "$(last_line)" = "deployed $NEW" ]
	grep -qE 'alloy-status.py blue$' "$FAKE/calls"
	run ! grep -qE 'alloy-status.py green$' "$FAKE/calls"
}

@test "되돌릴 시간이 모자라면 이전 이미지를 켜지 않고 태그와 비밀값만 되돌린다" {
	serving_old
	break_it "flow-fails-$NEW"
	JG4S_TIME_BUDGET=100 deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "failed none: "*"시간"* ]]
	all_stopped
	run ! grep -q "^UP $OLD$" "$FAKE/calls"
	[ "$(tag)" = "$OLD" ]
	[ "$(cat "$JG4S_MON_BASE/runtime/alloy.env")" = OLD-ENV ]
	[ "$(usage_env)" = OLD-DSN ]
}

# 리뷰(#107): 한쪽 목록을 읽지 못해도 읽은 컨테이너는 멈춘다. 다 멈췄는지 확인하지 못했으니 멈췄다고 하지 않는다
@test "exporter 목록만 읽지 못해도 Alloy는 멈추고 멈추지 못했다고 알린다" {
	serving_old
	break_it "flow-fails-$NEW"
	break_it exp-ps-fails-after-up
	JG4S_TIME_BUDGET=100 deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "failed "*"멈추지 못했다"* ]]
	grep -qE '^docker (stop|kill) .*alloy-id$' "$FAKE/calls"
	[ -z "$(running)" ]
}

# 리뷰(#107): exporter만 되돌리는 절차(라벨 없는 SHA로 배포)가 실패하면 exporter와 그 비밀값도 배포 전으로 돌아온다
@test "라벨 없는 이미지로 배포가 실패하면 exporter와 DB 접속 정보도 되돌린다" {
	serving_old
	touch "$FAKE/no-label-$NEW"
	break_it "flow-fails-$NEW"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "* ]]
	grep -q '^docker rm -f exp-id$' "$FAKE/calls"
	grep -q "^UP-EXP $OLD$" "$FAKE/calls"
	old_is_kept
	[ "$(exp_running)" = "$OLD" ]
	[ "$(usage_env)" = OLD-DSN ]
}

@test "보낸 값이 거부되면 기다리지 않고 되돌린다" {
	serving_old
	break_it "rejected-$NEW"
	FLOW_TIMEOUT_SECONDS=9999 deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "*"failed=1890"* ]]
	old_is_kept
}

@test "새 컨테이너가 재시작을 반복하거나 켜지지 않으면 되돌린다" {
	serving_old
	break_it "crash-$NEW"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "* ]]
	old_is_kept
	rm "$FAKE/crash-$NEW"
	break_it "up-fails-$NEW"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept $OLD: "* ]]
	old_is_kept
}

@test "첫 설치가 실패하면 Alloy를 멈추고 비밀값과 태그를 남기지 않는다" {
	break_it "flow-fails-$NEW"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept none: "* ]]
	all_stopped
	[ -z "$(tag)" ]
	[ ! -e "$JG4S_MON_BASE/runtime/alloy.env" ]
	[ ! -e "$JG4S_MON_BASE/runtime/$USAGE_ENV_NAME" ]
}

@test "배포 전에 멈춰 있던 Alloy는 실패해도 다시 켜지 않는다" {
	serving_old
	# 차단이나 메모리 문제로 사람이 확인해야 하는 상태일 수 있다(guard-check.sh가 둘 다 멈춘다)
	: >"$FAKE/running"
	: >"$FAKE/exp-running"
	break_it "flow-fails-$NEW"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "kept none: "* ]]
	all_stopped
	[ "$(tag)" = "$OLD" ]
	[ "$(cat "$JG4S_MON_BASE/runtime/alloy.env")" = OLD-ENV ]
	[ "$(usage_env)" = OLD-DSN ]
	run ! grep -qE "^UP(-EXP)? $OLD$" "$FAKE/calls"
}

@test "되돌린 컨테이너의 수집·전송만 실패하면 켜 둔 채 failed로 끝낸다" {
	serving_old
	break_it "flow-fails-$NEW"
	break_it "flow-fails-$OLD"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "failed $OLD: "* ]]
	old_is_kept
}

@test "되돌린 컨테이너의 차단을 확인하지 못하면 멈추고 failed none으로 끝낸다" {
	local problem
	for problem in meta-open probe-broken route-app; do
		serving_old
		break_it "flow-fails-$NEW"
		break_it "$problem-$OLD"
		deploy "$NEW"
		[ "$status" -eq 1 ]
		[[ "$(last_line)" == "failed none: "* ]]
		all_stopped
		rm "$FAKE/$problem-$OLD"
	done
}

@test "되돌린 컨테이너를 켜지 못하면 멈추고 failed none으로 끝낸다" {
	serving_old
	break_it "flow-fails-$NEW"
	break_it "up-fails-$OLD"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "failed none: "* ]]
	all_stopped
}

@test "확인하는 동안 차단 규칙이 사라지면 이전 이미지도 켜지 않는다" {
	serving_old
	break_it "rules-vanish-$NEW"
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "failed none: "*"차단"* ]]
	all_stopped
	run ! grep -q "^UP $OLD$" "$FAKE/calls"
}

@test "앱의 메타데이터 접근이 실패하면 Alloy만 멈추고 되돌리지 않는다" {
	serving_old
	break_it app-meta-fails
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "failed none: "*"앱"* ]]
	all_stopped
	# 손으로 다시 켜도 실패한 새 이미지가 뜨지 않게 태그와 비밀값은 배포 전으로 돌린다
	[ "$(tag)" = "$OLD" ]
	[ "$(cat "$JG4S_MON_BASE/runtime/alloy.env")" = OLD-ENV ]
	run ! grep -q "^UP $OLD$" "$FAKE/calls"
	run ! grep -qE '^nft' "$FAKE/calls"
}

@test "멈추지 못하면 멈췄다고 하지 않고 실행 중인 SHA를 알린다" {
	serving_old
	break_it app-meta-fails
	break_it stop-fails
	break_it kill-fails
	deploy "$NEW"
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "failed $NEW: "*"멈추지 못"* ]]
}

@test "stop이 실패하면 kill로 멈춘다" {
	break_it "flow-fails-$NEW"
	break_it stop-fails
	deploy "$NEW"
	[[ "$(last_line)" == "kept none: "* ]]
	all_stopped
}

@test "도중에 종료 신호를 받으면 확인하지 못한 새 컨테이너를 켜 두지 않는다" {
	serving_old
	cat >"$FAKE/bin/sleep" <<'EOF'
#!/usr/bin/env bash
# 수집을 기다리는 동안 배포 스크립트에 종료 신호를 보낸다
if grep -q alloy-status.py "$FAKE/calls" && [[ ! -f $FAKE/signalled ]]; then
	touch "$FAKE/signalled"
	kill -TERM "$PPID"
fi
exit 0
EOF
	chmod +x "$FAKE/bin/sleep"
	break_it "flow-fails-$NEW"
	FLOW_TIMEOUT_SECONDS=9999 deploy "$NEW"
	[ -f "$FAKE/signalled" ]
	[ "$status" -eq 1 ]
	[[ "$(last_line)" == "failed none: "* ]]
	all_stopped
	# 태그와 두 비밀값 파일도 배포 전으로 돌린다(사람이 나중에 켜도 확인하지 않은 값으로 켜지지 않게)
	[ "$(tag)" = "$OLD" ]
	[ "$(cat "$JG4S_MON_BASE/runtime/alloy.env")" = OLD-ENV ]
	[ "$(usage_env)" = OLD-DSN ]
}

@test "실패한 새 컨테이너의 로그는 출력하지 않고 권한 600인 파일에 남긴다" {
	serving_old
	break_it "flow-fails-$NEW"
	deploy "$NEW"
	[ "$(stat -c %a "$JG4S_MON_BASE/state/failed-alloy.log")" = 600 ]
	grep -q ALLOY-LOG "$JG4S_MON_BASE/state/failed-alloy.log"
	[ "$(stat -c %a "$JG4S_MON_BASE/state/deploy.log")" = 600 ]
}

@test "SSM 문서는 SHA 하나만 받아 deploy.sh만 실행하고, 실행 제한이 되돌리는 시간보다 길다" {
	local doc="$BATS_TEST_DIRNAME/../../ssm/jg4seasons-monitoring-deploy.yaml" limit budget
	[ "$(grep -c 'allowedPattern: "^\[0-9a-f\]{40}\$"' "$doc")" = 1 ]
	[ "$(grep -cE '^ {4}type: ' "$doc")" = 1 ]
	[ "$(sed -n '/runCommand:/,$p' "$doc" | grep -c '^ *- ')" = 1 ]
	grep -qF '"/opt/jg4seasons-monitoring/bin/deploy.sh {{ ImageTag }}"' "$doc"
	limit="$(sed -n 's/.*timeoutSeconds: "\([0-9]*\)"/\1/p' "$doc")"
	# shellcheck disable=SC2016 # 스크립트의 글자 그대로를 찾는다
	budget="$(sed -n 's/^readonly TIME_BUDGET="${JG4S_TIME_BUDGET:-\([0-9]*\)}".*/\1/p' "$SCRIPT")"
	[ -n "$limit" ] && [ -n "$budget" ] && [ "$limit" -gt "$budget" ]
}

@test "메타데이터는 상태 코드와 연결 시간만 보고 응답 본문은 버린다" {
	deploy "$NEW"
	grep -E '^nsenter .*curl' "$FAKE/calls" >"$FAKE/curls"
	[ -s "$FAKE/curls" ]
	# 사용량 지표(exporter)는 본문을 읽지만 지표 이름만 본다(학원 id를 출력하지 않는 것은 deploy()가 본다)
	run ! grep -v -- '-o /dev/null' <(grep -v ':9399/metrics' "$FAKE/curls")
}
