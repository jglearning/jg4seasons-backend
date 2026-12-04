#!/usr/bin/env bash
# 감시 컨테이너의 메타데이터 차단을 격리된 서버에서 확인한다. 로컬에서만 실행한다(CI에서는 문법만 본다).
# 실행(저장소 최상위 폴더): bash infra/monitoring/test/guard.sh   (재부팅과 1분마다 하는 확인을 기다려 5분 넘게 걸린다)
#
# 시험용 서버와 가짜 메타데이터 서버는 lib/test-server.sh에 있다.
#
# 시험이 실제로 잡는지 볼 때: GUARD_COMPOSE=<바꾼 compose 파일> GUARD_QUICK=1(재시작·재부팅 시험을 뺀다)
set -uo pipefail
export MSYS_NO_PATHCONV=1

cd "$(dirname "$0")/../../.." || exit 1
readonly ID="jg4s-guard-test-$$"
readonly ALLOY_IMAGE=registry.test/jg4seasons-monitoring-alloy:guardtest
# 사용량 exporter(#107). 같은 외부 통신 네트워크에 붙어 같은 차단과 중지 대상이다. DB는 없다(닿지 않는 주소)
readonly EXPORTER_IMAGE=registry.test/jg4seasons-monitoring-sql-exporter:guardtest
readonly IMAGES=("$ALLOY_IMAGE" "$EXPORTER_IMAGE")
readonly COMPOSE="${GUARD_COMPOSE:-infra/monitoring/compose.yaml}"
# shellcheck source=infra/monitoring/test/lib/test-server.sh
source infra/monitoring/test/lib/test-server.sh

for file in "$COMPOSE" infra/monitoring/guard/imds.nft infra/monitoring/guard/jg4s-imds-guard.service \
	infra/monitoring/guard/jg4s-imds-guard-check.service infra/monitoring/guard/jg4s-imds-guard-check.timer; do
	[[ -f $file ]] || stop_test "$file이 없다"
done

echo "== 시험용 서버 만들기"
docker build -q -t "$ALLOY_IMAGE" infra/monitoring/image >"$TMP/alloy" 2>&1 || stop_test "Alloy 이미지를 만들지 못했다"
docker build -q -t "$EXPORTER_IMAGE" infra/monitoring/sql-exporter >>"$TMP/alloy" 2>&1 || stop_test "exporter 이미지를 만들지 못했다"
start_server "$ALLOY_IMAGE" "$EXPORTER_IMAGE"

echo "== 설치(차단 규칙, 1분마다 확인, 감시 컨테이너)"
install_files "$COMPOSE"
sh_on <<EOF || stop_test "설치하지 못했다"
set -e
umask 077
printf 'ECR_REGISTRY=registry.test\nALLOY_TAG=guardtest\n' >$DIR/runtime/compose.env
printf 'REMOTE_WRITE_URL=http://10.99.0.2:9090/api/v1/write\nREMOTE_WRITE_USER=user\nREMOTE_WRITE_TOKEN=$TOKEN\n' >$DIR/runtime/alloy.env
# 요청 로그(ADR 0044)용. 하나라도 없으면 이미지가 시작하지 않는다. 받는 곳은 없어도 차단 시험에는 영향 없음
printf 'LOKI_URL=http://10.99.0.2:3100/loki/api/v1/push\nLOKI_USER=user\nLOKI_TOKEN=$TOKEN\n' >>$DIR/runtime/alloy.env
# exporter는 수집할 때만 DB에 연결해 닿지 않는 주소여도 켜져 있다
printf 'SQLEXPORTER_TARGET_DSN=mysql://u:p@10.99.0.2:3306/x?tls=skip-verify\n' >$DIR/runtime/usage-exporter.env
nft -c -f $DIR/guard/imds.nft
systemd-analyze verify /etc/systemd/system/jg4s-imds-guard*.service /etc/systemd/system/jg4s-imds-guard-check.timer
systemctl daemon-reload
nft list tables | grep -v jg4s >/root/tables-before
systemctl enable -q --now jg4s-imds-guard.service
systemctl restart jg4s-imds-guard.service
nft list tables | grep -v jg4s >/root/tables-after
EOF
check "차단 규칙이 다른 테이블을 바꾸지 않는다" on cmp /root/tables-before /root/tables-after
check "두 번 적용해도 규칙이 겹치지 않는다" on $DIR/bin/guard-check.sh
on systemctl enable -q --now jg4s-imds-guard-check.timer
compose up -d >"$TMP/up" 2>&1 || {
	tail -5 "$TMP/up"
	stop_test "감시 컨테이너를 켜지 못했다"
}

