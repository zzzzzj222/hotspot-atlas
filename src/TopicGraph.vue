<script setup>
import { computed, onMounted, onUnmounted, ref, shallowRef, watch, nextTick } from 'vue'
import { Minus, Plus, Scan, Maximize, Minimize, ChartNoAxesCombined, Cpu, Leaf, UsersRound, Earth, Drama, Shapes, Orbit, Pause, Mouse, ArrowLeft, ArrowDown, Newspaper } from 'lucide-vue-next'
import { Quaternion } from 'three/src/math/Quaternion.js'
import { Vector3 } from 'three/src/math/Vector3.js'
import { groups } from './analysis.mjs'
import { layout, front } from './layout.mjs'
import { anchorZoom, createPainter } from './sphere.js'

const hubInk = { 社会民生:'#2966d5', 财经商业:'#bd5709', 科技数码:'#7943cf', 国际动态:'#007d78', 文体娱乐:'#c63670', 生态环境:'#238144', 其他:'#596f8d' }
const icons = { 社会民生:UsersRound, 财经商业:ChartNoAxesCombined, 科技数码:Cpu, 国际动态:Earth, 文体娱乐:Drama, 生态环境:Leaf, 其他:Shapes }
const props = defineProps({ data:Object, selected:Object, large:Boolean, dark:Boolean })
const emit = defineEmits(['select','expand','showNews'])
const stage = ref(null), globe = ref(null)
const buttons = new Map()
const hover = shallowRef(null), dragging = ref(false)
const zoom = ref(1)
const rotation = new Quaternion()
const overviewRotation = new Quaternion()
let overviewZoom = 1
let observer, painter, frame = 0, tween, lastTick = 0
const reduced = matchMedia('(prefers-reduced-motion: reduce)')
const spinning = ref(!reduced.matches && !props.selected)
const radiansPerMs = 2 * Math.PI / 150_000
let visibility, inView = true, pointerInside = false, keyboardFocus = false
// 悬停和键盘聚焦只是临时停转，不改变用户选择的播放状态。
function canSpin() {
  return spinning.value && inView && !pointerInside && !keyboardFocus && !dragging.value
}
const model = computed(() => layout(props.data,props.selected))
const subject = computed(()=>[props.selected?.type,props.selected?.name,props.selected?.with].join('/'))

// 场景在静止时不消耗动画帧。选择节点后，沿最短弧将它所在的局部关系网转到正面。
function render(time) {
  frame=0
  if (!painter) return
  if (tween) {
    const t = Math.max(0, Math.min(1, (time-tween.start)/370))
    const progress = 1 - (1-t)**3
    rotation.slerpQuaternions(tween.initial,tween.target,progress)
    zoom.value = tween.zoom + (tween.targetZoom-tween.zoom)*progress
    if (t===1) tween=null
  } else if (canSpin() && lastTick) {
    // 按实际时间转动，浏览器从后台恢复时不补转错过的角度。
    spinBy(Math.max(0, Math.min(64,time-lastTick))*radiansPerMs,0)
  }
  lastTick=time
  painter.draw(model.value,rotation,zoom.value,props.dark,hover.value?.id,buttons)
  if (tween || canSpin()) paint()
}
function paint() {
  if (!frame && painter) frame=requestAnimationFrame(render)
}
function pause() { spinning.value=false; tween=null; hover.value=null }
function home() {
  pause()
  rotation.identity()
  zoom.value=1
  if (frame) cancelAnimationFrame(frame)
  render(performance.now())
}
function auto() {
  const enabled=!spinning.value
  pause()
  spinning.value=enabled
  lastTick=performance.now()
  paint()
}
function spinBy(dx,dy) {
  const axis = new Vector3(dy,dx,0)
  const angle = axis.length()
  if (angle) rotation.premultiply(new Quaternion().setFromAxisAngle(axis.normalize(),angle)).normalize()
}
function resetViewIfNeeded() {
  if (reduced.matches) { pause(); paint() }
}
watch(subject, (key, oldKey) => {
  pause()
  const previous = modelBefore
  const s = props.selected
  const target = new Quaternion()
  let targetZoom = 1
  if (s) {
    if (oldKey==='//') { overviewRotation.copy(rotation); overviewZoom=zoom.value }
    const anchor = previous?.nodes.find(n => n.type === s.type && n.name === s.name)
      || previous?.tails.find(n=>n.story.id===s.name)
    if (anchor) {
      const at = anchor.v.clone().applyQuaternion(rotation)
      rotation.setFromUnitVectors(front,at)
    } else rotation.identity()
  } else {
    target.copy(overviewRotation)
    targetZoom=overviewZoom
  }
  if (!s || reduced.matches) {
    rotation.copy(target)
    zoom.value=targetZoom
  } else {
    tween={initial:rotation.clone(),target,start:performance.now(),zoom:zoom.value,targetZoom}
  }
  nextTick(paint)
})
let modelBefore
watch(model, scene=>{
  modelBefore=scene
  hover.value=null
  nextTick(paint)
},{immediate:true,flush:'post'})
watch(()=>props.dark,paint)

