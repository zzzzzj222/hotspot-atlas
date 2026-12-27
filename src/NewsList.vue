<script setup>
import { ref, computed, watch } from 'vue'
import { ArrowUpRight, Network, ArrowLeft, ArrowRight } from 'lucide-vue-next'
import { groups } from './analysis.mjs'
import { digits, clock, originalUrl, publisher } from './format.js'
const props = defineProps({ data: Object })
const emit = defineEmits(['explore'])
const mode = ref('hot'), page = ref(0), category = ref('')
const rows = computed(() => {
  let list = (category.value ? props.data.byCategory.get(category.value)?.stories : props.data.stories) || []
  if (mode.value==='rising') list = list.filter(row => row.delta>0).sort((a,b) => (b.heat?.growth || 0)-(a.heat?.growth || 0))
  if (mode.value==='latest') list = [...list].sort((a,b) => b.observedAt.localeCompare(a.observedAt))
  return list
})
watch([mode,category], () => { page.value = 0 })
watch(() => props.data, () => {
  if (!props.data.byCategory.has(category.value)) category.value = ''
  if (page.value*20 >= rows.value.length) page.value = 0
})
function turn(by) {
  page.value += by
  window.scrollTo(0,0)
}
</script>

<template>
  <div class="news">
    <div class="news-options">
      <div class="modes">
        <button v-for="[id,name] in [['hot','综合热度'],['rising','正在升温'],['latest','最新收录']]" :key="id" :aria-pressed="mode===id" @click="mode=id">{{ name }}</button>
      </div>
      <select v-model="category" aria-label="筛选分类"><option value="">全部分类</option><option v-for="g in data.categories" :key="g.name">{{g.name}}</option></select>
    </div>
    <div v-if="!rows.length" class="empty">暂无符合条件的资讯，请切换分类或排序。</div>
    <ol class="news-rows">
      <li v-for="(row,i) in rows.slice(page*20,page*20+20)" :key="row.id">
        <b class="num" :class="'no'+(page*20+i+1)">{{ String(page*20+i+1).padStart(2,'0') }}</b>
        <div class="news-focus">
          <a :href="originalUrl(row)||undefined" target="_blank" rel="noopener noreferrer">{{ row.title }} <ArrowUpRight/></a>
          <p><i class="dot" :style="{background:groups[row.category]}"></i>{{ row.category }} · {{ publisher(row) }} · {{ clock(row.observedAt,true) }} 收录</p>
        </div>
        <div class="score">{{ mode==='rising' ? '+' + digits(row.delta) : row.heat?.score ?? '—' }}<small>{{ mode==='rising' ? ({views:'浏览增量',coverage:'新增媒体',rank:'提升名次'}[row.metric] || '增量') : '综合热度' }}</small></div>
        <button class="open-graph" aria-label="在图谱中查看" @click="emit('explore', {type:'story',name:row.id})"><Network/><span>图谱</span></button>
      </li>
    </ol>
    <div v-if="rows.length>20" class="pager">
      <button :disabled="page<1" @click="turn(-1)"><ArrowLeft/>上一页</button>
      {{ page+1 }} / {{ Math.ceil(rows.length/20) }}
      <button :disabled="page+1>=Math.ceil(rows.length/20)" @click="turn(1)">下一页<ArrowRight/></button>
    </div>
  </div>
</template>