alloy() { on docker ps -aq --filter label=com.docker.compose.project=jg4seasons-monitoring --filter label=com.docker.compose.service=alloy; }
exporter() { on docker ps -aq --filter label=com.docker.compose.project=jg4seasons-monitoring --filter label=com.docker.compose.service=usage-exporter; }
running() { [[ $(on docker inspect -f '{{.State.Running}}' "$(alloy)" "$(exporter)") == "true"$'\n'"true" ]]; }
stopped() { [[ $(on docker inspect -f '{{.State.Running}}' "$(alloy)" "$(exporter)") == "false"$'\n'"false" ]]; }
app_running() { [[ $(on docker inspect -f '{{.State.Running}}' jg4seasons-app-blue-1) == true ]]; }
app_state() { on docker inspect -f '{{.State.Running}} {{.State.StartedAt}} {{.RestartCount}}' jg4seasons-app-blue-1; }
# 감시 컨테이너의 네트워크에서 같은 사용자와 권한으로 실행한다
probe() {
	on docker run --rm --network "container:$(alloy)" --user 473:473 --cap-drop ALL --security-opt no-new-privileges \
		--read-only -v /root/probe.py:/probe.py:ro "$CLIENT" python3 /probe.py "$@"
}
exporter_probe() {
	on docker run --rm --network "container:$(exporter)" --user 65534:65534 --cap-drop ALL --security-opt no-new-privileges \
		--read-only -v /root/probe.py:/probe.py:ro "$CLIENT" python3 /probe.py "$@"
}
app_probe() { on docker exec jg4seasons-app-blue-1 python3 /probe.py v4; }
address() { on docker inspect -f "{{(index .NetworkSettings.Networks \"$1\").IPAddress}}" "$(alloy)"; }
in_alloy_net() { on nsenter -t "$(on docker inspect -f '{{.State.Pid}}' "$(alloy)")" -n "$@"; }
# 주소로 컨테이너 안의 인터페이스 이름을 찾는다
interface() { in_alloy_net ip -o -4 addr show | awk -v ip="$1" 'index($4, ip "/") == 1 {print $2}'; }

# 재시작할 때마다 다시 본다
check_block() {
	local label="$1" app_ip egress_ip route
	check "$label: 감시 컨테이너(Alloy와 exporter)가 켜져 있다" wait_for 60 running
	wait_for 30 app_running
	app_ip="$(address jg4seasons_default)"
	egress_ip="$(address jg4seasons-monitoring_egress)"
	route="$(in_alloy_net ip route get 169.254.169.254 | head -1)"
	check "$label: default_route_is_egress" equal \
		"$(awk '{for (i = 1; i < NF; i++) if ($i == "dev") print $(i + 1)}' <<<"$route")" "$(interface "$egress_ip")"
	check "$label: 외부 통신 네트워크의 주소를 쓴다" equal \
		"$(awk '{for (i = 1; i < NF; i++) if ($i == "src") print $(i + 1)}' <<<"$route")" "${egress_ip:-없음}"
	check "$label: monitoring_blocked" equal "$(probe v4)" BLOCKED
	check "$label: source_bind_blocked(앱 네트워크 주소)" equal "$(probe v4 src "$app_ip")" BLOCKED
	check "$label: source_bind_blocked(앱 네트워크 인터페이스)" equal "$(probe v4 dev "$(interface "$app_ip")")" BLOCKED
	check "$label: source_bind_blocked(외부 통신 인터페이스)" equal "$(probe v4 dev "$(interface "$egress_ip")")" BLOCKED
	check "$label: exporter_blocked" equal "$(exporter_probe v4)" BLOCKED
	check "$label: app_allowed" equal "$(app_probe)" REACHED
}

