#!/usr/bin/env bash
# 메타데이터 차단 규칙이 그대로인지 보고, 다르거나 조회하지 못하면 감시 컨테이너(Alloy와 사용량 exporter)만 멈춘다
# (systemd 타이머가 1분마다 실행). 둘 다 외부 통신 네트워크(br-jg4smon)에 붙는다. 출력 문구의 Alloy는 exporter를 포함한다
# (운영 문서와 시험이 이 문구를 찾는다).
# - 규칙을 다시 만들거나 감시 컨테이너를 다시 켜지 않는다. 왜 사라졌는지 사람이 확인한 뒤에 켠다.
# - 앱 컨테이너는 건드리지 않는다. compose 라벨로 감시 서비스만 찾는다.
# - 테이블 전체를 guard/imds.nft의 규칙과 비교한다. 앞에 accept가 끼어들어도 알 수 있게 하기 위해서다.
# 끝날 때: 0 = 차단 중, 1 = 차단을 확인하지 못함. 마지막 줄이 NOT STOPPED면 감시 컨테이너가 켜져 있을 수 있다(긴급 중지 필요).
set -uo pipefail
export LC_ALL=C

readonly TABLE=jg4s_imds_guard
readonly IPV4='iifname "br-jg4smon" ip daddr 169.254.169.254 drop'
readonly IPV6='iifname "br-jg4smon" ip6 daddr fd00:ec2::254 drop'
readonly EXPECTED="table inet $TABLE {
chain prerouting {
type filter hook prerouting priority raw; policy accept;
$IPV4
$IPV6
}
}"
readonly LIMIT="${GUARD_CHECK_TIMEOUT:-10}" # 명령 하나를 기다리는 시간(초)

limited() { timeout -k 2 "$LIMIT" "$@"; }

# 차단 중이면 0. 아니면 PROBLEM에 이유를 넣고 1
check_rules() {
	local table
	if ! table="$(limited nft list table inet "$TABLE" 2>/dev/null)"; then
		PROBLEM="cannot read the nftables table $TABLE"
		return 1
	fi
	# 들여쓰기와 빈 줄만 빼고 비교한다
	table="$(sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' -e '/^$/d' <<<"$table")"
	[[ $table == "$EXPECTED" ]] && return 0
	PROBLEM="the table $TABLE is not the expected one"
	grep -qxF "$IPV4" <<<"$table" || PROBLEM+=", the IPv4 rule is missing"
	grep -qxF "$IPV6" <<<"$table" || PROBLEM+=", the IPv6 rule is missing"
	return 1
}

# 켜져 있는 감시 서비스 하나의 id
service_ids() {
	limited docker ps -q --filter status=running --filter status=restarting --filter status=paused \
		--filter label=com.docker.compose.project=jg4seasons-monitoring \
		--filter "label=com.docker.compose.service=$1" 2>/dev/null
}

# 켜져 있는 Alloy와 사용량 exporter의 id를 IDS에 넣는다. 조회한 서비스의 id는 모두 넣고,
# 조회하지 못한 서비스 이름은 UNLISTED에 넣어 1. 한쪽을 못 읽어도 다른 쪽은 멈출 수 있게 한다
find_alloy() {
	local name ids
	IDS=""
	UNLISTED=""
	for name in alloy usage-exporter; do
		if ids="$(service_ids "$name")"; then
			IDS+="$ids"$'\n'
		else
			UNLISTED+=" $name"
		fi
	done
	IDS="$(sed '/^$/d' <<<"$IDS")"
	[[ -z $UNLISTED ]]
}

main() {
	local id
	PROBLEM=""
	IDS=""
	if check_rules; then
		echo "OK: the metadata block is in place"
		return 0
	fi
	echo "FAILED: $PROBLEM"
	# 한쪽 목록을 읽지 못해도 읽은 쪽은 멈춘다(어느 쪽인지 출력에 남긴다)
	if ! find_alloy && [[ -z $IDS ]]; then
		echo "NOT STOPPED: cannot list the Alloy container (unlisted:$UNLISTED)"
		return 1
	fi
	if [[ -z $IDS ]]; then
		echo "Alloy is not running"
		return 1
	fi
	for id in $IDS; do
		# 오래 기다리지 않고 멈춘다. 전송을 기다리던 값은 WAL에 남는다
		limited docker stop -t 2 "$id" >/dev/null 2>&1 || limited docker kill "$id" >/dev/null 2>&1
	done
	# 명령이 성공했는지가 아니라 실제로 꺼졌는지 본다. 두 목록을 모두 읽어야 멈췄다고 한다
	if find_alloy && [[ -z $IDS ]]; then
		echo "STOPPED: Alloy is stopped, the app was not changed"
	elif [[ -n $UNLISTED ]]; then
		echo "NOT STOPPED: cannot list the Alloy container (unlisted:$UNLISTED)"
	else
		echo "NOT STOPPED: Alloy may still be running"
	fi
	return 1
}

main "$@"
