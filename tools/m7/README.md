# M7 隔离实服复验

在仓库根目录运行。需要 Python 3.12、JDK 25 和已同意 EULA、能离线独立启动的 Paper 26.4.1 build 73 测试目录。协议版本固定为 779。只使用专用测试世界。关闭种子服，确认 V6 库中最新地点属于主世界，坐标 (0,80,8) 一带可布置跑道。种子服采用离线白名单、无网络压缩，视距和模拟距离均为 3。

`M7_SEED` 默认指向 `TEST/paper-select2`。脚本复制世界和服务端文件，跳过插件目录，读取种子库的建表语句和世界 UUID 创建空白测试库。每次运行用新的小写字母数字后缀。副本仅监听本机 25774，最多允许 13 名白名单测试玩家。请顺序执行，保留终端 M7ROW、CHECK 和 PASS 记录。

```powershell
$env:M7_SEED = 'D:\path\to\offline-test-seed'
$env:M7_JAVA = 'D:\path\to\jdk-25\bin\java.exe'
python tools/m7/instrument.py
.\gradlew.bat --offline -p TEST/m7-build clean build
python -X utf8 -u tools/m7/load.py load1
python -X utf8 -u tools/m7/recovery.py recovery1
python -X utf8 -u tools/m7/repeat.py repeat1
```

**不要部署 `TEST/m7-build` 产物。** 它含有测试暂停点。故障脚本只结束自己启动的 JVM，在物品已保存、回执尚未写入时中断。自动核查只适用于有断点证据的模拟数据。真实服务器应遵循[核查流程](../../docs/DATABASE.md)。

M7ROW 字段顺序见[采样数据](../../docs/m7-samples.csv)。脚本通过断言核对正式数据库中的结果。服务端日志、世界和 spark 本地导出留在 `TEST/`，无需上传。使用服务端自带的 spark 库读取采样文件，示例如下。

```powershell
$base = 'TEST/paper-m7-load1'
$jar = (Get-ChildItem "$base/libraries" -Recurse -Filter 'spark-paper*.jar')[0].FullName
$profile = (Get-ChildItem "$base/plugins/spark" -Recurse -Filter '*.sparkprofile')[0].FullName
javac -d TEST -cp $jar tools/m7/SparkSummary.java
java -cp "TEST;$jar" SparkSummary $profile
```
