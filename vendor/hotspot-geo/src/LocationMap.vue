<template>
  <div ref="stage" class="globe-stage" />
  <section v-if="tiles" class="location-map" :data-dark="dark" :data-state="state" :aria-label="place.name+'地图'">
    <div class="map-view">
      <div ref="host" class="map-host" />
      <div ref="pin" v-show="state==='ready'" class="map-pin" :title="place.name">
        <strong>{{ place.name }}</strong>
      </div>
      <div v-if="state==='ready'" class="map-controls">
        <button type="button" aria-label="放大地图" title="放大地图" @click="zoom(1)">
          <svg viewBox="0 0 20 20"><path d="M4 10h12M10 4v12" /></svg>
        </button>
        <button type="button" aria-label="缩小地图" title="缩小地图" @click="zoom(-1)">
          <svg viewBox="0 0 20 20"><path d="M4 10h12" /></svg>
        </button>
        <button type="button" :aria-label="'回到'+place.name" :title="'回到'+place.name" @click="center">
          <svg viewBox="0 0 20 20">
            <circle cx="10" cy="10" r="6" /><circle cx="10" cy="10" r="1.5" />
            <path d="M10 1v3m0 12v3M1 10h3m12 0h3" />
          </svg>
        </button>
      </div>
      <div v-else class="map-state" role="status">
        <strong>{{ place.name }}</strong>
        <span v-if="state==='loading'">正在加载地图…</span>
        <template v-else>
          <span>详细地图暂不可用</span>
          <button v-if="valid(place)" type="button" @click="start">重新加载地图</button>
        </template>
      </div>
    </div>
    <footer>
      <a href="https://openfreemap.org/" target="_blank" rel="noopener noreferrer">OpenFreeMap</a>
      <a href="https://openmaptiles.org/" target="_blank" rel="noopener noreferrer">© OpenMapTiles</a>
      <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">© OpenStreetMap</a>
    </footer>
  </section>
</template>

