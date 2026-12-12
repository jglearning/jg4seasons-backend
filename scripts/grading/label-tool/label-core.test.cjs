// 라벨 도구 판단 규칙 테스트. 실행: node --test scripts/grading/label-tool/label-core.test.cjs
// 값은 모두 가짜(apple 등). 교재 문항 값을 쓰지 않는다.
const test = require('node:test')
const assert = require('node:assert/strict')
const path = require('node:path')
const fs = require('node:fs')
const core = require('./label-core.js')

test('인쇄된_글자_판단은_실행기와_같은_사례표를_따른다', () => {
  const table = JSON.parse(fs.readFileSync(path.join(__dirname, 'printed-hint-cases.json'), 'utf8'))
  assert.ok(table.cases.length > 10)
  for (const [section, hint, printed, letter] of table.cases) {
    assert.equal(core.isPrintedHint(section, hint), printed, JSON.stringify([section, hint]))
    assert.equal(core.printedLetter(section, hint), letter, JSON.stringify([section, hint]))
  }
})

function item(no, fields = {}) {
  return { no, answer: 'apple', accepted: [], hint: null, label: 'correct', written: null, tags: [], ...fields }
}

function photo(file, section, items) {
  return { file, lessonCode: 'X-1', section, studentId: 's1', split: 'DEV', tags: [], items }
}

function fake({ confirmed = false, setVersion = 1, photos } = {}) {
  return {
    setName: 'fake',
    setVersion,
    confirmed,
    revisions: [{ version: setVersion, changedItems: 0, reason: '가져옴' }],
    photos: photos ?? [photo('p1.jpg', 'A', [item(1), item(2)])],
  }
}

const clone = (v) => JSON.parse(JSON.stringify(v))

test('인쇄된_글자_판단은_실행기와_같다', () => {
  assert.equal(core.isPrintedHint('B', 'g'), true)
  assert.equal(core.isPrintedHint('B', ' g '), true)
  assert.equal(core.isPrintedHint('B', 'b… p…'), true)
  assert.equal(core.isPrintedHint('D', 'k (친절 · 명)'), true)
  assert.equal(core.isPrintedHint('A', '명'), false)
  assert.equal(core.isPrintedHint('B', null), false)
  assert.equal(core.isPrintedHint('C', 'g'), false)
  assert.equal(core.isPrintedHint('B', 'gr'), false)
})

test('공백만_쓴_wrong은_검사에서_막힌다', () => {
  assert.equal(core.normalizeWritten('wrong', '  '), null)
  assert.equal(core.normalizeWritten('wrong', ' aple '), 'aple')
  const problem = core.itemProblem('A', item(1, { label: 'wrong', written: '  ' }))
  assert.match(problem, /wrong에는 written 필수/)
})

test('인쇄된_글자_문항의_correct는_written이_필요하다', () => {
  assert.match(core.itemProblem('B', item(1, { hint: 'a', written: null })), /인쇄된 글자가 있는 문항은 correct에도 written 필수/)
  assert.equal(core.itemProblem('B', item(1, { hint: 'a', written: 'pple' })), null)
  assert.equal(core.itemProblem('A', item(1, { hint: '명', written: null })), null)
})

test('blank와_illegible은_written을_지운다', () => {
  assert.equal(core.normalizeWritten('blank', 'apple'), null)
  assert.equal(core.normalizeWritten('illegible', 'apple'), null)
  assert.match(core.itemProblem('A', item(1, { label: 'blank', written: 'apple' })), /blank에는 written을 쓰지 않음/)
})

test('라벨_없는_칸은_확정되지_않는다', () => {
  const m = fake({ photos: [photo('p1.jpg', 'A', [item(1, { label: null })])] })
  const result = core.confirm(m, clone(m), '확인함', ['p1.jpg'])
  assert.ok(result.problems)
  assert.ok(result.problems.includes('1번 사진(p1.jpg) 1번: label 없음'))
})

test('일치율은_illegible과_학생표시_없는_칸을_뺀다', () => {
  const m = fake({
    photos: [
      photo('p1.jpg', 'A', [
        item(1, { label: 'wrong', written: 'aple', tags: ['student=wrong'] }),
        item(2, { label: 'wrong', written: 'aple', tags: ['student=correct'] }),
        item(3, { label: 'illegible', tags: ['student=correct'] }),
        item(4, { label: 'correct' }),
        item(5, { label: null, tags: ['student=correct'] }),
      ]),
    ],
  })
  assert.deepEqual(core.agreement(m), { agreed: 1, compared: 2 })
  assert.equal(core.differsFromStudent(m.photos[0].items[1]), true)
  assert.equal(core.differsFromStudent(m.photos[0].items[0]), false)
  assert.equal(core.differsFromStudent(m.photos[0].items[4]), false)
  assert.equal(core.studentMark(item(1, { tags: ['x', 'student=wrong'] })), 'wrong')
  assert.equal(core.studentMark(item(1)), null)
})

