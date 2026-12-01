#!/usr/bin/env bats
# mem-sample.sh의 값·빈칸·입력 검사. /proc와 cgroup은 임시 폴더로, docker는 가짜로 바꾼다.
# 실행: docker run --rm -v "$PWD:/repo" -w /repo bats/bats:1.11.0 infra/monitoring/test

bats_require_minimum_version 1.5.0

BLUE=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
GREEN=bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb
HEADER="time,mem_available_kb,swap_used_kb,pswpin,pswpout,oom_kill,psi_full_avg10,containers"

setup() {
	export FAKE="$BATS_TEST_TMPDIR/fake" MEM_SAMPLE_PROC="$BATS_TEST_TMPDIR/proc" MEM_SAMPLE_CGROUP="$BATS_TEST_TMPDIR/cgroup"
	export MEM_SAMPLE_INTERVAL=1
	mkdir -p "$FAKE/bin" "$MEM_SAMPLE_PROC/pressure" "$MEM_SAMPLE_CGROUP/system.slice"
	printf 'MemTotal: 1878016 kB\nMemFree: 200000 kB\nMemAvailable: 800000 kB\nSwapTotal: 2097148 kB\nSwapFree: 2035708 kB\n' \
		>"$MEM_SAMPLE_PROC/meminfo"
	printf 'nr_free_pages 1\npswpin 11\npswpout 22\noom_kill 3\n' >"$MEM_SAMPLE_PROC/vmstat"
	printf 'some avg10=1.50 avg60=0.00 avg300=0.00 total=5\nfull avg10=0.25 avg60=0.00 avg300=0.00 total=4\n' \
		>"$MEM_SAMPLE_PROC/pressure/memory"
	cat >"$FAKE/bin/docker" <<'EOF'
#!/usr/bin/env bash
echo "$*" >>"$FAKE/calls"
[[ -f $FAKE/docker-fails ]] && exit 1
case "${*: -1}" in
a*) echo /jg4seasons-app-blue-1 ;;
b*) echo /jg4seasons-app-green-1 ;;
*) exit 1 ;;
esac
EOF
	chmod +x "$FAKE/bin/docker"
	: >"$FAKE/calls"
	export PATH="$FAKE/bin:$PATH"
	SCRIPT="$BATS_TEST_DIRNAME/../bin/mem-sample.sh"
	OUT="$BATS_TEST_TMPDIR/out.csv"
}

# 컨테이너 하나의 cgroup 폴더(운영 서버처럼 systemd 드라이버): container <id> <현재> <최대> <스왑> <oom_kill>
container() {
	local dir="$MEM_SAMPLE_CGROUP/system.slice/docker-$1.scope"
	mkdir -p "$dir.new"
	echo "$2" >"$dir.new/memory.current"
	echo "$3" >"$dir.new/memory.peak"
	echo "$4" >"$dir.new/memory.swap.current"
	printf 'low 0\nhigh 0\nmax 7\noom 1\noom_kill %s\noom_group_kill 0\n' "$5" >"$dir.new/memory.events"
	printf 'anon 333\nfile 999\nanon_thp 111\n' >"$dir.new/memory.stat"
	mv "$dir.new" "$dir"
}

# 줄 번호의 칸 하나: field <줄> <칸>
field() { sed -n "${1}p" "$OUT" | cut -d, -f"$2"; }

# 결과 파일이 그 줄 수가 될 때까지 최대 10초 기다린다. 넘으면 실패한다(끝없이 기다리지 않는다)
wait_lines() {
	local _
	for _ in $(seq 1 100); do
		[[ -f $OUT && "$(wc -l <"$OUT")" -ge $1 ]] && return 0
		sleep 0.1
	done
	echo "결과 파일이 10초 안에 $1줄이 되지 않았다"
	return 1
}

@test "머리글과 첫 값을 쓰고, 정한 시간만큼 간격마다 한 줄씩 남긴다" {
	container "$BLUE" 500 700 40 2
	run bash "$SCRIPT" 2 "$OUT"
	[ "$status" -eq 0 ]
	[ "${lines[-1]}" = "DONE rows=3" ]
	[ "$(wc -l <"$OUT")" -eq 4 ]
	[ "$(sed -n 1p "$OUT")" = "$HEADER" ]
	[[ "$(field 2 1)" =~ ^20[0-9]{2}-[0-9]{2}-[0-9]{2}T[0-9:]{8}Z$ ]]
	[ "$(sed -n 2p "$OUT" | cut -d, -f2-)" = "800000,61440,11,22,3,0.25,jg4seasons-app-blue-1=500/700/40/2/333" ]
}