function scaleTo(to, x=0, y=0) {
  pause()
  const next = Math.min(3.5,Math.max(.55,to))
  if (painter && (x || y)) anchorZoom(rotation,x,y,painter.view.radius,next/zoom.value)
  zoom.value=next
  paint()
}
function wheel(e) {
  e.preventDefault()
  const box = stage.value.getBoundingClientRect()
  const delta=e.deltaY*(e.deltaMode===1 ? 16 : e.deltaMode===2 ? box.height : 1)
  scaleTo(zoom.value*Math.exp(-delta*.00185), e.clientX-box.left-box.width/2, e.clientY-box.top-box.height/2)
}
const pointers = new Map()
let moved = false, pinch=0
function distance() {
  const [a,b]=[...pointers.values()]
  return Math.hypot(a.x-b.x,a.y-b.y)
}
function down(e) {
  if (e.button!==0) return
  if (!pointers.size) moved=false
  pause()
  pointers.set(e.pointerId,{x:e.clientX,y:e.clientY})
  if (pointers.size===2) {
    moved=true
    pinch=distance()
  }
  // 捕获到实际按下的按钮，保留轻点语义，手势移出画布后仍能正常结束。
  const owner=e.target.closest('button') || stage.value
  owner.setPointerCapture(e.pointerId)
  paint()
}
function nodeUnder(e) {
  const el=e.target.closest('button.node')
  if (el) return model.value.nodes.find(n=>n.id===el.dataset.node)
  const box=stage.value.getBoundingClientRect()
  return painter?.pick(e.clientX-box.left,e.clientY-box.top)
}
function move(e) {
  if (!pointers.has(e.pointerId)) {
    if (e.pointerType==='touch' || pointers.size || tween) return
    const p=nodeUnder(e)
    if (!p) { clearHover(); return }
    if (hover.value?.id === (p.id || p.story.id)) return
    const box=stage.value.getBoundingClientRect()
    const x=e.clientX-box.left, y=e.clientY-box.top
    hover.value={ id:p.id || p.story.id, title:p.story?.title || p.caption || p.name, count:p.count,
      x:Math.max(0,Math.min(box.width-215,x+18)),y:y>106 ? y-96 : y+22 }
    paint()
    return
  }
  const point=pointers.get(e.pointerId)
  const dx=e.clientX-point.x, dy=e.clientY-point.y
  if (!moved && Math.hypot(dx,dy)<5) return
  point.x=e.clientX; point.y=e.clientY
  moved=dragging.value=true
  if (pointers.size===2) {
    const next=distance()
    if (pinch>0) scaleTo(zoom.value*next/pinch)
    pinch=next
  } else {
    const radius=Math.max(75,painter.view.radius)
    spinBy(dx/radius,dy/radius)
    paint()
  }
}
function up(e) {
  pointers.delete(e.pointerId)
  if (!pointers.size) dragging.value=false
}
function clearHover() {
  if (hover.value) { hover.value=null; paint() }
}
function resumeIfPlaying() {
  if (!canSpin()) return
  lastTick=performance.now()
  paint()
}
function enter(e) {
  if (e.pointerType!=='touch') pointerInside=true
}
function leave() {
  pointerInside=false
  clearHover()
  resumeIfPlaying()
}
function blurStage(e) {
  if (stage.value?.contains(e.relatedTarget)) return
  keyboardFocus=false
  resumeIfPlaying()
}
function click(e) {
  if (e.detail && moved) return
  const n=nodeUnder(e)
  pause()
  if (n?.main) { home(); return }
  if (n?.story) emit('select',{type:'story',name:n.story.id})
  else if (n) emit('select',{type:n.type,name:n.name})
  else emit('select',null)
  paint()
}
function keydown(e) {
  const dir={ArrowRight:[1,0],ArrowLeft:[-1,0],ArrowUp:[0,-1],ArrowDown:[0,1]}[e.key]
  if (dir) {
    pause()
    spinBy(dir[0]*.2,dir[1]*.2)
    paint()
  } else if (e.key==='Home') home()
  else if (e.key==='+' || e.key==='=') scaleTo(zoom.value*1.22)
  else if (e.key==='-') scaleTo(zoom.value/1.22)
  else return
  e.preventDefault()
}
function setButton(id,element) {
  if (element) buttons.set(id,element)
  else buttons.delete(id)
}
onMounted(()=>{
  painter=createPainter(globe.value)
  observer=new ResizeObserver(([entry])=>{
    const {width,height}=entry.contentRect
    painter.resize(width,height)
    paint()
  })
  observer.observe(stage.value)
  visibility=new IntersectionObserver(([entry])=>{
    inView=entry.isIntersecting
    resumeIfPlaying()
  })
  visibility.observe(stage.value)
  reduced.addEventListener('change',resetViewIfNeeded)
})
onUnmounted(()=>{
  observer?.disconnect()
  visibility?.disconnect()
  reduced.removeEventListener('change',resetViewIfNeeded)
  cancelAnimationFrame(frame)
  painter=null
  pointers.clear()
  buttons.clear()
})
</script>

