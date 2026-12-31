# myEvent 数据库

`plugins/myEvent/data/myevent.db` 只供本插件使用。单个 `myEvent-database` 后台线程独占一条 SQLite 连接，启用外键、WAL、同步级别 FULL 和可配置的忙等待。队列最多容纳 128 个待处理请求。初始化中或队列已满时立即提示稍后再试。停服停止接收，等待队列清空并关闭连接，超时报告错误。

## 迁移与数据

[Database.java](../src/main/java/dev/myevent/database/Database.java) 在事务中用 `PRAGMA user_version` 管理版本。版本 0 创建表、索引并升至 1，版本 1 校验旧列后追加 checkpoints 并升至 2，版本 2 追加 [V3 场次表](../src/main/java/dev/myevent/database/RunSchema.java)和索引。版本 3 追加 [V4 条件与完赛表](../src/main/java/dev/myevent/database/FinishSchema.java)，版本 4 追加 [V5 奖品表](../src/main/java/dev/myevent/database/PrizeSchema.java)及报名名称，版本 5 追加 [V6 编辑器和冻结计划](../src/main/java/dev/myevent/database/EditorSchema.java)并回填旧场次，版本 6 启动时复核必需列。整个升级在同一事务完成，M0 草稿初始地点列表为空。未知版本或迁移失败时关闭连接并禁用插件。后续变更应添加新版本，禁止直接清空旧库。

| 表 | 约束与用途 |
| --- | --- |
| events | id 为内部 UUID，owner_uuid 标记主持人。code 全表唯一且限规范六字符。可编辑草稿保持 DRAFT，正式状态由 runs 管理。deleted_at 非空的草稿对业务不可见但保留编号 |
| event_versions | 复合主键 (event_id, version)，外键指向活动，每版保存名称与时间。草稿读取最大版本，场次精确引用发布版本 |
| checkpoints | V2 新增。主键 (event_id, version, name)，外键引用 event_versions。保存世界 UUID、两组三维坐标和半径。球形两点均为球心，半径为正。长方体以最小角和最大边界表示，半径为 0 |

地点由 [CheckpointStore](../src/main/java/dev/myevent/repository/CheckpointStore.java) 批量保存。增加或移除地点都会生成完整的新版本，和版本行同事务提交。改名继承地点，复制草稿将当前地点写入新活动的 v1。旧版本不受后续编辑影响。选择状态、试跑命中与试跑传送违规均为临时数据，不创建场次或成绩。

[DraftRepository.java](../src/main/java/dev/myevent/repository/DraftRepository.java) 在同一 IMMEDIATE 事务内检查草稿上限，插入活动并写入 v1。只对编号冲突重试，最多 10 次。复制需要源草稿归属校验，使用全新 ID 与编号。改名时只追加有变化的新版本。删除只允许主持人操作未删除的草稿，保留版本历史，不再占用草稿额度。

## V3 场次与报名

| 表 | 约束与用途 |
| --- | --- |
| runs | 数字 ID 独立于活动编号。外键引用 (event_id,version)，保存发布时主持人名称、布局、分配模式、筛选、传送策略、报名规则、容量和两类时限。部分唯一索引限制同一活动最多一个 PUBLISHED、RUNNING 或 PAUSED 场次 |
| run_targets | 按场次保存有序目标 ID。共享模式写入实际共享结果，独立抽取写入完整过滤候选集。目标在本场唯一 |
| invitations | 按场次与受邀玩家 UUID 去重，复办不继承 |
| participants | 以场次、玩家 UUID 为主键，记录报名时间、个人开始时的场次有效毫秒数和首次违规。未开始时 started_ms 为空 |
| assignments | 每场每人每位置唯一，同一目标不得重复出现，引用参赛记录和本场目标。首次有效打卡把 reached_ms 从空更新为场次有效毫秒数 |
| run_history | 发布、状态切换、关闭报名、到期和异常恢复记录。保存操作时的系统时间与有效耗时。异常恢复另存上次检查点系统时间 |

[RunRepository](../src/main/java/dev/myevent/repository/RunRepository.java) 同事务验证主持人、草稿版本、地点、布局和当前场次，保存场次与共享结果。草稿版本只追加，正在举办时可编辑但不能删除。开赛检查主持人进行中和暂停场次数。取消和完成后保留历史，复办写入新行。

