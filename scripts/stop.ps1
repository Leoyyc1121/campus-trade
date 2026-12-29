param([ValidateSet('all','platform','identity','payment')][string]$Only='all')
$ErrorActionPreference='Stop'
$folder = if ($env:CAMPUS_HOME) {[IO.Path]::GetFullPath($env:CAMPUS_HOME)} else { Join-Path (Split-Path $PSScriptRoot -Parent) '.local' }
$expected = @{platform='-jar target/campus-trade-1.0.0.jar'; identity='mock/CampusIdentityService.java';payment='mock/MockPaymentService.java'}
foreach($service in 'platform','identity','payment') {
    if($Only -ne 'all' -and $service -ne $Only){continue}
    $file=Join-Path $folder "$service.pid"
    if(!(Test-Path -LiteralPath $file)){continue}
    $processId=[int][IO.File]::ReadAllText($file)
    $proc=Get-CimInstance Win32_Process -Filter "ProcessId=$processId"
    if(!$proc){continue}
    $matchesProject=$proc.CommandLine -and $proc.CommandLine.Contains($expected[$service]) -and $proc.CommandLine.Contains('-Djava.net.preferIPv4Stack=true')
    if($proc.Name -ne 'java.exe' -or !$matchesProject){throw "PID $processId does not match $service. Left untouched."}
    if($service -eq 'platform' -and !$proc.CommandLine.Contains($folder)){throw 'Wrong application directory.'}
    Stop-Process -Id $processId -ErrorAction Stop
    Wait-Process -Id $processId -ErrorAction SilentlyContinue
    Write-Host "$service stopped"
}
