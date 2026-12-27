---
name: "观潮"
description: "从热点分类和关键词追溯到资讯原题的中文图谱。"
colors:
  blue: "#275de1"
  soft: "#e8efff"
  ink: "#172641"
  text: "#334359"
  muted: "#62728a"
  faint: "#728198"
  ground: "#f6f9fe"
  paper: "#fff"
  tint: "#f3f6fb"
  line: "#e2e8f1"
  grid: "#dbe5f3"
  link: "#829ac1"
  graphtext: "#24344d"
  blue-night: "#89b2ff"
  soft-night: "#19315a"
  ink-night: "#edf3ff"
  text-night: "#d0def1"
  muted-night: "#a5b6cf"
  faint-night: "#9aaccc"
  ground-night: "#0a1427"
  paper-night: "#111f36"
  tint-night: "#192a44"
  line-night: "#283c58"
  grid-night: "#20334d"
  link-night: "#7d99c5"
  graphtext-night: "#edf4ff"
  social: "#3478ed"
  social-hub: "#2966d5"
  finance: "#ec8831"
  finance-hub: "#bd5709"
  tech: "#8753df"
  tech-hub: "#7943cf"
  world: "#0ba6a3"
  world-hub: "#007d78"
  culture: "#e45e92"
  culture-hub: "#c63670"
  ecology: "#4ca75d"
  ecology-hub: "#238144"
  other: "#8292aa"
  other-hub: "#596f8d"
  rank-1: "#bd322c"
  rank-1-night: "#ff7471"
  rank-2: "#bb480c"
  rank-2-night: "#ffa266"
  rank-3: "#985e00"
  rank-3-night: "#ffd25d"
typography:
  headline:
    fontFamily: "-apple-system,BlinkMacSystemFont,\"PingFang SC\",\"Microsoft YaHei\",\"Noto Sans CJK SC\",sans-serif"
    fontSize: "25px"
    fontWeight: 680
    lineHeight: 1.35
    letterSpacing: "0.005em"
  title:
    fontFamily: "-apple-system,BlinkMacSystemFont,\"PingFang SC\",\"Microsoft YaHei\",\"Noto Sans CJK SC\",sans-serif"
    fontSize: "18px"
    fontWeight: 680
    lineHeight: 1.45
  body:
    fontFamily: "-apple-system,BlinkMacSystemFont,\"PingFang SC\",\"Microsoft YaHei\",\"Noto Sans CJK SC\",sans-serif"
    fontSize: "15px"
    fontWeight: 540
    lineHeight: 1.65
  word:
    fontFamily: "-apple-system,BlinkMacSystemFont,\"PingFang SC\",\"Microsoft YaHei\",\"Noto Sans CJK SC\",sans-serif"
    fontSize: "15px"
    fontWeight: 550
  count:
    fontFamily: "-apple-system,BlinkMacSystemFont,\"PingFang SC\",\"Microsoft YaHei\",\"Noto Sans CJK SC\",sans-serif"
    fontSize: "14px"
    fontWeight: 580
  label:
    fontFamily: "-apple-system,BlinkMacSystemFont,\"PingFang SC\",\"Microsoft YaHei\",\"Noto Sans CJK SC\",sans-serif"
    fontSize: "13px"
    fontWeight: 400
    lineHeight: 1.65
rounded:
  bar: "3px"
  query: "5px"
  button: "7px"
  filter: "8px"
  search: "9px"
  tools: "10px"
  list: "14px"
  panel: "16px"
spacing:
  s4: "4px"
  s6: "6px"
  s7: "7px"
  s8: "8px"
  s9: "9px"
  s10: "10px"
  s12: "12px"
  s14: "14px"
  s16: "16px"
  s18: "18px"
  s20: "20px"
  s24: "24px"
components:
  button-icon:
    textColor: "{colors.text}"
    rounded: "{rounded.button}"
    size: "34px"
  button-back:
    textColor: "{colors.blue}"
  nav:
    backgroundColor: "{colors.paper}"
    textColor: "{colors.text}"
    height: "70px"
  search:
    backgroundColor: "{colors.tint}"
    textColor: "{colors.ink}"
    height: "38px"
    rounded: "{rounded.search}"
    padding: "0 10px 0 13px"
  filter:
    backgroundColor: "{colors.paper}"
    textColor: "{colors.text}"
    height: "39px"
    rounded: "{rounded.filter}"
    padding: "0 35px 0 37px"
  related:
    backgroundColor: "{colors.tint}"
    textColor: "{colors.text}"
    rounded: "{rounded.button}"
    padding: "7px 10px"
  rank:
    textColor: "{colors.text}"
    typography: "{typography.word}"
    rounded: "{rounded.button}"
    padding: "0 9px"
  panel:
    backgroundColor: "{colors.paper}"
    textColor: "{colors.ink}"
    rounded: "{rounded.panel}"
  term:
    textColor: "{colors.graphtext}"
---

# Design System: 观潮

## Overview

**Creative North Star: "热点关系图"**

观潮把同一批资讯画成关系图，也排成能逐行比较的榜单。浅色点阵托住节点，侧栏用纯色底承载文字和数字。读者从圆点移到排行时，可以沿着相同的颜色认出分类。

界面沿用热点地图的日夜两套配色。导航、筛选和返回操作位置稳定，选中话题后，原有侧栏让位给关联词和原文标题。

**Key Characteristics:**

