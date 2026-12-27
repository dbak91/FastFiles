[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
if ([Environment]::OSVersion.Platform -ne [PlatformID]::Win32NT) { throw 'This signing setup uses Windows DPAPI.' }
$root = Split-Path $PSScriptRoot -Parent
$directory = Join-Path $root 'release-signing'
if (Test-Path $directory) { throw 'release-signing already exists. Restore/use the existing key; never overwrite a release identity.' }

$keytoolCmd = Get-Command keytool.exe -ErrorAction SilentlyContinue
if ($keytoolCmd) {
    $keytool = $keytoolCmd.Source
} elseif (Test-Path 'C:\Program Files\Android\openjdk\jdk-21.0.8\bin\keytool.exe') {
    $keytool = 'C:\Program Files\Android\openjdk\jdk-21.0.8\bin\keytool.exe'
} else {
    throw 'keytool.exe not found on PATH or in C:\Program Files\Android\openjdk\jdk-21.0.8\bin.'
}

New-Item -ItemType Directory -Path $directory | Out-Null
$bytes = New-Object byte[] 32
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
$password = [Convert]::ToBase64String($bytes)
[Array]::Clear($bytes, 0, $bytes.Length)
$secure = ConvertTo-SecureString $password -AsPlainText -Force
$secure | ConvertFrom-SecureString | Set-Content (Join-Path $directory 'password.dpapi') -Encoding ASCII
$previous = $env:FASTFILES_SIGNING_PASSWORD
try {
    $env:FASTFILES_SIGNING_PASSWORD = $password
    & $keytool -genkeypair -keystore (Join-Path $directory 'fastfiles-release.p12') -storetype PKCS12 -alias fastfiles-release -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=FastFiles Release, OU=dbak91.co.uk, O=dbak91.co.uk, C=GB' -storepass:env FASTFILES_SIGNING_PASSWORD -keypass:env FASTFILES_SIGNING_PASSWORD
    if ($LASTEXITCODE -ne 0) { throw 'Key generation failed.' }
    & $keytool -exportcert -rfc -keystore (Join-Path $directory 'fastfiles-release.p12') -alias fastfiles-release -storepass:env FASTFILES_SIGNING_PASSWORD -file (Join-Path $directory 'release-certificate.pem')
    if ($LASTEXITCODE -ne 0) { throw 'Certificate export failed.' }
    & $keytool -list -v -keystore (Join-Path $directory 'fastfiles-release.p12') -alias fastfiles-release -storepass:env FASTFILES_SIGNING_PASSWORD | Set-Content (Join-Path $directory 'certificate-info.txt') -Encoding UTF8
    if ($LASTEXITCODE -ne 0) { throw 'Certificate inspection failed.' }
    Write-Output 'Created FastFiles release key (uk.co.dbak91.fastfiles). Password encrypted via Windows DPAPI.'
} finally {
    $env:FASTFILES_SIGNING_PASSWORD = $previous
    $password = $null
    $secure.Dispose()
}
