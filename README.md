# 观潮 · 热点知识图谱

**今天哪些话题被反复提起？哪些词经常一起出现？** 观潮把中文新闻标题和百科热读条目放进一张可以旋转的 3D 图谱。点一个词，查看它和其他话题的联系，再打开原文核对。

[快速启动](#快速启动) · [探索话题](#探索话题) · [数据与统计](#数据与统计) · [开发与复用](#开发与复用) · [MIT 许可](LICENSE)

![观潮浅色模式，左侧为可旋转的三维话题球，右侧为热词排行和分类占比](docs/overview.png)

*上图来自一次本机采集的 24 小时新闻快照。每次运行的结果会随时间和可访问的数据源变化。*

## 快速启动

在 macOS、Linux 或 Windows 的 WSL 环境中准备 **JDK 21、Maven 3.8+、Node.js 22.12+（含 npm）、Python 3.10+ 和 Git**。首次构建和采集需要联网。默认使用内嵌 H2 数据库，无需配置数据库服务器或模型密钥。

```sh
git clone https://github.com/zzzzzj222/hotspot-atlas.git
cd hotspot-atlas
./start.sh
```

终端打印启动地址后，打开 **[http://127.0.0.1:5188/](http://127.0.0.1:5188/)**。首次运行会构建 Java 服务和网页，初始化本机数据库，再从公开来源采集。刚启动时数据可能为空，等第一批采集完成后页面会自动更新。

- **换端口**　运行 `./start.sh --port 5190`，按终端显示的地址访问。同一目录同时只启动一个实例。
- **停止**　在启动终端按 `Ctrl+C`。如果进程在后台运行，可在同一目录执行 `./stop.sh`，需要安装 `lsof`。
- **本机数据**　数据库保存在 `.runtime/runtime/`，日志位于 `.runtime/service.log`。关闭程序后数据仍会保留。备份前先停止服务。

> 默认网关只监听本机回环地址，供个人阅读和开发使用。请勿直接把该端口转发到公网。多用户接入请参考[独立服务说明](backend/BACKEND.md)。

## 探索话题

假设你想知道「人工智能」最近更多地和校园、芯片，还是机器人一起出现。

1. 选择时间范围和来源，在右侧热词排行中点 **人工智能**。如果当前榜单里没有这个词，可以按 `/` 搜索，或换一个有数据的词。
2. 在「共同出现的词」中点 **机器人**，右侧只保留同时提及两个词的标题。点标题可访问原文。
3. 直接点球上的 **机器人** 节点，会以它为中心展开新的关系图。用「返回」逐层回看，或点「返回全图」回到最初的视角。

![深色模式下以人工智能为中心，查看机器人、芯片、校园等关联词与支持这些关系的资讯](docs/explore.png)

*这张图使用 14 条演示标题。其中 12 条提及人工智能，4 条同时提及机器人。演示数据仅用于截图，应用默认读取实际采集结果。*

### 操作

| 想做什么 | 操作方式 |
| --- | --- |
| 看球体背面 | 拖动鼠标，或在手机上单指滑动。全图默认约 150 秒转一圈 |
| 看清某个节点 | 鼠标移入图内暂停自转，移开继续。滚轮或双指捏合可缩放至 55%–350% |
| 固定视角 | 拖动、缩放或选择话题后自动停转。用底部的旋转按钮重新开启或暂停 |
| 用键盘浏览 | 聚焦图谱后用方向键旋转，`+`、`-` 缩放，`Home` 复位，`Enter` 选择聚焦的节点 |
| 查看资讯 | 点分类、关键词或资讯小点。手机上点「查看 … 条资讯」跳到详情 |
| 对照热度和地域 | 切换到「热点榜单」查看热度、上升和新收录条目，或在「热点地图」按地点筛选 |

系统开启「减少动态效果」时，全图默认静止，仍可手动开启自动旋转。右上角可切换浅色和深色模式。

## 数据与统计

默认查看近 24 小时的新闻报道。可选 6 小时、24 小时、3 天或 5 天。页面每分钟检查一次快照，采集频率取决于上游来源。顶部的更新时间指快照生成时间，原文可能早于当前时间窗口发布。

| 来源 | 观潮读取的内容 | 默认检查频率 |
| --- | --- | --- |
| [GDELT Project](https://www.gdeltproject.org/) | 中文媒体报道及媒体覆盖情况 | 每 15 分钟 |
| [香港特区政府新闻处 · DATA.GOV.HK](https://data.gov.hk/sc-data/dataset/hk-isd-gnmis-gnmis) | 新闻公报 | 每 15 分钟 |
| [Wikimedia](https://wikimedia.org/) | 中文维基百科热读条目，使用 UTC 自然日榜 | 每小时检查日榜 |

**如何读图**

- **样本**　服务先对时间窗内的全来源热点去重、按综合热度排序，最多取 3,000 条，再按页面选择的来源和搜索词筛选。「新闻报道」默认排除百科条目。
- **提及次数**　同一条标题反复出现一个词，只计一次。切换到「发布方数」可以判断某个词的报道是否集中在少数发布方。
- **分类与连线**　每条资讯归入一个主类。关键词之间的线表示两个词在同一标题中出现。连线不表示因果关系，球面距离也不表示语义相似度。
- **覆盖范围**　排行反映所选样本中的报道和阅读热度，不能据此推断全社会的民意。地图标注的是标题中识别出的地点，可能与事件发生地点不同。

## 开发与复用

Java 服务负责采集、去重、热度计算及存储。Python 网关提供网页和只读接口。浏览器在 Web Worker 中提取关键词，使用 Three.js 的向量与四元数完成球面旋转和透视投影，再通过 Canvas 绘制图谱。图谱本身无需 WebGL。

| 目录或文件 | 用途 |
| --- | --- |
| [backend/service](backend/service/) | Spring Boot 服务、数据源、热度排序、Flyway 迁移 |
| [server/atlas.py](server/atlas.py) | 本机网页入口、只读接口和快照缓存 |
| [src/topics.mjs](src/topics.mjs) | 中文关键词、别名、分类规则和新词提取 |
| [src/analysis.mjs](src/analysis.mjs) | 标题去重、共现统计、发布方计数和标题交集 |
| [src/layout.mjs](src/layout.mjs) · [src/sphere.js](src/sphere.js) · [src/TopicGraph.vue](src/TopicGraph.vue) | 球面布局、绘制、拾取和交互 |
| [vendor/hotspot-geo](vendor/hotspot-geo/) | 可独立复用的地球与地图组件 |

### 读取热点快照

服务运行后，可以直接在本机检查采集情况。

```sh
curl -fsS 'http://127.0.0.1:5188/api/snapshot?hours=24' | python3 -c '
import json, sys
data = json.load(sys.stdin)
print("匹配总量", data["total"], "返回条数", len(data["items"]))
for item in data["items"][:5]:
    print(item["title"])
'
```

本机网关还提供 `/api/hotspots`、`/api/locations` 和 `/api/hotspots/{id}/history`。完整的 Java 服务接口、签名方式与迁移流程见[后端指南](backend/README.md)、[OpenAPI](backend/openapi.yaml) 和[迁移手册](backend/MIGRATION.md)。

### 只复用关键词分析

在仓库根目录用 Node.js 执行下面的例子。它使用两条自写标题，无需启动采集服务。

```sh
node --input-type=module <<'JS'
import { extractTopics } from './src/topics.mjs'
import { summarize, lookup } from './src/analysis.mjs'

const items = [
  { id: '1', title: '人工智能课程走进校园，学生动手组装机器人' },
  { id: '2', title: '人工智能辅助医生识别影像细节' }
]
const graph = summarize(items, extractTopics(items))
const pair = lookup(graph, { type: 'term', name: '人工智能', with: '机器人' })
console.log(pair.stories.map(item => item.title))
JS
```

### 本地开发和测试

保持 `./start.sh` 在默认端口运行，另开终端执行 `npm run dev`，Vite 会把 `/api` 代理到本机网关。若要让默认入口使用修改后的页面，执行 `npm run build` 后刷新浏览器。

```sh
npm ci
npm test
npm run build
python3 -B server/test_atlas.py
mvn -B -ntp -f backend/service/pom.xml test
```

浏览器回归需要安装 Chromium，并等待本机服务采集到足够的新闻。测试覆盖自转与暂停、拖动、缩放、关联词探索、原文链接、移动端和异常恢复。

```sh
npx playwright install chromium
npm run test:browser
```

## 常见问题

**为什么图谱是空的？** 先清空搜索，扩大时间范围，并选择「全部来源」。点右上角的说明按钮查看各来源状态。若快照仍为空，检查网络和 `.runtime/service.log`。

**为什么部分热点没有出现在球面上？** 球面优先展示高频词，并隐藏背面或互相遮挡的标签。可以旋转、缩放、翻页查看热词排行，或直接搜索标题。

**为什么地图没有街道细节？** 观潮默认关闭第三方详细底图，使用内置的简化轮廓。独立启用瓦片的方式和署名要求见[地图组件说明](vendor/hotspot-geo/README.md)。

## 许可与署名

项目代码采用 [MIT License](LICENSE)。复用的[热点服务](backend/LICENSE)和[地图组件](vendor/hotspot-geo/LICENSE)保留原始版权声明。构建后的前端依赖许可汇总在 `dist/THIRD_PARTY.md`。

地名和参考坐标改编自 [GeoNames](https://www.geonames.org/)（[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)），地理轮廓来自 [Natural Earth](https://www.naturalearthdata.com/)。详见[区域数据说明](vendor/hotspot-geo/src/regions.md)。新闻公报署名 © 香港特区政府新闻处。新闻、百科内容及第三方数据各自适用原来源的使用条款，仓库不分发采集数据库。
