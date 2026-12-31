# myBASIC 语言与内部规则模型

**M4.2 已实现 v1 内存编译、命令预览与 V4 兼容。** myBASIC（草案名 MEBASIC）是主持人配置活动的声明式语言。本文规定 v1 接受的全部语法。早期草案用于收集需求，其中的程序不能直接作为兼容性用例。当前可用命令见[指令手册](COMMANDS.md)。

第一次编写规则请先看 [myBASIC v1 主持人入门](MYBASIC_TUTORIAL.md)。

## 1. 从规则到比赛

主持人先选定地点、过滤、抽样、洗牌和布局，再用 GUI 或 myBASIC 描述什么情况下完赛。可用命令提交 LINE 或 BOOK 文本。M6 已提供 GUI、书与笔和源码保存，两种入口编辑同一个条件，切换入口时展示等价预览。替换已有条件前展示差异并由主持人确认。只记录进度也是明确选项，编译失败绝不能清空原条件。

例如将八个地点全部分配到列表，任意三个不同地点即完赛。LINE 输入如下。

```basic
PROGRAM Trail
DIM Visited AS SET
ON ENTER Sites
  ADD TARGET TO Visited
  IF COUNT(Visited) >= 3 THEN
    COMPLETE
  END IF
END ON
END
```

BOOK 可以把同一规则写在一页或多页中。

```basic
:PROGRAM Trail:DIM Visited AS SET:ON ENTER Sites
:ADD TARGET TO Visited:IF COUNT(Visited) >= 3 THEN
:COMPLETE:END IF:END ON:END
```

两者都得到 `Goal.Count(3)`。依次有效进入 A、B、A、C，第三次进入没有新增打卡，进入 C 时首次达标。名字 Trail 不参与判定。

若要在 5×5 网格上完成第一行或主对角线，将条件行换成以下语句。

```basic
IF ALL(Visited, SLOTS(1,2,3,4,5)) OR ALL(Visited, SLOTS(1,7,13,19,25)) THEN
```

这会生成 `Goal.Pattern([{1,2,3,4,5},{1,7,13,19,25}])`。位置按个人分配从 1 编号。最后打卡位置 1 若同时补齐两组，记录组号 [1,2] 和一条成绩。GUI 的行列工具也先展开为相同的位置组。

### 离开起点计时（RulePlan 2）

先创建同一世界内互不重叠的地点 place1、place2。使用默认 ALL 分配，筛选后两个名称须能唯一匹配。名称遵守下文标识符规则，忽略大小写。其他地点不参加本次分配。固定语法如下，程序名和两个地点名可替换。

```basic
PROGRAM Race
ON LEAVE place1
    START TIMER
END ON
ON ENTER place2
    STOP TIMER
    COMPLETE
END ON
RANK BY TIMER ASC
END
```

命令示例（替换活动编号，预览后按提示确认）。书与笔使用 line 后的冒号分隔源码。

```text
/myevent rule 0K7M2Q line PROGRAM Race:ON LEAVE place1:START TIMER:END ON:ON ENTER place2:STOP TIMER:COMPLETE:END ON:RANK BY TIMER ASC:END
```

报名并执行 `/myevent start 0K7M2Q` 后待跑。起点内到外的首次有效移动计为位置 1，同时启动个人计时和个人限时。起跑前进入终点无效，折返不重置。之后进入或穿过终点计为位置 2 并立即完赛。同段起跑和完赛记 0 毫秒。按毫秒升序并列排名。整场限时、暂停、断线和传送沿用[产品规则](PRD.md)。

固定结构不可混用 SET、其他事件或自定义排序。编译时分别匹配两个名称，运行时使用区域索引，最多判断两个端点。冻结模型 2 使用 LEAVE_THEN_ENTER 和 Timer(from,to)，沿用个人去重和首次完赛。模型 1 的已有规则保持原义。

## 2. v1 输入契约