test('처음_확정은_버전을_그대로_두고_사유를_쓴다', () => {
  const m = fake()
  const result = core.confirm(m, clone(m), '확인함', ['p1.jpg'])
  assert.equal(result.problems, undefined)
  assert.equal(result.manifest.confirmed, true)
  assert.equal(result.manifest.setVersion, 1)
  assert.equal(result.manifest.revisions.length, 1)
  assert.match(result.manifest.revisions[0].reason, /^확인함/)
  assert.match(result.manifest.revisions[0].reason, /학생 표시 일치 /)
})

test('처음_확정에도_사유가_필요하다', () => {
  const m = fake()
  assert.ok(core.confirm(m, clone(m), ' ', ['p1.jpg']).problems)
})

function confirmedWithChange() {
  const original = fake({ confirmed: true })
  const edited = clone(original)
  edited.photos[0].items[0].label = 'wrong'
  edited.photos[0].items[0].written = 'aple'
  return { original, edited }
}

test('고친_뒤_다시_확정하면_버전이_오른다', () => {
  const { original, edited } = confirmedWithChange()
  const result = core.confirm(edited, original, '한 칸 고침', ['p1.jpg'])
  assert.equal(result.problems, undefined)
  assert.equal(result.manifest.setVersion, 2)
  assert.equal(result.manifest.revisions.length, 2)
  assert.equal(result.manifest.revisions[1].version, 2)
  assert.equal(result.manifest.revisions[1].changedItems, 1)
  assert.match(result.manifest.revisions[1].reason, /^한 칸 고침/)
  assert.equal(result.manifest.revisions[0].reason, '가져옴')
})

test('다시_확정할_때_사유가_없으면_막힌다', () => {
  const { original, edited } = confirmedWithChange()
  assert.ok(core.confirm(edited, original, '  ', ['p1.jpg']).problems)
})

test('바뀐_칸이_없으면_버전이_오르지_않는다', () => {
  const original = fake({ confirmed: true })
  const result = core.confirm(clone(original), original, '', [])
  assert.equal(result.problems, undefined)
  assert.equal(result.manifest.setVersion, 1)
  assert.equal(result.manifest.revisions.length, 1)
  assert.equal(result.manifest.revisions[0].reason, '가져옴')
})

test('바뀐_칸_수는_라벨과_written을_본다', () => {
  const original = fake()
  const edited = clone(original)
  edited.photos[0].items[0].label = 'blank'
  edited.photos[0].items[1].written = 'x'
  assert.equal(core.countChanged(original, edited), 2)
  assert.equal(core.countChanged(original, clone(original)), 0)
})

function keys(m) {
  return {
    top: Object.keys(m).sort(),
    photo: m.photos.map((p) => Object.keys(p).sort()),
    item: m.photos.flatMap((p) => p.items.map((i) => Object.keys(i).sort())),
    revision: m.revisions.map((r) => Object.keys(r).sort()),
  }
}

test('확정한_manifest에_새_칸이_없다', () => {
  const first = fake()
  assert.deepEqual(keys(core.confirm(first, clone(first), '확인함', ['p1.jpg']).manifest), keys(first))
  const { original, edited } = confirmedWithChange()
  const again = core.confirm(edited, original, '고침', ['p1.jpg']).manifest
  assert.deepEqual(again.revisions.map((r) => Object.keys(r).sort()), [0, 1].map(() => ['changedItems', 'reason', 'version']))
  assert.deepEqual(keys(again).item, keys(original).item)
})

test('confirm은_입력을_바꾸지_않는다', () => {
  const { original, edited } = confirmedWithChange()
  const before = JSON.stringify([original, edited])
  core.confirm(edited, original, '고침', ['p1.jpg'])
  assert.equal(JSON.stringify([original, edited]), before)
})

test('확정은_written을_정리해서_저장한다', () => {
  const m = fake({ photos: [photo('p1.jpg', 'A', [item(1, { label: 'wrong', written: ' aple ' })])] })
  const result = core.confirm(m, clone(m), '확인함', ['p1.jpg'])
  assert.equal(result.manifest.photos[0].items[0].written, 'aple')
})

