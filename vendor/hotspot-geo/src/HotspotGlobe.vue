<template>
  <Teleport :to="target || 'body'" :disabled="!target">
  <div ref="stage" class="orbit-field" :class="{ inspecting:target }" :data-dark="dark"
    :data-focus="focus?.id" :data-outline="patch?.id"
    role="group" aria-label="地球上的热点地点" :data-dragging="dragging ? '' : null"
    @pointerdown="startTurn" @pointermove="moveTurn" @pointerup="endTurn"
    @pointercancel="endTurn" @lostpointercapture="endTurn">
    <canvas ref="surface" aria-hidden="true" />
    <div v-if="interactive && !target && !focus" class="globe-turn" :style="{height:diameterRatio*100+'%'}" tabindex="0" role="group"
      aria-label="拖动或按方向键旋转地球，按 Home 键复位" aria-keyshortcuts="ArrowLeft ArrowRight ArrowUp ArrowDown Home"
      title="拖动旋转地球，按 Home 键复位" @keydown="turnKey" />
    <div v-if="target && focus" class="position">
      <strong>{{ patch?.name || focus.name }}</strong>
      <span>{{ focus.name!==patch?.name ? focus.name+' · ' : '' }}{{ coordinate(focus.lat,'N','S') }} · {{ coordinate(focus.lon,'E','W') }}</span>
      <select v-if="province && candidates.length>1" :value="focus.id" :aria-label="'切换'+province.name+'热点地点'" @change="jump">
        <option :value="province.id">{{ province.name }}全部热点</option>
        <option v-for="pin in candidates" :key="pin.id" :value="pin.id">{{ pinLabel(pin) }} · {{ pin.count }}</option>
      </select>
    </div>
    <button v-for="(place,i) in candidates" :key="(province?'pin-':'marker-')+place.id" :ref="node=>buttons[i]=node"
      class="globe-marker" type="button" :data-place="place.id" :aria-label="pinLabel(place)+'热点 '+place.count+' 条'"
      :class="{'province-pin':province}" :aria-pressed="province?focus?.id===place.id:undefined"
      :disabled="focus?.id===place.id"
      @pointerenter="freeze(true)" @pointerleave="freeze(false)" @focus="freeze(true)" @blur="freeze(false)"
      @click="selectPlace($event,place)">
      <i v-if="province" aria-hidden="true" />
      <span>{{ place.name }}<b v-if="!target || province || focus?.id===place.id"> {{ place.count }}</b></span>
    </button>
  </div>
  </Teleport>
</template>

<script setup>
import { computed, inject, onMounted, onBeforeUnmount, onDeactivated, ref, shallowRef, watch } from 'vue'
import { focusPoster, renderAtlas } from './atlas.js'
import { focusFrame, makePatch, resolveOutline } from './boundaries.js'
import { globeTarget, lineage, placeLabels, provincePins } from './locations.js'

const props = defineProps({ count:{type:Number,default:0}, paused:Boolean, places:Array, focus:Object })
const emit=defineEmits(['select'])
const stage=ref(null), surface=ref(null)
const globe=inject(globeTarget,null)
const target=globe?.target || shallowRef(null)
const dark=computed(()=>!!globe?.dark?.value)
const regions=shallowRef(null)
const coordinate=(value,positive,negative)=>Math.abs(value).toFixed(2)+'°'+(value<0?negative:positive)
const province=computed(()=>target.value && lineage(props.focus,props.places || []).find(p=>p.parentId==='cn'))
const area=computed(()=>resolveOutline(props.focus,props.places || [],regions.value))
const patch=computed(()=>makePatch(area.value,regions.value))
const buttons=[]
const expanded=ref(false)
const diameterRatio=computed(()=>.759+Math.min(props.count,2000)*.000009)
const rad=Math.PI/180
const candidates=computed(()=>{
  const rows=props.places || []
  if (props.focus) {
    if (province.value) return provincePins(province.value,props.focus,rows)
    if (target.value && expanded.value && ['country','region'].includes(props.focus.kind)) {
      const children=rows.filter(p=>p.parentId===props.focus.id)
      if (children.length) return children
    }
    return [props.focus]
  }
  // A single incident often matches a district and all its parents. Prefer its deepest unambiguous location.
  const totals=new Map(rows.map(p=>[p.id,p.count]))
  const covered=new Set(rows.filter(p=>p.parentId && totals.get(p.parentId)===p.count).map(p=>p.parentId))
  return rows.filter(p=>!covered.has(p.id) || p.kind==='country').slice(0,90)
})
const vectors=computed(()=>candidates.value.map(p=>({
  lon:p.lon*rad, cos:Math.cos(p.lat*rad), sin:Math.sin(p.lat*rad),
  size:province.value ? Math.min(158,expanded.value
    ? p.name.length*13+String(p.count).length*8+30
    : p.name.length*12+String(p.count).length*7+20)
    : Math.min(136,p.name.length*12+(target.value && props.focus?.id!==p.id ? 14 : String(p.count).length*8+22))
})))
let controller, stopped=false, fallbackObserver, atlas
const interactive=ref(false), dragging=ref(false)
let pointer, blockClick=false

