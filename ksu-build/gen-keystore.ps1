<#
.SYNOPSIS
    生成固定签名用的 keystore，并输出 GitHub Secrets 需要的值。

.EXAMPLE
    pwsh -File .\ksu-build\gen-keystore.ps1 -Password "你的密码"

.EXAMPLE
    # 生成后如果本机装了 gh 并已登录，顺手把 secrets 设置好
    pwsh -File .\ksu-build\gen-keystore.ps1 -Password "你的密码" -SetSecrets
#>
param(
    [Parameter(Mandatory = $true)]
    [string]$Password,

    [string]$Alias = 'oww',
    [string]$OutFile = 'oww-release.jks',
    [string]$Dname = 'CN=OWW211 KSU, O=OWW211, C=CN',
    [switch]$Force,
    [switch]$SetSecrets
)

$ErrorActionPreference = 'Stop'

function Find-Keytool {
    $cmd = Get-Command keytool -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    if ($env:JAVA_HOME) {
        $p = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
        if (Test-Path $p) { return $p }
    }
    $cand = Get-ChildItem 'C:\Program Files\*\jdk*\bin\keytool.exe' -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if ($cand) { return $cand.FullName }
    throw '找不到 keytool：请安装 JDK 21，或设置 JAVA_HOME'
}

$resolved = Join-Path (Get-Location) $OutFile
if ((Test-Path $resolved) -and -not $Force) {
    throw "$resolved 已存在；确认要覆盖请加 -Force"
}

$keytool = Find-Keytool
Write-Host "keytool: $keytool"
Write-Host "生成 keystore: $resolved" -ForegroundColor Cyan

$ErrorActionPreference = 'Continue'
& $keytool -genkeypair `
    -keystore $resolved `
    -storepass $Password `
    -keypass $Password `
    -alias $Alias `
    -keyalg RSA -keysize 2048 -validity 10000 `
    -dname $Dname 2>&1 | Out-Null
$keytoolRc = $LASTEXITCODE
$ErrorActionPreference = 'Stop'

if ($keytoolRc -ne 0 -or -not (Test-Path $resolved)) {
    throw "keytool 执行失败 (exit $keytoolRc)，keystore 未生成"
}

$b64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($resolved))

Write-Host ''
Write-Host '=== GitHub Secrets（Settings -> Secrets and variables -> Actions）===' -ForegroundColor Green
Write-Host "KSU_KEYSTORE_B64        = $b64"
Write-Host "KSU_KEYSTORE_PASSWORD   = $Password"
Write-Host "KSU_KEY_ALIAS           = $Alias"
Write-Host "KSU_KEY_PASSWORD        = $Password"
Write-Host ''
Write-Host "keystore 文件: $resolved" -ForegroundColor Yellow
Write-Host '务必离线备份：丢失后无法给老用户发布更新。' -ForegroundColor Yellow

if ($SetSecrets) {
    if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
        Write-Warning '本机没有 gh，跳过自动设置 secrets'
    }
    else {
        gh secret set KSU_KEYSTORE_B64 --body $b64 | Out-Null
        gh secret set KSU_KEYSTORE_PASSWORD --body $Password | Out-Null
        gh secret set KSU_KEY_ALIAS --body $Alias | Out-Null
        gh secret set KSU_KEY_PASSWORD --body $Password | Out-Null
        Write-Host '已通过 gh 设置 4 个 secrets' -ForegroundColor Green
    }
}
