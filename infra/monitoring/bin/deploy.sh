#!/usr/bin/env bash
# 감시 컨테이너(Alloy와 사용량 exporter)를 바꾼다. SSM 문서 jg4seasons-monitoring-deploy가 root로 부른다.
# 앱은 바꾸거나 재시작하지 않는다.
#   deploy.sh <이미지 태그 = 커밋 SHA 40자>     이전 이미지로 되돌릴 때도 같은 명령이다
# 순서: 잠금·앱 배포 확인 → 실행 중 태그·compose.env·active.conf → 타이머·차단 확인 → 비밀값·이미지·설정 확인
#       → 앱 배포 다시 확인 → 컨테이너 교체 → 차단·앱의 메타데이터 접근·사용량 지표·수집·전송 확인.
# 사용량 exporter(#107): 두 이미지는 같은 SHA로 함께 바꾸고 함께 되돌린다. 그 SHA에 exporter가 있는지는 Alloy 이미지의
# 라벨 org.jg4seasons.usage-exporter=1로 본다. 라벨이 없는 이미지(#107 이전, 예: #105)로 배포하면 exporter와 그 비밀값 파일을 지운다.
# 아래 설명의 "Alloy를 멈춘다"는 exporter도 함께 멈추는 것이다(둘 다 외부 통신 네트워크에 붙는다).
# 마지막 줄(종료 0은 deployed뿐):
#   "deployed <SHA>"         새 이미지로 바꾸고 모두 확인했다
#   "kept <SHA|none>: …"     바꾸지 않았거나 되돌렸다. 그 이미지가 실행 중이다(none = 실행 중인 Alloy 없음)
#   "failed <SHA|none>: …"   서버를 직접 봐야 한다. 지금 실행 중인 이미지를 적는다
# SHA 자리가 unknown이면 실행 중인 Alloy를 조회하지 못했거나, 둘 이상이거나, 태그가 커밋 SHA가 아닌 것이다.
#
# 되돌린 뒤에도 같은 확인을 한다. 컨테이너 상태·차단·앱의 메타데이터 접근 중 하나라도 확인하지 못하면 Alloy를 멈추고,
# 사용량 지표·수집·전송만 실패하면 켜 둔 채 failed로 끝낸다(DB·앱·외부 저장소의 문제일 수 있다).
# 앱이 메타데이터를 쓰지 못하면 되돌리지 않고 Alloy를 멈춘다. 이때도 태그와 비밀값 파일은 배포 전으로 돌린다
# (손으로 다시 켤 때 실패한 새 이미지가 뜨지 않게).
# 배포 전에 멈춰 있던 Alloy는 사람이 확인할 이유가 있을 수 있어, 배포가 실패해도 이전 이미지를 켜지 않는다.
#
# 출력은 공개 Actions 로그에 남는다. 비밀값은 출력하지 않고(set -x 금지), docker·aws의 오류(계정 번호, 역할 이름이 있다)는
# state/deploy.log에, 실패한 컨테이너의 로그는 state/failed-alloy.log에 남긴다(둘 다 권한 600).
# 앱 배포가 이 확인 직후에 시작되는 것까지는 막지 못한다(앱 잠금을 오래 잡으면 앱 배포가 실패하기 때문).
# 강제 종료(SIGKILL)되면 정리하지 못한다. 그때도 차단 규칙은 1분마다 도는 guard-check.sh가 본다.
# 시간: 명령마다 제한 시간이 있고(limited), 수집 대기와 되돌리기는 TIME_BUDGET 안에서만 한다. 보통 SSM 실행 제한(600초)
# 안에 끝나지만, Docker가 멈춰 명령마다 제한 시간을 다 쓰면 넘을 수 있다. 그때 SSM이 끊으면 위와 같이 정리하지 못한다.
# 시험(infra/monitoring/test)은 JG4S_*와 FLOW_TIMEOUT_SECONDS를 바꾼다. 운영의 SSM 문서는 넘기지 않는다.
set -Eeuo pipefail
umask 077