编辑器显式指定模式。LINE 用换行或冒号分隔语句，BOOK 只用冒号分隔，换行和分页均视为一个空格。两种模式都忽略首尾及连续分隔产生的空语句。关键字和标识符按 ASCII 忽略大小写。标识符匹配 `[A-Za-z][A-Za-z0-9_]{0,31}`，不得占用本版关键字或内置名。数字为十进制正整数，无符号、无前导零，溢出报错。仅允许可打印 ASCII、制表和换行，拒绝其他控制字符。中文名称和说明使用独立文本字段。

下列文法每个引号内的完整语句独占一个分隔段，尖括号表示替换项。标点两侧允许空白，相邻单词必须分隔。方括号为可选，花括号为重复。

```text
program   = collection | timer
timer     = "PROGRAM <name>" "ON LEAVE <from>" "START TIMER" "END ON"
            "ON ENTER <to>" "STOP TIMER" "COMPLETE" "END ON"
            "RANK BY TIMER ASC" "END"
collection = "PROGRAM <name>" "DIM <set> AS SET" "ON ENTER Sites"
            "ADD TARGET TO <set>" [finish] "END ON" "END"
finish    = "IF <condition> THEN" "COMPLETE" "END IF"
condition = "COUNT(<set>) >= <n>" | group { "OR" group }
group     = "ALL(<set>, SLOTS(<n>{,<n>}))"
```

- `Sites` 固定指向该玩家本场已分配目标，`TARGET` 由服务端有效命中提供。`<set>` 的所有引用必须解析为唯一声明的个人集合。它是已打卡目标的视图，按场次和玩家隔离。`ADD` 表示首次打卡，条件读取包含本次命中的集合。无需另存变量。
- `SLOTS` 是本次设计新增的选择器，将显式位置映射为该玩家对应的目标集合。组内全部满足，组间任一满足。拒绝空组、组内重复位置、相同成员的重复组、越界位置及不可达阈值。保留组声明顺序。省略整个 finish 得到 `Goal.None`。
- 接受上述集合结构或第 1 节的固定计时结构。拒绝额外事件、嵌套、循环、命令、动态调用、外部读写及未知语句。通用变量、算术、通用计时器、消息、团队状态和其他事件留待单独设计。禁止用 `RECORD` 指定成绩或用 `PAY`、`ISSUE`、`REDEEM` 操作资产。不能识别的内容一律报错。
- 初始编译预算为每份源码 16 KiB（UTF-8，含分页分隔）、4096 个词法单元、32 个非空语句。扫描时逐项限流，超限立即终止。沿用 [Goal](../src/main/java/dev/myevent/domain/Goal.java) 的 64 组、累计 1024 个位置上限及布局容量校验。书本实际可输入量还受客户端限制。

## 3. 编译与内部模型

[BasicCompiler](../src/main/java/dev/myevent/domain/basic/BasicCompiler.java) 及 [RulePlan](../src/main/java/dev/myevent/domain/RulePlan.java) 是纯 Java 实现，不依赖 Bukkit、SQL 或随机源。

| 阶段 | 输入与输出 | 约束 |
| --- | --- | --- |
| 输入 | Source(mode, pages, languageVersion) → Token 列表 | 保留页、行、列和语句号，均从 1 开始 |
| 解析 | Token 列表 → Program AST | 完整消费输入，保留节点来源范围，拒绝尾随内容 |
| 绑定 | Program + RuleContext → BoundRule | 上下文含活动 UUID、草稿版本、布局和分配配置。校验引用、集合类型、实际容量与资源预算 |
| 归一化 | BoundRule → RulePlan | 只生成下表列出的不可变值。GUI 和旧命令通过同一构造与校验入口 |
| 诊断 | 任一失败 → Diagnostic(code, span, arguments) | 失败无计划，无副作用。界面通过双语 i18n 键和命名参数显示，输入按字面呈现 |

