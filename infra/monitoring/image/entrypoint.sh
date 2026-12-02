#!/bin/sh
# 비밀값 6개(지표 3개, 로그 3개)가 모두 있을 때만 Alloy를 시작한다. 값이 비어도 Alloy는 켜지고 전송만 실패하기 때문이다.
# 값은 출력하지 않고 빠진 이름만 알린다.
set -eu

missing=0
value=""
for name in REMOTE_WRITE_URL REMOTE_WRITE_USER REMOTE_WRITE_TOKEN LOKI_URL LOKI_USER LOKI_TOKEN; do
	eval "value=\${$name:-}"
	case "$value" in
	*[![:space:]]*) ;;
	*)
		echo "FAILED: $name is empty" >&2
		missing=1
		;;
	esac
done
unset value
[ "$missing" = 0 ] || exit 1

# 관리 화면은 컨테이너 안에서만 열고(배포 스크립트가 상태를 본다), 사용 중인 기능 정보는 제작사에 보내지 않는다
exec /bin/alloy run \
	--server.http.listen-addr=127.0.0.1:12345 \
	--storage.path=/var/lib/alloy/data \
	--disable-reporting \
	/etc/alloy/config.alloy
