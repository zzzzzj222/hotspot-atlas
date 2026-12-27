// 直接对正在运行的本机服务执行。读取本轮快照作对照，不假定某一条新闻一直在榜。
import { chromium } from 'playwright'
import assert from 'node:assert/strict'
import { extractTopics } from '../src/topics.mjs'

const host = process.env.ATLAS_URL || 'http://127.0.0.1:5188/'
const browser = await chromium.launch({ channel: 'chromium' })
const faults = []
async function open(width, height, touch = false) {
  const page = await browser.newPage({viewport:{width,height},hasTouch:touch,isMobile:touch, reducedMotion:'reduce'})
  page.setDefaultTimeout(10000)
  page.on('pageerror', err => faults.push(err.message))
  return page
}
const button = (page, name) => page.getByRole('button', { name, exact: true })
const until = (page, css) => page.locator(css).first().waitFor({state:'visible'})
const noOverflow = async (page) => assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1))
// 球背面的标签可能留在 DOM 中。只使用在视口内、中心点能真实命中的前景按钮。
async function frontNodes(page, kind='term', before=null) {
  const handle = await page.waitForFunction(({kind,before}) => {
    const frame = document.querySelector('.stage')?.getBoundingClientRect()
    if (!frame) return false
    const visible = []
    for (const el of document.querySelectorAll('.stage button.node.' + kind)) {
      const box = el.getBoundingClientRect()
      const x = box.left + box.width/2, y = box.top + box.height/2
      if (el.disabled || el.getAttribute('aria-hidden')==='true' || !el.checkVisibility({opacityProperty:true, visibilityProperty:true})) continue
      if (!el.contains(document.elementFromPoint(x,y))) continue
      const label = el.getAttribute('aria-label')
      if (!label) continue
      const distance = Math.hypot(x-frame.left-frame.width/2, y-frame.top-frame.height/2)
      visible.push({ x,y,distance,label,name:label.split('，')[0] })
    }
    if (!visible.length) return false
    if (before) {
      const shifts = []
      for (const node of visible) {
        const old = before.find(p=>p.name===node.name)
        if (old) shifts.push([node.x-old.x,node.y-old.y])
      }
      // 平移画布也能改变坐标。至少两点的位移向量不同才算旋转生效。
      if (!shifts.some(([x,y])=>Math.hypot(x,y)>5 &&
        shifts.some(([u,v])=>Math.hypot(x-u,y-v)>1))) return false
    }
    return visible.sort((a,b)=>a.distance-b.distance)
  }, {kind,before})
  try { return await handle.jsonValue() } finally { await handle.dispose() }
}
const graphNode = (page, item) => page.locator('.stage').getByRole('button',{name:item.label,exact:true})
const zoomed = (page, direction) => page.waitForFunction(d => {
  const z = parseInt(document.querySelector('.percent')?.textContent)
  return d === 0 ? z === 100 : d > 0 ? z > 100 : z < 100
},direction)

async function rotate(page, touch=false) {
  const before = await frontNodes(page)
  const {x,y} = before[0]
  if (touch) {
    const session = await page.context().newCDPSession(page)
    const send = (type,dx=0) => session.send('Input.dispatchTouchEvent', {
      type, touchPoints:type==='touchEnd' ? [] : [{id:1,x:x+dx,y}]
    })
    try {
      await send('touchStart')
      for (let dx=8;dx<=56;dx+=8) await send('touchMove',dx)
      await send('touchEnd')
    } finally { await session.detach() }
  } else {
    await page.mouse.move(x,y)
    await page.mouse.down()
    await page.mouse.move(x+104,y+36,{steps:12})
    await page.mouse.up()
  }
  await frontNodes(page,'term',before)
  assert.equal(await page.locator('.side.inspecting').count(),0,'从关键词上开始拖动不应打开详情')
  await until(page,'.ranking')
  if (touch) await button(page,'居中适配').tap()
  else await button(page,'居中适配').click()
}

async function original(link) {
  const url = new URL(await link.getAttribute('href'))
  assert.ok(['http:', 'https:'].includes(url.protocol))
  assert.equal(await link.getAttribute('target'), '_blank')
  assert.match(await link.getAttribute('rel'), /noopener/)
  return url.href
}

async function slowSpin() {
  const page = await open(1440,900)
  await page.emulateMedia({reducedMotion:'no-preference'})
  await page.goto(host)
  await button(page,'暂停旋转').waitFor()
  const start = await frontNodes(page,'category')
  const moving = await frontNodes(page,'category',start)
  const node = graphNode(page,moving[0])
  await page.mouse.move(moving[0].x,moving[0].y)
  await until(page,'.tip')
  const rest = await node.boundingBox()
  await page.waitForTimeout(350)
  assert.deepEqual(await node.boundingBox(),rest)
  await page.mouse.move(0,0)
  await frontNodes(page,'category',moving)
  await page.emulateMedia({reducedMotion:'reduce'})
  await button(page,'自动旋转').waitFor()
  const stopped = await node.boundingBox()
  await page.waitForTimeout(350)
  assert.deepEqual(await node.boundingBox(),stopped)
  await page.close()
  console.log('进入全图后缓慢自转，悬停暂停、移开恢复、减少动态效果停转通过')
}

