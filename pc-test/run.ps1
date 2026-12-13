<#
.SYNOPSIS
    OWW211 KernelSU PC 测试台

.DESCRIPTION
    把「喷雾 -> 腾内存 -> insmod -> 功能验证」这一套固化下来，用电脑驱动手表，
    避免每次手打命令、也避免手表端 App 的内存开销干扰实验。

    每一步都写日志到 pc-test\logs\，失败不会中断（除非加了 -StopOnError）。

.PARAMETER Reboot
    先重启手表，等系统起来再开始（推荐，喷雾一次开机只能用一次）。

.PARAMETER MountTest
    加载后额外做模块挂载实验（tmpfs upper overlay）。

.PARAMETER Zygisk
    加载后装上 Zygisk Next 并触发 post-fs-data，观察会不会 OOM。

.PARAMETER Soak
    加载后持续采样多少秒（默认 0 = 不采样）。

.EXAMPLE
    .\run.ps1 -Reboot -Soak 300
    .\run.ps1 -MountTest
#>
[CmdletBinding()]
param(
    [switch]$Reboot,
    [switch]$MountTest,
    [switch]$Zygisk,
    [int]$Soak = 0,
    [int]$BootTimeoutSec = 300
)

$ErrorActionPreference = 'Stop'

# ---------- 路径 ----------
$Here       = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot   = Split-Path -Parent $Here
$Assets     = Join-Path $RepoRoot 'app\src\main\assets'
$LogDir     = Join-Path $Here 'logs'
$Adb        = if ($env:ADB) { $env:ADB } else { 'adb' }
$Serial     = $env:DEVICE_SERIAL
$Tmp        = '/data/local/tmp'
$Dfr        = "$Tmp/.dfr"

New-Item -ItemType Directory -Force -Path $LogDir | Out-Null
$Stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$Log   = Join-Path $LogDir "run-$Stamp.log"

function Log([string]$msg, [string]$color = 'Gray') {
    $line = "[{0}] {1}" -f (Get-Date -Format 'HH:mm:ss'), $msg
    Write-Host $line -ForegroundColor $color
    Add-Content -Path $Log -Value $line -Encoding utf8
}

function Fail([string]$msg) {
    Log "FAIL: $msg" 'Red'
    throw $msg
}

# ---------- adb 封装 ----------
function Invoke-Adb([string[]]$argv) {
    $full = @()
    if ($Serial) { $full += @('-s', $Serial) }
    $full += $argv
    # adb 把进度写到 stderr，不能让它触发 ErrorActionPreference=Stop
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $out = & $Adb @full 2>&1
        return ($out | Out-String).Trim()
    } finally {
        $ErrorActionPreference = $prev
    }
}

function Sh([string]$cmd) { Invoke-Adb @('shell', $cmd) }
function ShOut([string]$cmd) { return (Sh $cmd) }

function Wait-Device([int]$timeoutSec = 120) {
    $deadline = (Get-Date).AddSeconds($timeoutSec)
    while ((Get-Date) -lt $deadline) {
        $state = (Invoke-Adb @('get-state')) -join ''
        if ($state -match 'device') { return $true }
        Start-Sleep -Seconds 3
    }
    return $false
}

function Wait-Boot([int]$timeoutSec = 300) {
    $deadline = (Get-Date).AddSeconds($timeoutSec)
    while ((Get-Date) -lt $deadline) {
        $b = (Sh 'getprop sys.boot_completed').Trim()
        if ($b -eq '1') { return $true }
        Start-Sleep -Seconds 5
    }
    return $false
}

# ---------- .dfr 通道 ----------
function Send-Dfr([string]$command, [int]$timeoutSec = 30) {
    $tmpFile = Join-Path $env:TEMP "dfr_cmd_$([guid]::NewGuid().ToString('N')).txt"
    Set-Content -Path $tmpFile -Value $command -Encoding utf8 -NoNewline
    try {
        Sh "rm -f $Dfr/out" | Out-Null
        Invoke-Adb @('push', $tmpFile, "$Dfr/cmd") | Out-Null
        $deadline = (Get-Date).AddSeconds($timeoutSec)
        while ((Get-Date) -lt $deadline) {
            Start-Sleep -Milliseconds 500
            $out = ShOut "cat $Dfr/out 2>/dev/null"
            if ($out -match 'rc=\d+') { return $out }
        }
        return (ShOut "cat $Dfr/out 2>/dev/null")
    } finally {
        Remove-Item $tmpFile -ErrorAction SilentlyContinue
    }
}

