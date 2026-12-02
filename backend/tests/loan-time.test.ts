import assert from 'node:assert/strict'
import test from 'node:test'
import { campusDayStart, DAY, daysRemaining, reminderCopy, stageAt, stageBit, STAGES } from '../src/services/loan-time.ts'

const due = Date.parse('2026-11-27T03:00:00+08:00')

test('在馆务日历中每种节点只匹配对应日，逾期统一为一个节点', () => {
  for (const stage of STAGES) assert.equal(stageAt(due, due - stage * DAY), stage)
  for (const day of [8, 6, 4, 2]) assert.equal(stageAt(due, due - day * DAY), null)
  assert.equal(stageAt(due, due + 14 * DAY), -1)
  assert.equal(new Set(STAGES.map(stageBit)).size, STAGES.length)
})

test('还书日全天为当天到期，馆务午夜后进入逾期', () => {
  const midnight = Date.parse('2026-11-28T00:00:00+08:00')
  assert.equal(campusDayStart(due), midnight - DAY)
  assert.equal(stageAt(due, midnight - 1), 0)
  assert.equal(stageAt(due, midnight), -1)
  assert.equal(daysRemaining(due, midnight + DAY), -2)
  assert.match(reminderCopy(-1, '算法练习册', -2).body, /逾期 2 天/)
})