[Participation](../src/main/java/dev/myevent/repository/Participation.java) 在确认事务里重查当前场次、邀请、报名窗口、容量及已有记录，写入报名与个人有序 ID。重连按位置顺序读取，既不重新抽取也不重新洗牌。只有个人开始后才对玩家返回目标。打卡和违规另验场次 ID、状态代次、个人开始时间和时限，同一事务同步检查点。

[RunClock](../src/main/java/dev/myevent/repository/RunClock.java) 用 elapsed_ms 保存累计有效时间，anchor_ms 仅对当前进程的单调时钟有效。运行中每 100 个服务器刻提交检查点，开始、打卡、违规、切换状态和正常停服也会保存时间。停服或暂停清空锚点，重启仅为 RUNNING 场次建立新的锚点。停服前未清空的运行锚点触发 UNCLEAN_RECOVERY 记录和警告。恢复时不补算最后检查点之后的时间，服务器延迟和队列积压会放大误差，不能把检查周期当作误差上限。

## V4 条件与成绩

| 表 | 约束与用途 |
| --- | --- |
| run_conditions | 每场至多一行。threshold 为正整数或 position_groups 为显式位置集合，二选一。没有行时只记进度。升级时不给旧场次添加条件或补发成绩 |
| finishes | 以 (run_id, player) 为主键，(run_id, sequence) 唯一。引用冻结条件和个人分配中的最后一个目标。保存达标时的场次有效时间 finished_ms、个人用时 elapsed_ms、最后目标 target 和全部命中组号 matched_groups |

位置编码在组内按数字升序，用逗号分隔，组间用 `+` 分隔并保留声明顺序。例如 `1,2,6+3,5,8` 有两组，若命中第二组则 matched_groups 为 `2`。数量达标时该字段为空字符串。网格工具只在发布前展开，读库时不重新生成形状。

[FinishStore](../src/main/java/dev/myevent/repository/FinishStore.java) 在同一 IMMEDIATE 事务内用当前场次最大 sequence 加一分配达标顺序。身份、状态、代次、时限和是否已完赛均在写进度前复核。成绩插入失败会回滚触发它的打卡。普通规则用 `finished_ms - participants.started_ms` 计算个人用时。定点计时改为减去位置 1 的 `reached_ms`。两者的 `finished_ms` 都与最后目标的 `reached_ms` 相同。sequence 记录达标先后，M5 同毫秒时据此分配有限奖位。

恢复后可用 `/myevent result <活动编号> <场次ID>` 复核本人历史结果。查询同时匹配活动、场次与当前玩家 UUID，结果不随复办、结束或草稿软删除而改变。

### M4.2 兼容边界

M4.2 使用数据库版本 4。V4 的无条件行、正整数阈值、规范位置组分别映射为 RulePlan v1 的 None、Count、Pattern。V4 本身没有语言或模型版本列。模型 v1 的触发与进度语义固定，结果由条件派生，因此保存时仍只写原有字段。将来引入不兼容的模型需另做显式迁移。

编译预览只保留在内存中。恢复时读取冻结配置，不重编、不补算、不重新抽样。读取阈值防止整数截断，位置组检查规范编码、重复与越界，恢复个人分配时检查位置是否连续。损坏场次必须核查，不能将解析失败当成空条件。M4.2 不保存源码。V6 将已确认的源码纳入备份。

## V5 奖品与结算

升级不补发旧场次奖品，不改旧分配、条件、计时或成绩。participants 增加可空 display_name，仅用于显示，所有权仍按 UUID 核验。榜单从有效成绩复算，按冻结的计时规则核对个人耗时。

| 表 | 记录与约束 |
| --- | --- |
| prize_stock | 以活动和材质为键，保存尚未预留的实存余额。预存结果确认后增加，发布预留和提取时扣减。余额或未决预存阻止删除草稿 |
| prize_rules | 按场次和奖位冻结材质及数量，引用有完赛条件的场次。tier 0 为每份完赛奖，1–32 是依次分配的名次奖。预留总量等于容量乘完赛奖加各名次奖 |
| prize_grants | 领取 ID、活动、场次、受益人、材质、奖位、原数量与待领数量。同场、同人、同奖位及材质只记一次。-1 是场次返还，-2 是无场次的自由库存取回 |
| prize_ops | 操作号、活动、玩家、材质、数量、领取 ID、状态、时间与证据。领取 ID 为空表示预存。每笔领取最多一项未决操作 |

