// 标签以标题为证据。左侧是展示词，等号右侧是允许归并的写法。
// 第一组为议题，第二组为相关组织、地点或较宽泛的领域。后者对分类影响较小。
const domains = {
  社会民生: [
    `就业=求职=招聘=岗位=找工作=打工人 失业 工资=年终奖=薪资=薪酬=月薪=欠薪 加班=996 裁员 劳动权益=劳动合同=劳动仲裁 退休 养老=养老金=老龄化 社保=社会保险 医保=医疗保险=健保
     住房=保障房=公租房=安居房 公积金 租房=房租=租金 生育=生育率=育儿=托育=出生率 婚姻=结婚=离婚=彩礼 人口 儿童=未成年人=孩子=幼儿=少儿 妇女 残障=残疾 扶贫=减贫 救助=救济 救灾=灾区 慈善=公益=助学=救济金 职场安全=职安=职场霸凌 公共安全=人身安全=生产安全
     高考 中考 考研 公务员=公考 教育=入学=升学=教学=学费 高校=大学=学院 校园=学校=学生=中小学=小学=中学 幼儿园 教师=老师=教职工 毕业 留学 职业教育=职教
     医疗=就医=看病=医护 医院 医生=医师=医务人员 护士 药品=药物=新药=用药=药房 中医=中药 疫苗 疫情=传染病 流感 新冠 癌症=肿瘤 血压=高血压 心血管=心脏病 中风 失智症=痴呆症 呼吸道=鼻炎=气喘 肾脏 献血=捐血=血库 心理健康=抑郁症=心理咨询 健康=养生=卫健委=疾控
     食品安全=食安=食品中毒=食物中毒 交通事故=车祸=撞车=追尾 交通拥堵=堵车=塞车=车潮 春运 高铁 地铁=轨道交通=捷运 铁路=火车=列车=12306 台铁=台湾铁路 脱轨 公交=巴士=公交车 网约车=打车 公路=高速路=国道 航班 机场 民航 公共交通
     诈骗=诈欺=电诈=反诈=被骗 维权=投诉=退费 消费者权益=消费者保护 盗窃=失窃=偷窃 绑架 拐卖 偷拍 消防 火灾=起火=失火=火警=大火 踩踏 事故 救援=搜救=急救=抢救=获救 案件=命案=刑案 法院=法官 判决=判刑=缓刑
     供暖=供热=取暖=暖气 停电 停水 防洪=滞洪池 供水 环卫 物业 农业=农民=农田=农产品=粮食=养猪=农作物 乡村振兴=农村
     选举=当选=选民=选区=拉票=贿选=选务 罢免 投票 民调 公共服务=市政 政府工作报告`,
    `警方=警察=公安=民警=刑拘=警车 司法=检察院=检察官=刑事 法律=法治=立法 社区=社区服务 交通 出行 民生 两会 人大代表 政协 党代会 全会=中央全会 立法院 议员 议长 市长 执政 国内政治=政治局 国民党 民进党 民众党`
  ],
  财经商业: [
    `股市=新股=持股=持仓=增持=股票=股价=大盘=股民 A股=上证指数=沪深两市 美股=纳斯达克=纳指 港股=恒生指数 台股 股东 分红 退市 停牌 IPO=首次公开募股=招股书 证券=证监会=券商 ETF 基金=公募=私募 REITs 债券=国债=债市=转债 期货 理财 存款 保险 贷款=信贷 房贷 银行=商业银行 降息 加息 利率=利息 汇率=外汇
     通胀=通货膨胀 物价=CPI 货币政策 存款准备金=降准 比特币=Bitcoin 加密货币=虚拟货币 黄金=金价=足金 白银=银价 油价 原油=石油 天然气
     房地产=房产=楼市=房市=房企=地产=商品房 房价 二手房 购房=买房 公积金贷款
     GDP=国内生产总值 经济增长=经济增速=经济复苏 工业利润=工业企业利润 关税 外贸=进出口=出口=进口 个税=个人所得税 税收=税务=减税=财税 财政=国债发行 补贴
     财报=营收=净利润=业绩=年报=盈利 破产 收购=并购 融资 资金流向=南向资金=北向资金 风险投资=创投 电商=网购 零售 消费=消费品=消费者 以旧换新 外卖=外送员 快递=物流 供应链 跨境电商 进博会`,
    `美联储 央行=人民银行 人民币 国际货币基金组织=IMF 资本市场 经济 金融 投资 创业=创始人 制造业=中国制造=研发制造 工业 商贸 能源 旅游=文旅=景区=旅客 汽车=车企=车市=汽车召回=油车 丰田=Toyota 宝马 本田=Honda 销量 特斯拉=Tesla 比亚迪 蔚来 小米汽车 拼多多 京东 淘宝 阿里巴巴 娃哈哈 茅台 麦当劳`
  ],
  科技数码: [
    `人工智能=人工智慧=AI=生成式AI=AIGC 大模型=语言模型=多模态模型 智能体=Agent 算力 词元=token=词元调用 数据中心=AIDC 算法 具身智能 机器人=机械人 芯片=晶片=集成电路 半导体 显卡=GPU 光刻机 内存=记忆体 量子计算
     新能源车=新能源汽车=电动汽车=电动车=插混 自动驾驶=无人驾驶=智能驾驶=智驾 电池=锂电池=固态电池 储能 充电桩 无人机
     手机=智能机=智能手机 充电宝=行动电源 打印机 平板电脑 电脑=计算机=笔记本电脑 数码相机=相机 摄影器材=相机镜头 耳机 生成式搜索 网络安全=网安=资安=黑客=骇客=勒索病毒=网络攻击=网路安全 数据泄露=资料外泄 个人隐私=个人信息 软件=应用软件 开源 编程
     互联网=网际网路 云计算=云端运算 操作系统 5G 6G 卫星 航天=太空=宇航 火箭 空间站 登月 望远镜 量子 核聚变 生物技术=生物科技 基因`,
    `科技 科研=科学研究=科考=科学家=科研人员 鸿蒙 OPPO vivo 荣耀手机 数码 通信=通讯技术 数字化 华为=Huawei 小米=小米集团 大疆=DJI 腾讯 字节跳动=字节 抖音=TikTok 百度 微信 网易 苹果公司=Apple iPhone iPad MacBook 微软=Microsoft 谷歌=Google 英伟达=辉达=Nvidia 台积电=TSMC 英特尔=Intel 三星电子 美光 海力士 AMD 马斯克 黄仁勋 OpenAI ChatGPT DeepSeek=深度求索 Anthropic Claude Gemini SpaceX`
  ],
  国际动态: [
    `外交=外交部=外长 外交关系=建交=断交 国际关系 中美关系=中美双方=美中关系 联合国=安理会 北约=NATO 欧盟 东盟=亚细安 G7 G20 金砖国家 俄乌冲突=俄乌战争=俄乌局势=乌俄战争 巴以冲突=以巴冲突 中东局势=中东战事=中东战争
     战争=战事=战火 停火=休战=停战 和谈 军事行动=军事演习=军演 军援 导弹=飞弹 核武器=核武 空袭 袭击=袭击事件 制裁 恐怖袭击=恐袭 边境 难民 移民 签证 大选=总统选举 白宫=白宫发言人 五角大楼=五角大厦 国会 美军 以军 俄军 乌军`,
    `美国 日本 俄罗斯=俄国 乌克兰 以色列 巴勒斯坦 加沙=加萨 伊朗 伊拉克 黎巴嫩 叙利亚 沙特=沙国 也门=叶门 埃及 土耳其 马来西亚 新加坡 菲律宾 印度尼西亚=印尼 泰国 越南 柬埔寨 缅甸 韩国=南韩 朝鲜=北韩 印度 巴基斯坦
     德国 法国 英国 意大利=义大利 西班牙 葡萄牙 荷兰 芬兰 立陶宛 瑞典 瑞士 波兰 加拿大 墨西哥 古巴 委内瑞拉 巴西 阿根廷 澳大利亚=澳洲 新西兰=纽西兰 尼日利亚=奈及利亚 南非 苏丹 喀麦隆 阿联酋=阿拉伯联合大公国 中东 欧洲 非洲 拉美
     特朗普=川普 内塔尼亚胡=尼坦雅胡 泽连斯基=泽伦斯基 普京=普丁=蒲亭 马克龙 哈马斯 胡塞武装=胡塞 国际合作=多边合作 世界和平 总统 首相 国防 军事 海军 空军 军机`
  ],
  文体娱乐: [
    `世界杯 奥运会=奥运 冬奥会=冬奥 亚运会=亚运 世锦赛 NBA CBA 中超 英超 欧冠 西甲 德甲 意甲 足球=国际足联=国足=男足=女足 篮球=男篮=女篮 排球=女排=男排 乒乓球=乒乓=乒超=国乒 羽毛球=羽球 网球=网坛 棒球=日职=美职棒 马拉松 田径=跳远=跳高 游泳 体操 电竞=电子竞技 羽超 赛车=F1
     电影=影片=影展 票房 电视剧=剧集=网剧=韩剧=陆剧=美剧 综艺 演唱会=巡演 音乐=歌曲=歌手=乐团=乐队 歌剧 舞剧 戏曲=京剧=昆剧 戏剧=话剧 动画=动漫 漫画 游戏=手游=电玩 小说=文学=长篇小说 新书=出版 诗词=唐诗=宋词 文物 非遗 博物馆 艺术=美术=书法 展览=展览会 考古`,
    `体育=运动员 决赛=总决赛 冠军 锦标赛=联赛=赛季 球员 球队 助攻 冰雪运动=冰雪季 娱乐=娱圈=演艺圈 演员=男星=女星=艺人 导演 明星 影迷 文化遗产 文化 庆典 跨年 圣诞节=耶诞节=圣诞=耶诞 春节 元旦 元宵节`
  ],
  生态环境: [
    `气候变化=全球变暖=全球暖化 碳排放=减碳=碳中和=双碳 空气质量=空气污染=雾霾 污染 污水 垃圾分类=垃圾处理=厨余 野生动物=野生生物 候鸟 生态保护=生态修复 生物多样性 自然保护区 湿地 森林 草原
     地震=震灾 余震 海啸 台风=飓风 暴雨=强降雨=大雨 洪水=洪灾=洪涝=水灾 山体滑坡=泥石流=土崩 干旱=旱灾 高温=热浪=酷暑 寒潮=寒流=冷空气=低温=降温 暴雪=暴风雪=大雪 降雪=初雪=积雪=结冰 沙尘暴 山火=森林火灾 厄尔尼诺=圣婴
     清洁能源=可再生能源=绿色能源=绿能 光伏=太阳能 风电=风力发电 水电站 核电 电力=电网=发电量`,
    `气候 天气=气象=气温=防寒 环保=环境保护=环境部 生态=生态文明 绿色转型 新能源 自然灾害=灾害=灾情`
  ]
}