async function desktop() {
  const page = await open(1440,900)
  const request = page.waitForResponse(r => r.url().endsWith('/api/snapshot?hours=24'))
  await page.goto(host)
  const {items} = await (await request).json()
  assert.ok(items.length, '当前服务尚未收录资讯，请等待采集完成')
  await frontNodes(page)
  await noOverflow(page)
  const total = () => page.locator('.summary b').first().textContent().then(t => Number(t.replace(/,/g,'')))
  assert.equal(await total(), items.filter(row => row.source!=='wikipedia').length)
  const basis = page.getByLabel('热词排行依据')
  await basis.selectOption('publishers')
  const showing = await page.locator('.leaders li').evaluateAll(nodes => nodes.map(n =>
    [n.querySelector('.word').textContent,Number(n.querySelector('.times').textContent)]))
  const raw = extractTopics(items)
  for (const [index,[name, count]] of showing.entries()) {
    const expected = new Set(items.filter((r,i) => r.source !== 'wikipedia' && raw[i].terms.includes(name))
      .map(row => (row.publisher || row.sourceName || row.source).toLowerCase().trim()))
    assert.equal(count, expected.size)
    if(index) assert.ok(count <= showing[index-1][1])
  }
  await basis.selectOption('mentions')
  console.log('发布方数排序和去重通过')
  await rotate(page)
  const center = (await frontNodes(page))[0]
  await page.mouse.move(center.x,center.y)
  await page.mouse.wheel(0,-180)
  await zoomed(page,1)
  await button(page,'居中适配').click()
  await zoomed(page,0)
  await page.mouse.move(center.x,center.y)
  await page.mouse.wheel(0,180)
  await zoomed(page,-1)
  await button(page,'居中适配').click()
  await zoomed(page,0)
  await button(page,'放大').click()
  await zoomed(page,1)
  await button(page,'居中适配').click()
  await zoomed(page,0)
  await button(page,'查看大图').click()
  await until(page,'.large')
  await page.keyboard.press('Escape')
  await until(page,'.ranking')
  const hub = (await frontNodes(page,'category'))[0]
  await graphNode(page,hub).click()
  await until(page,'.side .evidence a')
  assert.equal((await page.locator('.subject').textContent()).trim(),hub.name)
  await button(page,'关闭详情').click()
  const keyNode = (await frontNodes(page))[0]
  await graphNode(page,keyNode).press('Enter')
  await until(page,'.side .evidence a')
  assert.equal((await page.locator('.subject').textContent()).trim(),keyNode.name)
  await page.keyboard.press('Escape')
  await until(page,'.ranking')
  console.log('球体旋转、拖动防误选、滚轮双向缩放、复位和键盘选择通过')
  // 在真实数据中选择存在同现关系的词，再用源数据独立求交集，核对原文地址和数量。
  const tags = raw
  const candidate = (await frontNodes(page)).find(({name}) => tags.some((row, i) =>
    items[i].source!=='wikipedia' && row.terms.includes(name) && row.terms.length>1))
  assert.ok(candidate,'当前新闻样本无可验证的可见关键词对')
  const first = candidate.name
  await graphNode(page,candidate).click()
  await until(page,'.picks button')
  const second = await page.locator('.picks button').first().evaluate(b => b.firstChild.textContent.trim())
  const expected = items.filter((s,i) => s.source!=='wikipedia' && tags[i].terms.includes(first) && tags[i].terms.includes(second))
  assert.ok(expected.length)
  await page.locator('.picks button').first().click()
  await page.getByText(first+' × '+second, {exact:true}).waitFor()
  while (await button(page,'加载更多资讯').count()) await button(page,'加载更多资讯').click()
  const urls = await page.locator('.evidence a').evaluateAll(links => links.map(a=>a.href))
  assert.deepEqual(urls,expected.map(row=>new URL(row.url).href))
  await original(page.locator('.evidence a').first())
  await button(page,'返回').click()
  assert.equal((await page.locator('.subject').textContent()).trim(),first)
  // 直接点击球上的关联词进入其独立图谱。侧栏可累计返回，恢复先前观察角度。
  const related = (await frontNodes(page)).find(n=>n.name!==first)
  assert.ok(related)
  await graphNode(page, related).click()
  await until(page,'.node.main')
  assert.equal((await page.locator('.subject').textContent()).trim(),related.name)
  await button(page,'返回').click()
  assert.equal((await page.locator('.subject').textContent()).trim(),first)
  await button(page,'返回全图').click()
  await until(page,'.ranking')
  await button(page,'自动旋转').click()
  const moving = await frontNodes(page)
  await frontNodes(page,'term',moving)
  await button(page,'暂停旋转').click()
  await button(page,'居中适配').click()
  await page.locator('.stage').press('ArrowLeft')
  await page.locator('.stage').press('Home')
  await zoomed(page,0)
  console.log('关联词逐层探索、返回、自动旋转和复位通过')
  console.log('图谱缩放、分类、同现交集和原文通过，共同提及 '+expected.length+' 条')

  await page.keyboard.press('/')
  const input = page.getByLabel('搜索关键词或资讯')
  await input.fill(first)
  await input.press('Enter')
  await until(page,'.filter-query')
  assert.ok(await total() >= expected.length)
  await input.fill('empty-query-'+Date.now())
  await input.press('Enter')
  await until(page,'.empty')
  await page.locator('.empty button').click()
  await until(page,'.ranking')
  await page.getByLabel('数据来源',{exact:true}).selectOption('')
  assert.equal(await total(),items.length)
  await page.getByLabel('数据来源',{exact:true}).selectOption('news')
  const six = page.waitForResponse(r=>r.url().endsWith('/api/snapshot?hours=6'))
  await page.getByLabel('时间范围').selectOption('6')
  assert.ok((await six).ok())
  await page.locator('.update:not(:disabled)').waitFor()
  await page.getByLabel('时间范围').selectOption('24')
  await until(page,'.ranking')
  await button(page,'切换深色').click()
  await until(page,'.app.night')
  await button(page,'数据与使用说明').click()
  await until(page,'dialog[open]')
  await page.keyboard.press('Escape')
  await button(page,'热点榜单').click()
  await until(page,'.news-rows a')
  await original(page.locator('.news-rows a').first())
  await button(page,'正在升温').click()
  await until(page,'.news-rows li,.news .empty')
  await button(page,'最新收录').click()
  const firstURL = await original(page.locator('.news-rows a').first())
  await page.locator('.open-graph').first().click()
  assert.equal(await original(page.locator('.evidence a').first()),firstURL)
  await button(page,'热点地图').click()
  await until(page,'.explorer[data-theme="dark"] .story-row')
  const region = page.getByLabel('选择热点地点')
  if (await region.locator('option').count()>1) {
    await region.selectOption({index:1})
    await until(page,'.explorer .note')
  }
  await page.locator('.story-row').first().click()
  await original(page.locator('.explorer .detail a'))
  await page.locator('.mast').getByRole('button',{name:'切换浅色'}).click()
  await until(page,'.explorer[data-theme="light"]')
  await noOverflow(page)
  console.log('筛选、搜索、主题、说明、榜单和地图通过')
  await page.close()
}