- 分类、关键词和资讯分别使用大圆、带标签的圆点和末梢小点。
- 操作使用蓝色，分类由颜色、名称和图标共同标识。
- 排行数字右对齐，原始标题可以换行。

## Colors

深蓝文字和冷灰底色让细线、数字和分类圆点各自清晰。

### Primary

操作蓝用于当前视图、返回、链接悬停和焦点轮廓。选中底色用于搜索条件和关联词悬停。浅色为首次访问的默认主题，深色对应值使用 `-night` 后缀。

### Secondary

社会民生用蓝，财经商业用橙，科技数码用紫，国际动态用青，文体娱乐用粉，生态环境用绿，其他用灰蓝。分类大圆使用各分类专属的深色调（`-hub`），由 `--hub-ink` 指定，圆内使用白色图标和文字。

**The Category Rule.** 同一分类的关键词、排行条和占比条使用相同的基色，切换主题时保持一致。

### Tertiary

排行前三名依次用红、橙、赭色，深色主题另有对应亮色。其余名次沿用说明文字色。序号表示名次，旁边的横条表示分类和数量。

### Neutral

画布承载点阵，面板承载导航和列表，浅衬底用于输入框、悬停行和未填满的排行条。主标题、正文、说明文字逐级减弱。灰蓝实线连接同一标题中的词，跨分类提及使用虚线。

## Typography

中文沿用系统无衬线字体栈，按平台回退到苹方、微软雅黑或 Noto Sans CJK SC。排行序号使用斜体，数字优先使用 ui-rounded，回退到系统无衬线字体。

- 页面标题从桌面的 25px 缩至平板的 23px、手机的 20px，分区标题从 18px 缩至 17px。
- 详情标题链接使用 15px，行高 1.65。标题下的来源和时间使用 12px。
- 关键词标签随节点变化（12–16px），在文字下方先画一层画布色描边（5px），避免细线穿过笔画。

**The Alignment Rule.** 名次和计数使用等宽数字，计数列靠右，词名只占中间的可用宽度。

## Layout

桌面顶栏高 70px，两侧留白随窗口调整（`clamp(22px,2.45vw,48px)`）。工作区占满剩余视口，最小高度为 622px。图谱填充剩余宽度，右栏宽度为 `clamp(328px,25.4vw,410px)`，栏内独立滚动。榜单页内容居中，最大宽度为 1230px。

- 宽度至少 901px、高度不超过 805px 时，顶栏缩至 62px，压缩榜单段间距。
- 宽度不超过 1130px 时，右栏缩至 310px，更新状态保留圆点和刷新图标。
- 宽度不超过 900px 时，图谱在上，排行与分类在下方并排。点选话题后保持图谱可见，点“查看 … 条资讯”滚动到详情。
- 宽度不超过 760px 时，顶栏拆成品牌操作行（58px）和导航行（45px）。搜索按需展开，排行和分类纵向排列。
- 宽度不超过 590px 时，标题与样本量同行，筛选另起一行，缩放工具隐藏百分比。宽度不超过 385px 时，左右留白缩至 12px。

## Elevation & Depth

筛选器、工具条、侧栏与列表共享低对比度阴影。浅色主题叠加两层柔和投影，深色主题使用单层投影。详情在同一面板内替换排行，说明对话框用半透明遮罩与工作区隔开。

**The Panel Rule.** 阴影标出画布上的独立面板，同一面板内用细线和间距分组。

## Shapes

图谱用圆点、外环和二次曲线表达关系。点阵间距为 20px。按钮和筛选器使用小圆角（7–8px），搜索框和缩放工具条略大（9–10px）。列表与地图容器用 14px 圆角，侧栏和对话框用 16px 圆角。横向分隔线为 1px。

## Components

### 视图导航与按钮

导航用线形图标和文字，当前页加粗并显示 3px 底线。图标按钮悬停时铺浅衬底，禁用时不透明度降至 43%。普通控件用 2px 操作蓝轮廓标明键盘焦点，轮廓向外偏移 2px。

### 搜索与筛选

搜索框聚焦时整个容器出现蓝色轮廓。桌面可用 `/`、`⌘K` 或 `Ctrl+K` 聚焦。时间与来源筛选使用原生选择框，左侧标示类型，右侧显示展开箭头。关联词按钮允许换行，次数用较浅的文字。

### 图谱

分类圆内有图标和名称，词名在圆下居中。随球体旋转，背面的节点逐渐淡出，正面的标签优先显示。悬停时显示名称和资讯条数。选中后话题转到正面，周围展开与之关联的关键词和资讯。分类和关键词可通过 Enter 或空格选中，键盘焦点以分类色外环标记。全图默认约 150 秒转一圈，鼠标悬停或键盘聚焦时暂时停转。拖动、缩放和选择节点后可手动恢复自转。系统要求减少动态效果时默认静止并直接切换到选中的话题。

### 排行与详情

每页最多列出十个词，可按提及次数或发布方数排序。条长以当前指标的最高值为基准。详情顶端保留返回和关闭，相关标题逐条列出来源和收录时间，每次增加十二条。

## Do's and Don'ts

### Do

- Do 让当前导航同时呈现蓝色文字和底线，键盘焦点另加轮廓。
- Do 让用户从词名和圆点都能打开相应的资讯。
- Do 在统计说明中写明样本范围和提及口径。

### Don't

- Don't 只用颜色区分类别，省去名称或图例。
- Don't 把同现线画成带方向的因果箭头。
- Don't 让排行里的单行省略影响详情中的原始标题。
