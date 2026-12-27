# 热点服务 1.1.0

这是一个独立的服务端项目。运行只需要 Java 21，默认使用本地 H2，支持 MySQL 8。调用方可以用任意语言实现 [OpenAPI](openapi.yaml) 中的签名协议。包内提供 Python 标准库客户端。无需引入特定的前端、账号库、菜单、Redis 或模型服务。

## 新项目接入

1. 将完整发布包解压到独立目录，在解压后的根目录执行下列命令。源码构建需要 Maven 3.8+，已有 JAR 可跳过构建。
2. 每个项目生成自己的随机密钥，使用单独的项目标识、存储目录或数据库。正式环境由服务管理器向服务和调用方分别注入同一份配置。保留原有标识是迁移同一项目数据的前提。
3. 宿主后端完成登录、租户检查和权限判断。后端从已验证的会话中确定企业和用户，发起签名请求，前端只调用自己的后端。

```sh
# 从源码构建时执行
mvn -f service/pom.xml package

# 同一终端的本机演示。正式环境使用持久保存的密钥。
export HOTSPOTS_PROJECT=editorial
export HOTSPOTS_SECRET="$(openssl rand -hex 32)"
java -jar service/target/hotspots.jar
```

默认监听 `127.0.0.1:9095`，工作目录下的 `runtime/` 需要可写、持久且私有。用 `GET /health` 检查进程，通过签名接口 `GET /v1/sources` 单独检查采集状态。跨机请使用受控内网和 TLS。每套存储只运行一个采集实例。

也可用 `docker compose -p editorial -f backend.compose.yaml up --build -d` 启动，提前构建 JAR 并设置上述环境变量。不同项目分别使用不同的 `-p` 名称和 `HOTSPOTS_HOST_PORT`，默认仅映射本机 9095。数据位于项目专用的 `runtime` 命名卷。更新时保留卷。宿主在容器内时将服务加入同一受信网络并使用服务名，避免把签名接口暴露到公网。

## 后端调用

复制 [hotspots.py](clients/python/hotspots.py) 到另一个项目即可使用 Python 3.10+ 客户端。下例中的 `session` 由新项目自己的认证中间件提供。ID 需稳定，使用小写字母、数字、下划线或短横线，首位必须为字母或数字，租户最多 48 位，账号最多 64 位。

```python
import os
from hotspots import Hotspots

def summary_for(session):
    api = Hotspots(
        url=os.environ.get("HOTSPOTS_URL", "http://127.0.0.1:9095"),
        project=os.environ["HOTSPOTS_PROJECT"],
        secret=os.environ["HOTSPOTS_SECRET"],
        tenant=str(session.tenant_id), user=str(session.user_id),
        can_view=session.can("news.read"),
        can_subscribe=session.can("news.subscribe"),
    )
    return api.briefing()
```

| 能力 | 客户端调用 |
| --- | --- |
| 来源状态和近 5 天媒体频道 | `api.sources()` |
| 全部来源综合热度榜和跨源去重 | `api.stories(sort="hot", hours=72, page=1, size=20)` |
| 单个媒体的报道 | `api.stories(source="gdelt-baidu")` |
| 升温、地区、历史 | `api.stories(sort="rising")`、`api.locations(keyword="芯片")`、`api.history(story_id)` |
| 短时增长、集中报道、新出现 | `api.stories(sort="surge")`、`api.stories(sort="coverage")`、`api.stories(sort="new")` |
| 升温优先的实时摘要 | `api.briefing()`，近 72 小时各组最多 3 条，宿主自行保存日报期次 |
| 订阅 | `api.preview(rule)`、`api.save(rule)`、`api.save(rule, id)`、`api.subscriptions()`、`api.remove(id)` |
| 当前用户的站内提醒 | `api.alerts()`、`api.mark_read(id)`、`api.mark_all_read()` |

媒体升温按连续批次数比较相邻的 15、30 或 60 分钟，`comparisonMinutes` 标明实际周期。常规榜单的媒体家数按一小时累计，短时增长按单批计算。仅有本期记录时不计算涨幅。来源接口的 `continuousBatches`、`missingBatches` 和 `failureReason` 可用于解释榜单空缺。GDELT 会自动补采最近一天的缺批，中文维基直连官方接口并尝试补齐相邻日榜，无需配置额外服务。