async function mobile() {
  const page = await open(390,844,true)
  await page.goto(host)
  await rotate(page,true)
  await noOverflow(page)
  const target = (await frontNodes(page))[0]
  await graphNode(page,target).tap()
  await until(page,'.evidence a')
  assert.equal((await page.locator('.subject').textContent()).trim(),target.name)
  await noOverflow(page)
  await button(page,'关闭详情').tap()
  await button(page,'打开搜索').tap()
  await page.getByLabel('搜索关键词或资讯').fill('empty-mobile-'+Date.now())
  await page.keyboard.press('Enter')
  await until(page,'.empty')
  await page.locator('.empty button').tap()
  await until(page,'.ranking')
  await page.setViewportSize({width:320,height:740})
  for (const view of ['知识图谱','热点榜单','热点地图']) {
    await button(page,view).tap()
    if (view==='知识图谱') await frontNodes(page)
    else await until(page,view==='热点榜单'?'.news-rows a':'.explorer .story-row')
    await noOverflow(page)
  }
  await page.close()
  console.log('手机触摸、搜索和 320 像素窄屏通过')
}

async function outage() {
  const page = await open(1280,800)
  const pattern = '**/api/snapshot?*'
  const reject = route => route.fulfill({ status:503 })
  await page.route(pattern,reject)
  await page.goto(host)
  await button(page,'重新读取').waitFor()
  await page.unroute(pattern)
  await button(page,'重新读取').click()
  await until(page,'.ranking')
  await page.route(pattern,reject)
  await button(page,'刷新数据').click()
  await until(page,'[role="alert"]')
  await frontNodes(page)
  await page.unroute(pattern)
  await button(page,'重试').click()
  await page.locator('.update:not(:disabled)').waitFor()
  assert.equal(await page.locator('[role="alert"]').count(),0)
  await page.close()
  console.log('初始请求失败、重试、刷新失败时保留旧图谱通过')
}

try {
  await slowSpin()
  await desktop()
  await mobile()
  await outage()
  assert.deepEqual(faults,[])
} finally {
  await browser.close()
}
