import { originalUrl } from '../vendor/hotspot-geo/src/client.js'

export { originalUrl }
export const digits = n => n?.toLocaleString('zh-CN') ?? '0'
export const windowName = h => h === 120 ? '近 5 天' : h === 72 ? '近 3 天' : '近 ' + h + ' 小时'
export function clock(value, day = false) {
  const date = new Date(value)
  if (!value || isNaN(date)) return '暂无'
  const two = n => String(n).padStart(2,'0')
  return (day ? (date.getMonth()+1)+'月'+date.getDate()+'日 ' : '') + two(date.getHours())+':'+two(date.getMinutes())
}
export function publisher(row) {
  return row.source === 'hk-news' ? '香港新闻公报' : row.source === 'wikipedia' ? '中文维基热读' : row.publisher || row.sourceName
}