function Push-IfExists([string]$src, [string]$dst) {
    if (-not (Test-Path $src)) { Fail "缺少文件: $src" }
    Invoke-Adb @('push', $src, $dst) | Out-Null
}

# ---------- 流程 ----------
Log "=== OWW211 PC 测试台 ===" Cyan
Log "repo : $RepoRoot"
Log "log  : $Log"

if (-not (Wait-Device 20)) { Fail "没有设备（adb devices 里看不到）" }
Log "设备: $(Invoke-Adb @('shell', 'getprop ro.product.model'))"

if ($Reboot) {
    Log "-- 重启手表 --" Yellow
    Invoke-Adb @('reboot') | Out-Null
    Start-Sleep -Seconds 20
    if (-not (Wait-Device $BootTimeoutSec)) { Fail "重启后设备没回来" }
    if (-not (Wait-Boot $BootTimeoutSec)) { Fail "系统没起来（sys.boot_completed != 1）" }
    Log "重启完成，等待 45s 让系统稳定"
    Start-Sleep -Seconds 45
}

$uptime = (Sh 'cat /proc/uptime').Split(' ')[0]
Log "当前 uptime: $uptime s"

# 1. 推资产
Log "-- [1/6] 推送资产 --" Yellow
Push-IfExists (Join-Path $Assets 'm.img')          "$Tmp/m.img"
Push-IfExists (Join-Path $Assets '_sumy_escalate.sh') "$Tmp/_sumy_escalate.sh"
Push-IfExists (Join-Path $Assets 'r.sh')           "$Tmp/r.sh"
Push-IfExists (Join-Path $Assets 'su')             "$Tmp/su"
Push-IfExists (Join-Path $Assets 'sumyd')          "$Tmp/sumyd"
Push-IfExists (Join-Path $Assets 'start.sh')       "$Tmp/start.sh"
Push-IfExists (Join-Path $Assets 'ksu_load.sh')    "$Tmp/ksu_load.sh"
Push-IfExists (Join-Path $Assets 'ksu\ksud')       "$Tmp/ksud"
Push-IfExists (Join-Path $Assets 'ksu\busybox')    "$Tmp/busybox"
$koLocal = Join-Path $Here 'kernelsu.ko'
if (-not (Test-Path $koLocal)) { $koLocal = Join-Path $RepoRoot 'dist\kernelsu.ko' }
Push-IfExists $koLocal "$Tmp/kernelsu.ko"

$blocks = Get-ChildItem (Join-Path $Assets 'blocks') -File -ErrorAction SilentlyContinue
if ($blocks) {
    Sh "mkdir -p $Tmp/blocks" | Out-Null
    foreach ($b in $blocks) { Invoke-Adb @('push', $b.FullName, "$Tmp/blocks/$($b.Name)") | Out-Null }
    Log "blocks: $($blocks.Count) 个"
}
Sh "chmod 755 $Tmp/*.sh $Tmp/su $Tmp/sumyd $Tmp/ksud $Tmp/busybox 2>/dev/null" | Out-Null
Log "资产就位"

# 2. 喷雾
Log "-- [2/6] 喷雾提权（uid2000 -> uid0 通道）--" Yellow
$sum = Sh "sh $Tmp/_sumy_escalate.sh 2>&1 | tail -n 3"
Log $sum
if ($sum -notmatch 'ready=YES') { Fail "喷雾没成功（看日志里 SUM 的输出）" }

$ready = Sh "cat $Dfr/ready 2>/dev/null"
Log "ready: $($ready -replace "`n", ' | ')"

# 3. 腾内存 + 加载
Log "-- [3/6] 腾内存并加载内核模块 --" Yellow
$memBefore = Sh 'grep MemAvailable /proc/meminfo'
Log "加载前: $memBefore"

$loadCmd = @(
    'killall -q shizuku_server libshizuku.so 2>/dev/null',
    'am kill-all 2>/dev/null',
    'sleep 1; sync',
    'echo 3 > /proc/sys/vm/drop_caches 2>/dev/null',
    'echo 1 > /proc/sys/vm/compact_memory 2>/dev/null',
    'echo FREE=$(grep MemAvailable /proc/meminfo)',
    "insmod $Tmp/kernelsu.ko allow_shell=1 enforce_selinux=0; echo insmod_rc=`$?",
    'grep -c kernelsu /proc/modules'
) -join '; '

