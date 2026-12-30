# M0 数据库

`plugins/myEvent/data/myevent.db` 只供本插件使用。单个 `myEvent-database` 后台线程独占一条 SQLite 连接，启用外键、WAL、同步级别 FULL 和可配置的忙等待。队列最多容纳 128 个待处理请求。初始化中或队列已满时立即提示稍后再试。停服停止接收，等待队列清空并关闭连接，超时报告错误。

## 迁移与数据

[Database.java](../src/main/java/dev/myevent/database/Database.java) 在事务中用 `PRAGMA user_version` 管理版本。版本 0 创建表、索引并升至 1，版本 1 检查必需列。未知版本或迁移失败时关闭连接并禁用插件。后续变更应添加新版本，禁止直接清空旧库。

| 表 | 约束与用途 |
| --- | --- |
| events | id 为内部 UUID，owner_uuid 标记主持人。code 全表唯一且限规范六字符。M0 只写 DRAFT。deleted_at 非空的草稿对业务不可见但保留编号 |
| event_versions | 复合主键 (event_id, version)，外键指向活动，每版保存名称与时间。读取最大版本。发布与场次快照留待 M3 |

[DraftRepository.java](../src/main/java/dev/myevent/repository/DraftRepository.java) 在同一 IMMEDIATE 事务内检查草稿上限，插入活动并写入 v1。只对编号冲突重试，最多 10 次。复制需要源草稿归属校验，使用全新 ID 与编号。改名时只追加有变化的新版本。删除只允许主持人操作未删除的草稿，保留版本历史，不再占用草稿额度。

## 备份和恢复

正常停服并确认日志出现 `SQLite closed`，复制整个 data 目录，包括可能存在的 WAL 文件。恢复前保留当前目录的独立副本，停服状态下恢复同一时间点的数据文件。检查 `PRAGMA integrity_check` 返回 ok、`PRAGMA foreign_key_check` 无记录，重启后核对版本、编号与名称。不要通过改写 user_version 跳过失败的迁移。
