export const DAY = 86400000
const CAMPUS_UTC_OFFSET = 8 * 3600000
export const STAGES = [7, 3, 1, 0, -1] as const
export type Stage = typeof STAGES[number]

export function campusDayStart(date: number) {
  // 先按 UTC+8 平移到校区日期，再取当天零点并还原为 UTC 时间戳。
  return Math.floor((date + CAMPUS_UTC_OFFSET) / DAY) * DAY - CAMPUS_UTC_OFFSET
}

export function daysRemaining(dueAt: number, now: number) {
  return (campusDayStart(dueAt) - campusDayStart(now)) / DAY
}

export function stageAt(dueAt: number, now: number): Stage | null {
  const days = daysRemaining(dueAt, now)
  if (days < 0) return -1
  return STAGES.includes(days as Stage) ? days as Stage : null
}

export function stageBit(stage: Stage) {
  return 1 << STAGES.indexOf(stage)
}

export function reminderCopy(stage: Stage, title: string, days: number) {
  if (stage === -1) return { title: '图书已逾期', body: `《${title}》已逾期 ${-days} 天，请尽快归还。` }
  if (stage === 0) return { title: '图书今天到期', body: `《${title}》今天到期。` }
  return { title: '借阅即将到期', body: `《${title}》还有 ${stage} 天到期。` }
}
