# 校园二手交易与信用管理平台

校内闲置物品交易平台。学生可以发布商品、搜索收藏、私聊议价，完成模拟付款、面交和互评。管理员可以核查异常交易、处理纠纷与退款、查看成交统计。

**实现版本**　V4.2 一致性复核版，使用 Java 17、Spring Boot、MyBatis、MySQL 8 和原生 JavaScript。

| 目录 | 内容 |
| --- | --- |
| [src/main/java/campus](src/main/java/campus) | 账户、商品、交易、信用治理及共用逻辑 |
| [src/main/resources/static](src/main/resources/static) | 学生端和管理端界面 |
| [db](db) | 建表、基础数据及既有库索引升级脚本 |
| [mock](mock) | 独立运行的校园身份与模拟支付服务 |
| [scripts](scripts) | Windows 启停、配置、数据库备份与恢复 |
| [acceptance](acceptance) | 演示数据初始化、接口测试、Edge 流程及本地负载测试 |

课程单机版，规约基线 V4.2。程序版本 1.0.0。交易端和管理端共用一个 HTTPS 入口，登录后按服务器授予的角色展示操作。平台、校园身份模拟服务、模拟支付服务与 MySQL 独立运行。所有金额均为模拟金额，禁止输入真实校园口令。

## 克隆与运行

~~~powershell
git clone https://github.com/Leoyyc1121/campus-trade.git
cd campus-trade
~~~

