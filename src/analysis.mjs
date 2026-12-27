// 以去重后的标题为计数单位。每篇一个主类，一个关键词在同一标题中只出现一次。
export const groups = {
  社会民生: '#3478ed',
  财经商业: '#ec8831',
  科技数码: '#8753df',
  国际动态: '#0ba6a3',
  文体娱乐: '#e45e92',
  生态环境: '#4ca75d',
  其他: '#8292aa'
}

export function publisherCount(rows) {
  return new Set(rows.map(s => (s.publisher || s.sourceName || s.source || '').trim().toLowerCase()).filter(Boolean)).size
}

export function summarize(items, extracted) {
  const stories = []
  const byCategory = new Map()
  const byTerm = new Map()
  const seen = new Set()
  for (const [i, item] of items.entries()) {
    if (!item.title || seen.has(item.id)) continue
    seen.add(item.id)
    const { category, terms } = extracted[i]
    const primary = Object.hasOwn(groups, category) ? category : '其他'
    const story = { ...item, category: primary, terms: [...new Set(terms.filter(Boolean))] }
    stories.push(story)
    if (!byCategory.has(primary)) byCategory.set(primary, { name: primary, stories: [], type: 'category' })
    byCategory.get(primary).stories.push(story)
    for (const word of story.terms) {
      if (!byTerm.has(word)) byTerm.set(word, { name: word, stories: [], type: 'term', distribution: new Map(), related: new Map() })
      const term = byTerm.get(word)
      term.stories.push(story)
      term.distribution.set(primary, (term.distribution.get(primary) || 0) + 1)
      for (const other of story.terms) {
        if (other !== word) term.related.set(other, (term.related.get(other) || 0) + 1)
      }
    }
  }
  const order = (a, b) => b.stories.length - a.stories.length
  const categories = [...byCategory.values()].sort(order)
  const terms = [...byTerm.values()].sort(order)
  for (const term of terms) {
    // 如果已归类的标题和“其他”同时提及该词，优先归入具体分类。
    term.publishers = publisherCount(term.stories)
    const classes = [...term.distribution].sort((a, b) => b[1] - a[1])
    term.category = (classes.find(([name]) => name !== '其他') || classes[0])[0]
  }
  for (const category of categories) {
    category.category = category.name
    category.terms = terms.filter(t => t.category === category.name)
  }
  return { stories, terms, categories, byTerm, byCategory }
}

export function lookup(data, pick) {
  if (!pick) return null
  if (pick.type === 'category') return data.byCategory.get(pick.name)
  if (pick.type === 'story') {
    const story = data.stories.find(s => s.id === pick.name)
    return story && { ...pick, category: story.category, stories: [story] }
  }
  const term = data.byTerm.get(pick.name)
  if (!term || !pick.with) return term
  const stories = term.stories.filter(s => s.terms.includes(pick.with))
  return stories.length ? { ...term, with: pick.with, stories } : null
}

export function filterRows(items, source, query = '') {
  const needle = query.trim().toLocaleLowerCase().normalize('NFKC')
  return items.filter(s => {
    if (source === 'news' ? s.source === 'wikipedia' : source && s.source !== source) return false
    return !needle || s.title.normalize('NFKC').toLocaleLowerCase().includes(needle)
  })
}