<template>
  <div class="sphere-guide">
    <template v-if="selected">
      <button class="return-globe" @click="emit('select',null)"><ArrowLeft/>返回全图</button>
      <button class="news-link" :class="{'phone-news':!large}" @click="emit('showNews')">查看 {{selected.stories.length}} 条资讯<ArrowDown/></button>
    </template>
    <template v-else>
      <span class="mouse-help"><Mouse/>拖动旋转 · 滚轮缩放 · 点击探索</span>
      <span class="touch-help">滑动旋转 · 双指缩放 · 点击探索</span>
    </template>
  </div>
  <div ref="stage" class="stage" :class="{dragging,pointing:hover}" tabindex="0" role="group"
    aria-label="三维热点知识球，方向键旋转，加减键缩放，Home 键复位，点击节点探索关联"
    @pointerdown="down" @pointermove="move" @pointerup="up" @pointercancel="up" @lostpointercapture="up"
    @pointerenter="enter" @pointerleave="leave" @focusin="keyboardFocus=true" @focusout="blurStage"
    @wheel="wheel" @keydown="keydown" @click="click">
    <canvas ref="globe" class="sphere" aria-hidden="true"></canvas>
    <button v-for="n in model.nodes" :key="n.id" :ref="element=>setButton(n.id,element)" :data-node="n.id"
      class="node" :class="[n.type,{main:n.main,paired:n.paired,highlighted:n.id===hover?.id}]"
      :aria-label="(n.caption || n.name)+'，'+n.count+' 条资讯'" :aria-pressed="!!n.main"
      :style="{'--node-color':groups[n.category],'--hub-ink':hubInk[n.category]}">
      <template v-if="n.type==='category' || n.main">
        <component :is="n.type==='story' ? Newspaper : icons[n.name]" v-if="n.type!=='term'"/>
        <b>{{ n.caption || n.name }}</b>
        <small v-if="n.main && n.type==='term'">{{n.count}} 条</small>
      </template>
      <template v-else>
        <i></i><span>{{ n.name }}</span>
      </template>
    </button>
    <div v-if="hover && !dragging" class="tip" :style="{left:hover.x+'px',top:hover.y+'px'}">
      <b>{{ hover.title }}</b><span v-if="hover.count">{{hover.count}} 条相关资讯</span>
    </div>
  </div>
  <div class="graph-base">
    <div class="legend">
      <span><i class="legend-hub"></i>分类</span><span><i class="legend-key"></i>关键词</span>
      <span><i class="legend-story"></i>资讯</span><span><i class="legend-edge"></i>共同出现</span>
    </div>
    <div class="graph-tools">
      <button :title="spinning?'暂停旋转':'自动旋转'" :aria-label="spinning?'暂停旋转':'自动旋转'" :aria-pressed="spinning" @click="auto"><Pause v-if="spinning"/><Orbit v-else/></button>
      <span></span>
      <button title="缩小" aria-label="缩小" :disabled="zoom<=.55" @click="scaleTo(zoom/1.22)"><Minus/></button>
      <button class="percent" title="恢复初始视图" @click="home">{{ Math.round(zoom*100) }}%</button>
      <button title="放大" aria-label="放大" :disabled="zoom>=3.5" @click="scaleTo(zoom*1.22)"><Plus/></button>
      <span></span>
      <button title="居中适配" aria-label="居中适配" @click="home"><Scan/></button>
      <button :aria-label="large ? '退出大图' : '查看大图'" :title="large ? '退出大图' : '查看大图'" @click="emit('expand')"><Minimize v-if="large"/><Maximize v-else/></button>
    </div>
  </div>
</template>