$out = Send-Dfr $loadCmd 40
Log $out
if ($out -notmatch 'insmod_rc=0') { Fail "insmod 失败" }

# 4. 基础功能
Log "-- [4/6] 功能验证 --" Yellow
$checks = [ordered]@{
    'module'   = 'grep -c kernelsu /proc/modules'
    'selinux'  = 'getenforce'
    'su'       = 'su -c "id" 2>&1 | head -1'
    'cap'      = 'su -c "grep CapEff /proc/self/status" 2>&1 | head -1'
    'ksud'     = '/data/adb/ksud debug version 2>&1 || su -c "/data/adb/ksud debug version" 2>&1'
    'modules'  = 'su -c "/data/adb/ksud module list" 2>&1 | head -3'
}
foreach ($k in $checks.Keys) {
    $v = Sh $checks[$k]
    Log ("  {0,-8} {1}" -f $k, ($v -replace "`n", ' '))
}

# 5. 可选：模块挂载实验
if ($MountTest) {
    Log "-- [5/6] 模块挂载实验（tmpfs upper）--" Yellow
    $probe = @(
        'M=/data/adb/modules/ksu_mount_test',
        'mkdir -p $M/system/etc',
        'echo MOUNT_OK_FROM_MODULE > $M/system/etc/ksu_mount_test.txt',
        'rm -rf /mnt/ksu_modules; mkdir -p /mnt/ksu_modules',
        'mount -t tmpfs -o size=96m tmpfs /mnt/ksu_modules',
        'mkdir -p /mnt/ksu_modules/up /mnt/ksu_modules/work',
        'cp -a $M/system/. /mnt/ksu_modules/up/',
        'mount -t overlay overlay -o lowerdir=/system,upperdir=/mnt/ksu_modules/up,workdir=/mnt/ksu_modules/work /system',
        'echo overlay_rc=$?',
        'cat /system/etc/ksu_mount_test.txt'
    ) -join '; '
    $r = Send-Dfr $probe 40
    Log $r
    $visible = Sh 'cat /system/etc/ksu_mount_test.txt 2>&1'
    Log "普通 shell 可见性: $visible"
}

# 6. 可选：Zygisk
if ($Zygisk) {
    $zip = Join-Path $Here 'zips\zygisk-next.zip'
    if (-not (Test-Path $zip)) { Log "跳过：$zip 不存在（先下载 Zygisk Next release 放进去）" 'DarkYellow' }
    else {
        Log "-- [6/6] Zygisk Next 实验 --" Yellow
        Invoke-Adb @('push', $zip, "$Tmp/zygisk-next.zip") | Out-Null
        Log (Sh "su -c '/data/adb/ksud module install $Tmp/zygisk-next.zip' 2>&1 | tail -3")
        Log (Sh "su -c '/data/adb/ksud post-fs-data' 2>&1 | tail -5")
        Start-Sleep -Seconds 5
        Log "zygisk 日志: " + (Sh "su -c 'logcat -d -t 200 2>/dev/null | grep -i zygisk | tail -5' 2>&1")
    }
}

# 7. 采样
if ($Soak -gt 0) {
    Log "-- 采样 $Soak 秒 --" Yellow
    $deadline = (Get-Date).AddSeconds($Soak)
    $samples = 0
    while ((Get-Date) -lt $deadline) {
        $state = (Invoke-Adb @('get-state')) -join ''
        if ($state -notmatch 'device') { Log "设备掉线（很可能崩了）" 'Red'; break }
        $s = Sh 'cat /proc/uptime; grep -c kernelsu /proc/modules; grep MemAvailable /proc/meminfo'
        Log (($s -replace "`n", ' | '))
        $samples++
        Start-Sleep -Seconds 30
    }
    Log "采样 $samples 次"
}

Log "=== 完成，日志: $Log ===" Cyan
