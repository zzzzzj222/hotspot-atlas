<script setup>
import { computed, defineAsyncComponent, onMounted, onUnmounted, ref, shallowRef, watch, nextTick } from 'vue'
import { Network, Earth, ChartNoAxesColumn, Moon, Sun, RotateCw, Search, Clock3, Layers, ChevronDown, CircleHelp, Info, X, Database, AlertCircle } from 'lucide-vue-next'
import TopicGraph from './TopicGraph.vue'
import SidePanel from './SidePanel.vue'
import NewsList from './NewsList.vue'
import { filterRows, lookup, summarize, publisherCount } from './analysis.mjs'
import { digits, clock, windowName } from './format.js'
const MapView = defineAsyncComponent(() => import('../vendor/hotspot-geo/src/HotspotExplorer.vue'))
const views = { graph: ['知识图谱',Network], list: ['热点榜单',ChartNoAxesColumn], map: ['热点地图',Earth] }
const sourceNames = {news:'新闻报道', '':'全部来源', gdelt:'GDELT 中文报道', 'hk-news':'香港新闻公报', wikipedia:'中文维基热读'}
const sourceStatus = {ok:'正常',error:'最近一次采集失败',delayed:'数据延迟',pending:'等待首次采集'}
const view = ref('graph'), large = ref(false), dark = ref(localStorage.getItem('atlas-theme') === 'dark')
const snapshot = shallowRef(null), annotations = shallowRef([]), busy = ref(false), error = ref('')
const source = ref('news'), hours = ref(24), draft = ref(''), query = ref(''), pick = shallowRef(null), history = []
const field = ref(null), about = ref(null), searchOpen = ref(false)
const sources = computed(() => snapshot.value?.sources || [])
const sourceOptions = computed(() => [
  ['news','新闻报道'],['','全部来源'], ...sources.value.map(s => [s.id, sourceNames[s.id] || s.name])
])
const relevantSources = computed(() => sources.value.filter(s => !source.value || (source.value === 'news' ? s.id !== 'wikipedia' : s.id === source.value)))
const newest = computed(() => relevantSources.value.map(s=>s.observedAt).filter(Boolean).sort().at(-1))
const unhealthy = computed(() => relevantSources.value.some(s=>!['ok','pending'].includes(s.status)))
const data = computed(() => {
  const rows = filterRows(snapshot.value?.items || [],source.value)
  const tags = annotations.value
  if (!query.value) return summarize(rows, rows.map(s=>tags[s.index]))
  const q = query.value.toLowerCase().normalize('NFKC')
  const filtered = rows.filter(s=>[s.title,...tags[s.index].terms].some(t=>t.toLowerCase().normalize('NFKC').includes(q)))
  return summarize(filtered,filtered.map(s=>tags[s.index]))
})
const selected = computed(() => lookup(data.value,pick.value))
const coverage = computed(() => {
  const at = data.value.stories.map(s=>s.observedAt).filter(Boolean).sort()
  return at.length ? clock(at[0],true)+' 至 '+clock(at.at(-1),true) : '暂无'
})
const truncated = computed(() => snapshot.value?.total > snapshot.value?.items.length)
const map = ref(null)
// 和图谱使用完全相同的标题集合，并按地点去重，保留原模块已有的上级地点关系。
const mapClient = computed(() => {
  const rows = data.value.stories
  const places = new Map()
  for (const row of rows) for (const p of new Map((row.locations || []).map(p=>[p.id,p])).values()) {
    if (!places.has(p.id)) places.set(p.id,{...p,count:0})
    places.get(p.id).count++
  }
  return {
    locations: () => [...places.values()].sort((a,b)=>b.count-a.count),
    stories: ({location,page,size}) => {
      const results = location ? rows.filter(row=>row.locations?.some(p=>p.id===location)) : rows
      return {records:results.slice((page-1)*size,page*size),total:results.length}
    }
  }
})
watch(mapClient, () => { if (map.value) nextTick(()=>map.value?.refresh()) })
watch(dark, val=>{ localStorage.setItem('atlas-theme',val?'dark':'light'); map.value?.setTheme(val?'dark':'light') })
function resetSelection() { history.length = 0; pick.value = null }
function select(next) {
  if (!next) {
    resetSelection()
    if (window.innerWidth<=900) window.scrollTo(0,0)
    return
  }
  if (pick.value?.type === next.type && pick.value?.name === next.name && pick.value?.with === next.with) return
  if (pick.value) history.push(pick.value)
  pick.value = next
  if (next.type === 'story') showNews()
  else if (window.innerWidth<=900 && window.scrollY > 130) window.scrollTo(0,0)
}
function showNews() {
  large.value=false
  if (window.innerWidth<=900) nextTick(()=>document.querySelector('.side')?.scrollIntoView({block:'start'}))
}
function back() { pick.value = history.pop() || null }
function show(key) {
  resetSelection()
  view.value = key
  large.value = false
  window.scrollTo(0,0)
  document.title = '观潮 · ' + (key === 'graph' ? '热点知识图谱' : views[key][0])
}
function submit() {
  query.value = draft.value.trim()
  searchOpen.value = false
  field.value?.blur()
}
function clearSearch() {
  draft.value = query.value = ''
  searchOpen.value = false
}
function openSearch() {
  searchOpen.value = true
  nextTick(()=>field.value?.focus())
}
function hotkey(e) {
  if (about.value?.open) return
  if ((e.key === '/' || ((e.metaKey || e.ctrlKey) && e.key==='k')) && document.activeElement !== field.value) {
    e.preventDefault()
    openSearch()
  }
  if (e.key==='Escape') {
    if (searchOpen.value || document.activeElement===field.value) { field.value.blur(); searchOpen.value=false; draft.value=query.value }
    else if (large.value) large.value=false
    else if (pick.value) back()
    else if (query.value) clearSearch()
  }
}