const fallback = new Map()
for (const [key, aliases] of Object.entries({
  社会民生: '社会 政治 时政 民生 生活 健康 教育',
  财经商业: '财经 地产 商业',
  科技数码: '科技 数码',
  国际动态: '国际',
  文体娱乐: '体育 文娱 娱乐 文体',
  生态环境: '气象 环境'
})) {
  for (const word of [key, ...aliases.split(' ')]) fallback.set(word, key)
}

// 只转换词表与新闻常用字，避免把单一地区用法错误推广到所有专名。
const simplified = new Map(`
  國国 灣湾 臺台 黨党 選选 舉举 線线 軍军 鐵铁 領领 會会 長长 財财 經经 貨货 幣币 組组 織织 業业 產产 彈弹 預预 報报 劃划
  發发 態态 錢钱 價价 創创 嬰婴 際际 學学 護护 醫医 來来 資资 銀银 廠厂 機机 風风 險险 體体 運运 費费 績绩 應应 鏡镜 頭头
  稅税 訊讯 記记 憶忆 實实 計计 數数 電电 遊游 戲戏 賽赛 團团 總总 決决 隊队 樂乐 視视 劇剧 興兴 競竞 藝艺 節节 慶庆 聖圣
  誕诞 壘垒 動动 車车 駛驶 銷销 達达 積积 製制 導导 鍵键 黃黄 輝辉 專专 環环 溫温 戰战 爭争 墜坠 樓楼 災灾 颱台 氣气 濟济
  變变 購购 網网 絡络 鄉乡 結结 轉转 離离 與与 緊紧 臨临 違违 論论 語语 稱称 難难 藥药 覽览 獎奖 觀观 職职 籃篮 師师 訓训
  衛卫 隱隐 聯联 擊击 馬马 亞亚 裡里 烏乌 蘭兰 戀恋 槍枪 貿贸 關关 係系 頓顿 對对 華华 蘋苹 縮缩 奧奥 極极 濕湿 調调 補补
  貸贷 勞劳 療疗 禍祸 輸输 詐诈 騙骗 證证 緩缓 儲储 臟脏 雙双 負负 責责 號号 場场 單单 獨独 聲声 軟软 連连 獻献 庫库 飛飞
  廈厦 給给 後后 鄧邓 懷怀 尋寻 設设 優优 萬万 億亿 開开 擁拥 擠挤 餘余 麥麦 標标 題题 廣广 過过 僑侨 屆届 劑剂 區区 愛爱
  藍蓝 陸陆 強强 賀贺 質质 頻频 盜盗 讓让 礦矿 義义 訴诉 檢检 匯汇 維维 審审 裝装 順顺 孫孙 劉刘 鄭郑 張张 陳陈 趙赵 鐘钟
  鄒邹 楊杨 葉叶 養养 傳传 訪访 談谈 斷断 遠远 統统 陽阳 颶飓 書书 農农 試试 齡龄 館馆 雲云 綠绿 東东 門门 齊齐 鍋锅 濫滥
  濃浓 輕轻 換换 轟轰 認认 說说 襲袭 圍围 飲饮 詢询 遺遗 園园 籤签 議议 時时 駐驻 種种 羅罗 彎弯 務务 眾众 們们 圖图 縣县
  權权 顯显 項项 債债 軌轨 聞闻 進进 錄录 兩两 續续 勳勋 為为 賄贿 間间 勢势 搶抢 嚇吓 復复 內内 盧卢 輯辑 吳吴 鎮镇 傷伤
  據据 幫帮 點点 還还 請请 見见 夢梦 寫写 寧宁 採采 響响 倫伦 歸归 帶带 從从 舊旧 課课 讚赞 偵侦 討讨 膽胆 聽听 檔档 猶犹
  徵征 鬧闹 嚴严 觸触 臉脸 讀读 蓋盖 糧粮 級级 雜杂 願愿 狀状 飆飙 憂忧 邊边 汙污 飯饭 蟲虫 豬猪 鎖锁 併并 買买 備备 腦脑
  營营 幹干 廚厨 塵尘 樣样 講讲 亂乱 敵敌 滯滞 壓压 郵邮 貧贫 監监 塊块 穩稳 籌筹 閉闭 熱热 廢废 減减 橋桥 喚唤 釀酿 漲涨
  編编 兒儿 轄辖 賴赖 趨趋 遷迁 陣阵 壽寿 當当 賣卖 販贩 龍龙 謀谋 賞赏 駱骆 辦办 錯错 歡欢 蔣蒋 評评 濤涛 繼继 損损 針针
  諸诸 週周 祿禄 於于 碼码 釋释 綜综 敗败 錶表 曆历 畫画 叢丛 參参 儀仪 戶户 鍾钟 鏈链 寶宝 綱纲 僅仅 簽签 築筑 沒没 練练
  貴贵 獲获 毀毁 詩诗 鹽盐 識识 揮挥 絲丝 奮奋 帳帐 騰腾 獸兽 麗丽 鍊链 駕驾 問问 廟庙 貝贝 魯鲁 確确 島岛
`.trim().split(/\s+/).map(chars => [...chars]))
const normalize = s => s.normalize('NFKC').replace(/[\u3400-\u9fff]/g, c => simplified.get(c) ?? c)