echo "== 1. 컨테이너 설정"
wait_for 30 running || stop_test "감시 컨테이너가 켜지지 않았다: $(on docker logs --tail 3 "$(alloy)" 2>&1)"
inspect() { on docker inspect -f "$1" "$(alloy)"; }
check "uid 473" equal "$(inspect '{{.Config.User}}')" "473:473"
check "읽기 전용" equal "$(inspect '{{.HostConfig.ReadonlyRootfs}}')" true
check "권한을 모두 뺀다" equal "$(inspect '{{.HostConfig.CapDrop}} {{.HostConfig.CapAdd}} {{.HostConfig.Privileged}}')" "[ALL] [] false"
check "no-new-privileges" equal "$(inspect '{{.HostConfig.SecurityOpt}}')" "[no-new-privileges:true]"
check "메모리 256MB" equal "$(inspect '{{.HostConfig.Memory}}')" 268435456
check "no_published_ports" equal "$(inspect '{{json .HostConfig.PortBindings}} {{.HostConfig.NetworkMode}}' | sed 's/ jg4seasons.*//')" "{}"
# Docker가 주는 순서는 정해져 있지 않아 정렬해 본다. 서버 폴더는 전송용 로그 하나만 읽기 전용(RW=false)
check "연결한 것은 WAL 볼륨과 읽기 전용 전송용 로그 폴더뿐이다" equal \
	"$(inspect '{{range .Mounts}}{{.Type}}:{{.Name}}:{{.Destination}}:{{.RW}}{{println}}{{end}}' | sed '/^$/d' | sort | tr '\n' ';')" \
	"bind::/logs:false;volume:jg4seasons-monitoring_alloy-data:/var/lib/alloy/data:true;"
check "전송용 로그 폴더는 서버의 Nginx 폴더다" equal \
	"$(inspect '{{range .Mounts}}{{if eq .Destination "/logs"}}{{.Source}}{{end}}{{end}}')" "/opt/jg4seasons/nginx/ship"
check "로그는 10MB × 3개" equal \
	"$(inspect '{{.HostConfig.LogConfig.Type}} {{index .HostConfig.LogConfig.Config "max-size"}} {{index .HostConfig.LogConfig.Config "max-file"}}')" \
	"json-file 10m 3"
check "네트워크는 두 개뿐이다" equal \
	"$(inspect '{{json .NetworkSettings.Networks}}' | python3 -c 'import json, sys; print(*sorted(json.load(sys.stdin)))')" \
	"jg4seasons-monitoring_egress jg4seasons_default"
# 기본 경로가 이름 순서로 우연히 맞은 것이 아닌지 본다
check "외부 통신 네트워크의 gw_priority가 더 높다" equal \
	"$(inspect '{{(index .NetworkSettings.Networks "jg4seasons-monitoring_egress").GwPriority}} {{(index .NetworkSettings.Networks "jg4seasons_default").GwPriority}}')" "1 0"
exporter_inspect() { on docker inspect -f "$1" "$(exporter)"; }
check "exporter: uid 65534, 읽기 전용, 권한 없음, 메모리 64MB" equal \
	"$(exporter_inspect '{{.Config.User}} {{.HostConfig.ReadonlyRootfs}} {{.HostConfig.CapDrop}} {{.HostConfig.SecurityOpt}} {{.HostConfig.Memory}}')" \
	"65534:65534 true [ALL] [no-new-privileges:true] 67108864"
# shellcheck disable=SC2016 # Go 템플릿의 변수다
check "exporter: 네트워크는 외부 통신 하나, 연결한 것과 연 포트가 없다" equal \
	"$(exporter_inspect '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}{{len .Mounts}} {{json .HostConfig.PortBindings}}')" \
	"jg4seasons-monitoring_egress 0 {}"
