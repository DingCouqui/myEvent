# myBASIC v1 主持人入门

适用于 myEvent M6。准备一块铁锭、一本未签名的书与笔。一个人也能练习，主持人可以报名和上榜，但不领取奖励。第一场建议不设奖。

**目标**　建四个地点，玩家任选三个打卡即可完赛。先在菜单模拟，再进场走一遍。下文用 `0K7M2Q` 代表你的六位活动编号，用 `18` 代表发布后显示的场次 ID。请替换成自己的值。

## 1. 建立地点

输入 `/myevent create 城镇漫游`，记下编号，再输入 `/myevent point tool` 开启选区。找四块在同一世界、彼此相距至少 8 格的地面方块。**每到一处先用主手铁锭左击地面，再输入对应的一条命令。**

| 左击的位置 | 随后输入 |
| --- | --- |
| 出生广场 | `/myevent point sphere 0K7M2Q 2 广场` |
| 石桥中央 | `/myevent point sphere 0K7M2Q 2 石桥` |
| 风车门口 | `/myevent point sphere 0K7M2Q 2 风车` |
| 钟楼门前 | `/myevent point sphere 0K7M2Q 2 钟楼` |

再次执行 `/myevent point tool` 关闭选区。用 `/myevent point list 0K7M2Q` 检查四个地点。第一次保留默认的 ALL，所有地点都分配给每位玩家。

## 2. 用书与笔写第一条规则

打开书与笔，把下面两行复制到书里。可以放在同一页，也可以每行一页。保留第二行开头的英文冒号，点击完成，**不要签名**。

```basic
PROGRAM Walk:DIM V AS SET:ON ENTER Sites:ADD TARGET TO V
:IF COUNT(V)>=3 THEN:COMPLETE:END IF:END ON:END
```

主手拿着书，输入 `/myevent book 0K7M2Q`。也可以打开 `/myevent edit 0K7M2Q`，点击「从主手书与笔预览规则」。如果还要调整布局或筛选，先在编辑器调整，再点书本按钮。

| 代码 | 对本场比赛的作用 |
| --- | --- |
| `PROGRAM Walk` | 给规则起名。改名不改变玩法 |
| `DIM V AS SET` | 用 V 表示本场这个玩家已经打卡的不同地点 |
| `ON ENTER Sites` | 只处理玩家有效进入自己获分配的地点 |
| `ADD TARGET TO V` | 将这次命中的地点计入 V，同一地点只计一次 |
| `IF COUNT(V)>=3 THEN` | 加入本次打卡后，检查不同地点的数量是否至少为 3 |
| `COMPLETE` | 首次达标时锁定个人成绩，其他人可以继续 |
| `END IF:END ON:END` | 依次结束条件、进入事件和整个程序 |

**BOOK 只用英文冒号分句。** 换页和换行都相当于空格，所以不能把 `TARGET` 这样的单词拆到两页。代码用英文字符和半角符号，中文名称与说明用编辑器的名称按钮单独填写。名称按钮读取第一页作名称，其余页作说明，请用另一份文本。

## 3. 模拟、保存、发布

1. 在预览里对照「已保存」和「本次预览」。确认分配了 4 个地点，条件为至少 3 个不同目标。若只看到 3 个目标，检查是否误选了 `list 3`。它会先抽出 3 个，玩家就必须全部完成。
2. 点击「模拟打卡」。依次点位置 1、2，应当未达标。再点 4，应当达标。再次点击已亮位置会在模拟器中取消选中，实跑重复进点只会忽略。模拟不会报名、计时或扣除物品。
3. 返回预览，在 60 秒内点「确认保存」。看到新版本号后，点信标「发布已保存版本」，核对条件后再次确认发布。**保存只更新草稿，发布才产生场次。** 关闭界面会丢弃未保存的编辑。
4. 记下场次 ID。不要再执行裸命令 `/myevent publish 0K7M2Q` 来发布已存规则。该命令按本次传入的参数发布，省略条件只记进度。

## 4. 自己跑完一场

| 顺序 | 操作者 | 输入 |
| --- | --- | --- |
| 1 | 主持人，可选 | `/myevent share 0K7M2Q` |
| 2 | 每位参赛者 | `/myevent join 0K7M2Q`，阅读规则后在 60 秒内点击确认，或输入 `/myevent join 0K7M2Q confirm` |
| 3 | 主持人 | `/myevent launch 0K7M2Q` |
| 4 | 每位参赛者 | 在区域外输入 `/myevent start 0K7M2Q`，查看目标并开始个人计时 |
| 5 | 每位参赛者 | 走进地点后用 `/myevent status 0K7M2Q` 查进度 |
| 6 | 主持人 | 等大家完成后输入 `/myevent end 0K7M2Q` 结束整场 |
| 7 | 参赛者 | `/myevent result 0K7M2Q 18` 查个人成绩，`/myevent rank 0K7M2Q 18` 查榜单 |

试走 **广场 → 石桥 → 广场 → 钟楼**。计数应为 **1 → 2 → 2 → 3**。传送落点、站在区域内开始、停留或转头都不打卡。先走出范围，再正常走入。

## 5. 改成按位置组合完赛