const lexicon = new Map()
for (const [category, lists] of Object.entries(domains)) {
  lists.forEach((list, i) => {
    for (const entry of list.trim().split(/\s+/)) {
      const aliases = entry.split('=')
      for (const alias of aliases) {
        lexicon.set(normalize(alias).toLowerCase(), { term: aliases[0], category, weight: i ? 1 : 3 })
      }
    }
  })
}

// 标题中最长匹配优先。词表只包含汉字及字母数字；避免 Air、1996、G7000 等误命中。
const patterns = Array.from(lexicon.keys()).sort((a, b) => b.length - a.length)
const matcher = new RegExp(patterns.map(s => {
  const left = /^[a-z]/.test(s) ? '(?<![a-z])' : /^\d/.test(s) ? '(?<![a-z0-9])' : ''
  const right = /[a-z]$/.test(s) ? '(?![a-z])' : /\d$/.test(s) ? '(?![a-z0-9])' : ''
  return left + s + right
}).join('|'), 'gi')

// “议员”、“选举”本身不能说明是国内还是国际新闻，优先看同一标题的国际线索。
const publicAffairs = new Set(['议员', '议长', '选举', '执政', '市长', '民调', '罢免', '投票'])
const segmenter = typeof Intl.Segmenter === 'function' ? new Intl.Segmenter('zh', { granularity:'word' }) : null
const stop = new Set(`中国 大陆 我国 台湾 香港 全球 今年底 今年以来 越来越 新一代 新华社 人民网 环球网 观察者 本网原创 一起来 最新消息 天气预报 排行榜 解决方案 最新版 消息称
  也不会 有没有 是什么 为什么 中国人 年轻人 负责人 多少钱 联合报 新闻网 新闻中心 第三季 上半年 下半年 上个月 下个月 朋友圈 热搜榜 现在起
  没想到 措手不及 CEO PNN APP TOP Find Pro Max www`.split(/\s+/))

