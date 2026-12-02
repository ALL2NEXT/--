import assert from 'node:assert/strict'
import { test } from 'node:test'
import { campusDate } from '../src/services/campus-date.ts'

test('上海自然日跨日、跨月、闰日与跨年', () => {
  for (const [instant, expected] of [
    ['2026-12-01T15:59:59.999Z', '2026-12-01'],
    ['2026-12-01T16:00:00Z', '2026-12-02'],
    ['2026-12-31T16:00:00Z', '2027-01-01'],
    ['2028-02-28T16:00:00Z', '2028-02-29'],
    ['2028-02-29T16:00:00Z', '2028-03-01'],
  ]) assert.equal(campusDate(Date.parse(instant)), expected)
})

test('运行环境时区变化不影响业务日期', () => {
  const initial = process.env.TZ
  try {
    for (const zone of ['Pacific/Honolulu', 'Pacific/Kiritimati', 'Asia/Shanghai']) {
      process.env.TZ = zone
      assert.equal(campusDate(Date.parse('2026-12-01T16:00:00Z')), '2026-12-02')
    }
  } finally {
    if (initial === undefined) delete process.env.TZ
    else process.env.TZ = initial
  }
})