readonly BASE="${JG4S_MON_BASE:-/opt/jg4seasons-monitoring}"
readonly APP_BASE="${JG4S_APP_BASE:-/opt/jg4seasons}"
readonly MON_LOCK="${JG4S_MON_LOCK:-/run/lock/jg4seasons-monitoring-deploy}"
# infra/app/bin/deploy.sh의 잠금 파일과 같은 경로여야 한다. 한쪽을 바꾸면 함께 바꾼다
readonly APP_LOCK="${JG4S_APP_LOCK:-/run/lock/jg4seasons-deploy}"
readonly COMPOSE_ENV="$BASE/runtime/compose.env"
readonly ALLOY_ENV="$BASE/runtime/alloy.env"
readonly NEW_ENV="$ALLOY_ENV.new"
readonly OLD_ENV="$ALLOY_ENV.previous"
# exporter의 DB 접속 정보. compose.yaml의 env_file과 같은 경로여야 한다(Alloy의 파일에는 넣지 않는다)
readonly USAGE_ENV="$BASE/runtime/usage-exporter.env"
readonly USAGE_NEW="$USAGE_ENV.new"
readonly USAGE_OLD="$USAGE_ENV.previous"
readonly USAGE_LABEL=org.jg4seasons.usage-exporter
# exporter 설정(sql-exporter/sql_exporter.yml)의 지표. DB에 닿지 못하거나 권한이 없으면 빠진다
readonly USAGE_METRICS=(enrolled_students today_listened_students today_listened_tracks today_completed_lessons
	daily_latest_date_timestamp_seconds)
readonly LOG="$BASE/state/deploy.log"
readonly FAILED_LOG="$BASE/state/failed-alloy.log"
readonly PARAM_PATH=/jg4seasons/monitoring/
# Alloy용: 지표용 3개와 전송용 요청 로그(ADR 0044)용 3개
readonly PARAMS=(REMOTE_WRITE_URL REMOTE_WRITE_USER REMOTE_WRITE_TOKEN LOKI_URL LOKI_USER LOKI_TOKEN)
# exporter용(#107). 대상 이미지에 exporter가 있을 때만 필요하다
readonly USAGE_PARAM=USAGE_DB_DSN
readonly CHECK=jg4s-imds-guard-check
readonly MAX_CHECK_AGE=180 # 초. 확인은 1분마다 한다
readonly METADATA=http://169.254.169.254
readonly FLOW_TIMEOUT_SECONDS="${FLOW_TIMEOUT_SECONDS:-180}"
# 초. 수집 대기와 되돌리기를 이 시각 안에서만 한다(SSM 문서의 실행 제한 600초보다 짧게. 시험만 바꾼다)
readonly TIME_BUDGET="${JG4S_TIME_BUDGET:-560}"
readonly FINAL_CHECK_RESERVE=60 # 초. 수집을 기다린 뒤 차단·상태를 다시 볼 시간
# 초. 이전 이미지를 켜고 다시 확인하는 데 필요한 최소 시간(켜기 60초 + 사용량 지표 최대 75초 + 수집 1회 이상)
readonly ROLLBACK_NEEDS=225
export AWS_REGION="${AWS_REGION:-ap-northeast-2}"

target=""
current=none      # 배포 전에 실행 중이던 이미지의 태그
previous_tag=""   # 배포 전 compose.env의 태그(멈춰 있어도 남아 있다)
had_env=""        # 배포 전에 alloy.env가 있었는지
had_usage_env=""  # 배포 전에 usage-exporter.env가 있었는지
usage=""          # 지금 켜려는 이미지에 사용량 exporter가 있는지(1이면 있다). 되돌릴 때는 배포 전 상태로 바꾼다
usage_before=none # 배포 전에 실행 중이던 exporter의 태그
changing=""       # 파일이나 컨테이너를 바꾸기 시작했는지
PROBLEM=""        # 확인이 실패한 이유(출력해도 되는 문구만)

kept() {
	echo "kept $current: $*"
	exit 1
}

failed() {
	echo "failed $1: $2"
	exit 1
}

# 시간 제한. docker·aws가 끝나지 않아도 되돌릴 시간을 남긴다
limited() { timeout -k 5 "$@"; }

compose() { # <초> <인자...>
	local seconds="$1"
	shift
	limited "$seconds" docker compose -p jg4seasons-monitoring -f "$BASE/compose.yaml" --env-file "$COMPOSE_ENV" "$@" \
		>>"$LOG" 2>&1
}

# 켜져 있는 감시 서비스(alloy, usage-exporter)의 id. compose.env가 잘못돼도 찾을 수 있게 라벨로 찾는다. 조회하지 못하면 1
service_ids() { # <서비스>
	limited 10 docker ps -q --filter status=running --filter status=restarting --filter status=paused \
		--filter label=com.docker.compose.project=jg4seasons-monitoring \
		--filter "label=com.docker.compose.service=$1" 2>>"$LOG"
}
alloy_ids() { service_ids alloy; }

