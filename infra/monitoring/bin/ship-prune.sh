#!/usr/bin/env bash
# 전송용 요청 로그(ADR 0044)를 지운다. systemd 타이머(jg4s-ship-prune.timer)가 1시간마다 root로 실행한다.
#   ship-prune.sh [폴더]
# 1) 수정 시각이 72시간 넘은 access-*.log 삭제  2) 합계가 300MB를 넘으면 오래된 것부터 삭제
# 최근 2시간 안에 바뀐 파일은 지우지 않는다(지금 쓰는 파일). 판단은 이름이 아니라 수정 시각: 서버(KST)와 Nginx 컨테이너(UTC)의 시간대가 달라도 맞게
# 아직 Loki로 보내지 못한 파일도 지울 수 있다. 목표는 "72시간 또는 300MB 중 먼저 닿는 쪽까지 다시 보냄"
# 마지막 줄: "pruned age=<수> size=<수> kept=<수> total_mb=<수>"(상한을 못 맞추면 끝에 " over_limit"와 종료 3), 실패하면 "FAILED: …"와 종료 1
set -uo pipefail

readonly DIR="${1:-/opt/jg4seasons/nginx/ship}"
readonly MAX_BYTES="${JG4S_SHIP_MAX_BYTES:-314572800}" # 300MB
readonly MAX_AGE_MIN=4320 # 72시간
readonly KEEP_MIN=120 # 최근 2시간

fail() {
	echo "FAILED: $*"
	exit 1
}

[[ -d $DIR ]] || fail "no folder $DIR"
now=$(date +%s) || fail "date"

# Nginx가 만드는 이름만(app.conf의 $logstamp). 폴더는 Nginx(uid 101)가 쓰는 곳이라, 이름에 줄바꿈을 넣은 파일로
# 아래 줄 단위 목록을 속여 root인 이 스크립트가 폴더 밖 파일을 지우게 하지 못하도록 모양이 다른 이름은 읽지 않는다
readonly NAME='^access-[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}\.log$'

# 수정 시각 순서(오래된 것 먼저)로 "시각 크기 이름". 링크와 폴더, 다른 이름은 뺀다
list() {
	local f
	for f in "$DIR"/access-*.log; do
		[[ ${f##*/} =~ $NAME && -f $f && ! -L $f ]] || continue
		stat -c '%Y %s %n' "$f" || return 1
	done | sort -n
}

# 지우기 직전에도 폴더 바로 아래의 그 이름인지 다시 본다
remove() {
	[[ $1 == "$DIR/${1##*/}" && ${1##*/} =~ $NAME ]] || fail "not a ship log: ${1##*/}"
	rm -f -- "$1" || fail "cannot remove ${1##*/}"
}

by_age=0
by_size=0
files=$(list) || fail "cannot read $DIR"

total=0
kept=()
while read -r mtime size name; do
	[[ -n ${name:-} ]] || continue
	if ((now - mtime > MAX_AGE_MIN * 60)); then
		remove "$name"
		by_age=$((by_age + 1))
	else
		kept+=("$mtime $size $name")
		total=$((total + size))
	fi
done <<<"$files"

# 오래된 것부터 지워 상한 아래로. 최근 파일만 남으면 멈추고 알린다
left=()
for entry in "${kept[@]}"; do
	read -r mtime size name <<<"$entry"
	if ((total > MAX_BYTES && now - mtime > KEEP_MIN * 60)); then
		remove "$name"
		by_size=$((by_size + 1))
		total=$((total - size))
	else
		left+=("$name")
	fi
done

line="pruned age=$by_age size=$by_size kept=${#left[@]} total_mb=$((total / 1048576))"
if ((total > MAX_BYTES)); then
	# 최근 2시간 파일만으로 상한을 넘음(요청 급증). 유닛이 실패로 보이게 3으로 끝낸다
	echo "$line over_limit"
	exit 3
fi
echo "$line"
