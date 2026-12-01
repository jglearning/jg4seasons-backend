#!/usr/bin/env bash
# 감시 컨테이너의 메타데이터 차단을 격리된 서버에서 확인한다. 로컬에서만 실행한다(CI에서는 문법만 본다).
# 실행(저장소 최상위 폴더): bash infra/monitoring/test/guard.sh   (재부팅과 1분마다 하는 확인을 기다려 5분 넘게 걸린다)
#
# 시험용 서버: 운영과 같은 Ubuntu 26.04의 systemd·Docker·Compose·nftables를 컨테이너 하나에 설치해 실행한다.
# 로컬 Docker의 다른 컨테이너와 볼륨은 쓰지 않는다. 이미지를 받은 뒤의 시험은 실제 메타데이터 서버나 저장소에 연결하지 않는다.
# 가짜 메타데이터 서버(169.254.169.254, fd00:ec2::254)는 따로 나눈 네트워크에 두고 라우팅으로만 연결한다.
# 서버 자신의 주소로 두면 EC2와 달리 앱 네트워크의 ARP에도 응답하기 때문이다.
#
# 시험이 실제로 잡는지 볼 때: GUARD_COMPOSE=<바꾼 compose 파일> GUARD_QUICK=1(재시작·재부팅 시험을 뺀다)
set -uo pipefail
export MSYS_NO_PATHCONV=1

cd "$(dirname "$0")/../../.." || exit 1
readonly ID="jg4s-guard-test-$$"
readonly SERVER_IMAGE=jg4s-guard-server:ubuntu26.04 # 다시 실행할 때 쓰도록 남겨 둔다
readonly ALLOY_IMAGE=registry.test/jg4seasons-monitoring-alloy:guardtest
readonly CLIENT=python:3.12-slim
readonly COMPOSE="${GUARD_COMPOSE:-infra/monitoring/compose.yaml}"
readonly DIR=/opt/jg4seasons-monitoring
readonly TOKEN=SECRET-TOKEN-VALUE
FAILS=0
TMP="$(mktemp -d)"

cleanup() {
	docker rm -fv "$ID" >/dev/null 2>&1
	docker volume rm "$ID-docker" "$ID-containerd" >/dev/null 2>&1
	docker image rm "$ALLOY_IMAGE" >/dev/null 2>&1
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
	echo "     기대: $2 / 실제: $1"
	return 1
}
stop_test() {
	echo "FAIL $1"
	exit 1
}
on() { docker exec "$ID" "$@"; }        # 시험용 서버에서 실행
sh_on() { docker exec -i "$ID" bash -s; } # 표준 입력의 스크립트를 시험용 서버에서 실행
pause() { perl -e 'select(undef,undef,undef,$ARGV[0])' "$1"; }
compose() {
	on docker compose -p jg4seasons-monitoring -f $DIR/compose.yaml --env-file $DIR/runtime/compose.env "$@"
}
# wait_for <초> <명령...>: 성공할 때까지 1초마다 다시 본다
wait_for() {
	local i limit="$1"
	shift
	for ((i = 0; i < limit; i++)); do
		"$@" >/dev/null 2>&1 && return 0
		pause 1
	done
	return 1
}

for file in "$COMPOSE" infra/monitoring/guard/imds.nft infra/monitoring/guard/jg4s-imds-guard.service \
	infra/monitoring/guard/jg4s-imds-guard-check.service infra/monitoring/guard/jg4s-imds-guard-check.timer; do
	[[ -f $file ]] || stop_test "$file이 없다"
done

