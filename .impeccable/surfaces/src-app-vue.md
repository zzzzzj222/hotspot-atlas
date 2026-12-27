---
version: 1
slug: "src-app-vue"
primary_target: "src/App.vue"
related_targets: ["src/TopicGraph.vue","src/style.css"]
---

热点中心下的知识图谱 · Operate

## Direction contract

THESIS — 延展热点地图的双栏浏览体验。把分类、关键词和资讯放在可旋转的三维球面上，排名和资讯与它联动。
OWN-WORLD — 延续原热点模块的日夜双主题、蓝色操作、细分隔线和系统中文字体，用六种分类色连起大小不同的圆点。为白天在电脑和手机上浏览新闻的读者，首访使用明亮底色。
STORY — 读者先看分类和本期高频词，点击一个点，沿着高亮的线追踪一起出现的词，查看支持该关联的标题并打开原文。能筛选时间、搜索、切换榜单和原有地图。
FIRST VIEWPORT — 顶栏保留品牌、视图、搜索和主题。桌面大图占据左侧约四分之三，左上给出时间范围和样本量，底边放图例和缩放。右边白底栏放话题排行与分类占比，选中节点后原位显示证据。手机先给出可缩放的图，接续列表。
FORM — seed: none (local extension) 按 Impeccable new-work.md 第 3 节 Extend an existing surface，沿用 hotspot-geo 的图与列表工作区。点选后把话题转到正面，按关联标题展开局部图谱。再次点击球上的词可继续探索，返回全图时恢复原视角。按系统设置减少切换动效。
