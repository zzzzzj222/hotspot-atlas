# 热点服务离线迁移

**接入另一个项目**时，使用新的 `HOTSPOTS_PROJECT`、签名密钥、空目录库和空租户库，按[部署说明](README.md#数据库及部署)启动即可。让新项目自行采集，保持各项目的用户、订阅和消息隔离。

**同一项目更换主机或数据库**时，可以用本页的离线命令完整复制热点数据。支持 H2 文件库和 MySQL 8 之间的双向迁移，也支持同类型复制。源库和目标库各自使用一种数据库。工具只接受现有 V1 版本的专用库，保留原项目标识、租户编号及用户 ID，拒绝改绑或合并数据。

## 准备

1. 使用独立包附带的 `service/target/hotspots.jar`，或按[构建说明](README.md)使用 JDK 21 在 `service/` 目录执行 `mvn package`。迁移程序与服务使用同一版本。以下命令均在模块的 `service/` 目录执行。
2. 单独备份目录库和全部租户库，确认可恢复。按目录库 `hot_tenant` 中登记的所有租户核对映射。登记清单外的文件或库不会复制。目录库的 `hot_scope` 应为 `项目标识/catalog`，私有库应为 `项目标识/tenant/租户编号`。
3. 将热点模块切到维护状态，停下所有读写这些库的服务、采集和提醒任务。等待运行中的请求结束。也可使用同一停写时点的完整离线备份作为源。目标库由迁移程序独占，验收前不要启动目标服务。预留完整副本、临时空间和单库事务所需空间。
4. H2 目标使用不存在的新文件名，路径不要包含 `.mv.db` 后缀。MySQL 目标提前建立一个空目录库和每个租户各一个空库，字符集使用 `utf8mb4`，表引擎使用 InnoDB。源账号只读，目标账号仅在新专用库内授予 Flyway 初始化和业务读写权限。两个账号都需要完整查看对应库的表清单。

## 执行

只通过受控环境变量注入连接信息。所有变量必须显式设置，源和目标各自的一组凭据用于该端的目录库及全部私有库。迁移程序不读取服务配置中的默认数据库，不需要 `HOTSPOTS_SECRET`。不要在命令行、JDBC 地址、日志或源码中写入凭据。

| 环境变量 | 用途 |
| --- | --- |
| `HOTSPOTS_COPY_PROJECT` | 与现有部署完全相同的项目标识 |
| `HOTSPOTS_FROM_JDBC`、`HOTSPOTS_TO_JDBC` | 源和目标目录库 |
| `HOTSPOTS_FROM_TENANT_JDBC`、`HOTSPOTS_TO_TENANT_JDBC` | 源和目标私有库模板，数据库名或文件名中各含一个 `{tenant}` |
| `HOTSPOTS_FROM_DB_USER`、`HOTSPOTS_FROM_DB_PASSWORD` | 源库用户名与密码 |
| `HOTSPOTS_TO_DB_USER`、`HOTSPOTS_TO_DB_PASSWORD` | 目标库用户名与密码 |

以下示例把 H2 迁到 MySQL。请先由密钥管理服务注入上述四个账号和密码变量。若原 H2 确实使用空密码，需要显式设置相应变量为空字符串。示例项目名与路径请替换成对应部署的真实映射。

```sh
export HOTSPOTS_COPY_PROJECT='project_a'
export HOTSPOTS_FROM_JDBC='jdbc:h2:file:/mnt/snapshot/catalog;MODE=MySQL;DATABASE_TO_LOWER=TRUE'
export HOTSPOTS_FROM_TENANT_JDBC='jdbc:h2:file:/mnt/snapshot/tenant_{tenant};MODE=MySQL;DATABASE_TO_LOWER=TRUE'
export HOTSPOTS_TO_JDBC='jdbc:mysql://db.example.org:3306/hot_catalog?characterEncoding=UTF-8&sslMode=VERIFY_IDENTITY'
export HOTSPOTS_TO_TENANT_JDBC='jdbc:mysql://db.example.org:3306/hot_tenant_{tenant}?characterEncoding=UTF-8&sslMode=VERIFY_IDENTITY'
java -jar target/hotspots.jar --copy-data
```

H2 地址可省略标准的 `;MODE=MySQL;DATABASE_TO_LOWER=TRUE`，程序会补齐。MySQL 只支持单主机地址和有限的连接选项，建议使用经过身份验证的 TLS 连接，并配置 JVM 可信证书。迁移模式不启动 HTTP 服务、定时任务或采集器。输出仅包含进度、表名、行数和脱敏错误。退出码 0 代表全部完成，1 代表迁移失败，2 代表命令参数错误。

## 验收、切换与恢复

- 工具先核对所有源库及目标映射，然后依次复制私有库，最后复制目录库。使用原有 Flyway 脚本初始化新库，按批次通过主键回读并逐字段比较，再核对总行数。复制来源状态、采集批次、热点标题和链接、历史点、媒体提及、租户清单和全部订阅、提醒、已读时间、投递游标。保留原来源 ID，以免已迁移的订阅无法关联。
- `hot_nonce` 只记录短期签名防重放状态，目标中保留空表。切换时同步轮换宿主与热点服务的签名密钥，或确保旧请求的签名窗口已全部过期。当前实现可在最后一个旧请求后至少等待 181 秒，并确认两端时钟同步。
- 成功后把服务的 `HOTSPOTS_JDBC`、`HOTSPOTS_TENANT_JDBC`、`HOTSPOTS_DB_USER` 和 `HOTSPOTS_DB_PASSWORD` 指向目标，继续使用原 `HOTSPOTS_PROJECT`。核对来源配置，检查健康接口、签名查询、历史趋势和不同租户的订阅及已读状态，确认后开放流量。源库保留只读备份。
- 各库分别提交。若有失败，先前提交的目标库和未完成的目标表结构可能保留。保持目标离线，修正原因后使用新的一套空目标重试。工具不会删除或覆盖旧数据。若目标还没接受新写入，可恢复原配置并启动原服务。若已接受新写入，先停写、备份和核对增量，再决定如何恢复，避免丢失订阅或重复推送。