echo "== 시험용 서버 만들기"
docker build -q -t "$SERVER_IMAGE" - >"$TMP/build" 2>&1 <<'EOF' || stop_test "시험용 서버 이미지를 만들지 못했다"
FROM ubuntu:26.04
ENV container=docker DEBIAN_FRONTEND=noninteractive
RUN apt-get update -q && apt-get install -yq --no-install-recommends systemd systemd-sysv dbus docker.io docker-compose-v2 nftables iproute2 iptables curl python3 procps ca-certificates && rm -rf /var/lib/apt/lists/*
STOPSIGNAL SIGRTMIN+3
CMD ["/sbin/init"]
EOF
docker build -q -t "$ALLOY_IMAGE" infra/monitoring/image >>"$TMP/build" 2>&1 || stop_test "Alloy 이미지를 만들지 못했다"
docker run -d --privileged --cgroupns=private --tmpfs /run --tmpfs /tmp --name "$ID" \
	-v "$ID-docker:/var/lib/docker" -v "$ID-containerd:/var/lib/containerd" "$SERVER_IMAGE" >/dev/null ||
	stop_test "시험용 서버를 켜지 못했다"
docker_ready() { on docker info; }
wait_for 60 docker_ready || stop_test "시험용 서버의 Docker가 켜지지 않았다"
echo "Docker $(on docker version --format '{{.Server.Version}}'), Compose $(on docker compose version --short), $(on nft --version)"
docker image inspect "$CLIENT" >/dev/null 2>&1 || docker pull -q "$CLIENT" >/dev/null
docker save "$ALLOY_IMAGE" "$CLIENT" | docker exec -i "$ID" docker load >/dev/null || stop_test "이미지를 옮기지 못했다"

# 가짜 메타데이터 서버와 지표를 받는 서버. 재부팅해도 Docker보다 먼저 켜진다
sh_on <<'OUTER' || stop_test "가짜 서버를 만들지 못했다"
set -e
cat >/root/net.sh <<'EOF'
#!/bin/bash
set -e
ip netns add imds
ip link add v-host type veth peer name v-imds netns imds
sysctl -qw net.ipv6.conf.all.disable_ipv6=0 net.ipv6.conf.default.disable_ipv6=0 net.ipv6.conf.all.forwarding=1
ip addr add 10.99.0.1/30 dev v-host
ip -6 addr add fd02::1/64 dev v-host nodad
ip link set v-host up
n() { ip netns exec imds "$@"; }
n sysctl -qw net.ipv6.conf.all.disable_ipv6=0
n ip link set lo up
n ip addr add 10.99.0.2/30 dev v-imds
n ip -6 addr add fd02::2/64 dev v-imds nodad
n ip link set v-imds up
n ip addr add 169.254.169.254/32 dev lo
n ip -6 addr add fd00:ec2::254/128 dev lo nodad
n ip -6 route add default via fd02::1
ip route add 169.254.169.254 via 10.99.0.2
ip -6 route add fd00:ec2::254 via fd02::2
EOF
cat >/root/fake.py <<'EOF'
import http.server, socket, threading
class Imds(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200); self.end_headers(); self.wfile.write(b"FAKE-IMDS")
    def log_message(self, *a): pass
class Sink(Imds):
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if body and self.headers.get("Authorization", "").startswith("Basic "):
            open("/run/sink", "a").write("%d\n" % len(body))
        self.send_response(204); self.end_headers()
class V6(http.server.ThreadingHTTPServer):
    address_family = socket.AF_INET6
for server in (http.server.ThreadingHTTPServer(("169.254.169.254", 80), Imds), V6(("fd00:ec2::254", 80), Imds)):
    threading.Thread(target=server.serve_forever).start()
http.server.ThreadingHTTPServer(("10.99.0.2", 9090), Sink).serve_forever()
EOF
# 앱 역할. Alloy가 읽어 가면 로그에 남는다
cat >/root/app.py <<'EOF'
import http.server
class App(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200); self.send_header("Content-Type", "text/plain; version=0.0.4"); self.end_headers()
        self.wfile.write(b"process_start_time_seconds 1.7e9\n")
        print("GET", self.path, self.headers.get("User-Agent"), flush=True)
    def log_message(self, *a): pass
http.server.ThreadingHTTPServer(("0.0.0.0", 8080), App).serve_forever()
EOF
# 메타데이터에 연결해 본다: probe.py <v4|v6> [src <주소> | dev <인터페이스>]
cat >/root/probe.py <<'EOF'
import socket, sys
family, host = (socket.AF_INET6, "fd00:ec2::254") if sys.argv[1] == "v6" else (socket.AF_INET, "169.254.169.254")
s = socket.socket(family, socket.SOCK_STREAM); s.settimeout(3)
try:
    if sys.argv[2:3] == ["src"]: s.bind((sys.argv[3], 0))
    if sys.argv[2:3] == ["dev"]: s.setsockopt(socket.SOL_SOCKET, 25, sys.argv[3].encode() + b"\0")  # SO_BINDTODEVICE
except OSError as e:
    print("SETUP-FAILED", type(e).__name__); sys.exit()
try:
    s.connect((host, 80)); s.sendall(b"GET / HTTP/1.0\r\n\r\n"); data = b""
    while True:
        part = s.recv(4096)
        if not part: break
        data += part
    print("REACHED" if b"FAKE-IMDS" in data else "OTHER")
except OSError as e:
    print("BLOCKED")
EOF
cat >/etc/systemd/system/fake-net.service <<'EOF'
[Unit]
Before=docker.service
[Service]
ExecStartPre=/bin/bash /root/net.sh
ExecStart=/usr/sbin/ip netns exec imds /usr/bin/python3 /root/fake.py
[Install]
WantedBy=multi-user.target
EOF
systemctl daemon-reload
systemctl enable -q --now fake-net.service
docker network create jg4seasons_default >/dev/null
docker run -d --name jg4seasons-app-blue-1 --network jg4seasons_default --network-alias app-blue --restart unless-stopped \
	-v /root/app.py:/app.py:ro -v /root/probe.py:/probe.py:ro python:3.12-slim python3 /app.py >/dev/null
EOF_CHECK=$(for _ in 1 2 3 4 5 6 7 8 9 10; do curl -s -m 2 http://169.254.169.254/ && break; sleep 1; done)
[ "$EOF_CHECK" = FAKE-IMDS ]
OUTER

echo "== 설치(차단 규칙, 1분마다 확인, 감시 컨테이너)"
on mkdir -p $DIR/bin $DIR/guard $DIR/runtime
put() { docker exec -i "$ID" sh -c "cat > '$2' && chmod $3 '$2'" <"$1" || stop_test "$1을 옮기지 못했다"; }
put "$COMPOSE" $DIR/compose.yaml 644
put infra/monitoring/guard/imds.nft $DIR/guard/imds.nft 644
put infra/monitoring/bin/guard-check.sh $DIR/bin/guard-check.sh 755
for unit in jg4s-imds-guard.service jg4s-imds-guard-check.service jg4s-imds-guard-check.timer; do
	put "infra/monitoring/guard/$unit" "/etc/systemd/system/$unit" 644
done
sh_on <<EOF || stop_test "설치하지 못했다"
set -e
umask 077
printf 'ECR_REGISTRY=registry.test\nALLOY_TAG=guardtest\n' >$DIR/runtime/compose.env
printf 'REMOTE_WRITE_URL=http://10.99.0.2:9090/api/v1/write\nREMOTE_WRITE_USER=user\nREMOTE_WRITE_TOKEN=$TOKEN\n' >$DIR/runtime/alloy.env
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
running() { [[ $(on docker inspect -f '{{.State.Running}}' "$(alloy)") == true ]]; }
stopped() { [[ $(on docker inspect -f '{{.State.Running}}' "$(alloy)") == false ]]; }
app_running() { [[ $(on docker inspect -f '{{.State.Running}}' jg4seasons-app-blue-1) == true ]]; }
app_state() { on docker inspect -f '{{.State.Running}} {{.State.StartedAt}} {{.RestartCount}}' jg4seasons-app-blue-1; }
# 감시 컨테이너의 네트워크에서 같은 사용자와 권한으로 실행한다
probe() {
	on docker run --rm --network "container:$(alloy)" --user 473:473 --cap-drop ALL --security-opt no-new-privileges \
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
	check "$label: 감시 컨테이너가 켜져 있다" wait_for 60 running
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
check "연결한 것은 WAL 볼륨뿐이다" equal \
	"$(inspect '{{range .Mounts}}{{.Type}}:{{.Name}}:{{.Destination}};{{end}}')" \
	"volume:jg4seasons-monitoring_alloy-data:/var/lib/alloy/data;"
check "로그는 10MB × 3개" equal \
	"$(inspect '{{.HostConfig.LogConfig.Type}} {{index .HostConfig.LogConfig.Config "max-size"}} {{index .HostConfig.LogConfig.Config "max-file"}}')" \
	"json-file 10m 3"
check "네트워크는 두 개뿐이다" equal \
	"$(inspect '{{json .NetworkSettings.Networks}}' | python3 -c 'import json, sys; print(*sorted(json.load(sys.stdin)))')" \
	"jg4seasons-monitoring_egress jg4seasons_default"
# 기본 경로가 이름 순서로 우연히 맞은 것이 아닌지 본다
check "외부 통신 네트워크의 gw_priority가 더 높다" equal \
	"$(inspect '{{(index .NetworkSettings.Networks "jg4seasons-monitoring_egress").GwPriority}} {{(index .NetworkSettings.Networks "jg4seasons_default").GwPriority}}')" "1 0"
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
on systemctl restart jg4s-imds-guard.service
check "다시 적용하면 IPv4를 막는다" equal "$(probe v4)" BLOCKED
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

echo "== 7. flushed_rules_stop_alloy: 규칙을 지우면 2분 안에 Alloy만 멈춘다"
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

echo "== 8. failed_guard_stops_alloy: 부팅 때 규칙을 적용하지 못하면 Alloy만 멈춘다"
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