订阅示例为 `{"keyword":"芯片","source":"gdelt-baidu","trigger":"new","enabled":true}`。来源留空时匹配全部来源。新入榜和升温分别使用 `new` 和 `rising`。冷启动及过期回补不会投递。提醒由宿主轮询，未连接外部推送通道。

签名服务信任该项目的后端。每次请求重新校验宿主权限，包括读取或更改提醒时。撤销权限后如要停止后台计算，请由宿主按业务策略暂停相应订阅。不要把密钥、签名代理或接受任意路径的转发接口提供给浏览器。

## 综合热度计算

查询 `sort=hot` 且不指定来源和条目 ID 时，每条热点带有 `heat`。默认比较最近 72 小时，按分钟更新时间边界。所有筛选命中的条目先按规范化标题或相同链接跨来源去重，再按综合分从高到低分页。同分时优先取最近有观测的事件，最后按展示条目的 ID 排序。地点筛选沿用整个事件的分数，展示与当地匹配的标题。

`heat.score` 为以下五项实际贡献之和，各项先四舍五入到一位小数。分值基于固定刻度，单项至多贡献标明的分数。覆盖、增长和持续关注分别取各来源的最高贡献，不累加不同单位的原始值。

| 字段 | 满分 | 计算方式 |
| --- | ---: | --- |
| `reach` 来源影响力 | 30 | 一小时内去重媒体家数按 `ln(1 + 家数) / ln(11)` 换算。维基日浏览量按 `ln(1 + 浏览量 / 1000) / ln(101)` 换算。平台取榜位平方根的倒数。仅有时间的来源不计分 |
| `growth` 增长速度 | 25 | 仅使用有对照的正增量。媒体按比较时长折算为每小时净增家数，净增 8 家满分。维基取增量除以上日浏览量与 5000 的较大值，避免少量浏览带来的翻倍被夸大。平台取上升名次除以上期名次 |
| `spread` 跨来源传播 | 20 | `sourceCount` 统计独立数据源数。按时间从新到旧，第 2 和第 3 个来源各最多贡献 10 分，分别按自身时间衰减。同一数据源内的媒体频道不重复计入 |
| `freshness` 时效性 | 15 | 从事件最近一次有效观测起每 12 小时减半。仅有时间的来源使用首次收录时间，重复轮询不刷新分数 |
| `persistence` 持续关注 | 10 | 各来源最近 4 个统计周期内，当前记录之前每次有效观测贡献三分之一，最多 3 次。媒体按 15 分钟、维基按日、平台按采集间隔，纯时间来源不计分 |

时效性以外的贡献在对应观测超过 12 小时后也每 12 小时减半。增长分达到 20 分时，`trend` 为 `surging`。有实际正增量时为 `rising`，含四舍五入后显示 0.0 的微小增量。没有增长时依次优先采用有依据的持平 `steady`、回落 `falling`、缺少对照 `unknown`，所有来源均首次收录才标注 `new`。

原始字段 `value`、`delta` 和历史序列仅属于展示条目的来源。单来源、指定 ID、最新收录及趋势榜不返回 `heat`，接入方应兼容该字段缺失。只调用本地计算逻辑，无额外模型、数据源或表结构依赖。

## 采集数据的保留期

热点列表和地点查询的 `hours` 为 1 至 120，默认 72。按 ID 查找、频道和历史趋势也只读最近 120 小时。旧版调用方使用的 `hours=168` 需调整为 `120`。超过范围的详情不再提供，原有提醒保留并返回 `accessible=false`。持续关注分按保留范围内的历史计算。

单实例采集器在北京时间 02:00 至 05:00 每轮完成后限量清理公共目录。按各自的 `observed_at` 清理过期的 `hot_mention` 和 `hot_point`，再清理最后观测已过期的 `hot_story` 和批次 `hot_batch`。保留未过投递时限的批次，保留采集水位与所有私有库记录。停采时清理暂停。首次更新前请核对专用库并完成[离线备份和恢复演练](MIGRATION.md)。

