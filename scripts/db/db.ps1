[CmdletBinding()]
param(
    [Parameter(Position=0,Mandatory=$true)]
    [ValidateSet('init','start','status','stop','backup','restore','check','upgrade')]
    [string] $Action,
    [string] $MySqlHome,
    [string] $HomePath=$env:CAMPUS_HOME,
    [string] $DbPort=$env:DB_PORT,
    [string] $Database=$env:DB_NAME,
    [string] $Batch,
    [string] $RestoreHome,
    [ValidateRange(1024,65535)][int] $RestorePort = 13317
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$project = (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.FullName
$base = if ($HomePath) { $HomePath } else { Join-Path $project '.local' }
$base = [IO.Path]::GetFullPath($base)
$port = if ($DbPort) { [int]$DbPort } else { 13316 }
$name = if ($Database) { $Database } else { 'campus_trade' }
if ($port -lt 1024 -or $port -gt 65535 -or $name -cnotmatch '^[A-Za-z][A-Za-z0-9_]{0,63}$') {
    throw 'DB_PORT 或 DB_NAME 格式无效。'
}
if ($Action -eq 'restore') {
    if (!$Batch -or !$RestoreHome -or $port -eq $RestorePort -or (Test-Path -LiteralPath $RestoreHome)) {
        throw '指定 -Batch、尚不存在的 -RestoreHome 和独立的 -RestorePort。'
    }
    $Batch = (Get-Item -LiteralPath $Batch).FullName
    if (!$MySqlHome) { $MySqlHome = Join-Path $base 'mysql' }
    $port = $RestorePort
    $base = [IO.Path]::GetFullPath($RestoreHome)
}
$mysql = Join-Path $base 'mysql'
$data = Join-Path $base 'data'
$bin = Join-Path $mysql 'bin'
$marker = Join-Path $base 'db.incomplete'
$utf8 = [Text.UTF8Encoding]::new($false)

function New-CampusDirectory([string] $Path) {
    [void][IO.Directory]::CreateDirectory($Path)
}

function Protect-CampusPath([string] $Path) {
    # 独立目录的密钥、临时初始化命令和备份仅允许运行账户访问。
    $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $acl = Get-Acl -LiteralPath $Path
    $acl.SetAccessRuleProtection($true, $false)
    $acl.SetAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
        $sid, 'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow'))
    Set-Acl -LiteralPath $Path -AclObject $acl
}

function New-CampusSecret {
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $bytes = [byte[]]::new(24)
        $rng.GetBytes($bytes)
        return [BitConverter]::ToString($bytes).Replace('-','')
    } finally { $rng.Dispose() }
}

function Get-CampusPassword([string] $User) {
    $file = if ($User -eq 'campus') { 'app.key' } else { 'root.key' }
    $password = [IO.File]::ReadAllText((Join-Path $base $file)).Trim()
    if (!$password) { throw "缺少 $file 密钥" }
    return $password
}

function Invoke-CampusClient {
    param([string]$Sql, [string]$InputPath, [string]$User='root', [string]$Tool='mysql',
          [string]$Extra='', [string]$Work=$base)
    $cmd = [Diagnostics.ProcessStartInfo]::new()
    $cmd.FileName = Join-Path $bin ($Tool+'.exe')
    $cmd.WorkingDirectory = $Work
    $cmd.UseShellExecute = $false
    $cmd.CreateNoWindow = $true
    $cmd.RedirectStandardInput = $true
    $cmd.RedirectStandardOutput = $true
    $cmd.RedirectStandardError = $true
    $cmd.StandardOutputEncoding = $utf8
    $cmd.StandardErrorEncoding = $utf8
    $cmd.Arguments = "--no-defaults --protocol=TCP --host=127.0.0.1 --port=$port --user=$User --ssl-mode=REQUIRED --default-character-set=utf8mb4 "
    if ($Tool -eq 'mysql') { $cmd.Arguments += '--connect-timeout=4 --batch --raw --skip-column-names --binary-mode ' }
    $cmd.Arguments += $Extra
    $cmd.EnvironmentVariables['MYSQL_PWD'] = Get-CampusPassword $User
    $process = [Diagnostics.Process]::Start($cmd)
    try {
        $outJob = $process.StandardOutput.ReadToEndAsync()
        $errJob = $process.StandardError.ReadToEndAsync()
        try {
            if ($InputPath) {
                $file = [IO.File]::OpenRead($InputPath)
                try { $file.CopyTo($process.StandardInput.BaseStream) } finally { $file.Dispose() }
            } elseif ($Sql) {
                $bytes = $utf8.GetBytes($Sql)
                $process.StandardInput.BaseStream.Write($bytes,0,$bytes.Length)
            }
        } finally { $process.StandardInput.Close() }
        $process.WaitForExit()
        if ($process.ExitCode) { throw "$Tool 失败 $($errJob.Result.Trim())" }
        return $outJob.Result.TrimEnd()
    } finally { $process.Dispose() }
}

