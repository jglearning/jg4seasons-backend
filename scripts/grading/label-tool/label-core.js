// 평가셋 라벨 도구의 판단 규칙(화면 없음). 브라우저는 globalThis.LabelCore, node 테스트는 require로 쓴다.
// 칸 라벨·쓴 글자 규칙은 실행기 ManifestLoader의 문항 규칙·PrintedHint와 같아야 한다(다르면 도구가 저장한 manifest를 실행기가 거부).
// 인쇄된 글자 판단은 printed-hint-cases.json 사례 표를 node 테스트와 Java PrintedHintTest가 함께 읽어 묶는다.
// 정답·문항 번호·사진 파일·학생 나눔은 보지 않는다. 덮어쓴 뒤 실행기 --check로 확인.
;(function () {
  'use strict'

  const LABELS = ['correct', 'wrong', 'blank', 'illegible']
  // PrintedHint.LETTER "([A-Za-z])(\\s.*)?"를 Java 뜻 그대로: \s는 ASCII 공백만, .은 줄 끝 문자(\n \r \u0085 \u2028 \u2029) 제외
  const LETTER = /^([A-Za-z])([ \t\n\x0B\f\r][^\n\r\u0085\u2028\u2029]*)?$/
  const NBSP = '\u00A0\u2007\u202F'
  const UNICODE_SPACE = /[\t\n\x0B\f\r\x1C-\x1F\p{Zs}\p{Zl}\p{Zp}]/u

  /** Java String.strip()과 같게: Character.isWhitespace(줄 바꿈 없는 공백 셋은 공백 아님)만 앞뒤에서 지움 */
  function javaStrip(s) {
    const ws = (c) => !NBSP.includes(c) && UNICODE_SPACE.test(c)
    let start = 0
    let end = s.length
    while (start < end && ws(s[start])) start++
    while (end > start && ws(s[end - 1])) end--
    return s.slice(start, end)
  }

  /** 답 칸에 인쇄된 글자가 있는 문항인지(B·D만). 실행기 PrintedHint.isPrinted와 같음 */
  function isPrintedHint(section, hint) {
    if (hint == null || (section !== 'B' && section !== 'D')) return false
    const h = javaStrip(hint)
    return LETTER.test(h) || h.includes('…')
  }

  /** 인쇄된 한 글자(소문자). 숙어처럼 한 글자가 아니면 null. PrintedHint.letter와 같음 */
  function printedLetter(section, hint) {
    if (!isPrintedHint(section, hint)) return null
    const m = LETTER.exec(javaStrip(hint))
    return m ? m[1].toLowerCase() : null
  }

  /** 앞뒤 공백 제거, 빈 값은 null. blank·illegible은 늘 null */
  function normalizeWritten(label, written) {
    if (label === 'blank' || label === 'illegible') return null
    if (written == null) return null
    const w = String(written).trim()
    return w === '' ? null : w
  }

  function isBlank(s) {
    return s == null || String(s).trim() === ''
  }

  /** 문항 하나의 검사 문제. 없으면 null. 문구는 ManifestLoader와 같은 뜻 */
  function itemProblem(section, item) {
    if (item.label == null) return 'label 없음'
    if (!LABELS.includes(item.label)) return 'label은 correct·wrong·blank·illegible 중 하나(' + item.label + ')'
    const hasWritten = !isBlank(item.written)
    switch (item.label) {
      case 'wrong':
        return hasWritten ? null : 'wrong에는 written 필수'
      case 'correct':
        return !hasWritten && isPrintedHint(section, item.hint)
          ? '인쇄된 글자가 있는 문항은 correct에도 written 필수(학생이 실제로 쓴 부분)'
          : null
      default:
        return hasWritten ? item.label + '에는 written을 쓰지 않음' : null
    }
  }

  /** manifest 전체의 문항 문제 목록 */
  function manifestProblems(manifest) {
    const problems = []
    manifest.photos.forEach((photo, i) => {
      photo.items.forEach((item) => {
        const problem = itemProblem(photo.section, item)
        if (problem) problems.push(i + 1 + '번 사진(' + photo.file + ') ' + item.no + '번: ' + problem)
      })
    })
    return problems
  }

  /** 문항 tags의 학생 표시(student=wrong·student=correct). 없으면 null */
  function studentMark(item) {
    for (const tag of item.tags || []) {
      if (tag === 'student=wrong') return 'wrong'
      if (tag === 'student=correct') return 'correct'
    }
    return null
  }

  /** 학생 표시가 있고 라벨이 정해진 칸(illegible 빼고)에서 라벨이 학생 표시와 다른지. 미정 칸은 다르다고 보지 않음 */
  function differsFromStudent(item) {
    const mark = studentMark(item)
    return mark != null && item.label != null && item.label !== 'illegible' && item.label !== mark
  }

  /** 학생 표시가 있고 라벨이 정해진 칸(미정·illegible 빼고)이 분모, 라벨 = 학생 표시인 칸이 분자 */
  function agreement(manifest) {
    let agreed = 0
    let compared = 0
    for (const photo of manifest.photos) {
      for (const item of photo.items) {
        const mark = studentMark(item)
        if (mark == null || item.label == null || item.label === 'illegible') continue
        compared++
        if (item.label === mark) agreed++
      }
    }
    return { agreed, compared }
  }

  function sameItem(a, b) {
    return a.label === b.label && normalizeWritten(a.label, a.written) === normalizeWritten(b.label, b.written)
  }

  /** 같은 자리 사진 하나에서 라벨 또는 written이 다른 칸 수. 한쪽에만 있는 칸도 셈 */
  function photoChangedCount(before, after, i) {
    const oldItems = (before.photos[i] && before.photos[i].items) || []
    const newItems = (after.photos[i] && after.photos[i].items) || []
    let n = 0
    for (let j = 0; j < Math.max(oldItems.length, newItems.length); j++) {
      if (!oldItems[j] || !newItems[j] || !sameItem(oldItems[j], newItems[j])) n++
    }
    return n
  }

  /** 같은 자리 문항끼리 라벨 또는 written이 다른 칸 수(공백만 다른 written은 같다고 봄) */
  function countChanged(before, after) {
    let n = 0
    for (let i = 0; i < Math.max(before.photos.length, after.photos.length); i++) n += photoChangedCount(before, after, i)
    return n
  }

  function photoChanged(before, after, i) {
    return photoChangedCount(before, after, i) > 0
  }

  /** 도구가 다루기 전에 필요한 모양. 실행기의 나머지 검사(정답·번호·사진 파일·학생 나눔)는 --check */
  function structureProblems(m) {
    const problems = []
    if (m == null || typeof m !== 'object') return ['manifest가 객체가 아님']
    if (typeof m.setName !== 'string' || m.setName.trim() === '') problems.push('setName 없음')
    if (!Number.isInteger(m.setVersion) || m.setVersion < 1) problems.push('setVersion은 1 이상 정수')
    if (!Array.isArray(m.revisions) || m.revisions.length === 0) problems.push('버전 기록(revisions) 없음')
    else if (m.revisions[m.revisions.length - 1].version !== m.setVersion) problems.push('버전 기록의 마지막 버전이 setVersion과 다름')
    if (!Array.isArray(m.photos) || m.photos.length === 0) return problems.concat('사진(photos) 없음')
    m.photos.forEach((p, i) => {
      const at = i + 1 + '번 사진'
      if (p == null || typeof p.file !== 'string' || p.file === '') problems.push(at + ': file 없음')
      if (p == null || !Array.isArray(p.items)) problems.push(at + ': 문항(items) 없음')
      else if (p.items.some((it) => it == null || typeof it !== 'object')) problems.push(at + ': 비어 있는 문항')
      if (p != null && p.tags != null && !Array.isArray(p.tags)) problems.push(at + ': tags는 목록')
    })
    return problems
  }

  /**
   * "이어서 하기": 방금 연 파일(original)을 바탕으로 저장본에서 라벨·written만 (사진 파일, 번호)로 옮긴다.
   * 정답·hint가 달라진 칸, 연 파일에 없는 칸은 옮기지 않고 skipped로 셈. 다 봤음은 연 파일에 있는 사진만.
   */
  function mergeSaved(original, saved) {
    const next = clone(original)
    const savedPhotos = new Map(((saved.manifest && saved.manifest.photos) || []).map((p) => [p.file, p]))
    let carried = 0
    let skipped = 0
    for (const photo of next.photos) {
      const old = savedPhotos.get(photo.file)
      if (!old) continue
      const oldItems = new Map((old.items || []).map((it) => [it.no, it]))
      for (const item of photo.items) {
        const prev = oldItems.get(item.no)
        if (!prev || (prev.label === item.label && prev.written === item.written)) continue
        if (prev.answer !== item.answer || prev.hint !== item.hint) {
          skipped++
          continue
        }
        item.label = prev.label
        item.written = prev.written
        carried++
      }
    }
    const files = new Set(next.photos.map((p) => p.file))
    const reviewed = (saved.reviewed || []).filter((f) => files.has(f))
    return { manifest: next, reviewed, carried, skipped }
  }

  /** "다 봤음"이 필요한데 없는 사진 파일. 처음 확정이면 모든 사진, 다시 확정이면 바뀐 칸이 있는 사진만 */
  function photosNeedingReview(manifest, original, reviewed) {
    const seen = new Set(reviewed || [])
    return manifest.photos
      .filter((photo, i) => (original.confirmed ? photoChanged(original, manifest, i) : true))
      .map((photo) => photo.file)
      .filter((file) => !seen.has(file))
  }

  /**
   * 인쇄된 글자가 있는 문항 가운데 correct이고 written이 빈 칸을 채운다(있는 값은 덮지 않음).
   * 한 글자 hint: 정답이 그 글자로 시작하면 첫 글자를 뺀 값, 아니면 건너뜀. 숙어 hint(…): 정답 전체
   * (실행기는 숙어를 통째로 비교하고 한 글자 hint만 앞에 붙여 본다).
   */
  function fillPrinted(section, items) {
    let filled = 0
    let skipped = 0
    const out = items.map((item) => {
      if (item.label !== 'correct' || !isBlank(item.written) || !isPrintedHint(section, item.hint)) return item
      const letter = printedLetter(section, item.hint)
      const answer = String(item.answer || '').trim()
      if (letter == null) {
        filled++
        return { ...item, written: answer }
      }
      if (answer.length > 1 && answer[0].toLowerCase() === letter) {
        filled++
        return { ...item, written: answer.slice(1) }
      }
      skipped++
      return item
    })
    return { items: out, filled, skipped }
  }

  function clone(value) {
    return JSON.parse(JSON.stringify(value))
  }

  /**
   * 확정. 입력은 바꾸지 않고 새 manifest를 돌려준다. 문제가 있으면 {problems}.
   * 처음 확정(연 파일이 미확정): 버전 그대로, 마지막 버전 기록의 reason = "<사유> · 학생 표시 일치 a/b".
   * 다시 확정: 바뀐 칸이 있으면 버전 +1과 연 파일의 기록에 하나 추가(사유 필수), 없으면 그대로(기록도 그대로).
   */
  function confirm(manifest, original, reason, reviewed) {
    // 이름·버전·기록은 연 파일 것을 씀(도구가 바꾸지 않음), 사진·문항은 작업본 것
    const shape = structureProblems({ ...original, photos: manifest.photos })
    if (shape.length > 0) return { problems: shape }
    const next = clone(manifest)
    next.setName = original.setName
    next.setVersion = original.setVersion
    next.revisions = clone(original.revisions)
    for (const photo of next.photos) {
      for (const item of photo.items) item.written = normalizeWritten(item.label, item.written)
    }
    const problems = manifestProblems(next)
    for (const file of photosNeedingReview(next, original, reviewed)) problems.push(file + ': 다 봤음 표시 없음')
    const changed = original.confirmed ? countChanged(original, next) : 0
    const needsReason = !original.confirmed || changed > 0
    const text = String(reason || '').trim()
    if (needsReason && text === '') problems.push('버전 사유 없음')
    if (problems.length > 0) return { problems }

    const a = agreement(next)
    const note = text + ' · 학생 표시 일치 ' + a.agreed + '/' + a.compared
    if (!original.confirmed) {
      next.revisions[next.revisions.length - 1].reason = note
    } else if (changed > 0) {
      next.setVersion = original.setVersion + 1
      next.revisions.push({ version: next.setVersion, changedItems: changed, reason: note })
    }
    next.confirmed = true
    return { manifest: next }
  }

  /** 브라우저 저장본 키. 세트·버전마다 다름 */
  function storageKey(manifest) {
    return 'label-tool:' + manifest.setName + ':' + manifest.setVersion
  }

  const api = {
    LABELS,
    isPrintedHint,
    printedLetter,
    normalizeWritten,
    itemProblem,
    manifestProblems,
    studentMark,
    differsFromStudent,
    agreement,
    countChanged,
    photosNeedingReview,
    structureProblems,
    mergeSaved,
    fillPrinted,
    confirm,
    storageKey,
  }
  if (typeof module !== 'undefined' && module.exports) module.exports = api
  else globalThis.LabelCore = api
})()
