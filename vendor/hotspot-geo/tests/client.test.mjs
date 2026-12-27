import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createGeoClient, originalUrl, readPage, readPlaces, readStory } from '../src/client.js'
import { lineage, provincePins, storyLocation } from '../src/locations.js'
import { resolveOutline } from '../src/boundaries.js'

const china = { id:'cn', name:'中国', kind:'country', lat:35.86, lon:104.2, count:2 }
const province = { id:'cn-yunnan', parentId:'cn', name:'云南', kind:'region', lat:25, lon:101.5, count:2 }
const city = { id:'cn-kunming', parentId:province.id, name:'昆明', kind:'city', lat:25, lon:102.7, count:1 }
const other = { ...city, id:'cn-zhaotong', name:'昭通', lat:27.3, lon:103.7 }
const district = { ...city, id:'cn-example', parentId:city.id, name:'盘龙区', kind:'district' }
const all = [china, province, city, other, district]
const story = { id:'a', title:'测试标题', locations:[other, city, district] }

test('只通过同源读取公开筛选项，转义关键词并传递取消信号', async t => {
  const signal = new AbortController().signal
  const mock = t.mock.method(globalThis, 'fetch', async () => Response.json([]))
  const client = createGeoClient('/feed/api/')
  const params = { keyword:'中 & +', location:city.id, size:12, tenant:'private', url:'https://example.org', source:'' }
  await client.locations(params, signal)
  await client.stories(params, signal)
  const [one, two] = mock.mock.calls.map(call => call.arguments)
  assert.equal(one[0], '/feed/api/locations?keyword=%E4%B8%AD+%26+%2B')
  assert.equal(two[0], '/feed/api/hotspots?keyword=%E4%B8%AD+%26+%2B&size=12&location=cn-kunming')
  assert.equal(two[1].mode, 'same-origin')
  assert.equal(two[1].redirect, 'error')
  assert.equal(two[1].signal, signal)
})

test('拒绝跨域路径和错误响应', async t => {
  for (const base of ['//example.org', 'https://example.org', '/a/../b', '/api?x=1', '/a\\b']) {
    assert.throws(() => createGeoClient(base))
  }
  t.mock.method(globalThis, 'fetch', async () => new Response('', { status:403 }))
  await assert.rejects(createGeoClient().locations(), /403/)
})

test('拒绝错误坐标、重复地点、错误分页和不安全原文地址', () => {
  assert.equal(readPlaces(all), all)
  assert.throws(() => readPlaces([city, city]))
  assert.throws(() => readPlaces([{ ...city, lat:91 }]))
  assert.throws(() => readStory({ ...story, locations:[{ ...city, lon:NaN }] }))
  assert.deepEqual(readPage({ records:[story], total:3 }).records, [story])
  assert.throws(() => readPage({ records:[story], total:0 }))
  for (const url of ['javascript:alert(1)', '//example.org', 'data:text/plain,hi', 'https://a:b@example.org']) {
    assert.equal(originalUrl({ url }), '')
  }
  assert.equal(originalUrl({ url:'https://example.org/' }), 'https://example.org/')
})

test('优先选取当前分支内最细地点，省内切换保留其他地点和省级轮廓', () => {
  assert.deepEqual(lineage(district, all), [china, province, city, district])
  assert.equal(storyLocation(story, all), district)
  assert.equal(storyLocation(story, all, other), other)
  assert.deepEqual(provincePins(province, city, all), [city, other, district])
  const shapes = { cn:[], 'cn-yunnan':[] }
  assert.equal(resolveOutline(district, all, shapes), province)
  assert.equal(resolveOutline(other, all, shapes), province)
  assert.equal(resolveOutline(china, all, shapes), china)
  assert.equal(storyLocation({ id:'x' }, all), null)
})
