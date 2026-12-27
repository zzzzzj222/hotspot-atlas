<template>
  <section class="explorer" :data-theme="dark ? 'dark' : 'light'" aria-label="热点地图">
    <header class="toolbar">
      <h1>
        <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="10"/><ellipse cx="12" cy="12" rx="4" ry="10"/><path d="M2 12h20M4 6.5Q12 10 20 6.5M4 17.5Q12 14 20 17.5"/></svg>
        热点地图
      </h1>
      <select aria-label="选择热点地点" :value="focus?.id || ''" @change="locate($event.target.value)">
        <option value="">全球 · {{ places.length }} 个地点</option>
        <option v-if="focus && !places.some(p => p.id === focus.id)" :value="focus.id">{{ focus.name }}</option>
        <option v-for="p in places" :key="p.id" :value="p.id">{{ p.name }} · {{ p.count }} 条</option>
      </select>
      <div class="tools">
        <button type="button" :aria-label="paused ? '继续旋转' : '暂停旋转'" :title="paused ? '继续旋转' : '暂停旋转'" @click="pause(!paused)">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path :d="paused ? 'M6 4l13 8-13 8Z' : 'M8 5v14M16 5v14'"/></svg>
        </button>
        <button type="button" :aria-label="dark ? '切换浅色' : '切换深色'" :title="dark ? '切换浅色' : '切换深色'" @click="setTheme(dark ? 'light' : 'dark')">
          <svg v-if="dark" viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="4"/><path d="M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5"/></svg>
          <svg v-else viewBox="0 0 24 24" aria-hidden="true"><path d="M20.8 14.1A9 9 0 0 1 9.9 3.2a9 9 0 1 0 10.9 10.9Z"/></svg>
        </button>
        <button type="button" aria-label="刷新热点" title="刷新热点" :disabled="busy" @click="refresh">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20 10a8 8 0 1 0-1 7M20 4v6h-6"/></svg>
        </button>
      </div>
    </header>

    <div class="workspace">
      <div class="sky">
        <div class="home">
          <HotspotGlobe :places="places" :focus="focus" :count="places.length" :paused="paused" @select="choose"/>
        </div>
        <div v-if="!focus" class="overview">
          <strong>{{ places.length.toLocaleString() }}</strong> 个热点地点
          <span>{{ places.length ? '选择地点，查看当地热点' : '等待识别热点地点' }}</span>
        </div>
      </div>
      <div ref="panel" class="panel">
        <nav v-if="detail || place" aria-label="热点导航">
          <button type="button" class="back" @click="dismissInspector">← {{ detail ? '返回列表' : '返回全球' }}</button>
          <button v-for="p in ancestors" :key="p.id" type="button" @click="choose(p)">{{ p.name }}</button>
        </nav>
        <div v-if="detail" class="detail">
          <h2>{{ detail.title }}</h2>
          <p>{{ metadata(detail) }}</p>
          <p v-if="detail.publisher && detail.publisher !== detail.sourceName">{{ detail.publisher }}</p>
          <a v-if="originalUrl(detail)" :href="originalUrl(detail)" target="_blank" rel="noopener noreferrer">查看原文 ↗</a>
          <div v-if="detail.locations?.length" class="related">
            <button v-for="p in detail.locations" :key="p.id" type="button" :aria-pressed="p.id===focus?.id" @click="focusStory(p)">{{ p.name }}</button>
          </div>
          <p v-else>标题中未识别到明确地点。</p>
        </div>
        <h2 v-else aria-live="polite">{{ place ? place.name + '热点' : '全部热点' }} <small v-if="page">{{ page.total.toLocaleString() }} 条</small></h2>
        <LocationMap v-if="focus" :place="focus" :places="places" @select="choose"/>
        <p v-if="focus" class="note">根据标题中的地名标注大致区域。</p>
        <button v-if="detail && focus" type="button" class="local" @click="choose(focus)">查看{{ focus.name }}热点 →</button>
        <p v-if="error" role="alert">{{ error }} <button type="button" @click="refresh">重试</button></p>
        <template v-if="!detail">
          <p v-if="!page && busy" role="status">正在读取热点…</p>
          <p v-else-if="page && !page.records.length" role="status">{{ places.length || place ? '当前范围暂无热点。' : '暂无热点，稍后会自动刷新。' }}</p>
          <ol v-if="page" :aria-busy="busy">
            <li v-for="(story,i) in page.records" :key="story.id">
              <button type="button" class="story-row" @click="showStory(story)">
                <span class="rank">{{ String((number-1)*size+i+1).padStart(2,'0') }}</span>
                <span>{{ story.title }}<small>{{ metadata(story) }}</small></span>
              </button>
            </li>
          </ol>
          <div v-if="pages>1" class="pager">
            <button type="button" :disabled="number===1" @click="turn(number-1)">上一页</button>
            <span>{{ number }} / {{ pages }}</span>
            <button type="button" :disabled="number===pages" @click="turn(number+1)">下一页</button>
          </div>
        </template>
      </div>
    </div>
    <footer>
      <a href="https://www.gdeltproject.org/" target="_blank" rel="noopener noreferrer">GDELT Project</a>
      <a href="https://www.wikimedia.org/" target="_blank" rel="noopener noreferrer">Wikimedia</a>
      <a href="https://data.gov.hk/sc-data/dataset/hk-isd-gnmis-gnmis" target="_blank" rel="noopener noreferrer">© 香港特区政府新闻处 · DATA.GOV.HK</a>
      <span>地名改编自 <a href="https://www.geonames.org/" target="_blank" rel="noopener noreferrer">GeoNames</a>
        <a href="https://creativecommons.org/licenses/by/4.0/" target="_blank" rel="noopener noreferrer">CC BY 4.0</a></span>
      <a href="https://www.naturalearthdata.com/" target="_blank" rel="noopener noreferrer">Natural Earth</a>
    </footer>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, toRef, watch } from 'vue'