function startTurn(event) {
  if (pointer || !event.isPrimary || event.button!==0) return
  blockClick=false
  if (!controller || target.value || props.focus) return
  const handle=event.target.closest('.globe-turn, .globe-marker')
  if (!handle) return
  // Capture on the actual button so a stationary click still opens that location.
  handle.setPointerCapture(event.pointerId)
  pointer={id:event.pointerId,handle,x:event.clientX,y:event.clientY}
}
function moveTurn(event) {
  if (!pointer || pointer.id!==event.pointerId) return
  if (event.pointerType==='mouse' && !(event.buttons&1)) return endTurn(event)
  const dx=event.clientX-pointer.x, dy=event.clientY-pointer.y
  if (!dragging.value && Math.hypot(dx,dy)<5) return
  dragging.value=true
  blockClick=true
  pointer.x=event.clientX
  pointer.y=event.clientY
  controller.turn(dx,dy)
}
function endTurn(event) {
  if (!pointer || (event?.pointerId!=null && event.pointerId!==pointer.id)) return
  const {handle,id}=pointer
  pointer=null
  dragging.value=false
  if (handle.hasPointerCapture(id)) handle.releasePointerCapture(id)
}
function selectPlace(event,place) {
  if (blockClick && event.detail>0) return
  emit('select',place)
}
function turnKey(event) {
  if (pointer || event.altKey || event.ctrlKey || event.metaKey) return
  const steps={ArrowLeft:[-15,0],ArrowRight:[15,0],ArrowUp:[0,-15],ArrowDown:[0,15]}
  if (event.key==='Home') controller.resetView()
  else if (steps[event.key]) controller.turn(...steps[event.key],true)
  else return
  event.preventDefault()
}
const freeze=value=>controller?.freeze(value)
const flyBack=done=>controller?.flyBack(done) ?? false
function pinLabel(pin) {
  if (!province.value || pin.parentId===province.value.id) return pin.name
  const parent=candidates.value.find(p=>p.id===pin.parentId)
  return parent ? parent.name+' / '+pin.name : pin.name
}
function jump(event) {
  const id=event.target.value
  const place=province.value.id===id?province.value:candidates.value.find(p=>p.id===id)
  if (place) emit('select',place)
}

function drawProvincePins(points,w,h) {
  placeLabels(points,w,h)
  for (const {el,x,y,size,label} of points) {
    const dx=x-(label?.x ?? x),dy=y-(label?.y ?? y)
    el.classList.toggle('compact',!label)
    el.style.setProperty('--pin-width',size+'px')
    el.style.setProperty('--pin-x',dx+'px')
    el.style.setProperty('--pin-y',dy+'px')
    el.style.setProperty('--length',Math.hypot(dx,dy)+'px')
    el.style.setProperty('--angle',Math.atan2(dy,dx)+'rad')
    // Transforms create a stacking context per button, which lets a nearby
    // leader draw over text. Keep every leader behind every label instead.
    el.style.left=(x-dx)+'px'
    el.style.top=(y-dy)+'px'
  }
}