## 数据库及部署

通过 `HOTSPOTS_BIND`、`HOTSPOTS_PORT` 配置服务地址。项目标识 `HOTSPOTS_PROJECT` 必填，支持 1–64 位字母、数字、下划线或短横线。`HOTSPOTS_SECRET` 至少 32 字节。生产推荐使用高熵随机值。

MySQL 需预建一个空的项目目录库，每租户一个独立空私有库。使用最小必要的数据库权限。通过服务管理器提供 `HOTSPOTS_DB_USER` 和 `HOTSPOTS_DB_PASSWORD` 以及如下两个变量，保持真实租户编号由后端映射。

```sh
export HOTSPOTS_JDBC='jdbc:mysql://db.example.org:3306/editorial_catalog?characterEncoding=UTF-8&sslMode=VERIFY_IDENTITY'
export HOTSPOTS_TENANT_JDBC='jdbc:mysql://db.example.org:3306/editorial_tenant_{tenant}?characterEncoding=UTF-8&sslMode=VERIFY_IDENTITY'
```

首次运行时 Flyway 管理服务自己的表，私有库在首次使用时初始化。已有项目更换主机、库或 H2/MySQL 引擎，请按[离线迁移说明](MIGRATION.md)停写并复制到全新目标。更换宿主但希望继承旧数据时，先确认仍属同一项目且用户、租户 ID 完全对应。不同项目使用空库，避免旧账号映射到新用户。

## 授权与来源

- GDELT 每 15 分钟检查一次中文媒体报道。按 [GDELT Project](https://gdeltproject.org/about.html) 要求在展示时署名并链接。媒体子频道按其数据中的发布域名过滤，统计指标是媒体覆盖数。平台官方榜位与报道覆盖采用不同口径。原站全文和媒体资源仍需另行核实授权。
- [Wikimedia](https://doc.wikimedia.org/generated-data-platform/aqs/analytics-api/documentation/access-policy.html) 中文热读统计按 UTC 日对比。用 `HOTSPOTS_USER_AGENT` 标明实际项目和联系地址。
- [香港新闻公报](https://data.gov.hk/sc-data/dataset/hk-isd-gnmis-gnmis) 每 15 分钟检查，保留标题和原文链接。展示、导出和推送需保留「© 香港特区政府新闻处 · DATA.GOV.HK」和[平台使用条件](https://data.gov.hk/sc/terms-and-conditions)，其中含权利归属和弥偿条款。仅在特定 JDK 握手被对端中断时可用系统 `/usr/bin/curl` 复查固定 HTTPS 地址。
- 地名和参考点整理自 [GeoNames](https://www.geonames.org/)（[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)）及 [Natural Earth](https://www.naturalearthdata.com/) 的公共领域数据。地名为标题识别结果，坐标为近似参考点。
- 可以在 `HOTSPOTS_DISABLED_SOURCES` 中用逗号列出停用的源，如 `wikipedia,hk-news`。自有或已获许可的 HTTPS RSS/Atom 可用 `HOTSPOTS_RSS_FEEDS` 配置 JSON 数组，每项包含 `id`、`name`、`url`。若选择独立部署的 TrendRadar MCP，提供 `HOTSPOTS_TRENDRADAR_URL`、`HOTSPOTS_TRENDRADAR_TOKEN` 和 `HOTSPOTS_TRENDRADAR_PLATFORMS`，后者为逗号分隔的 `id=名称`。这两类连接默认关闭。若使用 Compose，请在服务的环境配置中显式传入增选项。

## 验证与重新打包

```sh
python3 -B tools/verify_portable.py
python3 -B tools/verify_portable.py --live
python3 -B tools/package_backend.py
```

第一条在临时目录验证两个不同宿主和一次同项目迁移。第二条增加真实公开源检查。第三条使用源码白名单独立构建，输出带校验清单的 ZIP，排除运行配置、凭据和业务数据。代码许可见 [LICENSE](LICENSE)，依赖及数据保留各自的许可。