@test "간격만큼 기다렸다가 다음 줄을 남긴다" {
	local begin=$SECONDS
	run bash "$SCRIPT" 2 "$OUT"
	[ "$status" -eq 0 ]
	((SECONDS - begin >= 2 && SECONDS - begin <= 5))
}

@test "컨테이너가 없으면 컨테이너 칸을 비우고 0을 쓰지 않는다" {
	run bash "$SCRIPT" 1 "$OUT"
	[ "$status" -eq 0 ]
	[ "$(sed -n 2p "$OUT" | cut -d, -f2-)" = "800000,61440,11,22,3,0.25," ]
}

@test "컨테이너의 파일이 없으면 그 값만 비운다" {
	container "$BLUE" 500 700 40 2
	rm "$MEM_SAMPLE_CGROUP/system.slice/docker-$BLUE.scope/memory.peak"
	rm "$MEM_SAMPLE_CGROUP/system.slice/docker-$BLUE.scope/memory.events"
	run bash "$SCRIPT" 1 "$OUT"
	[ "$status" -eq 0 ]
	[ "$(field 2 8)" = "jg4seasons-app-blue-1=500//40//333" ]
}

@test "memory.stat이 없으면 anon만 비운다" {
	container "$BLUE" 500 700 40 2
	rm "$MEM_SAMPLE_CGROUP/system.slice/docker-$BLUE.scope/memory.stat"
	run bash "$SCRIPT" 1 "$OUT"
	[ "$status" -eq 0 ]
	[ "$(field 2 8)" = "jg4seasons-app-blue-1=500/700/40/2/" ]
}

@test "서버 값이 없으면 빈칸으로 둔다" {
	printf 'MemTotal: 1878016 kB\nSwapTotal: 2097148 kB\n' >"$MEM_SAMPLE_PROC/meminfo"
	rm "$MEM_SAMPLE_PROC/vmstat"
	run bash "$SCRIPT" 1 "$OUT"
	[ "$status" -eq 0 ]
	[ "$(sed -n 2p "$OUT" | cut -d, -f2-)" = ",,,,,0.25," ]
}

@test "PSI 파일이 없거나 읽을 수 없으면 PSI 칸을 비운다" {
	rm "$MEM_SAMPLE_PROC/pressure/memory"
	run bash "$SCRIPT" 1 "$OUT"
	[ "$status" -eq 0 ]
	[ "$(field 2 7)" = "" ]
	# PSI가 꺼진 커널은 파일이 있어도 읽기에 실패한다(여기서는 폴더로 읽기 실패를 만든다)
	mkdir "$MEM_SAMPLE_PROC/pressure/memory"
	run bash "$SCRIPT" 1 "$OUT.2"
	[ "$status" -eq 0 ]
	[ "$(sed -n 2p "$OUT.2" | cut -d, -f7)" = "" ]
}

@test "측정 중에 뜬 컨테이너와 사라진 컨테이너를 다음 줄부터 반영한다" {
	container "$BLUE" 500 700 40 2
	bash "$SCRIPT" 4 "$OUT" 3>&- &
	local pid=$!
	wait_lines 2
	container "$GREEN" 300 310 0 0
	wait_lines 4
	mv "$MEM_SAMPLE_CGROUP/system.slice/docker-$BLUE.scope" "$BATS_TEST_TMPDIR/gone"
	wait "$pid"
	[ "$(field 2 8)" = "jg4seasons-app-blue-1=500/700/40/2/333" ]
	[ "$(field 4 8)" = "jg4seasons-app-blue-1=500/700/40/2/333;jg4seasons-app-green-1=300/310/0/0/333" ]
	[ "$(field 6 8)" = "jg4seasons-app-green-1=300/310/0/0/333" ]
}

