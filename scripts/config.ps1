$ErrorActionPreference='Stop'
$project=Split-Path $PSScriptRoot -Parent
if (!$env:CAMPUS_HOME) { $env:CAMPUS_HOME=Join-Path $project '.local' }
$folder=$env:CAMPUS_HOME
[void][IO.Directory]::CreateDirectory($folder)
function Get-CampusLocalKey([string]$Name) {
    $path=Join-Path $folder $Name
    if(!(Test-Path -LiteralPath $path)){[IO.File]::WriteAllText($path,[guid]::NewGuid().ToString('N'))}
    return [IO.File]::ReadAllText($path).Trim()
}
$env:CAMPUS_STORE_PASSWORD=Get-CampusLocalKey 'tls.key'
$env:CAMPUS_SERVICE_KEY=Get-CampusLocalKey 'service.key'
$env:CAMPUS_DEMO_PASSWORD=Get-CampusLocalKey 'demo.key'
$env:CAMPUS_KEYSTORE=(Join-Path $folder 'localhost.p12')
$env:CAMPUS_CERT=Join-Path $folder 'localhost.pem'
$env:CAMPUS_PAYMENT_DIR=Join-Path $folder 'payment-data'
$env:CAMPUS_IMAGE_DIR=Join-Path $folder 'images'
$env:CAMPUS_NOTICE_PAUSE=Join-Path $folder 'notice.pause'
if(!$env:DB_PASSWORD -and (Test-Path "$folder/app.key")){$env:DB_PASSWORD=Get-CampusLocalKey 'app.key'}
if(!(Test-Path $env:CAMPUS_KEYSTORE)){
    & keytool -genkeypair -alias campus -dname "CN=localhost" -ext "SAN=dns:localhost,ip:127.0.0.1" -keyalg RSA -keysize 3072 -validity 365 -storetype PKCS12 -keystore "$env:CAMPUS_KEYSTORE" -storepass:env CAMPUS_STORE_PASSWORD
    if($LASTEXITCODE){throw "keytool failed"}
}
if(!(Test-Path $env:CAMPUS_CERT)){
    & keytool -exportcert -rfc -alias campus -keystore "$env:CAMPUS_KEYSTORE" -storepass:env CAMPUS_STORE_PASSWORD -file "$env:CAMPUS_CERT"
    if($LASTEXITCODE){throw "certificate export failed"}
}

$env:CAMPUS_TRUST=Join-Path $folder 'trusted.p12'
if(!(Test-Path $env:CAMPUS_TRUST)){
    & keytool -importcert -noprompt -file "$env:CAMPUS_CERT" -alias campus -keystore "$env:CAMPUS_TRUST" -storetype PKCS12 -storepass:env CAMPUS_STORE_PASSWORD
    if($LASTEXITCODE){throw "certificate import failed"}
}
