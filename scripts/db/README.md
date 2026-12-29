# Windows 单机数据库运行手册

适用平台目录下的独立 MySQL 8.0 实例。以下命令从 platform 根目录运行，验证环境为 PowerShell 7 和 MySQL Community Server 8.0.46 Windows x64 ZIP。机器上已经安装的系统服务可以保持原状，脚本不注册 Windows 服务，不连接默认的 3306 端口。请用同一 Windows 账户运行数据库和平台，使用本地 NTFS 专用目录。

## 首次部署

先将 Windows ZIP 解压，确认根目录下有 bin\mysqld.exe、share 和 lib。配置一个可用的专用目录，避免把数据库、图片、密钥和日志放进提交物。首次创建的目录应为空，或只放入预置的 mysql 子目录。

~~~powershell
$env:CAMPUS_HOME = Join-Path $env:LOCALAPPDATA 'CampusTrade'
$env:DB_PORT = '13316'
$env:DB_NAME = 'campus_trade'
.\scripts\db\db.ps1 init -MySqlHome 'D:\tools\mysql-8.0.46-winx64'
.\scripts\db\db.ps1 status
~~~

预置到 CAMPUS_HOME\mysql 后省略 -MySqlHome。未设置环境变量时目录为 platform\.local，端口与库名如上。不要先运行平台的 config.ps1 或 start.ps1，否则它们会在预期空目录写入其他配置。

脚本在专用目录复制 MySQL 程序，初始化 data，首次监听前通过初始化文件设置随机 root 凭据及受限的 campus 账号。强制 TCP 加密，只绑定 127.0.0.1。业务库采用 utf8mb4、InnoDB，时间按 UTC 存储。在空库中依次执行 db/schema.sql 和 db/bootstrap.sql，校验通过后才解锁只有该库增删改查权限的应用账号。程序可从 app.key 读取密码，root.key 仅供本机运维。已有 DB_PASSWORD、DB_HOST 或 DB_USER 会覆盖应用默认连接，请先检查当前会话。

初始化成功后数据库已运行，按项目启动说明运行平台。后续启动只用 start。检测到原数据目录、密钥、初始化残留或端口占用时，init 会拒绝覆盖。如果初始化中断，保留目录与 server.log 排查原因，不要自行移除 db.incomplete 或在原目录重新初始化。

## 日常启停与检查

新开终端后先重新设置上面的三个环境变量。关闭时先停平台和外部模拟服务，再关闭 MySQL，避免产生新的待核对操作。

~~~powershell
.\scripts\db\db.ps1 start
.\scripts\db\db.ps1 status
.\scripts\db\db.ps1 check
.\scripts\db\db.ps1 stop
~~~

status 显示版本、库名、端口、目录和二进制日志开关。check 检查订单和图片、付款和退款、履约锁和案件之间的约束，并列出尚待核对的数量和最多三张举证图片名。检查期间业务仍可继续，最终交付核验宜在没有新增写入时执行。演示数据和负载测试数据应分别存放，压测专用的合成编号不能用作真实图片或回单。

## 每日备份

在业务低峰执行，MySQL 须在线。使用同一 Windows 账户在任务计划程序中创建每日任务，例如每天 02:00，配置为错过后尽快启动并禁止重叠，按实际安装位置填写以下值。此脚本不自动更改系统任务计划。

| 字段 | 设置 |
| --- | --- |
| 程序 | PowerShell 7 的 pwsh.exe 完整路径 |
| 参数 | -NoProfile -NonInteractive -File "D:\platform\scripts\db\db.ps1" backup -HomePath "D:\CampusTrade" -DbPort 13316 -Database campus_trade |
| 起始于 | D:\platform |

手动运行同一任务并留存输出。

~~~powershell
$batch = .\scripts\db\db.ps1 backup
Get-Content -LiteralPath "$batch\manifest.json" -Encoding UTF8
~~~

每批位于 CAMPUS_HOME\backups 的独立 UTC 时间目录。只有最后写入 manifest.json 的完整批次可用于恢复。

| 文件 | 用途 |
| --- | --- |
| database.sql | mysqldump 的 InnoDB 一致性快照，注释保留快照对应的二进制日志文件和起始位置 |
| images | 上传目录的图片，业务已引用文件不可变，恢复后按数据库引用核查 |
| payment-data | 同批次的模拟支付、退款及原流水归属回单，排除调试开关和临时文件 |
| binlog | 轮转后封存的二进制日志，保留本次仍在线的已关闭文件 |
| manifest.json | 数据库、实例 UUID、版本、日志坐标、路径、字节数、SHA-256 |

数据库、图片、模拟回单使用不同存储。在线备份先取得数据库快照，再复制文件，允许多出快照之后生成的文件。已入账的流水必须能核对到同一回单。若要求精确截止点，先停止平台与模拟服务，保持 MySQL 运行，再执行备份。备份时不要执行表结构变更。

整批复制到另一受访问控制的位置，并妥善保管部署密钥。备份可能含有个人资料、举证材料和数据库日志，禁止随源代码发布。普通哈希清单用于检查文件损坏，无法替代可信来源验证。监控剩余磁盘空间，保留覆盖恢复窗口的连续日志。脚本不删除历史批次，也不清空服务器日志。

## 隔离恢复演练

选择已确认来源的批次。原实例可以保持在线，恢复实例必须使用尚不存在的目录和独立空闲端口。使用原实例的 MySQL 程序副本，异机恢复时增传 -MySqlHome 指向兼容的 ZIP 解压目录。恢复环境 DB_NAME 需与清单一致。

~~~powershell
$recovery = Join-Path $env:LOCALAPPDATA 'CampusTrade-Recovery'
.\scripts\db\db.ps1 restore -Batch $batch -RestoreHome $recovery -RestorePort 13317
~~~

先校验清单内所有文件，再在新实例导入原库和回单。恢复不会重新写入种子数据。脚本检查每件商品是否只有一笔有效占用，每笔订单是否都有对应快照，核对成交价、付款期限、有效付款、原流水退款、取消裁决、案件状态和履约锁，校验正式引用的图片及成功回单。任何失败都会阻止自动接入。完成后新实例关闭，原实例与原密钥保持不变。

确认接替原实例前，仍需复核命令列出的举证图片与关联案件，检查付款和退款待核对清单。需要精确时间点恢复时，在隔离副本内从 manifest.json 的 position 对应文件和位置起，按同一实例 UUID 的日志顺序用 mysqlbinlog 检查并重放后续已提交的事务，同时补齐同期图片和模拟回单。脚本默认只恢复到转储快照，不会自动回放至当前时间。不要重放快照前的记录或混用其他实例的日志。回放后重新执行 check。

仅在验收通过并停止原平台、原模拟服务后，将新终端的 CAMPUS_HOME、DB_PORT 指向恢复目录和端口。清除旧会话残留的 DB_PASSWORD 或在新会话中让启动脚本读取恢复目录的新 app.key。需要沿用部署身份时从可信密钥保管位置恢复服务配置。先启动恢复数据库，再启动外部模拟服务和平台。核对原付款尝试号、原退款号及未投递事件是否按原号恢复。不要并行向旧库和恢复库写入。