test('저장_키는_세트와_버전마다_다르다', () => {
  const a1 = core.storageKey({ setName: 'a', setVersion: 1 })
  const a2 = core.storageKey({ setName: 'a', setVersion: 2 })
  const b1 = core.storageKey({ setName: 'b', setVersion: 1 })
  assert.equal(a1, 'label-tool:a:1')
  assert.equal(new Set([a1, a2, b1]).size, 3)
})

test('처음_확정은_모든_사진에_다_봤음이_필요하다', () => {
  const m = fake({ photos: [photo('p1.jpg', 'A', [item(1)]), photo('p2.jpg', 'A', [item(1)])] })
  assert.deepEqual(core.photosNeedingReview(m, clone(m), ['p1.jpg']), ['p2.jpg'])
  const result = core.confirm(m, clone(m), '확인함', ['p1.jpg'])
  assert.ok(result.problems.includes('p2.jpg: 다 봤음 표시 없음'))
})

test('다시_확정은_바뀐_사진만_다_봤음이_필요하다', () => {
  const original = fake({ confirmed: true, photos: [photo('p1.jpg', 'A', [item(1)]), photo('p2.jpg', 'A', [item(1)])] })
  const edited = clone(original)
  edited.photos[1].items[0].label = 'blank'
  assert.deepEqual(core.photosNeedingReview(edited, original, []), ['p2.jpg'])
  assert.ok(core.confirm(edited, original, '고침', []).problems)
  assert.equal(core.confirm(edited, original, '고침', ['p2.jpg']).problems, undefined)
})

test('인쇄_글자_채우기는_첫_글자를_뺀다', () => {
  const b = core.fillPrinted('B', [item(1, { hint: 'a', answer: 'apple' })])
  assert.equal(b.items[0].written, 'pple')
  assert.equal(b.filled, 1)
  const d = core.fillPrinted('D', [item(1, { hint: 'k (친절 · 명)', answer: 'kind' })])
  assert.equal(d.items[0].written, 'ind')
  const upper = core.fillPrinted('B', [item(1, { hint: 'A', answer: 'apple' })])
  assert.equal(upper.items[0].written, 'pple')
})

test('숙어는_정답_전체를_채운다', () => {
  const r = core.fillPrinted('B', [item(1, { hint: 'b… p…', answer: 'bake pie' })])
  assert.equal(r.items[0].written, 'bake pie')
})

test('채우기는_있는_값과_correct_아닌_칸을_건드리지_않는다', () => {
  const items = [
    item(1, { hint: 'a', written: 'ple' }),
    item(2, { hint: 'a', label: 'wrong', written: 'aple' }),
    item(3, { hint: 'a', label: 'blank' }),
    item(4, { hint: 'a', label: null }),
  ]
  const before = JSON.stringify(items)
  const r = core.fillPrinted('B', items)
  assert.equal(JSON.stringify(r.items), before)
  assert.equal(r.filled, 0)
  assert.equal(JSON.stringify(items), before)
  const noHint = core.fillPrinted('A', [item(1, { hint: '명' })])
  assert.equal(noHint.items[0].written, null)
  assert.equal(noHint.filled, 0)
})

test('정답이_인쇄_글자로_시작하지_않으면_건너뛴다', () => {
  const r = core.fillPrinted('B', [item(1, { hint: 'b', answer: 'apple' })])
  assert.equal(r.items[0].written, null)
  assert.equal(r.skipped, 1)
})

test('정답이_한_글자면_채우지_않고_건너뛴다', () => {
  const r = core.fillPrinted('B', [item(1, { hint: 'a', answer: 'a' })])
  assert.equal(r.items[0].written, null)
  assert.equal(r.filled, 0)
  assert.equal(r.skipped, 1)
})

test('illegible은_학생_표시와_다르다고_보지_않는다', () => {
  assert.equal(core.differsFromStudent(item(1, { label: 'illegible', tags: ['student=correct'] })), false)
})

test('처음_확정은_마지막_버전_기록에만_사유를_쓴다', () => {
  const m = fake({ setVersion: 2 })
  m.revisions = [
    { version: 1, changedItems: 0, reason: '첫 가져옴' },
    { version: 2, changedItems: 3, reason: '다시 가져옴' },
  ]
  const out = core.confirm(m, clone(m), '확인함', ['p1.jpg']).manifest
  assert.equal(out.setVersion, 2)
  assert.equal(out.revisions.length, 2)
  assert.equal(out.revisions[0].reason, '첫 가져옴')
  assert.match(out.revisions[1].reason, /^확인함/)
})

test('처음_확정인지는_연_파일의_확정_여부로_정한다', () => {
  const original = fake()
  const edited = clone(original)
  edited.confirmed = true
  const out = core.confirm(edited, original, '확인함', ['p1.jpg']).manifest
  assert.equal(out.setVersion, 1)
  assert.equal(out.revisions.length, 1)
})