结束上一场，保留四个地点。将书中内容替换成下列程序，重新预览、模拟并保存。

```basic
PROGRAM Pairs:DIM V AS SET:ON ENTER Sites:ADD TARGET TO V
:IF ALL(V,SLOTS(1,2)) OR ALL(V,SLOTS(1,4)) THEN
:COMPLETE:END IF:END ON:END
```

`SLOTS` 读取玩家自己列表中的位置，从 1 开始。`ALL` 要求组内全部完成，`OR` 允许完成任意一组。先点 2 和 4，两组都还缺 1。最后点 1，会同时满足第 1、2 组，只锁定一条成绩。若开启个人洗牌，不同玩家的第 1 格可能对应不同地点。

**扩展到 5×5。** 先准备至少 25 个合格地点。在编辑器选 5×5 网格，保留 STANDARD，点击「所有横行」「所有竖列」「主对角线」「副对角线」。这会生成 12 组位置条件。点「查看当前源码」可以看到展开后的程序。若只想比较两条对角线，在选好网格后从规则书导入下面的完整程序。

```basic
PROGRAM Cross:DIM V AS SET:ON ENTER Sites:ADD TARGET TO V
:IF ALL(V,SLOTS(1,7,13,19,25)) OR ALL(V,SLOTS(5,9,13,17,21)) THEN
:COMPLETE:END IF:END ON:END
```

网格从左到右逐行编号。先选中 1、7、19、25、5、9、17、21，再选中心格 13，两组会同时达标。

## 6. 不用书时如何输入

下列方式三选一。直接发布前应先结束或取消当前场次。

- **图形编辑器**　打开 `/myevent edit 0K7M2Q`，选择「只记进度」重置临时条件，再点三次「数量阈值」。预览、保存、发布。GUI 改写条件会生成等价 LINE 源码。
- **LINE 命令**　将下面整行粘贴进聊天栏，预览后按提示确认发布。LINE 允许换行或冒号分句，游戏命令建议用冒号。直接确认会归档到场次，保留原草稿。
- **快捷发布**　`/myevent publish 0K7M2Q set 3` 直接发布同样的数量条件，没有 myBASIC 原文。

```text
/myevent rule 0K7M2Q line PROGRAM Walk:DIM V AS SET:ON ENTER Sites:ADD TARGET TO V:IF COUNT(V)>=3 THEN:COMPLETE:END IF:END ON:END
```

只想做打卡纪念册时，去掉完整的 IF 段，保留事件和程序的结束语句。该规则只记进度，不能设完赛奖或名次奖。

```basic
PROGRAM Album:DIM V AS SET:ON ENTER Sites:ADD TARGET TO V:END ON:END
```

## 7. 查源码和排错

- `/myevent source 0K7M2Q` 查看当前草稿源码。追加版本号如 `/myevent source 0K7M2Q 5` 查看旧版。
- `/myevent source 0K7M2Q run 18` 查看第 18 场原文。限活动所有者查看。M6 之前的场次没有源码。改草稿不会改变已发布场次。

| 遇到的问题 | 先检查 |
| --- | --- |
| 提示页、行、列或语句号 | 从 1 开始找报错位置，同时检查前一条语句末尾是否缺英文冒号 |
| 未声明集合 | `DIM V`、`TO V`、`COUNT(V)` 或 `ALL(V,...)` 的集合名要一致 |
| 数量或位置越界 | 看筛选和抽样后的个人分配数量。只有 4 个位置时不能引用 5 |
| 预览失效 | 改名、增删地点、保存新版或超时后，重新打开最新草稿并核对 |
| 导入失败 | 检查主手书与笔是否有内容、是否已经签名，以及是否用了中文标点。错误不会覆盖已保存版本 |

## 8. 从起点跑到终点

新建一个草稿并选择它。用 `/myevent point tool` 开启铁锭工具，依次在相隔至少 10 格的两处左击方块，每次左击后执行表中对应指令。

| 操作 | 指令 |
| --- | --- |
| 保存起点 | `/myevent point sphere 2 place1` |
| 保存终点 | `/myevent point sphere 2 place2` |
| 核对两个地点 | `/myevent point list` |

保持默认 ALL 分配。输入以下整行命令，也可以把 `line` 后的源码写入未签名的书与笔，用 `/myevent book` 预览。

```text
/myevent rule line PROGRAM Race:ON LEAVE place1:START TIMER:END ON:ON ENTER place2:STOP TIMER:COMPLETE:END ON:RANK BY TIMER ASC:END
```

确认发布后，玩家依次用 `join`、`join confirm` 报名。主持人 `launch` 后，玩家输入 `/myevent start`，先看待跑提示。站进 `place1` 再正常跑出，收到起跑提示后跑进 `place2`。用 `/myevent result 18` 核对个人用时，把 18 换成实际场次 ID。待跑时间不计入成绩，提前进终点无效，折返不重置。详见[定点计时指令示例](COMMANDS.md#离开起点计时)。

v1 不支持循环、嵌套、执行游戏命令或在程序中发奖。时限、传送策略和预存奖励由场次设置管理。继续阅读[完整语法](MYBASIC.md)和[活动命令与奖励说明](COMMANDS.md)。
