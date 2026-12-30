# myEvent 数据库

`plugins/myEvent/data/myevent.db` 只供本插件使用。单个 `myEvent-database` 后台线程独占一条 SQLite 连接，启用外键、WAL、同步级别 FULL 和可配置的忙等待。队列最多容纳 128 个待处理请求。初始化中或队列已满时立即提示稍后再试。停服停止接收，等待队列清空并关闭连接，超时报告错误。

## 迁移与数据

[Database.java](../src/main/java/dev/myevent/database/Database.java) 在事务中用 `PRAGMA user_version` 管理版本。版本 0 创建表、索引并升至 1，版本 1 校验旧列后追加 checkpoints 并升至 2，版本 2 启动时复核必需列。整个升级在同一事务完成，M0 草稿初始地点列表为空。未知版本或迁移失败时关闭连接并禁用插件。后续变更应添加新版本，禁止直接清空旧库。

| 表 | 约束与用途 |
| --- | --- |
| events | id 为内部 UUID，owner_uuid 标记主持人。code 全表唯一且限规范六字符。截至 M1 只写 DRAFT。deleted_at 非空的草稿对业务不可见但保留编号 |
| event_versions | 复合主键 (event_id, version)，外键指向活动，每版保存名称与时间。读取最大版本。发布与场次快照留待 M3 |
| checkpoints | V2 新增。主键 (event_id, version, name)，外键引用 event_versions。保存世界 UUID、两组三维坐标和半径。球形两点均为球心，半径为正。长方体以最小角和最大边界表示，半径为 0 |

地点由 [CheckpointStore](../src/main/java/dev/myevent/repository/CheckpointStore.java) 批量保存。增加或移除地点都会生成完整的新版本，和版本行同事务提交。改名继承地点，复制草稿将当前地点写入新活动的 v1。旧版本不受后续编辑影响。选择状态、试跑命中与传送违规均为临时数据，不创建场次或成绩。

[DraftRepository.java](../src/main/java/dev/myevent/repository/DraftRepository.java) 在同一 IMMEDIATE 事务内检查草稿上限，插入活动并写入 v1。只对编号冲突重试，最多 10 次。复制需要源草稿归属校验，使用全新 ID 与编号。改名时只追加有变化的新版本。删除只允许主持人操作未删除的草稿，保留版本历史，不再占用草稿额度。

## 备份和恢复

正常停服并确认日志出现 `SQLite closed`，复制整个 data 目录，包括可能存在的 WAL 文件。恢复前保留当前目录的独立副本，停服状态下恢复同一时间点的数据文件。检查 `PRAGMA integrity_check` 返回 ok、`PRAGMA foreign_key_check` 无记录，重启后核对版本、编号与名称。不要通过改写 user_version 跳过失败的迁移。