首次运行请先按下方的[构建与启动](#构建与启动)完成编译。新库只有基础分类及管理员授权，运行 [初始化演示数据](#初始化演示数据) 后才有下表的交易、议价和纠纷示例。平台运行不需要 Python，初始化示例和独立验收需要另装测试依赖。

### 日常使用

双击「启动平台.cmd」，出现 https://localhost:8443/ 后用浏览器访问。本机演示证书只在项目内使用，没有导入系统信任库。浏览器如提示自签名，核对地址确为 localhost:8443 和本机证书后再访问。启动窗口会显示本机随机模拟口令，请勿投屏或转发口令。若已启动可直接打开网址。结束时双击「停止平台.cmd」，数据库与图片保留。启动程序只绑定回环地址。

|账号|身份|操作建议|
|---|---|---|
|demo101|卖家|查看已发布商品，在会话或议价中处理耳机报价|
|demo102|买家|查看两轮议价的成交单、付款及互评|
|demo103|买家|查看纠纷锁定、缺页举证和卖家答辩|
|demo901、demo902|两名管理员|一方分派，另一方承办。分派权限不授予查阅全部证据的权利|
|demo104～demo140|其他模拟学生|首次认证时建档，可另开浏览器配置文件测试并发交易|

所有演示账号共享本机随机演示口令，文件在 %LOCALAPPDATA%\CampusTradeCourse\demo.key。上述业务记录由 acceptance/demo.py 经真实业务接口建立。演练新交易请另选商品。成交和裁决会永久改变本机数据。浏览器多个普通标签共享登录会话，演示双方宜用两个独立浏览器配置文件。

## 构建与启动

准备 JDK 17、MySQL 8.0 Windows ZIP 解压目录、PowerShell 5.1 或 7、curl.exe。构建需要 Maven 3.9，首次构建需能下载依赖。在含 pom.xml 的仓库根目录打开 PowerShell。以下路径改为本机实际安装目录。

~~~powershell
$env:JAVA_HOME = 'D:\tools\jdk-17'
$env:MYSQL_HOME = 'D:\tools\mysql-8.0.46-winx64'
$env:Path = "$env:JAVA_HOME\bin;D:\tools\apache-maven-3.9.11\bin;$env:Path"
mvn.cmd -B -ntp clean package
.\scripts\desktop.ps1
~~~

构建后生成 target/campus-trade-1.0.0.jar。重新构建前先停止运行中的应用。首次启动脚本复制独立数据库程序，创建库、表、规则、分类和两个管理员授权，生成本机随机密钥、模拟口令和 HTTPS 证书。往后启动复用数据。脚本优先使用数据目录内已有的 jdk，否则使用 JAVA_HOME 或 PATH。若希望双击启动，请让相应环境变量在新窗口也可用。请勿将密钥目录随源码提交。

|进程|端口|入口|
|---|---|---|
|平台|8443|src/main/java/campus/Platform.java，前端在 src/main/resources/static|
|模拟身份|9444|mock/CampusIdentityService.java|
|模拟支付与退款|9443|mock/MockPaymentService.java|
|MySQL|13326|db/schema.sql 和 db/bootstrap.sql。独立测试的默认端口为 13316|

### 初始化演示数据

只在新库首次启动后执行一次。已有演示业务记录的电脑跳过。以下命令在同一 PowerShell 窗口执行。Python 3.11 或更新版本可用，确保 JAVA_HOME 生效。脚本先检查演示账号与数据，发生错误请保留现场排查，不要反复初始化。

~~~powershell
$env:CAMPUS_HOME = Join-Path $env:LOCALAPPDATA 'CampusTradeCourse'
$env:DB_PORT = '13326'
. .\scripts\config.ps1
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r acceptance/requirements.txt
.\.venv\Scripts\python.exe acceptance/demo.py
.\scripts\db\db.ps1 check
~~~

如需独立复查演示页面，在数据尚未改变的情况下使用 Node.js 20+ 和 Edge。以下命令只生成截图并登录、退出测试账号，不再发布商品。

~~~powershell
npm install --no-save --package-lock=false playwright
node acceptance/demo-check.cjs
~~~

### 日常维护

从原 V4.2 升级时，先备份并停止旧应用，使用复核版启动已有实例后，按上方命令设置 CAMPUS_HOME 和 DB_PORT，在仓库根目录执行 `.\scripts\db\db.ps1 upgrade` 补齐商品筛选联合索引。已存在的数据库不必重新初始化。

在上面同一环境下执行。新开终端后重新设置 CAMPUS_HOME 和 DB_PORT。日常启停可用两个 CMD。启停单个进程时用 scripts/stop.ps1 -Only payment 及 scripts/start.ps1 -Only payment，其他取值为 platform、identity。交易处理中断时，保留原订单、支付尝试号与原退款号，重启后由恢复任务核对。不要直接改表放开占用。

~~~powershell
.\scripts\db\db.ps1 status
.\scripts\db\db.ps1 check
.\scripts\db\db.ps1 backup
.\scripts\desktop.ps1 -Stop
~~~

数据库隔离恢复、计划备份示例和权限见 [运维说明](scripts/db/README.md)。本机未创建全局服务、定时任务或系统信任证书。请同时保护数据库、回单目录、图片和密钥。只恢复 SQL 不能恢复附件与外部模拟回单。日志为数据目录中的 platform.log、platform.err、identity.err、payment.err、server.log。

## 独立验收

单元测试用 mvn.cmd test。下面的集成测试会产生大量数据、调整测试时钟相关字段和规则并模拟外部中断，只能使用专门的空白验收环境。先关演示平台以释放三个 HTTPS 端口，在一个新的 PowerShell 窗口运行，确认 JDK、Python 虚拟环境、MySQL 解压目录可用。init 只运行一次，已有验收实例可改用 start。不要把生产或演示数据目录指定给这些脚本。

~~~powershell
$env:CAMPUS_HOME = Join-Path $env:LOCALAPPDATA 'CampusTradeIsolated'
$env:DB_PORT = '13316'
$env:DB_NAME = 'campus_trade'
$env:Path = "$env:JAVA_HOME\bin;$env:MYSQL_HOME\bin;$env:Path"
.\scripts\db\db.ps1 init -MySqlHome $env:MYSQL_HOME
.\scripts\start.ps1
~~~

等 platform.log 出现 Started Platform 并确认可以打开网站。用同一窗口逐组运行，不要并行切换模拟服务状态。

~~~powershell
. .\scripts\config.ps1
$env:CAMPUS_TEST_DB = 'isolated'
$env:MYSQL_PWD = [IO.File]::ReadAllText("$env:CAMPUS_HOME\root.key").Trim()
try {
    foreach ($test in 'student_alignment','order_alignment','governance_alignment','api_alignment','market_test','trade_test','governance_test','load_test') {
        & .\.venv\Scripts\python.exe "acceptance/$test.py"
        if ($LASTEXITCODE) { throw "Failed: $test" }
    }
} finally {
    $env:MYSQL_PWD = $null
}
.\scripts\db\db.ps1 check
.\scripts\stop.ps1
.\scripts\db\db.ps1 stop
~~~

上方的停机命令可延后到其他验证都结束再执行。浏览器写入流程用 node acceptance/browser.cjs，在独立库运行且不与故障注入或压测并行。容量样本只服务于负载测试，避免用作业务演示。load_test.py 将本轮记录写入当前目录的 load-results.json。本地性能测试使用 30 个独立 HTTPS 会话，预热后持续 5 分钟，测量检索、订单详情、订单列表与统计接口。


### 核验服务中断和游标检查

完成负载测试后，在独立验收实例的同一终端运行。脚本会停用该实例的身份核验模拟服务，检查公开浏览和写入限制，随后核实恢复登录及翻页。

~~~powershell
.\scripts\stop.ps1 -Only identity
try {
    .\.venv\Scripts\python.exe acceptance/availability_test.py offline
} finally {
    .\scripts\start.ps1 -Only identity
}
Start-Sleep -Seconds 6
.\.venv\Scripts\python.exe acceptance/availability_test.py restored
~~~

单独使用自定义端口时，平台 PORT、CAMPUS_BASE、CAMPUS_IDENTITY_PORT、CAMPUS_IDENTITY_URL、CAMPUS_PAYMENT_PORT、CAMPUS_PAYMENT_URL 与 CAMPUS_CALLBACK_URL 需成组配置。测试目录不能与演示目录共用。
