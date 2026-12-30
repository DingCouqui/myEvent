# myEvent

让普通玩家在 Minecraft Paper 单服里用通用组件自己办活动。目标是从空白活动搭出「任选三处打卡」或随机 5×5 Bingo，玩法名称不参与程序判定。

**当前版本 0.1.0-SNAPSHOT · M2 集合处理与分配。** 支持个人草稿、六位编号、版本、地点选择、移动检测，以及带筛选和随机分配的主持人试跑。尚未开放报名、发布、暂停、成绩和奖励。无需 Vault 或 myVoucher。

## 在测试服试用

需要 Java 25 和 Paper 26.4.1。在 Windows 上执行以下命令，其他系统用 `./gradlew` 替换 `.\gradlew.bat`。首次构建需要访问依赖仓库。

```powershell
.\gradlew.bat clean test
.\gradlew.bat build
```

停服后把 `build/libs/myEvent-0.1.0-SNAPSHOT.jar` 放进 `plugins/`。启动后确认出现 `[myEvent] SQLite ready: schemaVersion=2`。以普通玩家身份输入 `/myevent create 主城探索`，记下系统生成的编号。以下以 `0K7M2Q` 为例。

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

## M1 地点选择与试跑

使用自己的草稿编号和 `myevent.edit` 权限，准备一根普通木棍。以下命令中的编号、地点名和半径均可替换。

1. 输入 `/myevent point tool` 开启选择。主手持木棍左击目标方块，输入 `/myevent point sphere 0K7M2Q 3 广场`，以该方块中心建立半径 3 格的球形区域。
2. 在另一个位置用木棍左击第一角、右击第二角，输入 `/myevent point box 0K7M2Q 拱门`。两角方块都包含在内。用同一条 `point tool` 命令关闭并清空选择。换世界或离线也会关闭。
3. 输入 `/myevent point list 0K7M2Q` 查看世界、位置和范围。需要改动时用 `/myevent point remove 0K7M2Q 拱门` 移除再重建。名称可以含空格。
4. 输入 `/myevent point test 0K7M2Q` 开始私人试跑。从外面走入地点，查看首次打卡反馈。试跑使用启动时的草稿快照，修改后请重新发起。使用 `/myevent point test 0K7M2Q strict` 可额外检测传送违规。
5. 输入 `/myevent point stop` 查看完成数、首次违规原因与忽略的超长路径数。每人只保留一次当前试跑，重新开始、退出或重启会清空临时进度。试跑不计成绩、不发奖励。

传送轨迹和落点都不打卡。传入区域后要先离开再正常进入。严格试跑中除下车、离床外的玩家传送会提示违规，仍可继续试跑。区域按闭区间判断，同一草稿要求同世界、名称唯一、区域无重叠或相切。球形半径大于 0 且最多 128 格，单地点覆盖上限为 324 个区块。

## M2 在试跑中分配目标

原命令 `/myevent point test 0K7M2Q` 仍会使用全部地点。可按以下顺序附加参数，编号请换成自己的草稿编号。

```text
/myevent point test <编号> [list <数量>|grid] [sphere|box] [strict]
```

| 示例 | 效果 |
| --- | --- |
| `/myevent point test 0K7M2Q sphere` | 只试跑球形地点，全部保留 |
| `/myevent point test 0K7M2Q list 8` | 从所有地点无放回抽取 8 个，打乱后逐行显示 |
| `/myevent point test 0K7M2Q grid box strict` | 从长方体地点中抽取 25 个，洗牌后按 5 行显示，开启严格传送检测 |

只给分配到的地点记打卡，显示顺序不限制到达顺序。列表数量必须是正整数。候选不足时会提示实际数量，已有试跑保持不变。主持人可以重新发起试跑以检查随机效果。试跑不写入正式分配，不判定连线或名次。

## 配置与数据

首次启动生成 `plugins/myEvent/config.yml`，默认每人最多 5 个草稿，每个草稿最多 100 个地点（`limits.points-per-draft`，M0 旧配置缺少时取默认值），SQLite 忙等待 5000 毫秒。支持简体中文和英语，默认跟随玩家客户端，其他语言与控制台回退到 `zh_CN`。配置变更后重启。数据保存在 `plugins/myEvent/data/myevent.db`，备份时请正常停服后复制整个数据目录。

## 文档

| 资料 | 内容 |
| --- | --- |
| [产品规则](docs/PRD.md) | 组合玩法、分享编号、报名、暂停和奖品 |
| [架构与数据](docs/ARCHITECTURE.md) | 组件、空间索引、线程与恢复 |
| [数据库](docs/DATABASE.md) | V1–V2 表结构、迁移、事务和恢复检查 |
| [开发顺序](docs/TASKS.md) | M0–M7 交付与验收条件 |
| [测试计划](docs/TEST_PLAN.md) | 已验证范围与待执行用例 |
| [术语](GLOSSARY.md) · [开发规范](AGENTS.md) · [变更记录](docs/CHANGELOG.md) | 领域语言与协作流程 |
