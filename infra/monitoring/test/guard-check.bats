#!/usr/bin/env bats
# guard-check.sh가 차단 규칙이 없을 때 Alloy만 멈추는지 본다. nft와 docker는 가짜로 바꾼다.
# 실제 nft와 Docker로 보는 시험은 guard.sh에 있다.

bats_require_minimum_version 1.5.0

ALLOY=aaaaaaaaaaaa
OTHER=bbbbbbbbbbbb
EXPORTER=cccccccccccc # 사용량 exporter(#107)

setup() {
	export FAKE="$BATS_TEST_TMPDIR/fake"
	mkdir -p "$FAKE/bin"
	: >"$FAKE/calls"
	echo "$ALLOY" >"$FAKE/running"
	echo "$EXPORTER" >"$FAKE/exp-running"
	rules 'iifname "br-jg4smon" ip daddr 169.254.169.254 drop' 'iifname "br-jg4smon" ip6 daddr fd00:ec2::254 drop'
	cat >"$FAKE/bin/nft" <<'EOF'
#!/usr/bin/env bash
echo "nft $*" >>"$FAKE/calls"
[[ -f $FAKE/nft-hangs ]] && exec sleep 60
[[ -f $FAKE/nft-fails ]] && { echo "Error: No such file or directory" >&2; exit 1; }
cat "$FAKE/rules"
EOF
	# ps는 Alloy(또는 exporter)의 라벨로 찾을 때만 그 컨테이너를 돌려준다. 조건이 없으면 앱도 함께 돌려줘서, 조건을 빠뜨리면 시험이 실패한다
	cat >"$FAKE/bin/docker" <<'EOF'
#!/usr/bin/env bash
echo "docker $*" >>"$FAKE/calls"
[[ -f $FAKE/docker-fails ]] && exit 1
case "$1" in
ps)
	if [[ "$*" == *"label=com.docker.compose.project=jg4seasons-monitoring"* && "$*" == *"label=com.docker.compose.service=alloy"* ]]; then
		[[ -f $FAKE/alloy-ps-fails ]] && exit 1
		cat "$FAKE/running"
	elif [[ "$*" == *"label=com.docker.compose.project=jg4seasons-monitoring"* && "$*" == *"label=com.docker.compose.service=usage-exporter"* ]]; then
		[[ -f $FAKE/exp-ps-fails ]] && exit 1
		cat "$FAKE/exp-running"
	else
		echo bbbbbbbbbbbb
		cat "$FAKE/running" "$FAKE/exp-running"
	fi
	;;
stop | kill)
	[[ -f $FAKE/$1-fails ]] && exit 1
	if [[ "$*" == *cccccccccccc* ]]; then : >"$FAKE/exp-running"; else : >"$FAKE/running"; fi
	;;
esac
exit 0
EOF
	chmod +x "$FAKE/bin/nft" "$FAKE/bin/docker"
	export PATH="$FAKE/bin:$PATH" GUARD_CHECK_TIMEOUT=1
	SCRIPT="$BATS_TEST_DIRNAME/../bin/guard-check.sh"
}

# nft가 보여 주는 테이블을 만든다: rules <규칙...>
rules() {
	{
		printf 'table inet jg4s_imds_guard {\n\tchain prerouting {\n'
		printf '\t\ttype filter hook prerouting priority raw; policy accept;\n'
		printf '\t\t%s\n' "$@"
		printf '\t}\n}\n'
	} >"$FAKE/rules"
}

# 감시 컨테이너(Alloy와 사용량 exporter)만 멈췄다
stopped_only_alloy() {
	grep -qE "^docker (stop|kill) .*$ALLOY" "$FAKE/calls"
	grep -qE "^docker (stop|kill) .*$EXPORTER" "$FAKE/calls"
	[ ! -s "$FAKE/running" ] && [ ! -s "$FAKE/exp-running" ]
	run ! grep -qE "^docker .*$OTHER" "$FAKE/calls"
}

changed_nothing() {
	run ! grep -qE '^docker (stop|kill|rm|start|restart|compose|update|run|exec)' "$FAKE/calls"
}

@test "rules_ok_does_nothing" {
	run bash "$SCRIPT"
	[ "$status" -eq 0 ]
	[[ "$output" == "OK"* ]]
	changed_nothing
}

@test "guard/imds.nft의 규칙이 그대로면 통과한다" {
	# 설명과 테이블을 새로 만드는 두 줄을 빼면 nft가 보여 주는 모양과 같다
	sed -n '/^table inet jg4s_imds_guard {$/,$p' "$BATS_TEST_DIRNAME/../guard/imds.nft" >"$FAKE/rules"
	[ -s "$FAKE/rules" ]
	run bash "$SCRIPT"
	[ "$status" -eq 0 ]
	changed_nothing
}

@test "missing_ipv4_stops_alloy" {
	rules 'iifname "br-jg4smon" ip6 daddr fd00:ec2::254 drop'
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	[[ "$output" == *"IPv4"* ]]
	stopped_only_alloy
}