check "외부 통신 브리지의 이름" equal \
	"$(on docker network inspect -f '{{index .Options "com.docker.network.bridge.name"}}' jg4seasons-monitoring_egress)" br-jg4smon

echo "== 2. 차단"
check_block "설치 뒤"

# IPv6: compose의 네트워크는 IPv6를 쓰지 않는다. 같은 브리지에 시험용 네트워크를 붙여 규칙만 본다
v6_setup() {
	sh_on <<'EOF'
set -e
ip netns add v6test
ip link add v6-host type veth peer name v6-in netns v6test
ip link set v6-host master br-jg4smon up
sysctl -qw net.ipv6.conf.br-jg4smon.disable_ipv6=0
ip -6 addr replace fd01::1/64 dev br-jg4smon nodad
ip netns exec v6test sysctl -qw net.ipv6.conf.all.disable_ipv6=0
ip netns exec v6test ip -6 addr add fd01::2/64 dev v6-in nodad
ip netns exec v6test ip link set v6-in up
ip netns exec v6test ip -6 route add default via fd01::1
ip6tables -I FORWARD -j ACCEPT
EOF
}
v6_probe() { on ip netns exec v6test python3 /root/probe.py v6; }
v6_setup || stop_test "IPv6 시험용 네트워크를 만들지 못했다"
check "IPv6 주소도 막는다" equal "$(v6_probe)" BLOCKED

echo "== 3. no_rule_is_detected: 규칙이 없으면 실제로 연결된다(위의 결과가 차단 때문인지 확인)"
on systemctl stop jg4s-imds-guard-check.timer
on nft delete table inet jg4s_imds_guard
check "규칙이 없으면 감시 컨테이너가 IPv4에 연결된다" equal "$(probe v4)" REACHED
check "규칙이 없으면 앱 네트워크 주소로도 연결된다" equal "$(probe v4 src "$(address jg4seasons_default)")" REACHED
check "규칙이 없으면 외부 통신 인터페이스로도 연결된다" equal \
	"$(probe v4 dev "$(interface "$(address jg4seasons-monitoring_egress)")")" REACHED
echo "     참고: 규칙이 없을 때 앱 네트워크 인터페이스로는 $(probe v4 dev "$(interface "$(address jg4seasons_default)")")"
check "규칙이 없으면 IPv6에 연결된다" equal "$(v6_probe)" REACHED
check "규칙이 없으면 exporter도 연결된다" equal "$(exporter_probe v4)" REACHED
on systemctl restart jg4s-imds-guard.service
check "다시 적용하면 IPv4를 막는다" equal "$(probe v4)" BLOCKED
check "다시 적용하면 exporter도 막는다" equal "$(exporter_probe v4)" BLOCKED
check "다시 적용하면 IPv6를 막는다" equal "$(v6_probe)" BLOCKED
on sh -c 'ip netns del v6test; ip6tables -D FORWARD -j ACCEPT; ip -6 addr del fd01::1/64 dev br-jg4smon' >/dev/null 2>&1
on systemctl start jg4s-imds-guard-check.timer

echo "== 4. real_scrape_works: 이 설정으로 수집·전송하고 WAL에 쓴다(최대 100초)"
scraped() { on docker logs jg4seasons-app-blue-1 2>&1 | grep -q '/actuator/prometheus Alloy'; }
sent() { on test -s /run/sink; }
check "앱의 지표를 읽는다" wait_for 100 scraped
check "외부로 보낸다" wait_for 100 sent
check "WAL에 쓴다" on sh -c "find \$(docker volume inspect -f '{{.Mountpoint}}' jg4seasons-monitoring_alloy-data)/prometheus.remote_write.metrics/wal -type f -size +0 | grep -q ."
no_token() { [[ -n $(on docker logs "$(alloy)" 2>&1) ]] && ! on docker logs "$(alloy)" 2>&1 | grep -q "$TOKEN"; }
check "로그에 토큰이 없다" no_token

if [[ -n ${GUARD_QUICK:-} ]]; then
	echo "FAILS=$FAILS (GUARD_QUICK: 재시작·재부팅 시험을 하지 않음)"
	[[ $FAILS == 0 ]]
	exit