<script setup>
import { computed, inject, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { globeTarget } from './locations.js'

const props = defineProps({ place:{type:Object,required:true}, places:{type:Array,required:true} })
const emit = defineEmits(['select'])
const globe=inject(globeTarget,null)
const stage=ref(null), target=globe?.target
const dark=computed(()=>!!globe?.dark?.value)
const tiles=computed(()=>globe?.tiles?.value!==false)
const host = ref(null), pin = ref(null), state = ref('loading')
const level = { country:2, region:5.2, city:9.3, district:12 }
const valid = p => Number.isFinite(p?.lat) && Math.abs(p.lat)<=85 && Number.isFinite(p.lon) && Math.abs(p.lon)<=180
const coords = p => [p.lon,p.lat]
const camera = () => ({ center:coords(props.place), zoom:level[props.place.kind] ?? 8 })
const duration = () => matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 420
const candidates = computed(() => props.places.filter(p=>valid(p) && p.id!==props.place.id))
// 仅在浏览器内绘制匹配地点，不把业务字段写入地图 URL、图层或外部请求。
const points = computed(() => ({
  type:'FeatureCollection',
  features:candidates.value.map(p=>({
    type:'Feature', geometry:{type:'Point',coordinates:coords(p)}, properties:{key:String(p.id)}
  }))
}))
let map, resize, timeout, generation=0

function stop() {
  generation++
  clearTimeout(timeout)
  resize?.disconnect()
  const old=map
  map=null
  old?.remove()
}
function fail() {
  state.value='error'
  stop()
}
function center() {
  map?.easeTo({...camera(), duration:duration()})
}
function zoom(delta) {
  map?.zoomTo(map.getZoom()+delta,{duration:duration()})
}
function positionPin() {
  if (!map || !pin.value || !valid(props.place)) return
  const {x,y}=map.project(coords(props.place))
  pin.value.style.transform='translate('+x+'px,'+y+'px)'
}

function addPoints() {
  map.addSource('hotspots',{type:'geojson',data:points.value,cluster:true,clusterRadius:19,clusterMaxZoom:13})
  map.addLayer({
    id:'hotspot-points',type:'circle',source:'hotspots',
    paint:{
      'circle-color':dark.value?'#4ae7ff':'#075cca',
      'circle-radius':['case',['has','point_count'],8,5],
      'circle-stroke-color':dark.value?'#043255':'#fff','circle-stroke-width':2
    }
  })
}
function atPoint(point) {
  if (!map?.getLayer('hotspot-points')) return
  const {x,y}=point
  return map.queryRenderedFeatures([[x-5,y-5],[x+5,y+5]],{layers:['hotspot-points']})[0]
}
function placeFor(feature) {
  return candidates.value.find(p=>String(p.id)===feature.properties.key)
}
function select({point}) {
  const hit=atPoint(point)
  if (!hit) return
  if (hit.properties.cluster) {
    map.easeTo({center:hit.geometry.coordinates,zoom:map.getZoom()+2,duration:duration()})
    return
  }
  const place=placeFor(hit)
  if (place) emit('select',place)
}
function hover({point}) {
  const hit=atPoint(point)
  const canvas=map.getCanvas()
  canvas.style.cursor=hit?'pointer':''
  canvas.title=hit ? (hit.properties.cluster ? '放大查看附近热点' : placeFor(hit)?.name || '') : ''
}
// 保持夜间道路、江河与文字的明暗层次，替换夜间图集未提供的纹理。
const nightPaint = {
  background:{'background-color':'#0b1c31'},
  water:{'fill-color':'#11487c'},
  waterway:{'line-color':'#19639b'},
  landuse_residential:{'fill-color':'#142d47'},
  landuse_park:{'fill-color':'#143f45'},
  landcover_wood:{'fill-color':'#11474c'},
  building:{'fill-color':'#183047'},
  highway_minor:{'line-color':'#304960'},
  highway_major_inner:{'line-color':'#476883'},
  highway_major_subtle:{'line-color':'#325270'},
  highway_motorway_inner:{'line-color':'#6785a1'},
  highway_motorway_subtle:{'line-color':'#425f82'}
}
function localize(_,style) {
  const night=dark.value
  for (const layer of style.layers) {
    if (night && nightPaint[layer.id]) {
      layer.paint={...layer.paint,...nightPaint[layer.id]}
      if (layer.id==='landcover_wood') delete layer.paint['fill-pattern']
    }
    if (layer.type!=='symbol' || !layer.layout?.['text-field']) continue
    if (layer['source-layer']==='place') {
      // 同一地名仅显示一行，优先中文，缺少译名时采用当地原名。
      layer.layout['text-field']=['coalesce',['get','name:zh'],['get','name'],['get','name:latin'],'']
      if (night) delete layer.layout['icon-image']
    }
    if (night) layer.paint={...layer.paint,'text-color':'#d7e8ff','text-halo-color':'#101d2b','text-halo-width':1}
  }
  return style
}
function loadStyle() {
  state.value='loading'
  clearTimeout(timeout)
  timeout=setTimeout(fail,15000)
  map.setStyle('https://tiles.openfreemap.org/styles/'+(dark.value?'dark':'liberty'),{diff:false,transformStyle:localize})
}
async function start() {
  stop()
  if (!tiles.value || !host.value) return
  if (!valid(props.place)) return fail()
  state.value='loading'
  const current=generation
  timeout=setTimeout(fail,15000)
  try {
    const [{default:lib}]=await Promise.all([import('maplibre-gl'),import('maplibre-gl/dist/maplibre-gl.css')])
    if (current!==generation || !tiles.value || !host.value) return
    map=new lib.Map({
      container:host.value,...camera(),minZoom:1,maxZoom:17,
      attributionControl:false,dragRotate:false,touchPitch:false,renderWorldCopies:false,
      locale:{'Map.Title':'热点地图'},
      transformRequest:url=>({url,credentials:'omit',referrerPolicy:'no-referrer'})
    })
    map.touchZoomRotate.disableRotation()
    map.on('move',positionPin)
    map.on('click',select)
    map.on('mousemove',hover)
    map.on('webglcontextlost',()=>{ if (current===generation) fail() })
    map.on('style.load',()=>{ if (current===generation) addPoints() })
    map.on('sourcedata',event=>{
      if (current!==generation) return
      if (state.value!=='loading' || event.sourceId!=='openmaptiles' || event.tile?.state!=='loaded') return
      clearTimeout(timeout)
      positionPin()
      state.value='ready'
    })
    map.on('error',event=>{
      if (current!==generation) return
      // 单个图标、字形、瓦片失败时，其余底图仍然可用。
      if (!event.tile && !event.sourceId && !map?.isStyleLoaded()) fail()
    })
    resize=new ResizeObserver(()=>{ map?.resize(); positionPin() })
    resize.observe(host.value)
    loadStyle()
  } catch {
    if (current===generation) fail()
  }
}
watch(points, data=>map?.getSource('hotspots')?.setData(data))
watch(dark,()=>{ if (tiles.value && map) loadStyle() })
watch(tiles,enabled=>enabled ? start() : stop(),{flush:'post'})
watch([()=>props.place.id,()=>props.place.lon,()=>props.place.lat,()=>props.place.kind],()=>{
  if (!tiles.value) return
  if (!valid(props.place)) return fail()
  if (map) center()
  else if (state.value==='error') start()
})
onMounted(()=>{
  if (target) target.value=stage.value
  if (tiles.value) start()
})
onBeforeUnmount(()=>{
  if (target?.value===stage.value) target.value=null
  stop()
})
</script>

<style scoped>
.globe-stage {
  position:relative; height:320px; isolation:isolate; overflow:hidden;
  pointer-events:none;
}
.globe-stage::before {
  content:""; position:absolute; inset:0; background:var(--geo-background,#edf6ff);
}
@media (prefers-reduced-motion:no-preference) {
  .globe-stage:has([data-returning])::before { opacity:0; transition:opacity .32s ease-in-out; }
  .globe-stage::before { animation:atmosphere-in .22s ease-out; }
}
@keyframes atmosphere-in { from { opacity:0; } }
.globe-stage:empty { display:none; }
.location-map {
  margin:0 0 18px;
  border-radius:12px;
  overflow:hidden;
  color:var(--geo-ink,#112e53);
  background:var(--geo-background,#edf6ff);
  border:1px solid var(--geo-line,#c7d9ed);
  --pin:#0758bf;
  --pin-text:#fff;
}
.location-map[data-dark="true"] { --pin:#77e8ff; --pin-text:#06213f; }
.map-view { position:relative; height:clamp(198px,52vw,224px); isolation:isolate; overflow:hidden; }
.map-host,.map-state { position:absolute; inset:0; }
.map-state { display:grid; justify-items:center; align-content:center; gap:6px; padding:18px; text-align:center; overflow-wrap:anywhere; background:var(--geo-background,#edf6ff); }
.map-state span { color:var(--geo-muted,#4a6380); }
button { margin:0; border:0; padding:0; background:none; color:inherit; font:inherit; cursor:pointer; }
.map-state button { min-height:36px; color:var(--geo-accent,#005ac2); text-decoration:underline; text-underline-offset:3px; }
.map-controls { position:absolute; right:10px; top:10px; display:grid; background:var(--geo-surface,#fff); border-radius:9px; box-shadow:0 3px 10px rgb(9 42 88 / 22%); }
.map-controls button { display:grid; place-items:center; width:36px; height:36px; }
.map-controls button+button { border-top:1px solid var(--geo-line,#c7d9ed); }
.map-controls button:hover { color:var(--geo-accent,#005ac2); }
.map-controls svg { width:18px; height:18px; fill:none; stroke:currentColor; stroke-width:1.8; stroke-linecap:round; }
.map-pin { position:absolute; top:0; left:0; pointer-events:none; }
.map-pin::before { content:""; position:absolute; left:-8px; top:-8px; width:12px; height:12px; background:var(--pin); border:2px solid var(--pin-text); border-radius:50%; box-shadow:0 0 0 7px rgb(19 136 255 / 24%); }
.map-pin strong { position:absolute; left:0; bottom:17px; transform:translateX(-50%); max-width:154px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; padding:4px 10px; font-size:13px; line-height:1.5; color:var(--pin-text); background:var(--pin); border-radius:7px; box-shadow:0 3px 9px rgb(2 32 74 / 21%); }
footer { display:flex; justify-content:center; align-items:center; gap:2px 9px; flex-wrap:wrap; padding:6px; }
footer a { color:var(--geo-muted,#4a6380); text-decoration:underline; text-underline-offset:2px; font-size:12px; line-height:1.45; }
footer a:hover { color:var(--geo-accent,#005ac2); }
</style>
