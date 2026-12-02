const formatter = new Intl.DateTimeFormat('en-CA', {
  timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit',
})

export function campusDate(at = Date.now()) {
  const parts = formatter.formatToParts(at)
  const part = (type: 'year' | 'month' | 'day') => parts.find(value => value.type === type)!.value
  return `${part('year').padStart(4, '0')}-${part('month')}-${part('day')}`
}
