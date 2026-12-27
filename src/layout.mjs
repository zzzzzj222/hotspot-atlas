// 单位球上的布局不随视口变化。每个顶点有真实的三维方向，视角由渲染层控制。
import { Vector3 } from 'three/src/math/Vector3.js'
import { Quaternion } from 'three/src/math/Quaternion.js'

const turn = Math.PI * (3 - Math.sqrt(5))
export const front = new Vector3(0, 0, 1)
const toRadians = Math.PI / 180

function polar(angle, radius) {
  return new Vector3(Math.sin(radius) * Math.cos(angle), Math.sin(radius) * Math.sin(angle), Math.cos(radius))
}

function fibonacci(count) {
  return Array.from({length: count}, (_, i) => polar(turn*i, Math.acos(1 - 2*(i+.5)/count)))
}

const candidates = fibonacci(1150)

// 主分类占据朝向读者的一面，频次较低的词延伸到背面。与屏幕坐标无关。
function categoryPosition(i, count) {
  if (count === 1 || (count >= 5 && i === 0)) return front.clone()
  if (i === 6) return new Vector3(0,0,-1)
  if (count < 5) return polar(i * 2*Math.PI/count + (count === 2 ? 0 : .8), .51)
  const angle = count === 5 ? 135 + 90*(i-1) : [0,142,-74,-146,70,-2][i]
  return polar(angle*toRadians, .65 + (i%2)*.045)
}

function pointFor(owner, index, nodes) {
  // 低频词逐步填充余下球面。保留角距离，防止节点在不同视角下重合。
  const prominent = index < 6
  let best = null, score = -Infinity
  for (const p of candidates) {
    if (prominent && owner.v.z > .3 && p.z < .46) continue
    let margin = 2
    for (const node of nodes) {
      const delta = p.distanceToSquared(node.v) / (node.type === 'category' ? 2.1 : 1)
      if (margin > delta) margin = delta
      if (margin < .004) break
    }
    const proximity = owner.v.dot(p)
    const room = Math.min(.29, Math.sqrt(margin))
    const value = room * (prominent ? 4 : 5) + proximity * (prominent ? 1 : .36)
      + (prominent ? .22*p.z : -.08*p.z)
    if (value > score) { score = value; best = p }
  }
  return best.clone()
}

function makeNode(item, v, count = item.stories.length) {
  const { name, type, category } = item
  return { id: type + ':' + name, type, name, category, count, v, item }
}

function overview(data) {
  const categories = data.categories.filter(c=>c.name !== '其他')
  if (data.byCategory.has('其他')) categories.push(data.byCategory.get('其他'))
  const hubs = categories.map((c, i) => makeNode(c, categoryPosition(i, categories.length)))
  const nodes = [...hubs]
  const edges = []
  // 先给每个分区的高频词留位置，避免某个大类独占球面。
  const perCategory = Math.min(75, Math.ceil(174 / Math.max(1, categories.length)))
  for (let i = 0; i < perCategory; i++) {
    for (const hub of hubs) {
      const t = hub.item.terms[i]
      if (!t) continue
      const n = makeNode(t, pointFor(hub,i,nodes))
      nodes.push(n)
      edges.push({a:hub, b:n, kind:'belongs', weight:t.distribution.get(hub.name)})
    }
  }
  const terms = new Map(nodes.filter(n=>n.type==='term').map(n=>[n.name,n]))
  for (const a of terms.values()) {
    for (const [name, hits] of a.item.related) {
      const b = terms.get(name)
      if (b && a.name < b.name) edges.push({a,b,kind:'related',weight:hits})
    }
    for (const b of hubs) {
      const hits = a.item.distribution.get(b.name)
      if (a.category !== b.name && hits >= 2) edges.push({a,b,kind:'mention',weight:hits})
    }
  }
  return {nodes, edges}
}