fi

echo "== 5. survives_docker_restart"
on systemctl restart docker
wait_for 60 docker_ready || stop_test "Docker를 다시 켜지 못했다"
check_block "Docker를 다시 켠 뒤"

echo "== 6. survives_reboot"
reboot_server() {
	docker restart -t 60 "$ID" >/dev/null
	wait_for 90 docker_ready || stop_test "재부팅 뒤 Docker가 켜지지 않았다"
}
reboot_server
check "재부팅하면 차단 서비스가 켜진다" equal "$(on systemctl is-active jg4s-imds-guard.service)" active
check "재부팅하면 타이머가 켜진다" equal "$(on systemctl is-active jg4s-imds-guard-check.timer)" active
# 시각(마이크로초)으로 규칙을 적용한 뒤에 Docker가 시작했는지 본다
stamp() { on systemctl show -p "$2" --value "$1"; }
order() { (($(stamp jg4s-imds-guard.service ExecMainExitTimestampMonotonic) <= $(stamp docker.service ExecMainStartTimestampMonotonic))); }
check "규칙을 적용한 뒤에 Docker를 시작한다" order
check_block "재부팅 뒤"

echo "== 7. flushed_rules_stop_alloy: 규칙을 지우면 2분 안에 감시 컨테이너(Alloy와 exporter)만 멈춘다"
before="$(app_state)"
on nft flush table inet jg4s_imds_guard
flushed=$SECONDS
check "지운 직후에는 연결된다(빈틈)" equal "$(probe v4)" REACHED
check "2분 안에 멈춘다" wait_for 120 stopped
echo "     지운 뒤 멈춘 것을 확인할 때까지 $((SECONDS - flushed))초(그동안 메타데이터에 연결할 수 있음)"
check "앱은 그대로다" equal "$(app_state)" "$before"
check "앱은 계속 메타데이터를 쓸 수 있다" equal "$(app_probe)" REACHED
logged() { on journalctl -u jg4s-imds-guard-check.service --no-pager | grep -q 'STOPPED: Alloy is stopped'; }
check "중지한 것을 systemd 로그에 남긴다" wait_for 10 logged
check "systemd에 실패로 남는다" equal "$(on systemctl is-failed jg4s-imds-guard-check.service)" failed
on systemctl restart jg4s-imds-guard.service
pause 70
check "규칙을 다시 적용해도 Alloy를 자동으로 켜지 않는다" stopped
check "규칙을 다시 적용하면 확인이 성공한다" equal "$(stamp jg4s-imds-guard-check.service Result)" success
on systemctl restart docker
wait_for 60 docker_ready || stop_test "Docker를 다시 켜지 못했다"
pause 5
check "Docker를 다시 켜도 멈춘 Alloy를 켜지 않는다" stopped
compose up -d >/dev/null 2>&1
check_block "사람이 다시 켠 뒤"

echo "== 8. failed_guard_stops_alloy: 부팅 때 규칙을 적용하지 못하면 감시 컨테이너만 멈춘다"
on sh -c "echo broken >$DIR/guard/imds.nft"
reboot_server
check "차단 서비스가 실패했다" equal "$(on systemctl is-failed jg4s-imds-guard.service)" failed
check "앱은 켜진다" wait_for 60 app_running
check "2분 안에 멈춘다" wait_for 120 stopped
started="$(inspect '{{.State.StartedAt}}')"
finished="$(inspect '{{.State.FinishedAt}}')"
echo "     Alloy가 켜져 있던 시간: $(on python3 -c '
import sys, datetime
a, b = [datetime.datetime.fromisoformat(t[:26].rstrip("Z") + "+00:00") for t in sys.argv[1:]]
print("%.1f초(그동안 메타데이터에 연결할 수 있음)" % (b - a).total_seconds())' "$started" "$finished")"
check "앱은 계속 메타데이터를 쓸 수 있다" equal "$(app_probe)" REACHED

echo "FAILS=$FAILS"
[[ $FAILS == 0 ]]
