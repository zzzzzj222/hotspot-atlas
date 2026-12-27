# hotspot-geo

一个基于 Three.js 的 3D 热点地球，支持国家和中国省级轮廓、城市与区县标记、同省切换、事件定位和可选的 MapLibre 详细地图。可在普通网页或已有框架里嵌入。组件不读取宿主路由、登录状态、主题属性或业务配置。

## 普通网页

将整个 `dist/` 放到站点的 `/geo/`，用 HTTP 服务访问。目录内含示例网页、样式、独立运行时、延迟加载的图层和依赖许可。保留所有文件的相对路径。浏览器里的框架运行时已随组件打包。

```html
<link rel="stylesheet" href="/geo/hotspot-geo.css">
<div id="news-map" style="--geo-height: 760px"></div>
<script type="module">
  import { mountHotspotGeo } from '/geo/hotspot-geo.js'
  const map = mountHotspotGeo(document.querySelector('#news-map'), {
    apiBase: '/api',
    theme: 'auto',
    tiles: false,
    filters: { hours: 72, sort: 'hot' },
    onPlace: place => console.log(place.id),
    onStory: story => console.log(story.id)
  })
  // 单页应用卸载此页面时调用 map.destroy()
</script>
```

同一页可以挂载多个实例。每个实例独占一个空容器。容器宽度低于 760 像素时，上方显示地球，下方显示列表。默认高度由视口决定，可用 `--geo-height` 指定，最小 560 像素。

在全球视图中，按住鼠标左键左右拖动可连续旋转 360°，上下拖动可查看两极。松手保留视角，单击标记可打开当地热点，返回全球时恢复原视角。用 Tab 聚焦地球后，方向键每次转动 15°，Home 键恢复初始视角和自动摆动。暂停动画或开启减少动态效果后仍可手动旋转。触屏可横向拖动，纵向滑动保留页面滚动。无 WebGL 2 时保留静态地球和地点选择。

| 操作 | 作用 |
| --- | --- |
| `await map.refresh()` | 重新读取两个接口。成功返回 true。首次挂载自动加载，可见时每分钟刷新。首次空数据时短暂加快重试 |
| `map.locate('cn-guangzhou')` | 选中已载入的地点，显示广东轮廓和广州热点。ID 未找到返回 false。传空字符串回到全球 |
| `map.showStory(item)` | 显示已有事件，优先定位到所选区域内最详细的地名。地点列表适合一并返回所有父级 |
| `map.setTheme('light')` | 切换为 light、dark 或跟随系统的 auto。宿主切换主题时可直接同步 |
| `map.pause(true)` | 暂停地球自转，传 false 恢复。支持系统减少动态效果和无 WebGL 时的静态回退 |
| `map.destroy()` | 取消请求，移除监听器，释放渲染资源。React 可在 useEffect 清理函数中调用 |

## 接入数据

默认通过同源只读接口查询。可设置路径前缀 `apiBase`。默认查询最近 72 小时。宿主负责鉴权和服务端签名，返回已解包的 JSON。浏览器无需签名密钥或租户参数。

| 路由 | 查询 | 返回 |
| --- | --- | --- |
| GET `/api/locations` | hours、sort、keyword、source、category | 地点数组，每个地点含 count。应按全局筛选统计，包含同省其他地点 |
| GET `/api/hotspots` | 同上，另有 location、page、size | `{ records, total }`。按所选地点及下级过滤后分页，page 从 1 开始 |

地点含唯一字符串 id、name、kind、WGS84 数值 lat 和 lon。上级由 parentId 关联。kind 为 country、region、city 或 district。中国使用 `cn`，国内省级 ID 需匹配 [区域数据](src/regions.md)，例如 `cn-yunnan`。同一热点可以有多个地点，父级 count 需按事件去重。

事件含 id、title 和可选的 locations 地点数组，数组内地点可以省略 count。可提供 source、sourceName、publisher、category、observedAt 和 url。仅展示可用的 HTTP(S) 原文链接。标题地名和坐标用于区域示意，可能与实际发生地点存在偏差。

### 自有接口或静态快照

提供 `client` 即可替换默认网络层。两个方法可返回普通对象或 Promise。可将第二个参数 AbortSignal 传给 fetch。下例使用带有分区索引的内存快照，`snapshot.byPlace[id]` 需包含该地点及下级所有事件。

```js
const client = {
  locations() { return snapshot.places },
  stories({ location, page, size }) {
    const rows = location ? snapshot.byPlace[location] ?? [] : snapshot.stories
    return { records: rows.slice((page - 1) * size, page * size), total: rows.length }
  }
}
const map = mountHotspotGeo(container, { client, tiles: false })
```

## Vue 3 自定义布局

在此包目录执行 `npm ci && npm test && npm run build && npm pack`，需要 Node 22.12+。在新项目安装生成的 tgz。使用完整页面时导入 `hotspot-geo` 和 `hotspot-geo/style.css`。如已有榜单和详情，可使用支持 Vue 单文件组件的构建工具，直接导入 `hotspot-geo/vue` 源码，共用宿主 Vue 3 实例和现有网络层。

```vue
<script setup>
import { toRef } from 'vue'
import { HotspotGlobe, LocationMap, useGeoScene } from 'hotspot-geo/vue'

const props = defineProps({ places: { type: Array, required: true }, dark: Boolean })
const { focus, locate, selectStory, dismissInspector } = useGeoScene({
  places: toRef(props, 'places'),
  dark: toRef(props, 'dark')
})
defineExpose({ selectStory })
</script>

<template>
  <div style="position:relative;height:500px" v-show="!focus">
    <HotspotGlobe :places="places" :focus="focus" :count="places.length" @select="locate" />
  </div>
  <button v-if="focus" type="button" @click="dismissInspector">返回</button>
  <LocationMap v-if="focus" :place="focus" :places="places" @select="locate" />
</template>
```

保持地球挂载以复用同一块画布。近景容器为 `.globe-stage`，默认就地显示，可在宿主布局内设置大小和位置。组合函数还提供 place、detail、focusStory、closeDetail、closePlace。主题和 tiles 传入 Vue ref。可通过 `--geo-ink`、`--geo-muted`、`--geo-accent`、`--geo-surface`、`--geo-line`、`--geo-background` 适配外观。

## 外部资源与署名

地球和简化轮廓内置 [Natural Earth](https://www.naturalearthdata.com/) 数据。默认在定位后加载 [OpenFreeMap](https://openfreemap.org/) 详细底图，浏览器会按视野请求第三方样式、字体和瓦片。保留 OpenFreeMap、[OpenMapTiles](https://openmaptiles.org/) 和 [OpenStreetMap](https://www.openstreetmap.org/copyright) 署名。设置 `tiles: false` 后仅使用本地图层和接入方的数据。

随附服务的地名和坐标改编自 [GeoNames](https://www.geonames.org/)（[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)）。展示数据时保留 [GDELT Project](https://www.gdeltproject.org/)、Wikimedia 和 [© 香港特区政府新闻处 · DATA.GOV.HK](https://data.gov.hk/sc-data/dataset/hk-isd-gnmis-gnmis) 等对应来源。自接数据应同步调整来源说明并核对使用范围。代码许可见 LICENSE，构建时生成 dist/THIRD_PARTY.md。