// 选中后的子图只从详情栏中的原始标题重算，包括没有进入全局高频集合的关联词。
function neighborhood(data, selected) {
  const center = makeNode(selected, front.clone())
  center.main = true
  center.caption = selected.type === 'story' ? '当前资讯' : selected.name
  const counts = new Map()
  for (const row of selected.stories) {
    for (const word of row.terms) {
      if (selected.type === 'term' && word === selected.name) continue
      counts.set(word, (counts.get(word)||0) + 1)
    }
  }
  const words = [...counts].sort((a,b)=>b[1]-a[1]).slice(0,85)
  const nodes = [center], edges = []
  const basis = selected.type === 'term' ? 'related' : 'belongs'
  for (const [i,[word,count]] of words.entries()) {
    const ring = i < 7 ? .47 : i < 18 ? .86 : Math.acos(.46 - 1.44*(i-18)/Math.max(1,words.length-18))
    const angle = i < 7 ? i*2*Math.PI/Math.min(words.length,7) + .07 :
      i < 18 ? i*2*Math.PI/Math.min(11,words.length-7)+.35 : i*turn
    const node = makeNode(data.byTerm.get(word), polar(angle,ring), count)
    node.paired = word === selected.with
    nodes.push(node)
    edges.push({a:center,b:node,kind:basis,weight:count})
  }
  return {nodes, edges}
}

function addStories(nodes, selection) {
  const tails = []
  const used = new Set()
  const sample = selection && new Set(selection.stories.map(row=>row.id))
  const anchorRotation = new Quaternion()
  const branches = nodes.filter(n=>!n.main && n.type==='term')
  // 无法提取关键词的资讯也可通过分类或详情进入。
  if (selection && selection.type !== 'story') branches.push(nodes[0])
  if (!branches.length && !selection) branches.push(...nodes)
  for (const [index,a] of branches.entries()) {
    const limit = a.main ? 50 : selection ? 10 : 5
    let number = 0
    anchorRotation.setFromUnitVectors(front,a.v)
    for (const story of a.item.stories) {
      if (used.has(story.id) || (sample && !sample.has(story.id))) continue
      const angle = (index*3+number)*turn
      const distance = a.main || branches.length === 1 ? .42 + 1.82 * number / Math.min(limit,a.count) :
        (selection ? .15 : .065) + ((index+7*number)%9) * (selection ? .023 : .014)
      const v = polar(angle,distance).applyQuaternion(anchorRotation)
      tails.push({ a, story, v, category:a.category })
      used.add(story.id)
      if (++number >= limit) break
    }
  }
  return tails
}

export function layout(data, selected = null) {
  const {nodes, edges} = selected ? neighborhood(data, selected) : overview(data)
  const tails = addStories(nodes, selected)
  const peak = Math.max(1, ...nodes.filter(n=>n.type==='term' && !n.main).map(n=>n.count))
  const maxClass = Math.max(1,...nodes.filter(n=>n.type==='category').map(n=>n.count))
  for (const n of nodes) n.power = Math.min(1, Math.sqrt(n.count / (n.type==='category' ? maxClass : peak)))
  const linked = new Map(nodes.map(n=>[n.id,new Set([n.id])]))
  for (const e of edges) {
    linked.get(e.a.id).add(e.b.id)
    linked.get(e.b.id).add(e.a.id)
    // 在球面上方架一条短弧，长距离共现边稍微穿过球内，避免挤在同一个外圈。
    const midpoint = e.a.v.clone().add(e.b.v)
    const span = e.a.v.distanceTo(e.b.v)
    if (midpoint.lengthSq() < 1e-4) midpoint.crossVectors(e.a.v, new Vector3(0,1,0))
    const reach = e.kind === 'related' ? .98 - .13*span : 1.003 - .085*span*span
    e.control = midpoint.normalize().multiplyScalar(reach*2).addScaledVector(e.a.v,-.5).addScaledVector(e.b.v,-.5)
  }
  return {nodes, edges, tails, linked}
}