function Test-CampusPort {
    $listeners = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()
    return ($listeners.Port -contains $port)
}

function Assert-CampusServer {
    $matched = @(Get-Process -Name mysqld -ErrorAction SilentlyContinue |
        Where-Object { $_.Path -eq (Join-Path $bin 'mysqld.exe') })
    if (!$matched.Count -or !(Test-CampusPort)) { throw '本目录的实例未运行。请检查 CAMPUS_HOME 和 DB_PORT。' }
    $actual = Invoke-CampusClient -Sql 'SELECT @@datadir;'
    if ([IO.Path]::GetFullPath($actual).TrimEnd('\') -ne $data.TrimEnd('\')) {
        throw '连接的实例目录与 CAMPUS_HOME 不同，已停止操作。'
    }
}

function Start-CampusServer([switch]$First) {
    if ((Test-Path -LiteralPath $marker) -and !$First) { throw '上次初始化或恢复未通过核验，禁止接入。' }
    if (!(Test-Path -LiteralPath "$data/mysql.ibd")) { throw '缺少已初始化的数据目录。' }
    if (Test-CampusPort) {
        if ($First) { throw "端口 $port 已占用。" }
        Assert-CampusServer
        return
    }
    $options = "--no-defaults --basedir=`"$mysql`" --datadir=`"$data`" --port=$port --bind-address=127.0.0.1 --mysqlx=OFF --secure-file-priv=NULL --require-secure-transport=ON --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_bin --default-time-zone=+00:00 --log-error=../server.log --pid-file=../db.pid"
    if ($First) { $options += " --init-file=`"$base/first.sql`"" }
    $server = Start-Process -FilePath "$bin/mysqld.exe" -ArgumentList $options -WorkingDirectory $base -WindowStyle Hidden -PassThru
    for ($i=0; $i -lt 120; $i++) {
        if ($server.HasExited) { throw "启动失败，请检查 $base\server.log" }
        if (Test-CampusPort) {
            Assert-CampusServer
            return
        }
        Start-Sleep -Milliseconds 500
    }
    throw '等待 MySQL 就绪超时，参见 server.log。'
}

function Stop-CampusServer {
    Assert-CampusServer
    [void](Invoke-CampusClient -Tool mysqladmin -Extra 'shutdown')
    for ($i=0; $i -lt 120; $i++) {
        if (!(Test-CampusPort)) { return }
        Start-Sleep -Milliseconds 500
    }
    throw '实例仍在退出中，暂勿重启。'
}

function Initialize-CampusServer {
    if ((Test-CampusPort) -or (Test-Path -LiteralPath $data) -or (Test-Path -LiteralPath $marker) -or
        (Test-Path -LiteralPath "$base/root.key") -or (Test-Path -LiteralPath "$base/app.key") -or
        (Test-Path -LiteralPath "$base/first.sql")) {
        throw '端口已占用，或目录已有数据、密钥。拒绝覆盖，请用 start 或另选空目录。'
    }
    if (!(Test-Path -LiteralPath $base)) {
        New-CampusDirectory $base
        Protect-CampusPath $base
    } elseif (@(Get-ChildItem -Force -LiteralPath $base | Where-Object { $_.Name -ne 'mysql' }).Count) {
        throw '请为首次部署指定空目录或只预置 mysql 的专用目录。'
    } else { Protect-CampusPath $base }
    if (!(Test-Path -LiteralPath "$bin/mysqld.exe")) {
        if (!$MySqlHome -or !(Test-Path -LiteralPath "$MySqlHome/bin/mysqld.exe")) {
            throw '请以 -MySqlHome 指定 MySQL 8.0 Windows ZIP 解压根目录。'
        }
        New-CampusDirectory $mysql
        foreach ($entry in 'bin','share','lib','LICENSE','README') {
            $source = Join-Path $MySqlHome $entry
            if (Test-Path -LiteralPath $source) {
                Copy-Item -LiteralPath $source -Destination $mysql -Recurse
            }
        }
    }
    [IO.File]::WriteAllText($marker,'initializing')
    $setup = Start-Process -FilePath "$bin/mysqld.exe" -WorkingDirectory $base -WindowStyle Hidden -Wait -PassThru `
        -ArgumentList "--no-defaults --initialize-insecure --basedir=`"$mysql`" --datadir=`"$data`" --log-error=../server.log"
    if ($setup.ExitCode) { throw '初始化失败，请检查 server.log。' }
    $rootKey = New-CampusSecret
    $appKey = New-CampusSecret
    [IO.File]::WriteAllText("$base/root.key", $rootKey)
    [IO.File]::WriteAllText("$base/app.key", $appKey)
    # 初次启动时、接受连接前设置 root 口令。未校验前业务账号保持锁定。
    $first = @"
ALTER USER 'root'@'localhost' IDENTIFIED BY '$rootKey';
CREATE DATABASE $name CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
CREATE USER 'campus'@'127.0.0.1' IDENTIFIED BY '$appKey' REQUIRE SSL ACCOUNT LOCK;
GRANT SELECT,INSERT,UPDATE,DELETE ON $name.* TO 'campus'@'127.0.0.1';
"@
    [IO.File]::WriteAllText("$base/first.sql", $first, $utf8)
    try { Start-CampusServer -First }
    finally { Remove-Item -LiteralPath "$base/first.sql" }
}

function Confirm-CampusData {
    Assert-CampusServer
    $inspect = Invoke-CampusClient -InputPath "$PSScriptRoot/check.sql" -Extra $name
    Write-Host $inspect
    if (!$inspect -or ($inspect -split '\r?\n' | Where-Object { $_ -notmatch '\t0$' })) { throw '数据一致性校验失败。' }
    $paths = Invoke-CampusClient -Sql 'SELECT file_path FROM upload WHERE expires_at IS NULL;' -Extra $name
    $n = 0
    if ($paths) {
        foreach ($path in ($paths -split '\r?\n')) {
            if ($path -cnotmatch '^[A-Za-z0-9_-]+\.(jpg|png)$' -or ![IO.File]::Exists("$base/images/$path")) {
                throw "图片不存在或路径非法 $path"
            }
            $n++
        }
    }
    # 已确认款项必须能还原到独立模拟端的同一流水。未决结果交给恢复任务核对。
    $confirmed = Invoke-CampusClient -Extra $name -Sql @'
SELECT CONCAT('p-',LOWER(HEX(attempt_id)),'.json'),order_id,gateway_serial,amount_fen
FROM payment_attempt WHERE status='SUCCESS'
UNION ALL
SELECT CONCAT('r-',LOWER(HEX(refund_id)),'.json'),p.order_id,r.refund_serial,r.amount_fen
FROM refund r JOIN payment_attempt p ON p.gateway_serial=r.original_serial WHERE r.status='SUCCESS';
'@
    if ($confirmed) {
        foreach ($row in ($confirmed -split '\r?\n')) {
            $file,$oid,$serial,$amount = $row.Split([char]9)
            $record = [IO.File]::ReadAllText("$base/payment-data/$file", $utf8) | ConvertFrom-Json
            $serialInFile = if ($file.StartsWith('r-')) { $record.refundSerial } else { $record.serial }
            if ($record.orderId -cne $oid -or $record.result -cne 'SUCCESS' -or $serialInFile -cne $serial -or
                [long]$record.amountFen -ne [long]$amount) { throw "模拟端回单与业务记录不符 $file" }
        }
    }
    $summary = Invoke-CampusClient -Extra $name -Sql @'
SELECT '订单、快照、未决付款、未决退款、未结案件、图片证据',
  (SELECT COUNT(*) FROM trade_order),(SELECT COUNT(*) FROM order_snapshot),
  (SELECT COUNT(*) FROM payment_attempt WHERE status IN ('STARTED','PENDING')),
  (SELECT COUNT(*) FROM refund WHERE status<>'SUCCESS'),
  (SELECT COUNT(*) FROM dispute_case WHERE status<>'CLOSED'),
  (SELECT COUNT(*) FROM evidence WHERE source_type='IMAGE');
SELECT '抽检举证图',u.file_path FROM evidence e JOIN upload u ON e.source_ref=u.image_id
 WHERE e.source_type='IMAGE' ORDER BY e.captured_at DESC LIMIT 3;
'@
    Write-Host $summary
    Write-Host "长期保留的图片已核对 $n 张。"
}

function Complete-CampusSetup {
    Confirm-CampusData
    [void](Invoke-CampusClient -Sql "ALTER USER 'campus'@'127.0.0.1' ACCOUNT UNLOCK;")
    [void](Invoke-CampusClient -User campus -Extra $name -Sql 'SELECT COUNT(*) FROM category;')
    Remove-Item -LiteralPath $marker
}

function Save-CampusBatch {
    Assert-CampusServer
    $online = Invoke-CampusClient -Sql 'SELECT @@global.log_bin;'
    if ($online -ne '1') { throw '实例未启用二进制日志。' }
    $root = Join-Path $base 'backups'
    if (!(Test-Path -LiteralPath $root)) {
        New-CampusDirectory $root
        Protect-CampusPath $root
    }
    $copy = Join-Path $root ((Get-Date).ToUniversalTime().ToString('yyyyMMdd-HHmmss-fff')+'Z')
    if (Test-Path -LiteralPath $copy) { throw '备份批次已存在。' }
    New-CampusDirectory $copy
    $version = Invoke-CampusClient -Sql 'SELECT VERSION();'
    $coordinate = if ([version]($version -split '-')[0] -ge [version]'8.0.26') { '--source-data=2' } else { '--master-data=2' }
    $options = "--single-transaction $coordinate --hex-blob --no-tablespaces --skip-add-drop-table --set-gtid-purged=OFF --result-file=database.sql $name"
    [void](Invoke-CampusClient -Tool mysqldump -Extra $options -Work $copy)
    $position = Get-Content -LiteralPath "$copy/database.sql" -Encoding UTF8 -TotalCount 80 |
        Where-Object { $_ -match '^-- CHANGE (REPLICATION SOURCE|MASTER) TO ' } | Select-Object -First 1
    if (!$position) { throw '未获取转储起点。' }
    # 锁定快照后复制不可变文件。仅带回正式回单，不复制临时文件和调试开关。
    foreach ($dir in 'images','payment-data','binlog') { New-CampusDirectory "$copy/$dir" }
    foreach ($dir in 'images','payment-data') {
        if (!(Test-Path -LiteralPath "$base/$dir")) { continue }
        Get-ChildItem -LiteralPath "$base/$dir" -File | Where-Object {
            $_.Name -cmatch '^[A-Za-z0-9_-]+\.(jpg|png|json)$'
        } | ForEach-Object {
            if ($_.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw '不接受链接文件。' }
            Copy-Item -LiteralPath $_.FullName -Destination "$copy/$dir"
        }
    }
    [void](Invoke-CampusClient -Sql 'FLUSH BINARY LOGS;')
    $logs = (Invoke-CampusClient -Sql 'SHOW BINARY LOGS;') -split '\r?\n'
    $prefix = Invoke-CampusClient -Sql 'SELECT @@global.log_bin_basename;'
    $logDir = Split-Path $prefix -Parent
    for ($i=0; $i -lt $logs.Count-1; $i++) {
        $fileName = ($logs[$i] -split '\t')[0]
        if ($fileName -cnotmatch '^[A-Za-z0-9_.-]+\.\d+$') { throw '二进制日志名称无效。' }
        Copy-Item -LiteralPath "$logDir/$fileName" -Destination "$copy/binlog"
    }
    $files = @(Get-ChildItem -LiteralPath $copy -File -Recurse | ForEach-Object {
        [ordered]@{path=$_.FullName.Substring($copy.Length+1).Replace('\','/'); size=$_.Length;
                   sha256=(Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash}
    })
    $info = [ordered]@{database=$name; version=$version; position=$position; serverUuid=(Invoke-CampusClient -Sql 'SELECT @@server_uuid;'); files=$files}
    [IO.File]::WriteAllText("$copy/manifest.json", ($info | ConvertTo-Json -Depth 4), $utf8)
    Write-Host "备份 $($files.Count) 个文件，清单及变更日志位于 $copy"
    return $copy
}

function Restore-CampusBatch {
    $info = [IO.File]::ReadAllText("$Batch/manifest.json", $utf8) | ConvertFrom-Json
    if ($name -cne $info.database -or !('database.sql' -cin $info.files.path)) { throw '数据库名不匹配或缺少备份。' }
    foreach ($item in $info.files) {
        if ($item.path -cnotmatch '^(database\.sql|images/[a-zA-Z0-9_-]+\.(jpg|png)|payment-data/[a-zA-Z0-9_-]+\.json|binlog/[a-zA-Z0-9_.-]+\.\d+)$') {
            throw '清单路径无效。'
        }
        $file = Get-Item -LiteralPath "$Batch/$($item.path)"
        if (($file.Attributes -band [IO.FileAttributes]::ReparsePoint) -or $file.Length -ne $item.size -or
                (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash -cne $item.sha256) {
            throw "备份文件校验失败 $($item.path)"
        }
    }
    Initialize-CampusServer
    try {
        foreach ($dir in 'images','payment-data') { New-CampusDirectory "$base/$dir" }
        foreach ($item in $info.files) {
            if ($item.path -match '^(images|payment-data)/') {
                Copy-Item -LiteralPath "$Batch/$($item.path)" -Destination "$base/$($item.path)"
            }
        }
        [void](Invoke-CampusClient -InputPath "$Batch/database.sql" -Extra $name)
        Complete-CampusSetup
    } finally { Stop-CampusServer }
    Write-Host "隔离恢复及核对完成，实例已关闭。CAMPUS_HOME=$base，DB_PORT=$port。"
}

switch ($Action) {
    'init' {
        Initialize-CampusServer
        try {
            foreach ($file in 'schema.sql','bootstrap.sql') {
                [void](Invoke-CampusClient -InputPath "$project/db/$file" -Extra $name)
            }
            Complete-CampusSetup
        } catch { Stop-CampusServer; throw }
        Write-Host "首次初始化成功。MySQL 127.0.0.1:$port/$name"
    }
    'start' { Start-CampusServer; Write-Host "MySQL 已启动 127.0.0.1:$port/$name" }
    'stop' { Stop-CampusServer; Write-Host 'MySQL 已关闭。' }
    'status' {
        Assert-CampusServer
        Write-Host (Invoke-CampusClient -User campus -Extra $name -Sql 'SELECT VERSION(),DATABASE(),@@port,@@datadir,@@global.log_bin;')
    }
    'backup' { Save-CampusBatch }
    'restore' { Restore-CampusBatch }
    'upgrade' {
        Assert-CampusServer
        [void](Invoke-CampusClient -InputPath "$project/db/upgrade-filter.sql" -Extra $name)
        $columns=Invoke-CampusClient -Sql "SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index SEPARATOR ',') FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='product' AND index_name='ix_product_filter';" -Extra $name
        if ($columns -ne 'sale_status,visibility,category_id,campus,price_fen') { throw '商品筛选复合索引与设计不一致，请检查数据库版本。' }
        Write-Host "ix_product_filter ($columns)"
    }
    'check' { Confirm-CampusData }
}