const worker = new Worker(new URL('./worker.js',import.meta.url), {type:'module'})
let generation = 0, controller, timer
function schedule() {
  clearTimeout(timer)
  const cold = !data.value.stories.length && !query.value && sources.value.some(s=>s.collecting || !s.observedAt)
  timer = setTimeout(() => { if (!document.hidden) load() }, cold ? 5000 : 60000)
}
async function load() {
  const token = ++generation
  const requested = hours.value
  clearTimeout(timer)
  controller?.abort()
  controller = new AbortController()
  busy.value = true
  error.value = ''
  try {
    const response = await fetch('/api/snapshot?hours='+requested, { signal: AbortSignal.any([controller.signal,AbortSignal.timeout(35000)]) })
    if (!response.ok) throw new Error()
    const json = await response.json()
    if (generation !== token) return
    const tags = await new Promise((resolve, reject) => {
      const handle = e => {
        if (e.data.token !== token) return
        worker.removeEventListener('message', handle)
        if (e.data.error) reject(new Error())
        else resolve(e.data.tags)
      }
      worker.addEventListener('message', handle)
      worker.onerror = reject
      worker.postMessage({token,items:json.items.map(({title,category,source,locations})=>({title,category,source,locations}))})
    })
    if (generation !== token) return
    json.items.forEach((s,index)=>s.index=index)
    annotations.value = tags
    snapshot.value = json
    if (pick.value && !selected.value) resetSelection()
  } catch {
    if (generation !== token) return
    error.value = snapshot.value ? '更新失败，仍显示上次成功读取的数据。' : '未能载入热点，请检查采集服务和网络。'
  } finally {
    if (generation === token) { busy.value = false; schedule() }
  }
}
watch([source,query,hours],()=>{ resetSelection(); large.value=false })
watch(hours,()=>{ snapshot.value=null; load() })
function resume() { if (!document.hidden && !busy.value) load() }
onMounted(()=>{
  document.addEventListener('visibilitychange',resume)
  document.addEventListener('keydown',hotkey)
  load()
})
onUnmounted(()=>{
  generation++
  controller?.abort()
  worker.terminate()
  clearTimeout(timer)
  document.removeEventListener('visibilitychange',resume)
  document.removeEventListener('keydown',hotkey)
})
</script>

