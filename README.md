# myEvent

[全部指令与参数](docs/COMMANDS.md) · [定点计时操作](docs/COMMANDS.md#离开起点计时) · [myBASIC 教程](docs/MYBASIC_TUTORIAL.md)

让普通玩家在 Minecraft Paper 单服里用通用组件自己办活动。目标是从空白活动搭出「任选三处打卡」或随机 5×5 Bingo，玩法名称不参与程序判定。

**当前版本 0.1.0-SNAPSHOT · M7 已完成隔离服联测。** 主持人可以按打卡数量、位置组合或离开起点后到达终点设置完赛条件。每场每人只记录首次达标的用时，重启保留成绩。主持人可预存物品，设置完赛奖和名次奖。无需 Vault 或 myVoucher。

可用原发布命令或 [myBASIC v1](docs/MYBASIC.md) 描述活动规则，二者共用 V4 条件与 V5 奖品记录。V6 支持用 GUI 或书与笔保存活动版本，发布后仍可查阅原文。

## 在测试服试用

需要 Java 25 和 Paper 26.4.1。在 Windows 上执行以下命令，其他系统用 `./gradlew` 替换 `.\gradlew.bat`。首次构建需要访问依赖仓库。

```powershell
.\gradlew.bat clean test
.\gradlew.bat build
```

停服后把 `build/libs/myEvent-0.1.0-SNAPSHOT.jar` 放进 `plugins/`。启动后确认出现 `[myEvent] SQLite ready: schemaVersion=6`。以普通玩家身份输入 `/myevent create 主城探索`，记下系统生成的编号。以下以 `0K7M2Q` 为例。

| 命令 | 行为 | 权限（默认开放） |
| --- | --- | --- |
| `/myevent help` | 查看语法，控制台也可用 | `myevent.view` |
| `/myevent select [编号]` | 选择或切换当前活动，省略编号查看当前选择 | `myevent.view` |
| `/myevent unselect` | 取消当前选择 | `myevent.view` |
| `/myevent create [名称]` | 新建空白草稿，名称可省略 | `myevent.create` |
| `/myevent list` | 列出自己的草稿与最新版本 | `myevent.view` |
| `/myevent info 0K7M2Q` | 按编号查询自己的草稿 | `myevent.view` |
| `/myevent rename 0K7M2Q 城市寻宝` | 编号不变，名称变化时追加版本 | `myevent.edit` |
| `/myevent copy 0K7M2Q` | 复制最新草稿，取得新编号，从 v1 开始 | `myevent.create` |
| `/myevent delete 0K7M2Q confirm` | 删除自己的草稿并永久保留已用编号 | `myevent.edit` |

名称限 1–40 个纯文本字符。输入编号时忽略大小写，允许分隔连字符及 O/0、I/L/1 混用。知道编号不能查看其他玩家的草稿。有当前场次的活动须先取消或结束该场，才能删除草稿。

### 连续操作同一活动

输入 `/myevent select 0K7M2Q`，收到选中提示后，下文命令中的活动编号就可以省略。例如主持人可以依次输入以下命令。

```text
/myevent select 0K7M2Q
/myevent info
/myevent point list
/myevent edit
/myevent unselect
```

玩家选择可见场次后，可用 `/myevent join` 预览、`/myevent join confirm` 确认报名、`/myevent start` 开始和 `/myevent status` 查进度。场次号、版本号、数量和确认词仍按原语法填写。显式指定另一编号只影响当次命令。`claim`、`point tool` 和 `point stop` 等不带活动编号的命令不变。

可以选择自己的草稿、可见的当前场次对应的活动或参加过的活动。选择只在本次在线期间生效，切换失败或删除选中的草稿后会清空。每条命令仍检查权限和归属。

若参数可能与编号混淆，可用 `.` 代表已选编号。例如 `/myevent rename . Center Gate` 或 `/myevent rank . 123456 2`。发布等命令中的 `sphere`、`strict`、`invite`、`shared`、`finish`、`places` 小写时优先作为选项，同名编号请按系统显示的大写形式输入。

## M6 从空白创建活动

输入 `/myevent create` 新建并打开编辑器。带名称的 `create` 沿用原有聊天回复，输入 `/myevent edit 0K7M2Q` 打开自己的草稿。下文请替换活动编号。编辑需要 `myevent.edit`，发布和场次管理另需 `myevent.manage`。

1. **先保存地点。** 点击铁锭开启选区，手持铁锭左击方块选中心，或左右击两个角。再打开编辑器，选择球形或两角选区。半径每次调节 0.5 格，默认 1 格。自动命名 P1、P2 等。地点列表可右击后确认移除。每次增删单独保存并重新载入。自定义地点名仍可用下方 `point` 命令。
2. **组合规则。** 左键增加或切换，右键反向。任选三处打卡时保留 ALL，点击数量阈值三次。搭建随机 5×5 活动时，可先标出 40 处地点，过滤后至少 25 处才显示网格按钮。选网格，保留 STANDARD，依次点横行、竖列、主对角线和副对角线，得到 12 组位置。再次点击可移除整类位置组。也可用 `/myevent edit 0K7M2Q list 8 pattern 1,2,5+1,3,6` 载入指定参数后继续编辑。
3. **设置场次。** 选择严格传送、邀请、晚报、容量、全场与个人限时。时限按分钟调整，0 表示不限。奖励页默认取主手物品的种类与数量，也可选择其他快捷栏样本。点击设置完赛奖或依次追加名次奖，右击清除完赛奖或移除最后一个奖位。选择样本不扣物品，发布前另用 `deposit` 足额预存。
4. **预览、模拟、保存。** 悬停左右两本书对照已存配置与本次配置，点击可查看源码。模拟窗口点击位置切换命中，查看同时满足的组号，点击结果重置。模拟不产生报名、抽样、成绩或物品交付。返回预览，在 60 秒内确认保存。配置变化时生成新版本。关闭窗口或改用其他入口会放弃未保存编辑。
5. **发布并管理。** 点击信标核对已保存版本，再点确认发布。发布只使用已保存配置。时钟打开当前和历史场次，包含分享、邀请、名单进度、开赛、关闭报名、暂停、恢复、取消、结算和榜单。结束和取消需再次确认。参赛者使用 `/myevent browse` 查看公开或有资格查看的当前场次，选择活动后预览报名，在聊天栏确认。开始后查看本人位置进度和成绩。

### 用书与笔编辑

初次使用可以跟着 [myBASIC v1 主持人入门](docs/MYBASIC_TUTORIAL.md) 建立四个地点，完成一场任选三处的比赛。

- 主手拿已写好、未签名的书与笔。名称按钮读取第一页作名称（最多 40 字符），后续页合并为说明（最多 512 个 UTF-16 单元），作为普通文本。规则按钮才会编译书中内容，原书保持不变。转交书本不转移草稿权限。
- 在编辑器选择规则书，或直接输入 `/myevent book 0K7M2Q`，后者使用已存的分配设置。BOOK 只用冒号分句，换行和换页当作空格。下面两行可分别写入两页。

```text
PROGRAM Trip:DIM V AS SET:ON ENTER Sites:ADD TARGET TO
V:IF COUNT(V)>=3 THEN:COMPLETE:END IF:END ON:END
```

- 错误会提示页、行、列和语句号，原版本不变。GUI 改写条件会生成等价 LINE 源码。用 `/myevent source 0K7M2Q` 查看当前源码，追加版本号查看历史，追加 `run 18` 查看第 18 场归档源码。旧版和直接使用 `publish` 参数的场次没有源码。

## M1 地点选择与试跑

使用自己的草稿编号和 `myevent.edit` 权限，准备一块普通铁锭。以下命令中的编号、地点名和半径均可替换。

1. 输入 `/myevent point tool` 开启选择。主手持铁锭左击目标方块，输入 `/myevent point sphere 0K7M2Q 3 广场`，以该方块中心建立半径 3 格的球形区域。
2. 在另一个位置用铁锭左击第一角、右击第二角，输入 `/myevent point box 0K7M2Q 拱门`。两角方块都包含在内。用同一条 `point tool` 命令关闭并清空选择。换世界或离线也会关闭。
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

## M3 举办正式场次

先在草稿中建立地点。假设编号为 `0K7M2Q`，主持人已建立 8 个地点，可以这样举办第一场。

| 操作者 | 命令 | 结果 |
| --- | --- | --- |
| 主持人 | `/myevent publish 0K7M2Q list 3 capacity 8` | 冻结当前版本，从 8 个地点抽取 3 个，最多 8 人报名 |
| 主持人 | `/myevent share 0K7M2Q` | 点击复制带编号的加入命令 |
| 玩家 | `/myevent join 0K7M2Q` | 查看场次、主持人、时限和移动规则，60 秒内点击确认或输入提示中的命令 |
| 主持人 | `/myevent launch 0K7M2Q` | 整场开赛，默认仍可报名 |
| 玩家 | `/myevent start 0K7M2Q` | 揭晓目标。定点计时规则进入待跑，其他规则开始个人计时 |
| 玩家 | `/myevent status 0K7M2Q` | 查看本场状态、个人用时、首次违规与打卡进度，已完成的目标标有 ✓ |
| 主持人 | `/myevent pause 0K7M2Q`、`/myevent resume 0K7M2Q` | 整场暂停或恢复。暂停期间不能报名、开始或打卡，恢复时已在区域内须离开再进入 |
| 主持人 | `/myevent close 0K7M2Q` | 开赛后关闭新报名，已报名玩家仍可开始 |
| 主持人 | `/myevent end 0K7M2Q` | 结束进行中或已暂停场次。开赛前用 `/myevent cancel 0K7M2Q` 取消 |

主持命令要求 `myevent.manage` 和活动归属，参赛命令要求 `myevent.join`，两项权限默认开放。主持人参赛也要确认报名。重复报名或开始不会重抽，玩家重登后自动恢复。个人断线和死亡不停止计时，整场暂停和正常停机不计时。修改草稿只影响下次发布。复办沿用活动编号，取得新的场次 ID，需重新报名。

### 发布参数

直接执行 `publish` 按本次命令的参数发布。若要沿用编辑器已保存的完整配置，请在 GUI 中确认发布。参见[发布参数表](docs/COMMANDS.md#发布参数)。

```text
/myevent publish <编号> [list <数量>|grid] [sphere|box] [shared|individual] [strict] [invite] [early] [capacity <人数>] [duration <秒>] [personal <秒>] [set <数量>|pattern <位置组>] [finish <物品>:<数量>] [places <物品>:<数量>,...]
```

- 不指定布局时按名称顺序分配全部符合条件的地点。指定 `list` 或 5×5 的 `grid` 时，默认全场共享无放回抽样、每人独立洗牌。加 `shared` 共用顺序，或加 `individual` 各自抽取和洗牌。可用 `sphere` 或 `box` 过滤，数量不足拒绝发布。
- `strict` 记录首次传送违规，下车和离床除外。任何模式下传送都不触发打卡。严格模式下违规者保留成绩和完赛奖，失去排名和名次奖资格。
- `invite` 限邀请报名。发布后用 `/myevent invite 0K7M2Q <在线玩家名或UUID>` 添加本场邀请。主持人可直接报名。确认命令为 `/myevent join 0K7M2Q confirm <场次ID>`，手动省略 ID 时确认最近一次有效预览。换场或断线后须重新预览。
- `early` 只允许开赛前报名。默认容量为 100 人。整场时限 `duration` 从开赛算，个人时限 `personal` 在普通规则下从 `start` 算，定点计时从首次有效离开起点算，默认均不限时。时限和人数须为正整数。整场到期停止接受报名与打卡，后台定期标记完成。个人超时只停止该玩家打卡。
- 例如 `/myevent publish 0K7M2Q grid sphere shared invite duration 3600 personal 900` 要求至少 25 个球形地点。受邀者共用同一张网格，全场一小时，每人最多 15 分钟。

## M4 设置完赛条件

在发布命令中选择一个完赛条件。省略条件会沿用 M3 的行为，只记录打卡进度。报名预览会展示规则，个人开始后才揭晓目标。

| 发布命令 | 达标方式 |
| --- | --- |
| `/myevent publish 0K7M2Q set 3` | 保留全部地点，任意打卡 3 个不同目标即完赛。草稿有 8 个地点时即为 8 选 3 |
| `/myevent publish 0K7M2Q list 8 set 3` | 先随机分配 8 个地点，再从个人分配中完成任意 3 个 |
| `/myevent publish 0K7M2Q list 8 pattern 1,2,6+3,5,8` | 完成位置 1、2、6，或者完成位置 3、5、8。两组之间可以共享位置 |
| `/myevent publish 0K7M2Q grid pattern rows+columns+diagonals` | 用 5 行、5 列、2 条对角线生成 12 组，完成任意一组即完赛 |

位置按个人列表或网格从 1 开始编号。网格从左到右逐行编号，中心为 13。逗号连接一组内的必需位置，`+` 分隔可任选的组，表达式中不加空格。网格支持 `rows`、`columns`、`main`（主对角线）、`anti`（副对角线）和 `diagonals`（两条对角线）。例如 `pattern rows+1,7,8` 同时接受任一整行或自定义的一组位置。

阈值和位置不得超过实际分配数量。位置组不得为空、组内不得重复位置、各组不能完全相同。每条规则最多 64 组，累计最多引用 1024 个位置。打卡顺序不限，重复打卡不计数。

首次达标后个人用时和进度锁定，其他玩家可以继续比赛。一次命中多组时只产生一条成绩，列出所有命中组的编号。当前场次用 `/myevent status 0K7M2Q` 查看进度。场次结束或复办后，用 `/myevent result 0K7M2Q 6` 查看自己的第 6 场成绩，编号和场次 ID 请换成实际值。此命令使用 `myevent.join` 权限。

## M4.2 用 myBASIC v1 预览和发布

如需从离开起点计时到进入终点，参见[定点计时示例](docs/MYBASIC.md)。

主持人使用 `myevent.manage` 权限输入 `/myevent rule <编号> [发布参数] <line|book> <源码>`。可选参数与 `publish` 相同，但不再填写 `set` 或 `pattern`。先选择布局，再输入源码。以下命令各占一行，编号请换成自己的活动编号。

```text
/myevent rule 0K7M2Q line PROGRAM Trail:DIM V AS SET:ON ENTER Sites:ADD TARGET TO V:IF COUNT(V)>=3 THEN:COMPLETE:END IF:END ON:END
/myevent rule 0K7M2Q list 8 book PROGRAM Trail:DIM V AS SET:ON ENTER Sites:ADD TARGET TO|V:IF ALL(V,SLOTS(1,2,5)) OR ALL(V,SLOTS(1,3,6)) THEN:COMPLETE:END IF:END ON:END
```

第一条等价于 `publish 0K7M2Q set 3`。第二条等价于 `publish 0K7M2Q list 8 pattern 1,2,5+1,3,6`。BOOK 命令用 `|` 模拟翻页，页边界相当于一个空格。两种示例都用冒号分句。省略从 `IF` 到 `END IF` 的整个部分即可只记录进度。客户端命令长度可能小于编译器上限。

1. 预览会列出草稿版本、分配数量、筛选与抽取模式、达标条件。预览不会抽取真实分配或写入场次。错误会标出页、行、列和语句号，均从 1 开始。
2. 确认无误后，在 60 秒内点击提示或输入提示中的 `/myevent publish <编号> rule <确认码>`。只保留本人最近一次成功预览，退出或重启后须重新预览。修改草稿后，旧确认无法发布。
3. 发布后照常使用 `share`、`join`、`launch`、`start` 等命令。直接用 `rule` 确认发布会把源码归档到该场次，保留原草稿。要保存为可复用的草稿，请用编辑器。

## M5 排名和奖励

不设奖时沿用原命令，无需预存。主持人或本场参赛者用 `/myevent rank 0K7M2Q 6 [页码]` 查看第 6 场的榜单，每页 10 人，需 `myevent.join`。未结束时名次仍可能变化。按个人有效用时的毫秒数升序，成绩相同并列，如 1、2、2、4。超时未完赛和严格模式违规者不上榜。主持人可以参赛上榜，不占奖品名额。

### 设置奖品

主持人需要 `myevent.manage`。假设草稿已设置至少三个地点，上限 20 人，完赛每人 2 个钻石，前三个奖位另得 3、2、1 个下界合金锭。

```text
/myevent deposit 0K7M2Q diamond 40
/myevent deposit 0K7M2Q netherite_ingot 6
/myevent stock 0K7M2Q
/myevent publish 0K7M2Q capacity 20 set 3 finish diamond:2 places netherite_ingot:3,netherite_ingot:2,netherite_ingot:1
```

- 每次预存或取回 1–2304 件。生存或冒险模式下从背包储物格操作，排除副手、装备栏、改名、附魔及其他与原版默认物品不同的数据。按原版材质名输入，不接收兑换券。库存按活动隔离。可用 `/myevent withdraw 0K7M2Q diamond 2` 取回未冻结部分，删除草稿前应取空。
- `finish` 和 `places` 可分别省略。每个奖位指定一种物品和 1–64 件，按顺序最多 32 个名次奖位且不超过人数上限。用 myBASIC 时把奖品参数写在 `line` 或 `book` 前。预览不扣库存。发布要求有完赛条件，按人数上限预留完赛奖，另加全部名次奖。同材质合计，缺一件都无法发布。超额库存保持可取。
- 报名预览会列出奖品。完赛奖在达标后尝试交付。正常到期、提前结束或暂停后结束时，按合格玩家的实际用时、达标顺序分配名次奖。两奖可叠加。并列不增加名额。12 位合格玩家完赛时，本例分配 24 个钻石及 6 个锭，返还主持人 16 个钻石。开赛前取消则返还本场全部预留物品。

### 查收与核查

`/myevent claim` 列出本人的待领取项。按提示用 `/myevent claim <领取ID>` 领取，超过十项用 `/myevent claim after <最后一个ID>` 翻页。领取与自动收取均需 `myevent.claim`（默认开放），仅限生存或冒险模式。离线、背包已满或仅装下一部分时，余量保留到下次手动领取。待领取物品不落地、不退给他人，复办或删除草稿不影响归属。

若提示操作已锁定，请把操作号交给服主。控制台用 `myevent review` 查询处理中的操作，核实交付证据后按[数据库核查流程](docs/DATABASE.md)处理。操作号和领取 ID 分属不同记录。异常停机导致计时存疑时，名次奖和该场结余暂缓结算。

## 配置与数据

首次启动生成 `plugins/myEvent/config.yml`，默认每人最多 5 个草稿，1 场进行中或已暂停的活动（`limits.running-per-owner`），每个草稿最多 100 个地点（`limits.points-per-draft`，M0 旧配置缺少时取默认值），SQLite 忙等待 5000 毫秒。支持简体中文和英语，默认跟随玩家客户端，其他语言与控制台回退到 `zh_CN`。配置变更后重启。数据保存在 `plugins/myEvent/data/myevent.db`，备份时请正常停服后复制整个数据目录。

## 文档

| 资料 | 内容 |
| --- | --- |
| [指令手册](docs/COMMANDS.md) | 玩家、主持人及控制台的语法、参数、权限和示例 |
| [产品规则](docs/PRD.md) | 组合玩法、分享编号、报名、暂停和奖品 |
| [架构与数据](docs/ARCHITECTURE.md) | 组件、空间索引、线程与恢复 |
| [数据库](docs/DATABASE.md) | V1–V6 表结构、迁移、事务和恢复检查 |
| [开发顺序](docs/TASKS.md) | M0–M7 交付与验收条件 |
| [M7 联测报告](docs/M7.md) | 12 人打卡、集中发奖、中断恢复及性能边界 |
| [测试计划](docs/TEST_PLAN.md) | 已验证范围与待执行用例 |
| [术语](GLOSSARY.md) · [开发规范](AGENTS.md) · [变更记录](docs/CHANGELOG.md) | 领域语言与协作流程 |