`BasicCompiler.compile(source, context)` 返回 `RulePlan`，失败抛出 `Diagnostic.Failure`，用 `diagnostic()` 取得错误码、来源范围和命名参数。范围包含起点、不包含终点。换行支持 LF、CRLF，制表符占一列。分页在字节预算中占一个字节。LINE 多页输入按页分句，BOOK 跨页只分隔单词。关键字、标识符、数字及标点各计一个词法单元，`>=` 为一个单元，语句分隔符与空白不计。仅非空语句占用语句号。

[主持人命令](../README.md)通过 `rule` 接收输入，BOOK 模式下命令层先按 `|` 切为书页。竖线只用于传输分页，不属于 v1 语法。界面不执行程序名或文本中的任何命令。预览和确认都在数据库工作线程内使用只读的输入快照，编译器本身不访问数据库。

**RulePlan 模型 1** 描述集合打卡和达标。**模型 2** 以 `LEAVE_THEN_ENTER` 触发 `Timer(from,to)`，结果固定为 `FIRST_FINISH`。两者均使用 myBASIC v1 源码。既有场次配置继续持有地点、分配策略、布局、移动策略和时限。计划和这些配置共同绑定到同一冻结版本。

| 字段 | 合法值 | 运行含义 |
| --- | --- | --- |
| modelVersion | 1 或 2 | 标识内部结构及语义，独立于源码版本和数据库版本 |
| trigger | FIRST_ASSIGNED_ENTER / LEAVE_THEN_ENTER | 模型 1 记录首次进入，模型 2 按顺序记录离开与到达 |
| progress | DISTINCT_TARGETS_PER_PLAYER_RUN | 使用既有个人打卡事实和目标到位置映射 |
| goal | None / Count(minimum) / Pattern(groups) / Timer(from,to) | 复用 Goal.validate 和 Goal.evaluate，组内位置升序规范化，组间不重排 |
| outcome | PROGRESS_ONLY / FIRST_FINISH | None 仅对应前者，其余仅对应后者，由 goal 派生 |

编译器无权查询任意玩家或改变游戏状态。预览使用模拟数据，不抽取正式分配。发布时服务端重新检查管理权限、UUID 归属和草稿版本，按同版配置重新编译并校验计划。过期预览要求重新确认。源码改动和 GUI 改动不得各自维护一份生效条件。GUI 改写后可按规范格式重新生成等价源码，不保证保留原排版。

## 4. 冻结、恢复与 M5 接口

- M4.2 提供内存编译和旧配置适配。V4 的既有 Goal 可无损映射到 v1，缺少源码的旧场次继续按原条件运行。M6 的 V6 迁移为编辑稿保留输入模式、页边界、原文和语言版本。发布时另存模型版本、计划字段及可用的场次源码。变更存储前按[数据库说明](DATABASE.md)追加迁移并验证升级、回滚及重启。
- 恢复只读冻结计划及实际分配，禁止用新编译器重编历史源码或重新抽样。未知模型版本、损坏引用或非法组合阻止相关场次继续处理并提示核查，不得降级成无条件或只记进度。
- 移动监听沿用区域索引。未命中不执行规则。命中进入数据库串行队列，复查场次、代次、状态、个人开始、截止、分配及完赛事实。仅首次新增打卡后按个人位置集合求值。沿用 [FinishStore](../src/main/java/dev/myevent/repository/FinishStore.java) 的事务，进度、首次成绩与时钟检查点一并提交。提交后主线程通知。重复、迟到或回滚的操作不得触发奖励。
- M5 读取已提交的场次 ID、玩家 UUID、有效用时、达标顺序、命中组号及独立资格记录。排名、完赛奖与名次奖由冻结政策决定。结算可从数据库重查漏处理的成绩，按场次、受益人、奖励规则和奖励项去重。交付前记录意图，结果不明待核查。规则中不携带物品、金额、受益人或兑换券条款。

扩展语言前须说明新增类型、最坏计算量、权威数据来源、版本兼容与失败恢复，并补充[验收用例](TEST_PLAN.md)。仅增加语法糖且可无损映射时允许沿用模型版本。运行语义变化须另立模型版本。
