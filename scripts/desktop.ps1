param([switch]$Stop,[switch]$Quiet,[string]$MySqlHome=$env:MYSQL_HOME)
$ErrorActionPreference='Stop'
$env:CAMPUS_HOME=Join-Path $env:LOCALAPPDATA 'CampusTradeCourse'
$env:DB_PORT='13326'
$env:DB_NAME='campus_trade'
$env:DB_USER='campus'
$env:DB_HOST='127.0.0.1'
$env:CAMPUS_BIND='127.0.0.1'
$env:PORT='8443'
$env:DB_PASSWORD=$null
$env:MYSQL_PWD=$null
if($Stop){
    & "$PSScriptRoot/stop.ps1"
    & "$PSScriptRoot/db/db.ps1" stop
    return
}
if(Test-Path "$env:CAMPUS_HOME/jdk/bin/java.exe"){$env:JAVA_HOME="$env:CAMPUS_HOME/jdk"}
if($env:JAVA_HOME){$env:Path="$env:JAVA_HOME/bin;$env:Path"}
if(!(Get-Command javac.exe -ErrorAction SilentlyContinue)){throw 'Requires JDK 17. Set JAVA_HOME.'}
if(!(Test-Path -LiteralPath "$env:CAMPUS_HOME/data/mysql.ibd")){
    if(!$MySqlHome){throw 'Set MYSQL_HOME to the root of a MySQL 8.0 binary distribution.'}
    & "$PSScriptRoot/db/db.ps1" init -MySqlHome $MySqlHome
}else{
    & "$PSScriptRoot/db/db.ps1" start
}
& "$PSScriptRoot/start.ps1"
$url='https://localhost:8443/'
for($i=0;$i -lt 75;$i++){
    $running=Get-Process -Id ([int](Get-Content "$env:CAMPUS_HOME/platform.pid")) -ErrorAction SilentlyContinue
    if(!$running){throw "Check $env:CAMPUS_HOME/platform.log"}
    $ready=Get-Content "$env:CAMPUS_HOME/platform.log" -Tail 80 -ErrorAction SilentlyContinue | Select-String 'Started Platform in'
    if($ready -or ($i -gt 2 -and $running.StartTime -lt (Get-Date).AddMinutes(-2))){
        $status=& curl.exe -ks --max-time 3 --noproxy '*' -o NUL -w '%{http_code}' $url
        if($status -eq '200'){
            Write-Host $url
            Write-Host 'Seller demo101 | Buyers demo102, demo103 | Admin demo901, demo902'
            Write-Host "Local demo password file: $env:CAMPUS_HOME\demo.key"
            if(!$Quiet){Write-Host "Demo password: $([IO.File]::ReadAllText("$env:CAMPUS_HOME/demo.key"))"}
            return
        }
    }
    Start-Sleep -Seconds 1
}
throw "Not ready. Check $env:CAMPUS_HOME/platform.log"