inspect() { limited 10 docker inspect -f "$1" "$2" 2>>"$LOG"; } # <형식> <id>

# 실행 중인 이미지의 태그. 없으면 none, 알 수 없으면 unknown: running_tag [서비스, 기본 alloy]
running_tag() {
	local ids image
	if ! ids="$(service_ids "${1:-alloy}")"; then
		echo unknown
	elif [[ -z $ids ]]; then
		echo none
	elif [[ $ids != *$'\n'* ]] && image="$(inspect '{{.Config.Image}}' "$ids")" && [[ ${image##*:} =~ ^[0-9a-f]{40}$ ]]; then
		echo "${image##*:}"
	else
		echo unknown
	fi
}

# Alloy와 exporter를 멈추고 실제로 꺼졌는지 본다. 명령의 성공만 믿지 않는다.
# 한쪽 목록을 읽지 못해도 읽은 쪽은 멈춘다. 두 목록을 다 읽고 둘 다 비어야 0
stop_alloy() {
	local id service ids all=""
	for service in alloy usage-exporter; do
		ids="$(service_ids "$service")" && all+=" $ids"
	done
	for id in $all; do
		limited 15 docker stop -t 5 "$id" >>"$LOG" 2>&1 || limited 15 docker kill "$id" >>"$LOG" 2>&1 || true
	done
	for service in alloy usage-exporter; do
		ids="$(service_ids "$service")" && [[ -z $ids ]] || return 1
	done
}

# exporter가 없는 이미지로 바꿀 때 exporter 컨테이너를 지우고 실제로 없는지 본다
remove_usage() {
	local id ids
	ids="$(limited 10 docker ps -aq --filter label=com.docker.compose.project=jg4seasons-monitoring \
		--filter label=com.docker.compose.service=usage-exporter 2>>"$LOG")" || return 1
	for id in $ids; do
		limited 30 docker rm -f "$id" >>"$LOG" 2>&1 || true
	done
	ids="$(service_ids usage-exporter)" && [[ -z $ids ]]
}

# Alloy를 멈추고 이유를 알린다: stop_and_fail <이유>
stop_and_fail() {
	stop_alloy || failed "$(running_tag)" "$1. Alloy를 멈추지 못했다(서버에서 바로 멈춘다)"
	failed none "$1. Alloy를 멈췄다"
}

set_tag() {
	sed "s/^ALLOY_TAG=.*/ALLOY_TAG=$1/" "$COMPOSE_ENV" >"$COMPOSE_ENV.new"
	mv -f "$COMPOSE_ENV.new" "$COMPOSE_ENV"
}

# 태그와 비밀값(Alloy·exporter)을 배포 전으로 되돌린다
restore_files() {
	set_tag "$previous_tag"
	if [[ -z $had_env ]]; then
		rm -f "$ALLOY_ENV"
	elif [[ -f $OLD_ENV ]]; then
		mv -f "$OLD_ENV" "$ALLOY_ENV"
	fi
	if [[ -z $had_usage_env ]]; then
		rm -f "$USAGE_ENV"
	elif [[ -f $USAGE_OLD ]]; then
		mv -f "$USAGE_OLD" "$USAGE_ENV"
	fi
}

# compose.env의 태그로 켠다. 그 이미지에 exporter가 없으면 exporter를 지우고 Alloy만 켠다
start_containers() {
	if [[ -n $usage ]]; then
		compose 60 up -d --no-deps --force-recreate alloy usage-exporter
	else
		remove_usage && compose 60 up -d --no-deps --force-recreate alloy
	fi
}

# 예상하지 못한 오류나 종료 신호. 확인하지 못한 컨테이너를 켜 두지 않는다
interrupted() {
	trap - ERR
	trap '' HUP INT TERM
	set +e
	if [[ -z $changing ]]; then
		kept "$1"
	fi
	if stop_alloy; then
		restore_files
		failed none "$1. Alloy를 멈췄다"
	fi
	failed "$(running_tag)" "$1. Alloy를 멈추지 못했다(서버에서 바로 멈춘다)"
}
trap 'interrupted "예상하지 못한 오류(줄 $LINENO)"' ERR
trap 'interrupted "배포 도중 종료 신호를 받았다"' HUP INT TERM
trap 'rm -f "$NEW_ENV" "$OLD_ENV" "$COMPOSE_ENV.new" "$USAGE_NEW" "$USAGE_OLD"' EXIT

app_deploy_running() {
	# 잡자마자 놓는다
	! flock -n "$APP_LOCK" true
}

# 지금 요청을 받는 슬롯. 확인하는 동안 앱 배포로 바뀔 수 있어 쓸 때마다 읽는다
active_slot() {
	# || true: 파일이 없을 때 명령 치환 안에서 ERR trap이 subshell로 실행되지 않게 한다
	case "$(cat "$APP_BASE/nginx/upstream/active.conf" 2>/dev/null || true)" in
	"server app-blue:8080;") echo blue ;;
	"server app-green:8080;") echo green ;;
	*) return 1 ;;
	esac
}

