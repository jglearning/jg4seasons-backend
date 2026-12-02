#!/usr/bin/env bats
# ship-prune.sh: 전송용 로그(ADR 0044)를 수정 시각 기준으로 72시간·300MB에 맞춰 지운다. 최근 2시간 안에 바뀐 파일은 남긴다.
# 시험에서는 상한을 작게(JG4S_SHIP_MAX_BYTES) 바꿔 큰 파일을 만들지 않는다.

bats_require_minimum_version 1.5.0

setup() {
	DIR="$BATS_TEST_TMPDIR/ship"
	mkdir -p "$DIR"
	SCRIPT="$BATS_TEST_DIRNAME/../bin/ship-prune.sh"
	export JG4S_SHIP_MAX_BYTES=1000
}

# make <이름> <크기(바이트)> <몇 분 전에 바뀌었나>
make() {
	head -c "$2" /dev/zero >"$DIR/$1"
	touch -d "@$(($(date +%s) - $3 * 60))" "$DIR/$1"
}

@test "72시간 넘은 파일은 지우고 그 안의 파일은 남긴다" {
	make access-old.log 10 $((73 * 60))
	make access-keep.log 10 $((71 * 60))
	run bash "$SCRIPT" "$DIR"
	[ "$status" -eq 0 ]
	[ ! -e "$DIR/access-old.log" ]
	[ -e "$DIR/access-keep.log" ]
	[[ "$output" == "pruned age=1 size=0 kept=1 "* ]]
}

@test "합계가 상한을 넘으면 오래된 파일부터 지워 상한 아래로 맞춘다" {
	# 이름 순서와 수정 시각 순서를 반대로: 이름이 아니라 수정 시각으로 고르는지 본다
	make access-c.log 400 600
	make access-b.log 400 500
	make access-a.log 400 400
	run bash "$SCRIPT" "$DIR"
	[ "$status" -eq 0 ]
	[ ! -e "$DIR/access-c.log" ]
	[ -e "$DIR/access-b.log" ]
	[ -e "$DIR/access-a.log" ]
	[[ "$output" == "pruned age=0 size=1 kept=2 "* ]]
}

# 설치 순서상 타이머의 첫 실행은 Nginx 적용 전 빈 폴더에서 돈다
@test "빈 폴더면 아무것도 지우지 않고 0으로 끝낸다" {
	run bash "$SCRIPT" "$DIR"
	[ "$status" -eq 0 ]
	[ "$output" = "pruned age=0 size=0 kept=0 total_mb=0" ]
}

@test "최근 2시간 안에 바뀐 파일은 상한을 넘어도 남기고 넘은 것을 종료 코드 3으로 알린다" {
	make access-old.log 600 300
	# 최근 파일 하나만으로도 상한(1000)을 넘는다
	make access-now.log 1200 30
	run bash "$SCRIPT" "$DIR"
	# systemd 유닛이 실패로 보이게(주 1회 확인에서 드러남)
	[ "$status" -eq 3 ]
	[ ! -e "$DIR/access-old.log" ]
	[ -e "$DIR/access-now.log" ]
	[[ "$output" == *" over_limit" ]]
}

# 서버(KST)와 컨테이너(UTC)가 9시간 어긋나도 이름이 아니라 수정 시각으로 본다
@test "파일 이름의 시각은 보지 않고 수정 시각만 본다" {
	make access-2099-01-01T00.log 10 $((80 * 60))
	make access-2000-01-01T00.log 10 10
	run bash "$SCRIPT" "$DIR"
	[ "$status" -eq 0 ]
	[ ! -e "$DIR/access-2099-01-01T00.log" ]
	[ -e "$DIR/access-2000-01-01T00.log" ]
}

@test "전송용 로그가 아닌 파일과 폴더는 건드리지 않는다" {
	make other.txt 5000 $((90 * 60))
	make access-x.log.gz 5000 $((90 * 60))
	mkdir "$DIR/access-dir.log"
	touch -d "@$(($(date +%s) - 90 * 3600))" "$DIR/access-dir.log"
	run bash "$SCRIPT" "$DIR"
	[ "$status" -eq 0 ]
	[ -e "$DIR/other.txt" ]
	[ -e "$DIR/access-x.log.gz" ]
	[ -d "$DIR/access-dir.log" ]
}

@test "링크는 따라가지 않고 지우지도 않는다" {
	make target.txt 10 $((90 * 60))
	ln -s "$DIR/target.txt" "$DIR/access-link.log"
	# 링크 자체의 시각도 오래되게(방금 만든 링크는 "최근 파일"이라 지우는 코드가 있어도 남는다)
	touch -h -d "@$(($(date +%s) - 90 * 3600))" "$DIR/access-link.log"
	run bash "$SCRIPT" "$DIR"
	[ "$status" -eq 0 ]
	[ -L "$DIR/access-link.log" ]
	[ -e "$DIR/target.txt" ]
}

@test "폴더가 없으면 FAILED로 끝낸다" {
	run bash "$SCRIPT" "$BATS_TEST_TMPDIR/none"
	[ "$status" -eq 1 ]
	[[ "$output" == "FAILED: "* ]]
}

# CI의 bats는 root라 폴더 권한으로는 실패를 만들 수 없다. 실패하는 가짜 rm을 앞에 둔다
@test "지우지 못하면 FAILED로 끝낸다" {
	make access-old.log 10 $((73 * 60))
	mkdir -p "$BATS_TEST_TMPDIR/bin"
	printf '#!/bin/sh\nexit 1\n' >"$BATS_TEST_TMPDIR/bin/rm"
	chmod +x "$BATS_TEST_TMPDIR/bin/rm"
	PATH="$BATS_TEST_TMPDIR/bin:$PATH" run bash "$SCRIPT" "$DIR"
	[ "$status" -eq 1 ]
	[[ "$output" == *"FAILED: "* ]]
	[ -e "$DIR/access-old.log" ]
}

@test "기본 폴더와 상한은 운영 값이다" {
	# shellcheck disable=SC2016 # 스크립트의 글자 그대로를 찾는다
	grep -qx 'readonly DIR="${1:-/opt/jg4seasons/nginx/ship}"' "$SCRIPT"
	# shellcheck disable=SC2016
	grep -qx 'readonly MAX_BYTES="${JG4S_SHIP_MAX_BYTES:-314572800}" # 300MB' "$SCRIPT"
	grep -qx 'readonly MAX_AGE_MIN=4320 # 72시간' "$SCRIPT"
	grep -qx 'readonly KEEP_MIN=120 # 최근 2시간' "$SCRIPT"
}

@test "타이머는 1시간마다 이 스크립트를 실행한다" {
	local unit="$BATS_TEST_DIRNAME/../prune"
	grep -qx 'ExecStart=/opt/jg4seasons-monitoring/bin/ship-prune.sh' "$unit/jg4s-ship-prune.service"
	grep -qx 'OnCalendar=hourly' "$unit/jg4s-ship-prune.timer"
	grep -qx 'Persistent=true' "$unit/jg4s-ship-prune.timer"
}