@test "missing_ipv6_stops_alloy" {
	rules 'iifname "br-jg4smon" ip daddr 169.254.169.254 drop'
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	[[ "$output" == *"IPv6"* ]]
	stopped_only_alloy
}

@test "다른 브리지의 규칙이나 accept 규칙은 차단으로 보지 않는다" {
	rules 'iifname "br-other" ip daddr 169.254.169.254 drop' 'iifname "br-jg4smon" ip6 daddr fd00:ec2::254 drop'
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	stopped_only_alloy
	echo "$ALLOY" >"$FAKE/running"
	rules 'iifname "br-jg4smon" ip daddr 169.254.169.254 accept' 'iifname "br-jg4smon" ip6 daddr fd00:ec2::254 drop'
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
}

@test "앞에 accept 규칙이 끼어들면 차단으로 보지 않는다" {
	rules 'accept' 'iifname "br-jg4smon" ip daddr 169.254.169.254 drop' 'iifname "br-jg4smon" ip6 daddr fd00:ec2::254 drop'
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	stopped_only_alloy
}

@test "체인이 prerouting에 걸려 있지 않으면 차단으로 보지 않는다" {
	sed -i '/type filter hook/d' "$FAKE/rules"
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	stopped_only_alloy
}

@test "nft_error_stops_alloy" {
	touch "$FAKE/nft-fails"
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	stopped_only_alloy
}

@test "nft가 끝나지 않아도 Alloy를 멈춘다" {
	touch "$FAKE/nft-hangs"
	run timeout 10 bash "$SCRIPT"
	[ "$status" -eq 1 ]
	stopped_only_alloy
}

@test "stop이 실패하면 kill로 멈춘다" {
	rules
	touch "$FAKE/stop-fails"
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	# "NOT STOPPED"에도 STOPPED가 들어 있어 함께 본다
	[[ "$output" == *"STOPPED: Alloy is stopped"* && "$output" != *"NOT STOPPED"* ]]
	grep -qE "^docker kill .*$ALLOY" "$FAKE/calls"
}

@test "stop_failure_is_error" {
	rules
	touch "$FAKE/stop-fails" "$FAKE/kill-fails"
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	[[ "$output" == *"NOT STOPPED"* ]]
	# 다음 실행 때 다시 시도한다
	rm "$FAKE/stop-fails" "$FAKE/kill-fails"
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	[[ "$output" == *"STOPPED"* && "$output" != *"NOT STOPPED"* ]]
}

@test "Docker를 조회하지 못하면 멈췄다고 하지 않는다" {
	rules
	touch "$FAKE/docker-fails"
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	[[ "$output" == *"NOT STOPPED"* ]]
}

@test "never_touches_app" {
	rules
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	stopped_only_alloy
	# 다시 켜거나 지우거나 규칙을 바꾸지 않는다
	run ! grep -qE '^docker (rm|start|restart|compose|update|run|exec)' "$FAKE/calls"
	run ! grep -qE '^nft .*(add|insert|delete|flush|-f)' "$FAKE/calls"
}

@test "alloy_already_stopped_is_safe" {
	rules
	: >"$FAKE/running"
	: >"$FAKE/exp-running"
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	[[ "$output" == *"not running"* ]]
	changed_nothing
}

@test "Alloy가 멈춰 있어도 사용량 exporter가 켜져 있으면 멈춘다" {
	rules
	: >"$FAKE/running"
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	[[ "$output" == *"STOPPED: Alloy is stopped"* && "$output" != *"NOT STOPPED"* ]]
	grep -qE "^docker (stop|kill) .*$EXPORTER" "$FAKE/calls"
	[ ! -s "$FAKE/exp-running" ]
	run ! grep -qE "^docker .*$OTHER" "$FAKE/calls"
}

@test "사용량 exporter를 멈추지 못하면 멈췄다고 하지 않는다" {
	rules
	: >"$FAKE/running"
	touch "$FAKE/stop-fails" "$FAKE/kill-fails"
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	[[ "$output" == *"NOT STOPPED"* ]]
}

# 리뷰(#107): 한 서비스의 목록만 읽지 못해도, 읽은 컨테이너는 멈추고 NOT STOPPED로 끝낸다(멈추지 않으면 차단 없이 계속 켜져 있다)
@test "사용량 exporter 목록만 읽지 못해도 Alloy는 멈춘다" {
	rules
	touch "$FAKE/exp-ps-fails"
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	grep -qE "^docker (stop|kill) .*$ALLOY" "$FAKE/calls"
	[ ! -s "$FAKE/running" ]
	[[ "$output" == *"NOT STOPPED"* && "$output" == *"usage-exporter"* ]]
}

@test "Alloy 목록만 읽지 못해도 사용량 exporter는 멈춘다" {
	rules
	touch "$FAKE/alloy-ps-fails"
	run bash "$SCRIPT"
	[ "$status" -eq 1 ]
	grep -qE "^docker (stop|kill) .*$EXPORTER" "$FAKE/calls"
	[ ! -s "$FAKE/exp-running" ]
	[[ "$output" == *"NOT STOPPED"* && "$output" == *"alloy"* ]]
}
