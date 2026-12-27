import { test } from 'node:test'
import assert from 'node:assert/strict'
import { extractTopics } from '../src/topics.mjs'

const parse = title => extractTopics([{ title }])[0]

test('简繁、全角、英文别名与重复提及只计一次', () => {
  assert.deepEqual(parse('ＡＩ、人工智慧、AI与人工智能芯片'), {
    category: '科技数码', terms: ['人工智能', '芯片']
  })
  assert.deepEqual(parse('台積電與輝達：半導體晶片量產'), {
    category: '科技数码', terms: ['半导体', '芯片', '台积电', '英伟达']
  })
  assert.deepEqual(parse('醫保、醫療保險與養老金'), {
    category: '社会民生', terms: ['医保', '养老']
  })
})

test('优先具体议题，保留跨类共现，最多五个词', () => {
  assert.deepEqual(parse('美国议员谈大模型与就业'), {
    category: '科技数码', terms: ['大模型', '就业', '美国', '议员']
  })
  const tags = parse('AI芯片、机器人、算力、大模型、光刻机、自动驾驶齐登场')
  assert.equal(tags.terms.length, 5)
  assert.equal(new Set(tags.terms).size, 5)
  assert.deepEqual(parse('新能源汽车与电池').terms, ['新能源车', '电池'])
})

test('六类标题的基本归属和无法判断时的回退', () => {
  const input = [
    { title: '毕业季求职与高校招聘' }, { title: '央行降息，房贷利率下调' },
    { title: '国产光刻机突破' }, { title: '联合国讨论中东局势' },
    { title: '女排世界杯揭幕' }, { title: '寒流來襲，氣溫下降' },
    { title: '还有多少路要走' }, { title: '今日回顾', category: '财经' }
  ].map(row => Object.freeze(row))
  const labels = extractTopics(Object.freeze(input)).map(x => x.category)
  assert.deepEqual(labels, ['社会民生', '财经商业', '科技数码', '国际动态', '文体娱乐', '生态环境', '其他', '财经商业'])
})

test('标题噪声、卷号、网站与下载模板不贡献主题', () => {
  const rows = extractTopics([
    { title: '最新消息 第21卷 - 某科技新闻网' },
    { title: '第22卷 第5期 - 某科技新闻网' },
    { title: 'AI软件免费版下载-最新版下载安装' },
    { title: '1996 Air G7000' },
    { title: 'https://example.org/AI' },
    { title: '' }, { title: null }, {}
  ])
  assert.ok(rows.every(({ terms }) => !terms.length))
  assert.deepEqual(parse('股市降温').terms, ['股市'])
  assert.deepEqual(parse('地铁正式通车 - 中国经济网').terms, ['地铁'])
})

test('新词来自不同标题，同一标题转载和单条内重复均不能抬高频次', () => {
  const source = { title: 'StarColony StarColony 之后' }
  assert.deepEqual(extractTopics([source, source])[0].terms, [])
  const rows = extractTopics([source, { title: 'StarColony 之前' }])
  assert.ok(rows.every(r => r.terms.includes('StarColony')))
  assert.deepEqual(extractTopics([source])[0].terms, [])
})

test('地名需要标题直接提及，百科人名不推测身份', () => {
  const locations = [{name:'浙江', kind:'region'}, {name:'杭州', kind:'city'}]
  const rows = extractTopics([
    {title:'杭州地铁新线开通', locations}, {title:'杭州迎来春运高峰', locations},
    {title:'李小红', source:'wikipedia'}
  ])
  assert.deepEqual(rows[0].terms, ['地铁', '杭州'])
  assert.deepEqual(rows[1].terms, ['春运', '杭州'])
  assert.deepEqual(rows[2], {category:'其他', terms:['李小红']})
})
