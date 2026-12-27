# 本项目的热点服务

复用独立热点服务 1.1.0、Python 签名客户端和本机预览网关的实现。服务源码位于 [service](service/)，原始许可证见 [LICENSE](LICENSE)。这个目录包含完整的 Java 源码、测试、迁移和独立服务接入资料。

## 在项目根目录启动

```sh
./start.sh
```

在浏览器打开 [本机热点图谱](http://127.0.0.1:5188/)。按 Ctrl+C 停止网关和采集服务。若端口被占用，可运行 `./start.sh --port 5190`。同一份数据同时仅启动一个实例。

运行需要 JDK 21 和 Python 3.10+。首次构建后端需要 Maven 3.8+，首次构建前端需要 Node.js 22.12+ 和 npm。脚本在缺少 JAR 或 Java 源码更新时运行 Maven，在缺少 `dist/index.html` 时运行 `npm ci` 和 `npm run build`。编辑前端源码后可重新执行 `npm run build`，无需重启后端。

本地网关仅绑定回环地址，适合个人查看。网关只继承系统运行所需路径，单独启动 Java 进程，指定项目 `hotspot-atlas`，每次运行生成新的服务密钥。浏览器只读，不持有签名密钥。公共热点写入本项目专用的 `.runtime/runtime/catalog.mv.db`，服务日志位于 `.runtime/service.log`。不读取原系统的数据库、账号或发布配置。请勿将本机服务直接转发到公网。

## 图谱的输入

`GET /api/snapshot?hours=24` 支持 6、24、72、120 小时。网关通过 Python 客户端签名调用新增的 `GET /v1/snapshot`。Java 在同一只读事务中复用原有的跨源去重、热度排序、地点识别和来源状态查询，避免逐页读取期间榜单变化导致遗漏。详细字段见 [OpenAPI](openapi.yaml)。

| 返回字段 | 含义 |
| --- | --- |
| `items` | 综合热度降序的标题、原文链接、来源、媒体、观测时间、地点和热度分项，最多 3000 条 |
| `total`、`limit` | 时间窗内去重总量与取样上限。若总量超限，后续图谱计算只使用样本 |
| `hours`、`generatedAt` | 时间窗及快照生成时间，时间使用 UTC |
| `sources` | 各采集源的状态、最近成功批次、检查时间、采集间隔和最近批次条数 |

同一时间窗的请求共享 30 秒内的结果，仍在采集或样本为空时只缓存 2 秒。刷新网页只读取现有结果，采集进程按各来源计划自动更新。GDELT 中文报道约每 15 分钟采集一次，香港新闻公报约每 15 分钟检查一次，维基热读为日榜，每小时检查一次。初次启动时信息量取决于上游可用数据和回补进度。新闻的观测时间可能晚于首次发布，历史文章也会被重新收录。维基热读的观测时间表示对应统计日的结束。来源、署名和计分见 [独立服务说明](BACKEND.md)。

另提供只读 `/api/locations`、`/api/hotspots` 和 `/api/hotspots/{id}/history`。地点与列表使用原服务对完整匹配集合的聚合与分页，图谱样本超过上限时两处的统计可能不同。网关不开放订阅、提醒、账号或自定义上游地址。

## 本机数据与验证

首次运行在空的 H2 文件库自动执行 [V1__catalog.sql](service/src/main/resources/db/migration/V1__catalog.sql)。重启时 Flyway 校验迁移历史，服务核对 `hotspot-atlas/catalog` 标识。只读网关不会创建私有订阅库。新增快照接口没有新增表、列或索引。原有五天公共数据留存机制继续生效。

如需备份，先停止本项目的进程，复制完整的 `.runtime/runtime/` 至单独的备份目录。恢复时保留当前文件，用同一项目的备份在独立副本中启动，确认项目标识、来源状态、原有标题和历史趋势后，再决定是否切换。跨库迁移见 [迁移手册](MIGRATION.md)。

以下命令在项目根目录执行。前两条运行网关测试及 Java 测试，第三条在临时目录验证签名、隔离与迁移恢复，第四条单独联网验证三个公开源。

```sh
python3 -B server/test_atlas.py
mvn -B -ntp -f backend/service/pom.xml package
python3 -B backend/tools/verify_portable.py
HOTSPOTS_LIVE_SOURCES=true mvn -B -ntp -f backend/service/pom.xml -Dtest=LiveFeedTest test
```