# 1분마다 도는 확인이 켜져 있고, 최근에 성공했는지 본다
check_timer() {
	local result stamp age try
	if ! systemctl is-active --quiet "$CHECK.timer"; then
		PROBLEM="1분마다 하는 차단 확인이 꺼져 있다($CHECK.timer)"
		return 1
	fi
	# 확인이 실행 중이면 끝난 시각이 비어 있다. 잠깐 기다렸다가 다시 본다
	for try in 1 2 3 4 5; do
		stamp="$(systemctl show -p ExecMainExitTimestamp --value --timestamp=unix "$CHECK.service" || true)"
		[[ $stamp =~ ^@[0-9]+$ ]] && break
		[[ $try == 5 ]] || sleep 2
	done
	# 한 번도 실행하지 않아도 Result는 success라서 시각도 본다
	result="$(systemctl show -p Result --value "$CHECK.service" || true)"
	if [[ ! $stamp =~ ^@[0-9]+$ || $result != success ]]; then
		PROBLEM="최근 차단 확인이 성공하지 않았다(journalctl -u $CHECK)"
		return 1
	fi
	age=$(($(date +%s) - ${stamp#@}))
	if ((age < -5 || age > MAX_CHECK_AGE)); then
		PROBLEM="최근 차단 확인이 ${age}초 전이다(${MAX_CHECK_AGE}초 이내여야 한다)"
		return 1
	fi
}

# 파라미터를 검사해 Alloy용 6개는 NEW_ENV에, exporter용(있으면)은 USAGE_NEW에 쓴다. 기존 파일은 바꾸지 않는다
write_new_env() {
	local raw name value seen=" " tls='[?&]tls=custom(&|$)'
	raw="$(limited 20 aws ssm get-parameters-by-path --path "$PARAM_PATH" --recursive --with-decryption \
		--query 'Parameters[].[Name,Value]' --output text 2>>"$LOG")" || kept "Parameter Store를 읽지 못했다(state/deploy.log)"
	: >"$NEW_ENV"
	rm -f "$USAGE_NEW"
	while IFS=$'\t' read -r name value; do
		[[ -z $name ]] && continue
		# 값에 줄바꿈이 있으면 다음 줄이 이름처럼 읽힌다. 비밀값의 일부라 출력하지 않는다
		[[ $name == "$PARAM_PATH"* ]] || kept "파라미터 값에 줄바꿈이 있다(어느 값인지와 내용은 출력하지 않는다)"
		name="${name#"$PARAM_PATH"}"
		[[ " ${PARAMS[*]} $USAGE_PARAM " == *" $name "* ]] || kept "쓰지 않는 파라미터가 있다: ${name:0:80}"
		[[ $seen != *" $name "* ]] || kept "파라미터가 겹친다: $name"
		seen+="$name "
		[[ -n $value ]] || kept "파라미터 ${name}의 값이 비었다"
		# env 파일은 이 글자들을 다르게 읽는다. 조용히 바뀌지 않게 거부한다
		[[ ! $value =~ [[:space:]\$\"\'\`\\#] ]] || kept "파라미터 ${name}의 값에 env 파일로 넣을 수 없는 글자가 있다"
		# 토큰을 암호화하지 않고 보내지 않는다
		if [[ $name == *_URL && $value != https://* && -z ${JG4S_TEST_ALLOW_HTTP:-} ]]; then
			kept "파라미터 ${name}은 https로 시작해야 한다"
		fi
		if [[ $name == "$USAGE_PARAM" ]]; then
			# DB 비밀번호를 암호화하지 않고 보내지 않는다. 서버 인증서도 확인한다(tls=custom + 이미지의 RDS CA 묶음).
			# skip-verify·preferred는 중간에서 가로챌 수 있다
			[[ $value == mysql://* ]] || kept "파라미터 ${name}은 mysql://로 시작해야 한다"
			[[ $value =~ $tls ]] || kept "파라미터 ${name}에 tls=custom이 없다(서버 인증서를 확인해야 한다)"
			# exporter는 이 이름의 환경 변수만 읽는다(sql-exporter/Dockerfile)
			printf 'SQLEXPORTER_TARGET_DSN=%s\n' "$value" >"$USAGE_NEW"
			continue
		fi
		printf '%s=%s\n' "$name" "$value" >>"$NEW_ENV"
	done <<<"$raw"
	for name in "${PARAMS[@]}"; do
		[[ $seen == *" $name "* ]] || kept "파라미터가 없다: $name"
	done
}

# 컨테이너의 네트워크에서 실행한다: in_net <pid> <초> <명령...>
in_net() {
	local pid="$1" seconds="$2"
	shift 2
	[[ $pid =~ ^[1-9][0-9]*$ ]] || return 125
	limited "$seconds" nsenter -t "$pid" -n "$@" 2>>"$LOG"
}

pid_of() { # <서비스>
	local ids
	ids="$(service_ids "$1")" && [[ -n $ids && $ids != *$'\n'* ]] && inspect '{{.State.Pid}}' "$ids"
}
alloy_pid() { pid_of alloy; }

egress_ip() { # <서비스>
	local ids
	ids="$(service_ids "$1")" && [[ -n $ids && $ids != *$'\n'* ]] &&
		inspect '{{(index .NetworkSettings.Networks "jg4seasons-monitoring_egress").IPAddress}}' "$ids"
}

# 기대한 이미지가 재시작 없이 실행 중인지 본다: check_state <태그> [서비스 이름]
check_state() {
	local ids service="${2:-alloy}"
	if [[ $(running_tag "$service") != "$1" ]] || ! ids="$(service_ids "$service")" ||
		[[ $(inspect '{{.State.Running}} {{.State.Restarting}} {{.RestartCount}}' "$ids") != "true false 0" ]]; then
		PROBLEM="컨테이너가 켜지지 않았거나 다시 시작했다"
		[[ $service == alloy ]] || PROBLEM="사용량 exporter가 켜지지 않았거나 다시 시작했다"
		return 1
	fi
}

# 한 컨테이너의 네트워크에서 기본 경로와 실제 연결을 본다: check_net <서비스> <출력할 이름>
check_net() {
	local pid ip route out rc=0
	if ! pid="$(pid_of "$1")" || ! ip="$(egress_ip "$1")"; then
		PROBLEM="${2}의 차단을 확인할 컨테이너를 찾지 못했다"
		return 1
	fi
	route="$(in_net "$pid" 5 ip -4 route get "${METADATA#http://}" || true)"
	if [[ -z $ip || " $route " != *" src $ip "* ]]; then
		PROBLEM="${2}의 기본 경로가 외부 통신 네트워크가 아니다"
		return 1
	fi
	# 응답이 없고 TCP 연결도 되지 않아야 한다. 명령을 실행하지 못한 것은 차단으로 보지 않는다
	out="$(in_net "$pid" 8 curl -s -o /dev/null -w '%{http_code} %{time_connect}' --noproxy '*' --max-time 3 "$METADATA/")" || rc=$?
	if [[ $out != "000 0.000000" || ($rc != 7 && $rc != 28) ]]; then
		PROBLEM="${2}의 메타데이터 차단을 확인하지 못했다(응답 코드와 연결 시간: ${out:-없음}, curl 종료 코드 $rc)"
		return 1
	fi
}

# 규칙, 실제 기본 경로, 실제 연결을 모두 본다. 규칙만으로는 앱 네트워크로 나가는 요청을 막지 못한다
check_block() {
	if ! "$BASE/bin/guard-check.sh" >>"$LOG" 2>&1; then
		PROBLEM="메타데이터 차단 규칙을 확인하지 못했다"
		return 1
	fi
	check_net alloy "감시 컨테이너"
}

# exporter가 있는 이미지면 상태와 차단을, 없는 이미지면 exporter가 남아 있지 않은지 본다: check_usage_state <태그>
check_usage_state() {
	local ids
	if [[ -z $usage ]]; then
		ids="$(service_ids usage-exporter)" && [[ -z $ids ]] && return 0
		PROBLEM="exporter가 없는 이미지인데 사용량 exporter가 켜져 있다"
		return 1
	fi
	check_state "$1" usage-exporter && check_net usage-exporter "사용량 exporter"
}

# exporter의 지표를 Alloy의 네트워크에서 직접 읽어 지표 이름 5개가 모두 있는지 본다(DB 접속 정보·계정·TLS가 맞는지).
# Alloy의 사용량 수집은 5분 간격이라 첫 수집이 늦어 기다리지 않는다. 본문(학원 id와 값)은 출력하지 않는다.
# 최대 4번(약 75초). 실패하면 마지막 시도의 원인을 PROBLEM에 적는다(원인마다 확인할 곳이 다르다)
check_usage() {
	local pid ip body name missing=0 try rc cause
	[[ -n $usage ]] || return 0
	for try in 1 2 3 4; do
		body=""
		if pid="$(alloy_pid)" && ip="$(egress_ip usage-exporter)" && [[ -n $ip ]]; then
			rc=0
			body="$(in_net "$pid" 15 curl -sS --noproxy '*' --max-time 10 "http://$ip:9399/metrics")" || rc=$?
			if ((rc != 0)); then
				cause="exporter에 연결하지 못함(curl $rc). exporter 컨테이너와 네트워크를 확인한다"
			elif grep -qxF 'up{target="usage"} 0' <<<"$body"; then
				cause="exporter가 DB에 연결하지 못함. DB 접속 정보·계정·TLS를 확인한다"
			else
				cause=""
			fi
		else
			cause="exporter나 Alloy의 주소를 찾지 못함. 두 컨테이너가 실행 중인지 확인한다"
		fi
		missing=0
		for name in "${USAGE_METRICS[@]}"; do
			grep -q "^jg4seasons_usage_$name{" <<<"$body" || missing=$((missing + 1))
		done
		((missing == 0)) && return 0
		[[ -n $cause ]] || cause="없는 지표 ${missing}개. 계정의 뷰 권한과 exporter 쿼리를 확인한다"
		[[ $try == 4 ]] || sleep 5
	done
	PROBLEM="사용량 지표를 읽지 못했다($cause)"
	return 1
}

# 앱이 메타데이터 토큰을 받을 수 있는지 본다. 응답 본문(토큰)은 버리고 상태 코드만 쓴다
check_app_metadata() {
	local slot id pid try out=""
	for try in 1 2 3; do
		if slot="$(active_slot)" && id="$(limited 10 docker ps -q --filter status=running \
			--filter label=com.docker.compose.project=jg4seasons \
			--filter "label=com.docker.compose.service=app-$slot" 2>>"$LOG")" &&
			[[ -n $id && $id != *$'\n'* ]] && pid="$(inspect '{{.State.Pid}}' "$id")"; then
			out="$(in_net "$pid" 8 curl -s -o /dev/null -w '%{http_code}' --noproxy '*' --max-time 3 -X PUT \
				-H 'X-aws-ec2-metadata-token-ttl-seconds: 60' "$METADATA/latest/api/token" || true)"
			[[ ${out%% *} == 200 ]] && return 0
		fi
		[[ $try == 3 ]] || sleep 2
	done
	PROBLEM="앱의 메타데이터 접근이 실패했다(응답 코드: ${out:-없음})"
	return 1
}

# 요청을 받는 슬롯의 수집과 외부 전송이 성공하고 요청 로그 구성 요소가 정상일 때까지 기다린다
wait_flow() {
	local limit=$FLOW_TIMEOUT_SECONDS deadline slot pid line rc
	# 기다린 뒤 다시 확인할 시간을 남긴다. 남은 시간이 없으면 한 번만 본다
	((limit <= TIME_BUDGET - FINAL_CHECK_RESERVE - SECONDS)) || limit=$((TIME_BUDGET - FINAL_CHECK_RESERVE - SECONDS))
	deadline=$((SECONDS + limit))
	while true; do
		line=""
		rc=1
		if slot="$(active_slot)" && pid="$(alloy_pid)"; then
			rc=0
			line="$(in_net "$pid" 15 python3 "$BASE/bin/alloy-status.py" "$slot")" || rc=$?
		fi
		# 정해진 모양일 때만 출력에 쓴다
		[[ $line =~ ^(OK|WAIT|FAILED):\ scrape=[a-z]+\ sent=[a-z0-9]+\ failed=[a-z0-9]+\ logs=[a-z]+$ ]] || line="상태를 읽지 못했다"
		[[ $rc == 0 && $line == OK:* ]] && return 0
		PROBLEM="수집·전송·요청 로그 구성 요소를 확인하지 못했다($line)"
		[[ $rc == 2 ]] && return 1
		((SECONDS < deadline)) || return 1
		sleep 5
	done
}

# 0 = 모두 정상, 1 = 사용량 지표·수집·전송만 실패, 2 = 컨테이너나 차단을 확인하지 못함, 3 = 앱의 메타데이터 접근 실패
# `verify … || rc=$?`처럼 조건 안에서 불려 이 안(과 부르는 함수)에서는 set -e와 ERR trap이 돌지 않는다.
# 그래서 모든 실패를 줄마다 직접 처리한다. 처리하지 않은 줄을 더하면 실패가 그냥 지나간다
verify() { # <태그>
	sleep 2
	# 켜지자마자 차단부터 본다
	check_block && check_state "$1" && check_usage_state "$1" || return 2
	check_app_metadata || return 3
	# 사용량 지표는 바로 읽을 수 있어 수집을 기다리기 전에 본다(실패하면 기다리지 않는다)
	check_usage && wait_flow || return 1
	# 기다리는 동안 재시작했거나 규칙·경로가 바뀌지 않았는지 다시 본다
	check_block && check_state "$1" && check_usage_state "$1" || return 2
}

# 실패한 컨테이너의 로그(Alloy, exporter 순). 출력하지 않고 권한 600인 파일에만 남긴다
save_failed_log() {
	local ids service
	: >"$FAILED_LOG"
	for service in alloy usage-exporter; do
		ids="$(limited 10 docker ps -aq --filter label=com.docker.compose.project=jg4seasons-monitoring \
			--filter "label=com.docker.compose.service=$service" 2>>"$LOG")" || continue
		[[ -z $ids || $ids == *$'\n'* ]] && continue
		echo "== $service" >>"$FAILED_LOG"
		limited 10 docker logs --tail 200 "$ids" >>"$FAILED_LOG" 2>&1 || true
	done
}

# 새 이미지를 포기하고 배포 전으로 되돌린다: rollback <이유>
rollback() {
	local reason="$1" rc=0
	save_failed_log
	if [[ $current == none ]]; then
		stop_alloy || failed "$(running_tag)" "$reason. Alloy를 멈추지 못했다(서버에서 바로 멈춘다)"
		restore_files
		# 남은 것은 이번에 만든 exporter다(배포 전 exporter는 compose가 새로 만들며 지웠다). 멈췄으니 지우지 못해도 출력은 같다
		remove_usage || true
		kept "$reason. Alloy를 멈췄다(배포 전에도 실행 중이 아니었다)"
	fi
	restore_files
	# 이제부터 확인하는 것은 배포 전의 상태다
	usage=""
	[[ $usage_before == none ]] || usage=1
	# 켜고 다시 확인할 시간이 없으면 확인하지 못할 컨테이너를 켜지 않는다
	if ((TIME_BUDGET - SECONDS < ROLLBACK_NEEDS)); then
		stop_and_fail "$reason. 남은 시간이 모자라 이전 이미지를 켜지 않았다(태그와 비밀값은 배포 전으로 돌렸다)"
	fi
	# 규칙이 없으면 이전 이미지도 켜지 않는다
	if ! "$BASE/bin/guard-check.sh" >>"$LOG" 2>&1; then
		stop_and_fail "$reason. 메타데이터 차단 규칙을 확인하지 못해 이전 이미지를 켜지 않았다"
	fi
	start_containers || stop_and_fail "$reason. 이전 이미지를 켜지 못했다"
	verify "$current" || rc=$?
	case $rc in
	0) kept "$reason. 이전 이미지로 되돌렸다" ;;
	1) failed "$current" "$reason. 이전 이미지로 되돌렸지만 $PROBLEM. Alloy는 켜 두었다" ;;
	*) stop_and_fail "$reason. 이전 이미지로 되돌렸지만 $PROBLEM" ;;
	esac
}

main() {
	local image registry rc=0
	target="${1:-}"
	mkdir -p "$BASE/state"
	current="$(running_tag)"
	[[ $target =~ ^[0-9a-f]{40}$ ]] || kept "이미지 태그가 커밋 SHA(40자) 형식이 아니다"

	exec 9>"$MON_LOCK"
	flock -n 9 || kept "다른 감시 배포가 진행 중이다"
	: >"$LOG"
	if app_deploy_running; then kept "앱 배포가 진행 중이다"; fi

	# 잠금을 잡은 뒤의 상태를 기준으로 한다
	current="$(running_tag)"
	[[ $current != unknown ]] || kept "실행 중인 Alloy를 확인하지 못했다(state/deploy.log)"
	registry="$(sed -n 's/^ECR_REGISTRY=//p' "$COMPOSE_ENV" 2>/dev/null || true)"
	if [[ -z $registry ]] || [[ $(grep -c '^ALLOY_TAG=' "$COMPOSE_ENV") != 1 ]]; then
		kept "compose.env에 ECR_REGISTRY나 ALLOY_TAG 줄이 없다"
	fi
	previous_tag="$(sed -n 's/^ALLOY_TAG=//p' "$COMPOSE_ENV")"
	if [[ $current != none && $current != "$previous_tag" ]]; then
		kept "compose.env의 태그와 실행 중인 이미지가 다르다"
	fi
	# exporter는 Alloy와 같은 태그로만 켠다(compose.yaml). 다르면 사람이 바꾼 것이라 건드리지 않는다
	usage_before="$(running_tag usage-exporter)"
	if [[ $usage_before != none && $usage_before != "$current" ]]; then
		kept "실행 중인 사용량 exporter의 태그가 Alloy와 다르거나 확인하지 못했다(state/deploy.log)"
	fi
	active_slot >/dev/null || kept "active.conf가 알 수 없는 모양이다"

	check_timer || kept "$PROBLEM"
	if ! "$BASE/bin/guard-check.sh" >>"$LOG" 2>&1; then
		# guard-check.sh가 실행 중이던 Alloy를 멈춘다
		[[ $current != none ]] || kept "메타데이터 차단 규칙을 확인하지 못했다"
		stop_and_fail "메타데이터 차단 규칙을 확인하지 못했다"
	fi

	write_new_env
	image="$registry/jg4seasons-monitoring-alloy:$target"
	limited 120 docker pull --quiet "$image" >>"$LOG" 2>&1 || kept "이미지를 받지 못했다: $target(state/deploy.log)"
	docker rm -f jg4s-alloy-validate >>"$LOG" 2>&1 || true
	if ! limited 30 docker run --rm --name jg4s-alloy-validate --network none --read-only --cap-drop ALL \
		--security-opt no-new-privileges -m 256m --entrypoint /bin/alloy "$image" \
		validate /etc/alloy/config.alloy >>"$LOG" 2>&1; then
		docker rm -f jg4s-alloy-validate >>"$LOG" 2>&1 || true
		kept "새 이미지의 설정 검사가 실패했다(state/deploy.log)"
	fi
	# 이 SHA에 exporter가 있는지. 같은 커밋으로 만든 두 이미지 중 Alloy 이미지에 라벨이 있다(image/Dockerfile)
	usage="$(limited 10 docker image inspect -f "{{index .Config.Labels \"$USAGE_LABEL\"}}" "$image" 2>>"$LOG")" ||
		kept "새 이미지의 라벨을 읽지 못했다(state/deploy.log)"
	if [[ $usage == 1 ]]; then
		[[ -f $USAGE_NEW ]] || kept "파라미터가 없다: $USAGE_PARAM"
		limited 120 docker pull --quiet "$registry/jg4seasons-monitoring-sql-exporter:$target" >>"$LOG" 2>&1 ||
			kept "사용량 exporter 이미지를 받지 못했다: $target(state/deploy.log)"
	else
		# #107 이전 이미지(라벨 없음). DB 접속 정보 파라미터가 있어도 쓰지 않는다(값 검사는 앞에서 하므로 잘못된 값이면 kept)
		usage=""
		rm -f "$USAGE_NEW"
	fi

	if app_deploy_running; then kept "앱 배포가 진행 중이다(컨테이너를 바꾸기 직전에 확인)"; fi
	if [[ -f $ALLOY_ENV ]]; then
		cp -p "$ALLOY_ENV" "$OLD_ENV"
		had_env=1
	fi
	if [[ -f $USAGE_ENV ]]; then
		cp -p "$USAGE_ENV" "$USAGE_OLD"
		had_usage_env=1
	fi
	changing=1
	mv -f "$NEW_ENV" "$ALLOY_ENV"
	if [[ -n $usage ]]; then
		mv -f "$USAGE_NEW" "$USAGE_ENV"
	else
		rm -f "$USAGE_ENV"
	fi
	set_tag "$target"
	start_containers || rollback "새 컨테이너를 켜지 못했다(state/deploy.log)"
	verify "$target" || rc=$?
	case $rc in
	0) echo "deployed $target" ;;
	3)
		save_failed_log
		restore_files
		stop_and_fail "$PROBLEM. 차단 규칙과 앱은 바꾸지 않았고, 태그와 비밀값은 배포 전으로 돌렸다"
		;;
	*) rollback "$PROBLEM" ;;
	esac
}

main "$@"