到账数量只在确认 DONE 后扣减 remaining。结算使用原始 amount 计算已分配数，满包、离线、待核查的数量不进入主持人返还。每场每种材质的预留总量应等于完赛奖、名次奖和场次返还的 amount 之和。run_history 的 SETTLED 与名次奖及返还同事务提交。运行中已有成绩的完赛奖会在重启时复查，重启不自动重试实物操作。自由库存可单独取回。

### 服主核查

1. 在服务器控制台执行 `myevent review` 列出最早 20 笔未决操作。INTENT 表示已提交意图，可能正在操作背包，不能人工结案。重启时残留的 INTENT 转入 REVIEW。存取物品时抛出异常也会请求转入 REVIEW。若结果写库失败，先检查服务器日志和数据库，正常重启后再查。
2. 对照操作号、UUID、物品、数量、时间、玩家数据备份与服务器日志。预存核对是否已从主持人扣除，奖励或返还核对是否已交给领取人。仅看当前背包不足以确定历史交付。没有可靠证据则保持冻结。
3. 仅在证据明确时用控制台 `myevent review <操作号> done <证据说明>` 确认整笔变更已发生，或 `myevent review <操作号> void <证据说明>` 确认完全未发生。前者记账，后者释放锁定，均不会直接改背包。部分变更不可整笔确认。每个 REVIEW 只接受一次核查结果。
4. 异常停机后核查 run_history 的 UNCLEAN_RECOVERY、检查点及个人时间。涉及名次奖的场次会暂缓名次奖和结余返还。确认计时可采用后，在控制台执行 `myevent review <场次ID> clock-checked`。系统记录 CLOCK_CHECKED，若已结束则在同一事务按原成绩结算。此命令不能修改成绩。

## V6 编辑稿与冻结计划

[EditorStore](../src/main/java/dev/myevent/repository/EditorStore.java) 负责版本查询和序列化。迁移只新增两张表，旧场次从 V4 条件映射出 v1 计划，标记为 LEGACY，保留原报名、分配、成绩及奖品账本。不从条件反推历史原文。

| 表 | 记录 |
| --- | --- |
| editor_versions | 外键对应活动 UUID 与配置版本，保存说明、布局、抽取与筛选、时限和资格选项、奖品规格、达标条件、模型版本、输入模式、语言版本及源码 |
| run_plans | 每场一行，保存模型版本、触发、进度、结果、规范条件、说明和源文档。普通参数发布标为 COMMAND，无源码。GUI 或 myBASIC 发布保留 LINE 或 BOOK |

名称、地点仍从对应版本读取。改名或增删地点继承本活动不晚于目标版本的最近一次编辑设置，复制草稿将生效设置复制到新活动 v1，不复制库存。修改地点后仍须按新容量校验。确认保存时在同一事务追加版本与地点、组件，配置未变时不重复建版。发布与保存分开，直接命令发布不会改写已存草稿。

规范条件以 `-` 表示只记进度，`C` 加整数表示数量，`P` 加 V4 编码表示位置组。物品配置使用逗号分隔的 `tier:material:amount`。成功编译的 v1 源码不允许换页控制字符 U+000C，因此可以用它保存页边界，读取时保留空页。运行时不读取源码，加载场次时用 V4 条件与模型版本、触发、进度、结果及规范条件交叉核对，缺失或不符拒绝执行。

## 备份和恢复

请同时保留对应时间点的玩家数据。只回滚一侧可能导致重复交付或物品丢失。正常停服并确认日志出现 `SQLite closed`，复制整个 data 目录，包括可能存在的 WAL 文件。恢复前保留当前目录的独立副本，停服状态下恢复同一时间点的数据文件。检查 `PRAGMA integrity_check` 返回 ok、`PRAGMA foreign_key_check` 无记录，重启后核对版本、编号与名称。不要通过改写 user_version 跳过失败的迁移。

## 离开起点计时（沿用 V6 表结构）

editor_versions 和 run_plans 的 model=2 使用 T起点名,终点名 编码，名称为 ASCII 标识符。冻结触发器为 LEAVE_THEN_ENTER，run_conditions.threshold=2。participants.started_ms 记录进入待跑的场次时刻。assignments 的位置 1、2 分别保存离开和到达的有效时刻，位置 1 未命中时个人计时尚未启动。恢复时读取位置 1，成绩为两次 reached_ms 之差。同段两次命中与成绩在同一事务写入。模型 1 保留原解释。