@test "docker는 새 컨테이너의 이름을 볼 때만, 컨테이너마다 한 번 부른다" {
	container "$BLUE" 500 700 40 2
	container "$GREEN" 300 310 0 0
	run bash "$SCRIPT" 3 "$OUT"
	[ "$status" -eq 0 ]
	[ "$(sort "$FAKE/calls")" = "inspect -f {{.Name}} $BLUE
inspect -f {{.Name}} $GREEN" ]
}

@test "이름을 알 수 없으면 id 앞자리를 쓰고 다음 줄에서 다시 확인한다" {
	container "$BLUE" 500 700 40 2
	touch "$FAKE/docker-fails"
	bash "$SCRIPT" 2 "$OUT" 3>&- &
	local pid=$!
	wait_lines 2
	rm "$FAKE/docker-fails"
	wait "$pid"
	[ "$(field 2 8)" = "id-aaaaaaaaaaaa=500/700/40/2/333" ]
	[ "$(field 4 8)" = "jg4seasons-app-blue-1=500/700/40/2/333" ]
}

@test "cgroupfs 드라이버의 폴더도 읽는다" {
	container "$BLUE" 500 700 40 2
	mkdir -p "$MEM_SAMPLE_CGROUP/docker"
	mv "$MEM_SAMPLE_CGROUP/system.slice/docker-$BLUE.scope" "$MEM_SAMPLE_CGROUP/docker/$BLUE"
	mkdir "$MEM_SAMPLE_CGROUP/docker/buildkit"
	run bash "$SCRIPT" 1 "$OUT"
	[ "$status" -eq 0 ]
	[ "$(field 2 8)" = "jg4seasons-app-blue-1=500/700/40/2/333" ]
}

@test "숫자가 아닌 값은 빈칸으로 둔다" {
	container "$BLUE" 500 max 40 2
	printf 'full avg10=SECRET avg60=0.00\n' >"$MEM_SAMPLE_PROC/pressure/memory"
	run bash "$SCRIPT" 1 "$OUT"
	[ "$status" -eq 0 ]
	[ "$(field 2 7)" = "" ]
	[ "$(field 2 8)" = "jg4seasons-app-blue-1=500//40/2/333" ]
}

@test "환경 변수와 로그를 읽지 않고, 파일은 소유자만 읽는다" {
	export DB_PASSWORD=SECRET-VALUE
	container "$BLUE" 500 700 40 2
	echo "DB_PASSWORD=SECRET-VALUE" >"$MEM_SAMPLE_CGROUP/system.slice/docker-$BLUE.scope/environ"
	run bash "$SCRIPT" 1 "$OUT"
	[ "$status" -eq 0 ]
	[[ "$output" != *SECRET* ]]
	run ! grep -q SECRET "$OUT"
	run ! grep -qE 'logs|env|Config' "$FAKE/calls"
	[ "$(stat -c %a "$OUT")" = 600 ]
}

@test "있는 파일은 덮어쓰지 않는다" {
	echo keep >"$OUT"
	run bash "$SCRIPT" 1 "$OUT"
	[ "$status" -eq 1 ]
	[[ "$output" != *DONE* ]]
	[ "$(cat "$OUT")" = keep ]
}

@test "폴더가 없으면 실패하고 DONE을 출력하지 않는다" {
	run bash "$SCRIPT" 1 "$BATS_TEST_TMPDIR/none/out.csv"
	[ "$status" -eq 1 ]
	[[ "$output" != *DONE* ]]
}

@test "시간이나 인자가 틀리면 2로 끝나고 파일을 만들지 않는다" {
	local value
	for value in "" abc 0 -5 1.5 007 7201 99999999999999999999; do
		run bash "$SCRIPT" "$value" "$OUT"
		[ "$status" -eq 2 ]
		[ ! -e "$OUT" ]
	done
	run bash "$SCRIPT" 5
	[ "$status" -eq 2 ]
	run bash "$SCRIPT" 5 "$OUT" extra
	[ "$status" -eq 2 ]
	[ ! -e "$OUT" ]
}

@test "쓰기에 실패하면 DONE을 출력하지 않는다" {
	# 파일 크기를 0으로 제한하면 파일은 만들어지지만 쓰기는 실패한다
	run bash -c 'trap "" XFSZ; ulimit -f 0; exec bash "$0" 1 "$1"' "$SCRIPT" "$OUT"
	[ "$status" -eq 1 ]
	[[ "$output" == *"FAILED: cannot write"* ]]
	[[ "$output" != *DONE* ]]
}