test('다시_확정의_버전_기록은_연_파일의_기록에_하나를_더한다', () => {
  const { original, edited } = confirmedWithChange()
  edited.revisions = [{ version: 9, changedItems: 9, reason: '섞인 기록' }]
  const out = core.confirm(edited, original, '고침', ['p1.jpg']).manifest
  assert.deepEqual(out.revisions.map((r) => r.version), [1, 2])
  assert.equal(out.revisions[0].reason, '가져옴')
})

test('공백만_다른_written은_바뀐_칸이_아니다', () => {
  const original = fake({ confirmed: true, photos: [photo('p1.jpg', 'A', [item(1, { label: 'wrong', written: 'aple' })])] })
  const edited = clone(original)
  edited.photos[0].items[0].written = ' aple '
  assert.equal(core.countChanged(original, edited), 0)
  assert.equal(core.confirm(edited, original, '', []).manifest.setVersion, 1)
})

test('문항_수가_달라지면_바뀐_칸으로_센다', () => {
  const three = fake({ photos: [photo('p1.jpg', 'A', [item(1), item(2), item(3)])] })
  const two = fake({ photos: [photo('p1.jpg', 'A', [item(1), item(2)])] })
  assert.equal(core.countChanged(three, two), 1)
  assert.equal(core.countChanged(two, three), 1)
  const confirmedThree = { ...three, confirmed: true }
  assert.deepEqual(core.photosNeedingReview(two, confirmedThree, []), ['p1.jpg'])
})

test('구조가_틀린_manifest는_확정되지_않는다', () => {
  assert.deepEqual(core.structureProblems(fake()), [])
  const noName = fake()
  noName.setName = ''
  assert.ok(core.structureProblems(noName).some((p) => p.includes('setName')))
  const noRevisions = fake()
  noRevisions.revisions = []
  assert.ok(core.structureProblems(noRevisions).some((p) => p.includes('revisions')))
  const badLast = fake({ setVersion: 2 })
  badLast.revisions[0].version = 1
  assert.ok(core.structureProblems(badLast).some((p) => p.includes('마지막 버전')))
  const noItems = fake()
  delete noItems.photos[0].items
  assert.ok(core.structureProblems(noItems).some((p) => p.includes('items')))
  const nullTags = fake()
  nullTags.photos[0].tags = null
  assert.deepEqual(core.structureProblems(nullTags), [])
  assert.ok(core.confirm(noRevisions, clone(noRevisions), '확인함', ['p1.jpg']).problems)
})

test('이어서_하기는_저장본의_라벨과_쓴_글자만_옮긴다', () => {
  const original = fake({ photos: [photo('p1.jpg', 'B', [item(1, { hint: 'a', label: null }), item(2, { label: null })])] })
  const saved = clone(original)
  saved.photos[0].items[0].label = 'wrong'
  saved.photos[0].items[0].written = 'aple'
  saved.photos[0].items[0].hint = 'z'
  saved.photos[0].items[1].label = 'blank'
  saved.photos[0].items[1].answer = 'old'
  saved.photos[0].tags = ['old']
  const r = core.mergeSaved(original, { manifest: saved, reviewed: ['p1.jpg', 'gone.jpg'] })
  assert.equal(r.manifest.photos[0].items[0].label, null)
  assert.equal(r.manifest.photos[0].items[0].hint, 'a')
  assert.equal(r.manifest.photos[0].items[1].label, null)
  assert.equal(r.manifest.photos[0].items[1].answer, 'apple')
  assert.deepEqual(r.manifest.photos[0].tags, [])
  assert.equal(r.carried, 0)
  assert.equal(r.skipped, 2)
  assert.deepEqual(r.reviewed, ['p1.jpg'])
})

test('이어서_하기는_정답과_hint가_같은_칸의_라벨을_옮긴다', () => {
  const original = fake({ photos: [photo('p1.jpg', 'A', [item(1, { label: null }), item(2, { label: null })])] })
  const saved = clone(original)
  saved.photos[0].items[1].label = 'wrong'
  saved.photos[0].items[1].written = 'aple'
  const r = core.mergeSaved(original, { manifest: saved, reviewed: [] })
  assert.equal(r.manifest.photos[0].items[1].label, 'wrong')
  assert.equal(r.manifest.photos[0].items[1].written, 'aple')
  assert.equal(r.carried, 1)
  assert.equal(r.skipped, 0)
  assert.equal(original.photos[0].items[1].label, null)
})
