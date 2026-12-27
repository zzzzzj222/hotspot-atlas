const filters = ['hours', 'keyword', 'sort', 'category', 'source']
const stories = [...filters, 'page', 'size', 'location', 'id']

// Only the two read routes are public. Signing, user identity and upstream URLs stay on the server.
export function createGeoClient(apiBase = '/api') {
  if (typeof apiBase !== 'string' || !/^\/(?:[a-zA-Z0-9_-]+\/)*[a-zA-Z0-9_-]*$/.test(apiBase)) {
    throw new TypeError('apiBase 应为同源路径，例如 /api')
  }
  const base = apiBase.replace(/\/$/, '')
  async function read(route, keys, params = {}, signal) {
    const query = new URLSearchParams()
    for (const key of keys) {
      const value = params[key]
      if ((typeof value === 'string' && value.trim()) || Number.isFinite(value)) query.set(key, value)
    }
    const response = await fetch(base + route + (query.size ? '?' + query : ''), {
      signal, mode: 'same-origin', redirect: 'error', credentials: 'same-origin',
      headers: { Accept: 'application/json' }
    })
    if (!response.ok) throw new Error('热点查询失败 (' + response.status + ')')
    return response.json()
  }
  return {
    locations: (params, signal) => read('/locations', filters, params, signal),
    stories: (params, signal) => read('/hotspots', stories, params, signal)
  }
}

const validId = id => typeof id === 'string' && /^[a-z0-9][a-z0-9_-]{0,95}$/i.test(id)
const validPlace = p => validId(p?.id) && (!p.parentId || validId(p.parentId))
  && typeof p.name === 'string' && !!p.name.trim()
  && ['country', 'region', 'city', 'district'].includes(p.kind)
  && Number.isFinite(p.lat) && Math.abs(p.lat) <= 90 && Number.isFinite(p.lon) && Math.abs(p.lon) <= 180

export function readPlaces(rows) {
  if (!Array.isArray(rows) || !rows.every(p => validPlace(p) && Number.isSafeInteger(p.count) && p.count >= 0)
    || new Set(rows.map(p => p.id)).size !== rows.length) throw new TypeError('地点数据格式有误')
  return rows
}

export function readStory(item) {
  if (typeof item?.title !== 'string' || !item.title.trim() || !['number', 'string'].includes(typeof item.id)
    || (item.locations != null && (!Array.isArray(item.locations) || !item.locations.every(validPlace)))) {
    throw new TypeError('事件数据格式有误')
  }
  return item
}

export function readPage(page) {
  if (!Array.isArray(page?.records) || !Number.isSafeInteger(page.total) || page.total < page.records.length) {
    throw new TypeError('热点列表格式有误')
  }
  page.records.forEach(readStory)
  return page
}

export function originalUrl(item) {
  if (typeof item?.url !== 'string') return ''
  try {
    const url = new URL(item.url)
    if (['http:', 'https:'].includes(url.protocol) && !url.username && !url.password) return url.href
  } catch { /* 来源没有提供可用的原文链接。 */ }
  return ''
}
