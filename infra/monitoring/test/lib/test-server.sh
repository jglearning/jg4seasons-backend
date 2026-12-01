#!/usr/bin/env bash
# guard.sh와 deploy-e2e.sh가 함께 쓰는 격리된 시험용 서버. 직접 실행하지 않는다(저장소 최상위 폴더에서 source한다).
#
# 운영과 같은 Ubuntu 26.04의 systemd·Docker·Compose·nftables를 컨테이너 하나에 설치해 실행한다.
# 로컬 Docker의 다른 컨테이너와 볼륨은 쓰지 않는다. 이미지를 받은 뒤의 시험은 실제 메타데이터 서버나 저장소에 연결하지 않는다.
# 가짜 메타데이터 서버(169.254.169.254, fd00:ec2::254)는 따로 나눈 네트워크에 두고 라우팅으로만 연결한다.
# 서버 자신의 주소로 두면 EC2와 달리 앱 네트워크의 ARP에도 응답하기 때문이다.
# 부르는 쪽이 정하는 것: ID(컨테이너 이름), IMAGES(끝나면 지울 이미지)
# shellcheck disable=SC2034 # 부르는 쪽에서 쓰는 값이 있다

readonly SERVER_IMAGE=jg4s-guard-server:ubuntu26.04 # 다시 실행할 때 쓰도록 남겨 둔다
readonly CLIENT=python:3.12-slim
readonly DIR=/opt/jg4seasons-monitoring
readonly TOKEN=SECRET-TOKEN-VALUE
FAILS=0
TMP="$(mktemp -d)"

cleanup() {
	docker rm -fv "$ID" >/dev/null 2>&1
	docker volume rm "$ID-docker" "$ID-containerd" >/dev/null 2>&1
	docker image rm "${IMAGES[@]}" >/dev/null 2>&1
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
docker_ready() { on docker info; }
put() { docker exec -i "$ID" sh -c "cat > '$2' && chmod $3 '$2'" <"$1" || stop_test "$1을 옮기지 못했다"; } # <파일> <서버 경로> <권한>

# 서버를 켜고 이미지를 옮긴다: start_server <이미지...>
start_server() {
	docker build -q -t "$SERVER_IMAGE" - >"$TMP/build" 2>&1 <<'EOF' || stop_test "시험용 서버 이미지를 만들지 못했다"
FROM ubuntu:26.04
ENV container=docker DEBIAN_FRONTEND=noninteractive
RUN apt-get update -q && apt-get install -yq --no-install-recommends systemd systemd-sysv dbus docker.io docker-compose-v2 nftables iproute2 iptables curl python3 procps ca-certificates && rm -rf /var/lib/apt/lists/*
STOPSIGNAL SIGRTMIN+3
CMD ["/sbin/init"]
EOF
	docker run -d --privileged --cgroupns=private --tmpfs /run --tmpfs /tmp --name "$ID" \
		-v "$ID-docker:/var/lib/docker" -v "$ID-containerd:/var/lib/containerd" "$SERVER_IMAGE" >/dev/null ||
		stop_test "시험용 서버를 켜지 못했다"
	wait_for 60 docker_ready || stop_test "시험용 서버의 Docker가 켜지지 않았다"
	echo "Docker $(on docker version --format '{{.Server.Version}}'), Compose $(on docker compose version --short), $(on nft --version)"
	docker image inspect "$CLIENT" >/dev/null 2>&1 || docker pull -q "$CLIENT" >/dev/null
	docker save "$CLIENT" "$@" | docker exec -i "$ID" docker load >/dev/null || stop_test "이미지를 옮기지 못했다"
	start_fakes
}

# 가짜 메타데이터 서버, 지표를 받는 서버, 앱 역할. 재부팅해도 Docker보다 먼저 켜진다
start_fakes() {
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
    def do_PUT(self):  # 토큰 요청(IMDSv2)
        self.send_response(200); self.end_headers(); self.wfile.write(b"FAKE-IMDS-TOKEN")
    def log_message(self, *a): pass
class Sink(Imds):
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        try: code = int(open("/run/sink-code").read())  # 시험에서 전송 실패를 만들 때만 있다
        except (OSError, ValueError): code = 204
        if code == 204 and body and self.headers.get("Authorization", "").startswith("Basic "):
            open("/run/sink", "a").write("%d\n" % len(body))
        self.send_response(code); self.end_headers()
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
        # 실제 앱을 켠 직후(146개)와 비슷한 수
        body = "process_start_time_seconds 1.7e9\n" + "".join('demo_total{n="%d"} 1\n' % i for i in range(140))
        self.wfile.write(body.encode())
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
	--label com.docker.compose.project=jg4seasons --label com.docker.compose.service=app-blue \
	-v /root/app.py:/app.py:ro -v /root/probe.py:/probe.py:ro python:3.12-slim python3 /app.py >/dev/null
EOF_CHECK=$(for _ in 1 2 3 4 5 6 7 8 9 10; do curl -s -m 2 http://169.254.169.254/ && break; sleep 1; done)
[ "$EOF_CHECK" = FAKE-IMDS ]
OUTER
}

# 저장소의 감시 파일을 운영과 같은 경로에 옮긴다: install_files <compose 파일>
install_files() {
	local unit
	on mkdir -p $DIR/bin $DIR/guard $DIR/runtime $DIR/state
	put "$1" $DIR/compose.yaml 644
	put infra/monitoring/guard/imds.nft $DIR/guard/imds.nft 644
	put infra/monitoring/bin/guard-check.sh $DIR/bin/guard-check.sh 755
	for unit in jg4s-imds-guard.service jg4s-imds-guard-check.service jg4s-imds-guard-check.timer; do
		put "infra/monitoring/guard/$unit" "/etc/systemd/system/$unit" 644
	done
}