// Apply the same camera transform as the shader. Depth hides the back hemisphere.
function project(w,h,{pitch,yaw,radius,x:cx,y:cy,focus}) {
  expanded.value=h>=400
  if (stage.value.hasAttribute('data-flying')) return
  const used=[], pins=[]
  const cos=Math.cos(pitch), sin=Math.sin(pitch)
  for (let i=0;i<vectors.value.length;i++) {
    const el=buttons[i]
    if (!el) continue
    const p=vectors.value[i], z=p.cos*Math.cos(p.lon+yaw)
    const depth=sin*p.sin+cos*z
    // Match the GPU's homogeneous projection, including the intermediate flight frames.
    const scale=radius/Math.max(.001,1-focus+focus*depth)
    const x=cx+scale*p.cos*Math.sin(p.lon+yaw)
    const y=cy-scale*(cos*p.sin-sin*z)
    if (province.value) {
      el.hidden=depth<=.22 || x<0 || x>w || y<0 || y>h
      if (!el.hidden) pins.push({el,x,y,size:p.size})
      continue
    }
    const visible=depth>.22 && x>=p.size/2 && x<=w-p.size/2 && y>41 && y<(target.value?h-20:h*.87)
      && (target.value || y>80 || (x-p.size/2>119 && x+p.size/2<w-40))
      && used.length<(w<360?4:7)
    // Move a label by up to one glyph for close neighbours. The dot stays at its geodetic position.
    const offsets=target.value?[0,-12,12]:[0]
    const offset=visible ? offsets.find(dx=>!used.some(q=>{
      const dy=Math.abs(y-q.y)
      return (dy<57 && Math.abs(x+dx-q.label)<(p.size+q.size)/2+5)
        || (dy<24 && Math.abs(x-q.x)<25)
    })) : undefined
    const show=offset!==undefined
    if (show) {
      used.push({x,y,size:p.size,label:x+offset})
      el.style.setProperty('--shift',offset+'px')
      el.style.transform='translate3d('+x.toFixed(1)+'px,'+y.toFixed(1)+'px,0)'
    }
    if (el.hidden===show) el.hidden=!show
  }
  if (pins.length) drawProvincePins(pins,w,h)
}
function staticProjection() {
  const el=stage.value
  if (!el || !atlas) return
  const w=el.clientWidth,h=el.clientHeight
  if (!w || !h) return
  const focused=target.value && props.focus
  const view=focused ? focusFrame(props.focus,patch.value,w,h)
    : {pitch:.5,yaw:-104*rad,radius:h*.388,x:w*.5,y:h*.432,focus:0}
  const poster=focused ? focusPoster(patch.value,view,w,h) : atlas.poster
  el.style.setProperty('--poster','url('+poster+')')
  project(w,h,view)
}
function renderFocus() {
  if (props.focus || target.value) endTurn()
  if (!controller) return staticProjection()
  if (props.focus && !target.value) return
  controller.focus(props.focus,patch.value)
}
watch(()=>props.focus,async value=>{
  if (!value || regions.value) return
  try {
    const data=await import('./regions.json')
    if (!stopped) regions.value=data.default
  } catch { /* Pins and the detail map remain available if the optional chunk is offline. */ }
},{immediate:true})
watch(() => props.paused, value => controller?.pause(value))
watch(dark, value => controller?.applyTheme(value))
watch([()=>props.focus,patch,target],renderFocus,{flush:'post'})
watch(candidates, () => controller ? controller.sync() : staticProjection(),{flush:'post'})
function lost() {
  endTurn()
  window.removeEventListener('blur',endTurn)
  interactive.value=false
  controller?.dispose()
  controller=undefined
  stage.value.removeAttribute('data-flying')
  stage.value.removeAttribute('data-returning')
  stage.value.classList.add('static-orbit')
  fallbackObserver.observe(stage.value)
  renderFocus()
}
onMounted(async () => {
  const root = stage.value, canvas = surface.value, home=root.parentElement
  atlas = renderAtlas()
  fallbackObserver=new ResizeObserver(staticProjection)
  lost()
  try {
    const { mountGlobe } = await import('./globe.js')
    if (stopped) return
    controller = mountGlobe(root, canvas, atlas.map, () => diameterRatio.value, project, home)
    interactive.value=true
    window.addEventListener('blur',endTurn)
    if (globe) globe.flyBack=flyBack
    controller.applyTheme(dark.value)
    controller.pause(props.paused)
    renderFocus()
    fallbackObserver.disconnect()
    root.classList.remove('static-orbit')
    canvas.addEventListener('webglcontextlost',lost,{once:true})
  } catch { if (!stopped) lost() }
})
onDeactivated(endTurn)
onBeforeUnmount(() => {
  stopped=true
  endTurn()
  window.removeEventListener('blur',endTurn)
  if (globe?.flyBack===flyBack) globe.flyBack=null
  surface.value?.removeEventListener('webglcontextlost',lost)
  fallbackObserver?.disconnect()
  controller?.dispose()
})
</script>