function clean(text) {
  return text.replace(/https?:\/\/\S+|(?:[a-z0-9-]+\.)+(?:com|cn|net|tw|hk|org)\b/ig, ' ')
    .replace(/^(?:【(?:快讯|视频|组图|有片|独家)】|\((?:组图|有片|视频|附图|年终特稿)\)|(?:视频|组图|通讯|快讯|新闻|评论)\s*[|丨])/, '')
    .replace(/(?:\s*[-_|丨]\s*)[^|丨_]{0,25}(?:网|新闻|日报|晚报|时报|电子报|部落格|频道|博客|见闻|原创|快评|在线|新浪财经|3C科技)(?:\(.{1,12}\)|\s+[a-z ]+)?$/i, '')
    .replace(/\s*[-_|丨]\s*(?:新闻中心|焦点新闻|文体|民生|时政|财经|科技|政治|社会|娱乐|国际|神州|体育|生活|时事|两岸|地产|健康|祝你健康)\s*$/, '')
    .replace(/(?:台铁|列车|火车|铁路).{0,8}出轨/, hit => hit.replace('出轨', '脱轨'))
    .trim()
}

// 地点沿用采集服务的识别结果，但须在净化后的标题中直接出现，不能从上级区划推断。
function candidates(rest, item) {
  const hints = new Set()
  for (const place of Array.isArray(item.locations) ? item.locations : []) {
    if (typeof place?.name !== 'string' || place.kind === 'country') continue
    const name = normalize(place.name)
    if (name.length >= 2 && name.length <= 6 && !stop.has(name) && rest.includes(name)) hints.add(name)
  }
  if (!segmenter) return hints
  for (const {segment, isWordLike} of segmenter.segment(rest)) {
    if (!isWordLike || !/^(?:[\p{Script=Han}]{3,6}|[A-Za-z][\w-]{2,12})$/u.test(segment)) continue
    if (stop.has(segment) || Array.from(hints).some(hint => segment.startsWith(hint)) || /^(?:第?[一二三四五六七八九十百千万亿]+[天月年万亿]?|.*[网报]$)/.test(segment)) continue
    hints.add(segment)
  }
  return hints
}

