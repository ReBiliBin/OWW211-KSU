#!/system/bin/sh
# ksu_load.sh —— 对应电脑端 load_kernelsu.sh 的 [4/6] + [5/6] 两段
# 由 root 通道执行（r.sh），不需要 Shizuku。
# 结果写到 /data/local/tmp/ksu_load.log，App 轮询这个文件。
LOG=/data/local/tmp/ksu_load.log
: > "$LOG" 2>/dev/null
chmod 666 "$LOG" 2>/dev/null

say() { echo "$*" >> "$LOG"; }

say "=== ksu_load start up=$(cut -d' ' -f1 /proc/uptime 2>/dev/null) ==="
say "TOKEN=$1"

# ---- 4/6 部署用户态（与电脑端一致）----
mkdir -p /data/adb/ksu/bin /data/adb/ksu/log /data/adb/modules
cp -f /data/local/tmp/ksud /data/adb/ksud
cp -f /data/local/tmp/busybox /data/adb/ksu/bin/busybox
chmod 0755 /data/adb /data/adb/ksu /data/adb/ksu/bin /data/adb/ksud /data/adb/ksu/bin/busybox
say "deploy_ok rc=$?"

# ---- 5/6 加载内核模块（与电脑端一致，参数也一致）----
if grep -q '^kernelsu ' /proc/modules 2>/dev/null; then
  say "already_loaded"
  say "__LOADED__"
else
  say "insmod /data/local/tmp/kernelsu.ko allow_shell=1 enforce_selinux=0 force_feature=selinux_hide:0"
  insmod /data/local/tmp/kernelsu.ko allow_shell=1 enforce_selinux=0 force_feature=selinux_hide:0
  rc=$?
  say "insmod_rc=$rc"
  if grep -q '^kernelsu ' /proc/modules 2>/dev/null; then
    say "__LOADED__"
  else
    say "__FAILED__"
  fi
fi

# ---- insmod 成功后立刻冻结 DF 载荷 ----
# DF 的 P2Service 会复活重喷 t065 blk0，把 h1 钩子写坏；用 SIGSTOP 冻结它，
# 进程不退出（GPU fence / binder 节点不被销毁），也不会再重喷。
for _p in $(ps -A -o PID,CMD 2>/dev/null | grep -F com.furruka.ghost | awk '{print $1}'); do
  kill -STOP "$_p" 2>/dev/null
done
say "df_frozen=$(ps -A -o PID,CMD 2>/dev/null | grep -cF com.furruka.ghost)"

# ---- ksud 生命周期（电脑端同样执行，失败忽略）----
/data/adb/ksud post-fs-data >/dev/null 2>&1
/data/adb/ksud services >/dev/null 2>&1
/data/adb/ksud boot-completed >/dev/null 2>&1
say "ksud_lifecycle_done"

# ---- 附上内核日志便于排查 ----
say "=== dmesg ==="
dmesg 2>/dev/null | grep -iE 'ksu|kernelsu|LSM:|replace_syscall' | tail -n 30 >> "$LOG" 2>/dev/null

say "__DONE__"
chmod 666 "$LOG" 2>/dev/null

# ---- 加载成功后立刻腾内存 ----
# pstore 显示加载成功后是 "System is deadlocked on memory"：模块本体
# （SELinux policy / 钩子）吃掉了本就不多的连续内存。Shizuku 已经没用
# （约 61MB），放在最后杀，避免影响前面任何一步。
am kill-all 2>/dev/null
sleep 1
killall -q shizuku_server libshizuku.so 2>/dev/null
sync
echo 3 > /proc/sys/vm/drop_caches 2>/dev/null
echo "freed=$(grep MemAvailable /proc/meminfo 2>/dev/null)" >> "$LOG" 2>/dev/null
chmod 666 "$LOG" 2>/dev/null
chmod 666 "$LOG" 2>/dev/null