<template>
  <div class="app" :class="{night:dark,large}">
    <header class="mast">
      <button class="brand" @click="clearSearch(); show('graph')" aria-label="观潮首页"><img src="/mark.svg" width="40" height="40" alt="">观潮</button>
      <nav aria-label="主要视图">
        <button v-for="([label,icon],key) in views" :key="key" :aria-current="view===key?'page':undefined" @click="show(key)"><component :is="icon"/>{{label}}</button>
      </nav>
      <div class="actions">
        <button class="icon mobile-search" aria-label="打开搜索" @click="openSearch"><Search/></button>
        <form role="search" class="search" :class="{opened:searchOpen}" @submit.prevent="submit">
          <Search/><input ref="field" v-model="draft" aria-label="搜索关键词或资讯" maxlength="100" placeholder="搜索关键词、资讯…" enterkeyhint="search">
          <button v-if="draft || query || searchOpen" type="button" aria-label="清空搜索" @click="clearSearch"><X/></button><kbd v-else>/</kbd>
        </form>
        <span class="divider"></span>
        <button class="update" :class="{busy,bad:unhealthy || error}" aria-label="刷新数据" :title="newest ? '最近观测 '+clock(newest,true)+'，点击重新读取' : '刷新数据'" :disabled="busy" @click="load">
          <i></i><span>{{ snapshot ? clock(snapshot.generatedAt)+' 更新' : '正在读取' }}</span><RotateCw/>
        </button>
        <button class="icon" :aria-label="dark?'切换浅色':'切换深色'" :title="dark?'切换浅色':'切换深色'" @click="dark=!dark"><Sun v-if="dark"/><Moon v-else/></button>
        <button class="icon" aria-label="数据与使用说明" title="数据与使用说明" @click="about.showModal()"><CircleHelp/></button>
      </div>
    </header>
    <main :class="['workspace',view]">
      <div class="primary">
        <div v-if="error && snapshot" role="alert" class="notice"><AlertCircle/>{{error}} <button @click="load">重试</button></div>
        <div class="heading">
          <div class="intro">
            <h1>{{view==='graph' ? '热点知识图谱' : views[view][0]}}<button class="info" aria-label="查看统计口径" @click="about.showModal()"><Info/></button></h1>
            <div class="summary">
              <template v-if="snapshot">
                <span v-if="truncated">样本中</span>
                <b>{{digits(data.stories.length)}}</b> 条资讯<span class="sep">·</span><b>{{digits(data.terms.length)}}</b> 个关键词
              </template>
              <span v-else>正在整理热点…</span>
              <button v-if="query" class="filter-query" @click="clearSearch">{{ query.slice(0,12) }}<X/></button>
            </div>
          </div>
          <div class="filters">
            <label><Clock3/><select v-model.number="hours" aria-label="时间范围"><option v-for="v in [6,24,72,120]" :key="v" :value="v">{{windowName(v)}}</option></select><ChevronDown/></label>
            <label><Layers/><select v-model="source" aria-label="数据来源"><option v-for="[id,label] in sourceOptions" :key="id" :value="id">{{ label }}</option></select><ChevronDown/></label>
          </div>
        </div>
        <div v-if="!snapshot || !data.stories.length" class="empty" aria-live="polite">
          <Database/>
          <template v-if="!snapshot && error"><p>{{ error }}</p><button @click="load">重新读取</button></template>
          <template v-else-if="!snapshot"><p>正在读取热点数据…</p></template>
          <template v-else-if="query"><p>没有匹配的标题或关键词。</p><button @click="clearSearch">清空搜索</button></template>
          <template v-else><p>这个时间范围内暂未收录资讯，页面将自动刷新。</p><button @click="about.showModal()">查看采集状态</button></template>
        </div>
        <template v-else-if="view==='graph'">
          <TopicGraph :dark="dark" @show-news="showNews" :data="data" :selected="selected" :large="large" @select="select" @expand="large=!large"/>
        </template>
        <NewsList v-else-if="view==='list'" :data="data" @explore="show('graph'); select($event)"/>
        <MapView v-else :key="[source,hours,query].join('-')" ref="map" :client="mapClient" :theme="dark?'dark':'light'" :tiles="false"/>
      </div>
      <SidePanel v-if="view==='graph' && data.stories.length && !large" :data="data" :selected="selected" @select="select" @back="back"/>
    </main>
    <dialog ref="about" class="about" aria-labelledby="about-title" @click.self="about.close()">
      <div>
        <header><h2 id="about-title">数据与使用说明</h2><button class="icon" aria-label="关闭说明" @click="about.close()"><X/></button></header>
        <p>图谱反映所选来源的标题提及情况。报道密度受媒体选择、采集范围和延迟影响，不能代表全社会民意或支持率。</p>
        <h3>怎么读这张图</h3>
        <p>拖动球体旋转，滚动鼠标滚轮或双指捏合缩放。点击分类、热词或排行，图谱会聚焦到对应话题。继续点击球上的词可探索下一层，点击详情中的共同出现词可查看同时提到两个词的原文。点击“返回全图”恢复之前的浏览角度。</p>
        <p>大圆代表分类或当前焦点，彩色圆点代表高频关键词，末梢小点是部分相关资讯。彩线表示归类或提及，灰线表示两个词在同一标题中出现，无法据此判断因果。圆点大小随提及数变化。网格辅助判断球体转向，位置和距离不表示地理位置或相关程度。</p>
        <p>标题按规范化标题或链接去重。分类与关键词根据词典、别名和标题分词推断，可能有遗漏或误判。每条资讯只归一个主类，一个词在同一标题中只计一次。词按提及它最多的具体分类着色。图中优先展示各类高频词，未分类内容可在“其他”中查看。</p>
        <h3>样本与热度</h3>
        <p>当前{{windowName(hours)}}共收录 {{digits(snapshot?.total)}} 条，取综合热度最高的 {{digits(snapshot?.items.length)}} 条再按来源、搜索词筛选，当前显示 {{digits(data.stories.length)}} 条。窗口依据收录或最近观测时间，可能包含早前发布的文章。综合热度由来源影响力、增长、跨源传播、时效和持续关注加权得出。</p>
        <p>已显示的资讯来自 {{publisherCount(data.stories)}} 个发布方，观测时间为{{coverage}}。刚启动时历史积累较少，所选时间范围内可能只覆盖部分时段。</p>
        <p>热词排行可切换“提及次数”和“发布方数”。前者统计相关标题，后者按标题记录的发布域名或机构名称去重，减少单站密集发稿的影响。同一网站可能转载多家媒体的内容。</p>
        <p>“新闻报道”包括媒体报道与新闻公报。维基热读按日统计，可从来源菜单单独查看。页面每分钟读取一次快照，顶栏显示快照生成时间。下面列出各来源的最近观测时间。</p>
        <ul class="source-state"><li v-for="s in sources" :key="s.id"><b>{{sourceNames[s.id] || s.name}}</b><span>{{s.collecting?'采集中':sourceStatus[s.status]}} · {{clock(s.observedAt,true)}}</span></li></ul>
        <footer>
          <a href="https://www.gdeltproject.org/" target="_blank" rel="noreferrer">GDELT Project</a>
          <a href="https://www.wikimedia.org/" target="_blank" rel="noreferrer">Wikimedia</a>
          <a href="https://data.gov.hk/sc-data/dataset/hk-isd-gnmis-gnmis" target="_blank" rel="noreferrer">© 香港特区政府新闻处 · DATA.GOV.HK</a>
          <a href="https://www.geonames.org/" target="_blank" rel="noreferrer">地名改编自 GeoNames</a>
          <a href="https://creativecommons.org/licenses/by/4.0/" target="_blank" rel="noreferrer">CC BY 4.0</a>
          <a href="/geo-license.txt" target="_blank">地图许可</a><a href="/THIRD_PARTY.md" target="_blank">第三方许可</a>
        </footer>
      </div>
    </dialog>
  </div>
</template>