<style scoped>
.orbit-field {
  --geo-glow:#2785eb62;
  position:absolute; inset:0; pointer-events:none;
  mask-image:linear-gradient(90deg,transparent,#000 4%,#000 96%,transparent);
}
.orbit-field[data-dark="true"] { --geo-glow:#18a7f586; }
.static-orbit { background:var(--poster) no-repeat center 12%; background-size:auto 82%; }
.inspecting { mask-image:none; container-type:size; pointer-events:auto; }
.static-orbit.inspecting { background-size:100% 100%; background-position:center; }
.position {
  position:absolute; inset:auto 0 0; color:#f4fbff;
  padding:56px clamp(20px,4cqw,52px) clamp(20px,3.6cqh,44px);
  display:grid; grid-template-columns:1fr auto; gap:8px; font:500 clamp(13px,1.8cqh,16px)/1.25 ui-monospace,monospace;
  background:linear-gradient(transparent,rgba(1,16,44,.76)); text-shadow:0 1px 5px #011836;
}
.position strong { font:650 clamp(21px,4cqh,38px)/1.2 system-ui,sans-serif; }
.position span { grid-column:1; }
.position select {
  grid-column:2; grid-row:1/3; align-self:end; max-width:44cqw; padding:8px 10px;
  min-height:38px; background:var(--geo-surface,#fff); border:1px solid var(--geo-line,#c7d9ed);
  cursor:pointer; border-radius:8px; color:var(--geo-ink,#112e53); font:600 14px/1.3 system-ui,sans-serif;
}
.position select:focus-visible { outline:2px solid #ffda70; outline-offset:3px; }
.globe-marker:disabled { pointer-events:none; cursor:default; opacity:1; }
.inspecting .globe-marker:not(:disabled) span { padding:0 6px; }
.orbit-field[data-flying] :is(.position,.globe-marker) { visibility:hidden; }
@media (max-width:839px) {
  .position { padding:30px 16px 10px; align-items:center; }
  .position span { display:none; }
  .position select { grid-row:1; min-height:32px; padding:4px 6px; font-size:12px; }
}
.orbit-field:not(.inspecting)::before {
  content:""; position:absolute; inset:0;
  background:radial-gradient(ellipse 42% 45% at 50% 43%,var(--geo-glow) 60%,transparent 100%),
             radial-gradient(ellipse 50% 14% at 50% 44%,var(--geo-glow),transparent 98%);
}
canvas { position:relative; display:block; width:100%; height:100%; }
.globe-turn {
  position:absolute; left:50%; top:43.2%; transform:translate(-50%,-50%);
  aspect-ratio:1; border-radius:50%; pointer-events:auto; cursor:grab;
}
.globe-turn:focus-visible { outline:3px solid #ffda70; outline-offset:3px; }
.orbit-field:not(.inspecting) :is(.globe-turn,.globe-marker) {
  touch-action:pan-y pinch-zoom; user-select:none; -webkit-user-select:none;
}
.orbit-field[data-dragging] :is(.globe-turn,.globe-marker) { cursor:grabbing; }
.globe-marker {
  position:absolute; top:-40px; left:-21px; width:42px; height:52px; cursor:pointer;
  background:none; border:none; padding:0; pointer-events:auto; z-index:2;
}
.globe-marker span {
  position:absolute; top:0; left:calc(50% + var(--shift,0px)); transform:translateX(-50%); white-space:nowrap; font:600 12px/22px system-ui,sans-serif;
  padding:0 7px; border-radius:6px; color:#fff; background:#061b40ed; border:1px solid #8fe5ff;
  box-shadow:0 4px 12px #00143155; max-width:138px; text-overflow:ellipsis; overflow:hidden;
}
.globe-marker b { color:#ffe392; margin-left:2px; }
.globe-marker::after,.globe-marker::before {
  content:""; position:absolute; left:15px; top:34px; width:12px; height:12px; box-sizing:border-box;
  background:#ffae34; border:2px solid white; border-radius:50%; box-shadow:0 1px 7px #492405;
}
.globe-marker::before { background:none; border-color:#fff6bb; box-shadow:none; transform:scale(1.6); }
.globe-marker:hover span,.globe-marker:focus-visible span { border-color:#ffe392; background:#003569; }
.globe-marker:focus-visible { outline:2px solid #ffda70; outline-offset:3px; }
.province-pin {
  z-index:auto; margin:-15px 0 0 calc(var(--pin-width)/-2);
  width:var(--pin-width); height:30px; border-radius:7px;
  --signal:#a0faff; --label:#062546; --label-ink:#f8fdff;
}
.province-pin.compact { width:24px; height:24px; margin:-12px 0 0 -12px; border-radius:50%; }
.province-pin.compact:not(:hover,:focus-visible,[aria-pressed="true"]) span { visibility:hidden; }
.inspecting .province-pin.compact span { bottom:calc(100% + 6px); top:auto; transform:translateX(-50%); }
.province-pin i {
  position:absolute; left:50%; top:50%; width:var(--length); height:1.5px;
  transform-origin:left center; transform:rotate(var(--angle)); background:var(--signal);
  box-shadow:0 1px 2px #001c40; pointer-events:none;
}
.province-pin::after,.province-pin::before {
  z-index:1; top:calc(50% + var(--pin-y)); left:calc(50% + var(--pin-x)); transform:translate(-50%,-50%);
  background:var(--signal); border-color:#042d54; box-shadow:0 0 0 2px #ffffffb3,0 2px 7px #003555;
}
.province-pin::before { width:24px; height:24px; border:none; background:transparent; box-shadow:none; }
.inspecting .province-pin span {
  z-index:2; top:50%; left:50%; transform:translate(-50%,-50%); width:var(--pin-width);
  height:30px; box-sizing:border-box; font:650 13px/28px system-ui,sans-serif; border-radius:7px;
  border-color:var(--signal); color:var(--label-ink); background:var(--label);
}
@container (height < 400px) {
  .inspecting .globe-marker.province-pin span { font-size:12px; padding:0 3px; }
}
.province-pin b { color:var(--signal); }
.province-pin[aria-pressed="true"] {
  --signal:#ffc557; --label:#ffcd68; --label-ink:#10233c;
}
.province-pin[aria-pressed="true"] span,.province-pin[aria-pressed="true"]::after { z-index:3; }
.province-pin[aria-pressed="true"] b { color:inherit; }
.province-pin[aria-pressed="true"]::before { border:2px solid #ffcd68; }
.province-pin:is(:hover,:focus-visible) { --signal:#fff; --label:#12457a; }
.province-pin:is(:hover,:focus-visible) span { z-index:4; }
@media (prefers-reduced-motion:no-preference) {
  .province-pin[aria-pressed="true"]::before { animation:signal .42s ease-out; }
  @keyframes signal { from { transform:translate(-50%,-50%) scale(1.8); opacity:0; } }
}
</style>
