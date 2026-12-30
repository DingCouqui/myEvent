# myEvent

让普通玩家在 Minecraft Paper 单服里用通用组件自己办活动。目标是从空白活动搭出「任选三处打卡」或随机 5×5 Bingo，玩法名称不参与程序判定。

**当前版本 0.1.0-SNAPSHOT · M0 草稿管理。** 已支持个人草稿、六位编号、名称版本与重启恢复。尚未开放地点采集、报名、发布、暂停、成绩和奖励。无需 Vault 或 myVoucher。

## 在测试服试用

需要 Java 25 和 Paper 26.4.1。在 Windows 上执行以下命令，其他系统用 `./gradlew` 替换 `.\gradlew.bat`。首次构建需要访问依赖仓库。

```powershell
.\gradlew.bat clean test
.\gradlew.bat build
```

停服后把 `build/libs/myEvent-0.1.0-SNAPSHOT.jar` 放进 `plugins/`。启动后确认出现 `[myEvent] SQLite ready: schemaVersion=1`。以普通玩家身份输入 `/myevent create 主城探索`，记下系统生成的编号。以下以 `0K7M2Q` 为例。

| 命令 | 行为 | 权限（默认开放） |
| --- | --- | --- |
| `/myevent help` | 查看语法，控制台也可用 | `myevent.view` |
| `/myevent create [名称]` | 新建空白草稿，名称可省略 | `myevent.create` |
| `/myevent list` | 列出自己的草稿与最新版本 | `myevent.view` |
| `/myevent info 0K7M2Q` | 按编号查询自己的草稿 | `myevent.view` |
| `/myevent rename 0K7M2Q 城市寻宝` | 编号不变，名称变化时追加版本 | `myevent.edit` |
| `/myevent copy 0K7M2Q` | 复制最新草稿，取得新编号，从 v1 开始 | `myevent.create` |
| `/myevent delete 0K7M2Q confirm` | 删除自己的草稿并永久保留已用编号 | `myevent.edit` |

名称限 1–40 个纯文本字符。输入编号时忽略大小写，允许分隔连字符及 O/0、I/L/1 混用。知道编号不能查看其他玩家的草稿。正式分享加入将在 M3 实现。

首次启动生成 `plugins/myEvent/config.yml`，默认每人最多 5 个草稿，SQLite 忙等待 5000 毫秒。支持简体中文和英语，默认跟随玩家客户端，其他语言与控制台回退到 `zh_CN`。配置变更后重启。数据保存在 `plugins/myEvent/data/myevent.db`，备份时请正常停服后复制整个数据目录。

## 文档

| 资料 | 内容 |
| --- | --- |
| [产品规则](docs/PRD.md) | 组合玩法、分享编号、报名、暂停和奖品 |
| [架构与数据](docs/ARCHITECTURE.md) | 组件、空间索引、线程与恢复 |
| [数据库](docs/DATABASE.md) | M0 表结构、迁移、事务和恢复检查 |
| [开发顺序](docs/TASKS.md) | M0–M7 交付与验收条件 |
| [测试计划](docs/TEST_PLAN.md) | 已验证范围与待执行用例 |
| [术语](GLOSSARY.md) · [开发规范](AGENTS.md) · [变更记录](docs/CHANGELOG.md) | 领域语言与协作流程 |