import { HotspotGlobe, LocationMap, useGeoScene, lineage } from './vue.js'
import { readPage, readPlaces, readStory, originalUrl } from './client.js'

const props = defineProps({
  client: { type: Object, required: true },
  tiles: { type: Boolean, default: true },
  filters: Object,
  theme: { type: String, default: 'auto' }
})
const emit = defineEmits(['place', 'story'])
const system = matchMedia('(prefers-color-scheme: dark)')
const night = ref(system.matches)
const syncTheme = () => { night.value = system.matches }
const theme = ref(props.theme)
const dark = computed(() => theme.value === 'auto' ? night.value : theme.value === 'dark')
function setTheme(value) {
  if (!['light', 'dark', 'auto'].includes(value)) throw new TypeError('未知主题')
  theme.value = value
}
const paused = ref(false)
const pause = value => { paused.value = !!value }
const places = shallowRef([])
const { place, detail, focus, locate: selectPlace, selectStory, focusStory, closePlace, closeDetail, dismissInspector } =
  useGeoScene({ places, dark, tiles: toRef(props, 'tiles') })
const ancestors = computed(() => lineage(focus.value, places.value).slice(0, -1))
const panel = ref(null)
const page = shallowRef(null)
const number = ref(1)
const size = 12
const pages = computed(() => Math.ceil((page.value?.total || 0) / size))
const busy = ref(false)
const error = ref('')
const clock = new Intl.DateTimeFormat('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
function metadata(story) {
  const at = Date.parse(story.observedAt)
  return [story.sourceName || story.source, story.category, Number.isFinite(at) ? clock.format(at) : ''].filter(Boolean).join(' · ')
}
function choose(p) {
  selectPlace(p)
  emit('place', p)
}
function locate(id) {
  if (!id) {
    closeDetail()
    closePlace()
    return true
  }
  const p = places.value.find(p => p.id === id)
  if (p) choose(p)
  return !!p
}
function showStory(story) {
  selectStory(readStory(story))
  emit('story', story)
  return true
}

let request, timer
let attempts = 0
const refresh = () => load(true)
async function load(reloadPlaces) {
  clearTimeout(timer)
  request?.abort()
  request = new AbortController()
  const { signal } = request
  const filters = { hours: 72, sort: 'hot', ...props.filters }
  busy.value = true
  error.value = ''
  try {
    const [locations, result] = await Promise.all([
      reloadPlaces || !places.value.length ? props.client.locations(filters, signal) : places.value,
      props.client.stories({ ...filters, location: place.value?.id, page: number.value, size }, signal)
    ])
    if (signal.aborted) return false
    const next = readPage(result)
    places.value = readPlaces(locations)
    page.value = next
    if (number.value > Math.max(1, pages.value)) {
      turn(Math.max(1, pages.value))
      return false
    }
    return true
  } catch {
    if (!signal.aborted) error.value = '热点读取失败，请检查数据服务。'
    return false
  } finally {
    if (!signal.aborted) {
      busy.value = false
      const cold = !error.value && !places.value.length && !page.value?.total && attempts++ < 12
      timer = setTimeout(() => { if (!document.hidden) refresh() }, cold ? 5000 : 60000)
    }
  }
}
function turn(n) {
  number.value = n
  page.value = null
  panel.value?.scrollTo({ top: 0 })
  load(false)
}
watch(() => place.value?.id, () => turn(1))
watch(detail, () => panel.value?.scrollTo({ top: 0 }))
function resume() {
  if (!document.hidden && !busy.value) refresh()
}
onMounted(() => {
  system.addEventListener('change', syncTheme)
  document.addEventListener('visibilitychange', resume)
  refresh()
})
onBeforeUnmount(() => {
  clearTimeout(timer)
  request?.abort()
  system.removeEventListener('change', syncTheme)
  document.removeEventListener('visibilitychange', resume)
})
defineExpose({ refresh, locate, showStory, setTheme, pause })
</script>

<style scoped src="./explorer.css"></style>
