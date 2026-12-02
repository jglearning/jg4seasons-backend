#!/usr/bin/env bash
# 서버와 컨테이너의 메모리를 5초마다 CSV로 남긴다. 읽기만 하고 서버 설정과 컨테이너는 바꾸지 않는다.
#   mem-sample.sh <초(1~7200)> <새 파일>
# 터미널이 끊겨도 계속 재려면: systemd-run --unit=<이름> mem-sample.sh 2400 /root/mem.csv
#
# 칸: 시각(UTC), 쓸 수 있는 메모리(kB), 쓴 스왑(kB), pswpin·pswpout(페이지)·oom_kill(서버 전체 누적),
#     PSI full avg10, 컨테이너 목록(이름=현재/최대/현재 스왑/oom_kill/anon;…, 메모리는 바이트)
# - 현재·최대에는 파일 캐시가 들어 있다. anon은 컨테이너의 프로세스가 쓴 메모리다(파일 캐시, 공유 메모리·tmpfs, 스왑으로 나간 것은 들어 있지 않다).
# - 읽지 못한 값은 빈칸이다. 0으로 바꾸지 않는다.
# - 컨테이너의 최대 메모리(memory.peak)는 컨테이너가 시작된 뒤의 최댓값이다. 첫 줄의 값이 측정을 시작할 때의 값이다.
# - 컨테이너 목록은 cgroup에서 읽는다. docker는 처음 보는 컨테이너의 이름을 볼 때만 부른다
#   (docker를 매번 부르면 그 메모리가 측정값에 섞인다). 환경 변수와 로그는 읽지 않는다.
# 마지막 줄이 "DONE rows=<줄 수>"일 때만 정한 시간만큼 다 쟀다.
# 시험(infra/monitoring/test)은 MEM_SAMPLE_*로 경로와 간격을 바꾼다.
set -uo pipefail
umask 077
export LC_ALL=C TZ=UTC

readonly PROC="${MEM_SAMPLE_PROC:-/proc}"
readonly CGROUP="${MEM_SAMPLE_CGROUP:-/sys/fs/cgroup}"
readonly INTERVAL="${MEM_SAMPLE_INTERVAL:-5}"
readonly MAX_SECONDS=7200
declare -A names=()

usage() {
	echo "usage: mem-sample.sh <seconds 1-$MAX_SECONDS> <new file>"
	exit 2
}

fail() {
	echo "FAILED: $*"
	exit 1
}

# 파일의 첫 줄이 숫자면 변수에 넣고, 아니면 비운다: read_number <변수> <파일>
read_number() {
	local first_line=""
	{ IFS= read -r first_line <"$2"; } 2>/dev/null
	[[ $first_line =~ ^[0-9]+$ ]] || first_line=""
	printf -v "$1" '%s' "$first_line"
}

# "이름 숫자" 줄에서 숫자를 찾는다: read_key <변수> <파일> <이름>
read_key() {
	local key text _ found=""
	while read -r key text _; do
		if [[ $key == "$3" ]]; then
			[[ $text =~ ^[0-9]+$ ]] && found="$text"
			break
		fi
	done 2>/dev/null < <(cat "$2" 2>/dev/null)
	printf -v "$1" '%s' "$found"
}

# PSI: 모든 작업이 메모리를 기다린 시간의 비율(최근 10초 평균, %)
read_psi() {
	local kind text _ found=""
	while read -r kind text _; do
		if [[ $kind == full && $text =~ ^avg10=([0-9]+(\.[0-9]+)?)$ ]]; then
			found="${BASH_REMATCH[1]}"
			break
		fi
	done 2>/dev/null < <(cat "$PROC/pressure/memory" 2>/dev/null)
	printf -v "$1" '%s' "$found"
}

# 이름=현재/최대/스왑/oom_kill/anon을 ;로 잇는다. systemd와 cgroupfs 드라이버의 폴더를 모두 본다
read_containers() {
	local dir id name current peak swap oom anon list=""
	for dir in "$CGROUP"/system.slice/docker-*.scope "$CGROUP"/docker/*; do
		id="${dir##*/}"
		id="${id#docker-}"
		id="${id%.scope}"
		[[ -d $dir && $id =~ ^[0-9a-f]{64}$ ]] || continue
		name="${names[$id]:-}"
		if [[ -z $name ]]; then
			name="$(timeout 3 docker inspect -f '{{.Name}}' "$id" 2>/dev/null </dev/null)"
			name="${name#/}"
			if [[ $name =~ ^[A-Za-z0-9][A-Za-z0-9_.-]*$ ]]; then
				names[$id]="$name"
			else
				name="id-${id:0:12}"
			fi
		fi
		read_number current "$dir/memory.current"
		read_number peak "$dir/memory.peak"
		read_number swap "$dir/memory.swap.current"
		read_key oom "$dir/memory.events" oom_kill
		read_key anon "$dir/memory.stat" anon
		# 읽는 사이에 사라진 컨테이너는 넣지 않는다
		[[ -d $dir ]] || continue
		list+="${list:+;}$name=$current/$peak/$swap/$oom/$anon"
	done
	printf -v "$1" '%s' "$list"
}

sample() {
	local now available swap_total swap_free swap_used="" pages_in pages_out kills psi containers
	printf -v now '%(%Y-%m-%dT%H:%M:%SZ)T' -1
	read_key available "$PROC/meminfo" MemAvailable:
	read_key swap_total "$PROC/meminfo" SwapTotal:
	read_key swap_free "$PROC/meminfo" SwapFree:
	if [[ -n $swap_total && -n $swap_free ]]; then swap_used=$((swap_total - swap_free)); fi
	read_key pages_in "$PROC/vmstat" pswpin
	read_key pages_out "$PROC/vmstat" pswpout
	read_key kills "$PROC/vmstat" oom_kill
	read_psi psi
	read_containers containers
	write_line "$now,$available,$swap_used,$pages_in,$pages_out,$kills,$psi,$containers"
}

write_line() {
	{ printf '%s\n' "$1" >>"$OUT"; } 2>/dev/null || fail "cannot write $OUT"
}

main() {
	[[ $# -eq 2 && $1 =~ ^[1-9][0-9]{0,3}$ && $INTERVAL =~ ^[1-9][0-9]?$ ]] || usage
	(($1 <= MAX_SECONDS)) || usage
	readonly OUT="$2"
	[[ ! -e $OUT && ! -L $OUT ]] || fail "$OUT already exists"
	# noclobber: 확인한 뒤에 누가 파일을 만들어도 덮어쓰지 않는다
	(set -C && : >"$OUT") 2>/dev/null || fail "cannot create $OUT"
	write_line "time,mem_available_kb,swap_used_kb,pswpin,pswpout,oom_kill,psi_full_avg10,containers"

	local begin="${EPOCHREALTIME/./}" step_us=$((INTERVAL * 1000000)) last=$(($1 / INTERVAL)) i left pause
	for ((i = 0; i <= last; i++)); do
		# 시작 시각을 기준으로 기다려서, 읽는 데 걸린 시간만큼 밀리지 않게 한다
		left=$((begin + i * step_us - ${EPOCHREALTIME/./}))
		((left > step_us)) && left=$step_us
		if ((left > 0)); then
			printf -v pause '%d.%06d' $((left / 1000000)) $((left % 1000000))
			sleep "$pause"
		fi
		sample
	done
	echo "DONE rows=$((last + 1))"
}

main "$@"
