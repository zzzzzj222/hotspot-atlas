import { test } from 'node:test'
import assert from 'node:assert/strict'
import { Vector3 } from 'three/src/math/Vector3.js'
import { Quaternion } from 'three/src/math/Quaternion.js'
import { layout } from '../src/layout.mjs'
import { anchorZoom } from '../src/sphere.js'
import { groups, summarize, lookup } from '../src/analysis.mjs'

const entries = Object.keys(groups).flatMap((category,i) => Array.from({length:42},(_,j) => ({
  category, id:String(i*42+j), title:String(i*42+j), terms:['话题'+i, '事件'+(j%10), '城市'+((i+j)%9)]
})))
const set = summarize(entries,entries)
test('节点布满球面，旋转不改变夹角，关联与原始标题吻合，末梢链接唯一', () => {
  const scene = layout(set)
  const seen = new Set()
  const q = new Quaternion().setFromAxisAngle(new Vector3(0,1,0),1.72)
  assert.ok(scene.nodes.some(n=>n.v.z<0))
  assert.ok(scene.nodes.some(n=>n.v.z>0))
  for (const n of [...scene.nodes,...scene.tails]) assert.ok(Math.abs(n.v.length()-1)<1e-8)
  for (const {a,b,weight} of scene.edges) {
    const ids = new Set(a.item.stories.map(s => s.id))
    assert.equal(weight, b.item.stories.filter(s => ids.has(s.id)).length)
    const after = a.v.clone().applyQuaternion(q).dot(b.v.clone().applyQuaternion(q))
    assert.ok(Math.abs(a.v.dot(b.v)-after)<1e-8)
  }
  for (const p of scene.tails) {
    assert.ok(p.story.terms.includes(p.a.name))
    assert.ok(!seen.has(p.story.id))
    seen.add(p.story.id)
  }
  assert.ok(seen.size>0)
})
test('聚焦和共同提及视图内的词频与末梢均只来自当前选择', () => {
  for (const pick of [{type:'term', name:'话题0'}, {type:'category', name:'社会民生'}, {type:'term',name:'话题0',with:'事件2'}, {type:'story',name:'2'}]) {
    const selection = lookup(set,pick)
    const scene = layout(set,selection)
    assert.equal(scene.nodes[0].name, pick.name)
    assert.ok(scene.nodes[0].v.z===1)
    assert.ok(scene.nodes.length>1)
    for (const n of scene.nodes.slice(1)) {
      assert.equal(n.count,selection.stories.filter(s=>s.terms.includes(n.name)).length)
    }
    assert.ok(scene.tails.every(t=>selection.stories.some(s=>s.id===t.story.id)))
  }
})
test('指向节点放大时鼠标下球面位置保持不变', () => {
  const p = new Vector3(.43,.32,Math.sqrt(1-.43**2-.32**2))
  const q = new Quaternion()
  const project = (v,r) => [v.x,-v.y].map(c=>c*r*Math.sqrt(4.6**2-1)/(4.6-v.z))
  const [x,y] = project(p,300)
  anchorZoom(q,x,y,300,1.8)
  const [u,v] = project(p.applyQuaternion(q),540)
  assert.ok(Math.hypot(u-x,v-y)<1e-8)
})
test('空数据与单个分类可正常绘制', () => {
  assert.deepEqual(layout(summarize([],[])).nodes,[])
  const single = entries.slice(0,1)
  const scene = layout(summarize(single,single))
  assert.equal(scene.nodes.filter(n=>n.type==='category').length,1)
})
