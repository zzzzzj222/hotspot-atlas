<script setup>
import { ref, computed, watch, nextTick } from 'vue'
import { ChartPie, ArrowUpRight, ArrowLeft, X, Flame, ChevronRight, ChevronLeft, ChevronDown } from 'lucide-vue-next'
import { groups, publisherCount } from './analysis.mjs'
import { digits, clock, originalUrl, publisher } from './format.js'
const props = defineProps({ data: Object, selected: Object })
const emit = defineEmits(['select', 'back', 'info'])
const panel = ref(null)
const page = ref(0), count = ref(12)
const metric = ref('mentions')
const value = item => metric.value === 'publishers' ? item.publishers : item.stories.length
const sorted = computed(() => metric.value === 'mentions' ? props.data.terms :
  [...props.data.terms].sort((a,b) => b.publishers - a.publishers))
const ranked = computed(() => sorted.value.slice(page.value * 10, (page.value + 1) * 10))
watch(metric, () => { page.value = 0 })
const categories = computed(() => [...props.data.categories].sort((a,b) => Number(a.name === '其他') - Number(b.name === '其他')))
const matches = computed(() => {
  const counts = new Map()
  const s = props.selected
  if (!s) return []
  for (const row of s.stories) for (const word of row.terms) {
    if (s.type === 'term' && [s.name,s.with].includes(word)) continue
    counts.set(word, (counts.get(word)||0) + 1)
  }
  return [...counts].sort((a,b) => b[1]-a[1]).slice(0, 8)
})
function follow(name) {
  const s = props.selected
  emit('select', s.type === 'term' && !s.with ? {type:'term',name:s.name, with:name} : {type:'term',name})
}
watch(() => props.data, (data, old) => {
  if (data.terms[0]?.name !== old?.terms[0]?.name || !ranked.value.length) page.value = 0
})
watch(() => [props.selected?.name, props.selected?.with, props.selected?.type].join('/'), () => {
  count.value = 12
  nextTick(() => { if (panel.value) panel.value.scrollTop = 0 })
})
</script>

<template>
  <aside ref="panel" class="side" :class="{inspecting:selected}" :aria-label="selected ? '关联资讯' : '热词和分类排行'">
    <template v-if="!selected">
      <section class="ranking">
        <div class="side-title">
          <h2><Flame class="flame" aria-hidden="true"/>热词排行</h2>
          <label class="metric"><select v-model="metric" aria-label="热词排行依据"><option value="mentions">提及次数</option><option value="publishers">发布方数</option></select><ChevronDown/></label>
        </div>
        <ol v-if="ranked.length" class="leaders">
          <li v-for="(item,i) in ranked" :key="item.name">
            <button @click="emit('select', {type:'term',name:item.name})" :title="item.name+' · '+item.category">
              <b :class="'num no'+(page*10+i+1)">{{ String(page*10+i+1).padStart(2,'0') }}</b>
              <span class="word">{{ item.name }}</span>
              <span class="bar"><i :style="{background:groups[item.category],width:Math.max(3,100*value(item)/Math.max(1,value(sorted[0])))+'%'}"></i></span>
              <span class="times">{{ value(item) }}</span>
            </button>
          </li>
        </ol>
        <p v-else class="muted">当前标题中暂无可识别的关键词。</p>
        <div v-if="data.terms.length>10" class="rank-pages">
          <span>第 {{ page*10+1 }}–{{ page*10+ranked.length }} 位</span>
          <button :disabled="page===0" aria-label="上一组热词" @click="page--"><ChevronLeft/></button>
          <button :disabled="(page+1)*10>=data.terms.length" aria-label="下一组热词" @click="page++"><ChevronRight/></button>
        </div>
      </section>
      <section class="distribution">
        <div class="side-title"><h2><ChartPie aria-hidden="true"/>分类分布</h2><span>资讯占比</span></div>
        <div class="stack">
          <button v-for="c in categories" :key="c.name" :style="{flex:c.stories.length,background:groups[c.name]}"
            :aria-label="c.name+'，'+c.stories.length+' 条'" :title="c.name+' · '+c.stories.length+' 条'" @click="emit('select',{type:'category',name:c.name})"/>
        </div>
        <div class="cat-list">
          <button v-for="c in categories" :key="c.name" @click="emit('select',{type:'category',name:c.name})">
            <i class="dot" :style="{background:groups[c.name]}"></i>{{ c.name }}
            <span>{{ (100*c.stories.length/data.stories.length).toFixed(1) }}%</span>
          </button>
        </div>
      </section>
    </template>
    <template v-else>
      <div class="detail-head">
        <button class="back" @click="emit('back')"><ArrowLeft/>返回</button>
        <button class="icon" aria-label="关闭详情" @click="emit('select',null)"><X/></button>
      </div>
      <div class="detail-content">
        <h2 class="subject"><i class="dot" :style="{background:groups[selected.category]}"></i>{{ selected.type === 'story' ? '资讯详情' : selected.name }}<template v-if="selected.with"> × {{ selected.with }}</template></h2>
        <p class="meta">{{ selected.category }} · {{ digits(selected.stories.length) }} 条{{ selected.with ? '共同提及的' : '相关' }}资讯<template v-if="selected.type!=='story'"> · {{publisherCount(selected.stories)}} 个发布方</template></p>
        <div v-if="matches.length" class="match">
          <h3>{{ selected.type==='term' && !selected.with ? '共同出现的词' : '相关关键词' }}</h3>
          <div class="picks">
            <button v-for="[word,numHits] in matches" :key="word" @click="follow(word)">{{ word }}<span v-if="selected.type!=='story'">{{ numHits }}</span></button>
          </div>
        </div>
        <h3>{{ selected.type === 'story' ? '原始标题' : '相关资讯' }}</h3>
        <ul class="evidence">
          <li v-for="row in selected.stories.slice(0,count)" :key="row.id">
            <a :href="originalUrl(row)||undefined" target="_blank" rel="noopener noreferrer"><span>{{ row.title }}</span><ArrowUpRight/></a>
            <span>{{ publisher(row) }} · {{ clock(row.observedAt,true) }} 收录</span>
          </li>
        </ul>
        <button v-if="count<selected.stories.length" class="more" @click="count+=12">加载更多资讯</button>
      </div>
    </template>
  </aside>
</template>
