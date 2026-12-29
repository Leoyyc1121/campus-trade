param([switch]$Build,[ValidateSet('all','platform','identity','payment')][string]$Only='all')
. "$PSScriptRoot/config.ps1"
if(!$env:DB_PASSWORD){throw 'Set DB_PASSWORD before startup.'}
Push-Location $project
try {
    if($Build){ & mvn.cmd -B -ntp clean package; if($LASTEXITCODE){throw 'Build failed'} }
    $jar='target/campus-trade-1.0.0.jar'
    if(!(Test-Path $jar)){throw 'Build the jar first.'}
    function Start-CampusProcess($name,$arguments){
        if($Only -ne 'all' -and $Only -ne $name){return}
        $pidFile=Join-Path $folder "$name.pid"
        if(Test-Path $pidFile){
            $old=Get-Process -Id ([int](Get-Content $pidFile)) -ErrorAction SilentlyContinue
            if($old -and $old.ProcessName -eq 'java'){Write-Host "$name running";return}
        }
        $p=Start-Process -FilePath 'java.exe' -WorkingDirectory $project -ArgumentList ("-Dfile.encoding=UTF-8 -Duser.timezone=UTC -Djava.net.preferIPv4Stack=true "+$arguments) -WindowStyle Hidden -PassThru -RedirectStandardOutput "$folder/$name.log" -RedirectStandardError "$folder/$name.err"
        [IO.File]::WriteAllText($pidFile,[string]$p.Id)
        Write-Host "$name PID $($p.Id)"
    }
    Start-CampusProcess identity 'mock/CampusIdentityService.java'
    Start-CampusProcess payment 'mock/MockPaymentService.java'
    $store='"-Djavax.net.ssl.trustStore='+$env:CAMPUS_TRUST+'"'
    Start-CampusProcess platform "-Xmx1536m $store -jar $jar"
}finally{Pop-Location}
