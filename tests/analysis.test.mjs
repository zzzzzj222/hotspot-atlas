import { test } from 'node:test'
import assert from 'node:assert/strict'
import { filterRows, summarize, lookup } from '../src/analysis.mjs'

const items = [
  { id: 1, title: 'AI芯片订购', source: 'gdelt' },
  { id: 2, title: 'ＡＩ投资', source: 'gdelt' },
  { id: 1, title: 'AI芯片订购', source: 'gdelt' },
  { id: 3, title: '行业动态', source: 'wikipedia' }
]
const tags = [
  { category: '科技数码', terms: ['AI', 'AI', '芯片'] },
  { category: '财经商业', terms: ['AI', '投资'] },
  { category: '科技数码', terms: ['AI', '芯片'] },
  { category: '其他', terms: [] }
]
test('同文去重、交集、主类统计和来源筛选', () => {
  const data = summarize(items, tags)
  assert.equal(data.stories.length, 3)
  assert.equal(data.terms[0].name, 'AI')
  assert.equal(data.terms[0].stories.length, 2)
  assert.equal(data.terms[0].related.get('芯片'), 1)
  assert.equal(data.terms[0].related.get('AI'), undefined)
  assert.equal(data.categories.reduce((sum, g) => sum + g.stories.length, 0), 3)
  assert.equal(lookup(data, { type: 'term', name: 'AI', with: '投资' }).stories[0].id, 2)
  assert.equal(lookup(data, { type: 'term', name: '芯片', with: '投资' }), null)
  assert.equal(filterRows(data.stories, 'news', 'ai').length, 2)
  assert.equal(filterRows(data.stories, 'wikipedia').length, 1)
})
test('重复发稿增加标题数，发布方仅计一次', () => {
  const feed = ['example.org','Example.org','other.org'].map((publisher, id) => ({ id, publisher, title: '事件' + id }))
  const { terms } = summarize(feed,feed.map(() => ({category:'社会民生',terms:['交通']})))
  assert.equal(terms[0].stories.length,3)
  assert.equal(terms[0].publishers,2)
})