function readTitle(item) {
  const raw = normalize(typeof item?.title === 'string' ? item.title.slice(0, 400) : '')
  const section = raw.match(/[-_|丨]\s*([\p{Script=Han}]{2})\s*$/u)?.[1]
  const initial = fallback.get(section) ?? fallback.get(item?.category) ?? '其他'
  const text = clean(raw)
  const topic = new Map()
  if (!text || /(?:下载.{0,30}下载|(?:app|软件|安卓版|最新版|手机版|免费版)下载|下载安装)/i.test(text)) {
    return {category: initial, topic, hints: [], text}
  }

  const scores = new Map()
  let firstIssue
  const wiki = item.source === 'wikipedia'
  const entity = wiki ? text.split('(')[0].trim() : text.match(/《([^》]{2,10})》/)?.[1]
  const rest = text.replace(matcher, (hit, i) => {
    // 排除容易跨词误切的写法，如“深入学习”、“是门大学问”、“高铁 G7000”。
    if ((hit === '入学' && /[深投]$/.test(text.slice(0, i))) ||
        (hit === '大学' && text[i + 2] === '问') ||
        (hit === '低温' && /低温(?:冷制|冷藏|冷冻|保存|材料|电池)/.test(text)) ||
        (hit === '降温' && /(?:市场|经济|楼市|股市|热度|用水).*降温/.test(text))) return ' '
    const { term, category, weight } = lexicon.get(hit.toLowerCase())
    if (!topic.has(term)) {
      if (weight === 3) firstIssue ??= category
      topic.set(term, weight)
      scores.set(category, (scores.get(category) ?? 0) + weight)
    }
    return ' '
  })
  // 词条名可直接作为实体，避免将孤立人名臆测为演员或政治人物。
  if (entity && entity.length >= 2 && entity.length <= 12 && !lexicon.has(entity.toLowerCase()) &&
      /[\p{L}]/u.test(entity) && !/^(?:\d+年|.*列表|首页|主页|主页面|新闻|.{1,4}月\d+日)$/.test(entity)) {
    topic.set(entity, 2)
  }
  if (scores.has('国际动态') && scores.has('社会民生')) {
    for (const [term, weight] of topic) {
      if (!publicAffairs.has(term)) continue
      scores.set('社会民生', scores.get('社会民生') - weight)
      scores.set('国际动态', scores.get('国际动态') + weight)
    }
  }
  let category = initial
  let best = 0
  for (const [name, score] of scores) {
    // 总分持平时，先参考原栏目，再参考首个具体议题。
    const value = score + (name === initial ? 0.5 : 0) + (name === firstIssue ? 0.25 : 0)
    if (value > best) {
      best = value
      category = name
    }
  }
  // 只对其余文字找新词，防止“人工智能”再拆出一个“智能”。
  const hints = wiki ? [] : candidates(rest.replace(/《[^》]{1,40}》/g, ' '), item)
  return {category, topic, hints, text}
}

/** 返回与输入顺序一致的 {category, terms}[]，每个标题最多 5 个不重复的词。 */
export function extractTopics(items) {
  const rows = items.map(readTitle)
  // 动态词需至少两篇不同标题相互印证。转载、重复用词均不增加文档频率。
  const counts = new Map()
  const seen = new Set()
  for (const { hints, text } of rows) {
    if (seen.has(text)) continue
    seen.add(text)
    for (const word of hints) counts.set(word, (counts.get(word) ?? 0) + 1)
  }
  return rows.map(({ category, topic, hints }) => {
    for (const word of hints) {
      const count = counts.get(word)
      if (count >= 2 && !topic.has(word)) topic.set(word, count / (count + 1))
    }
    const terms = Array.from(topic).sort((a, b) => b[1] - a[1]).slice(0, 5).map(([word]) => word)
    return {category, terms}
  })
}
