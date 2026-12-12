#!/usr/bin/env bash
# 编译 OWW211 (5.4.134-perf-00522) 可用的 kernelsu.ko
#
# 输入：
#   KSU_SRC  sKernelSU 仓库检出目录（必填，例如 CI 里的 ./upstream）
#   KVER     内核版本，默认 5.4.134
#   WORK     中间目录，默认 <repo>/.work-kernel
# 输出：
#   dist/kernelsu.ko
#
# 依赖（Ubuntu）：clang lld llvm bc flex bison libelf-dev libssl-dev xz-utils python3
#                 gcc-arm-linux-gnueabi binutils-arm-linux-gnueabi
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD="$ROOT/ksu-build"
WORK="${WORK:-$ROOT/.work-kernel}"
KVER="${KVER:-5.4.134}"
KERNEL="$WORK/linux-$KVER"
KSU_OUT="$WORK/oww211_ksu"
KSU_SRC="${KSU_SRC:?请设置 KSU_SRC 指向 sKernelSU 检出目录}"

mkdir -p "$WORK" "$ROOT/dist"

if [ ! -d "$KERNEL" ]; then
    echo "==> 下载 linux-$KVER"
    curl -fsSL -o "$WORK/linux-$KVER.tar.xz" \
        "https://cdn.kernel.org/pub/linux/kernel/v5.x/linux-$KVER.tar.xz"
    tar -xf "$WORK/linux-$KVER.tar.xz" -C "$WORK"
fi

echo "==> 写入 OWW211 设备内核配置"
cd "$KERNEL"
cp "$BUILD/kernel_config_out.txt" .config
# 防御：仓库在 Windows 上提交时可能混入 CRLF，make 会解析失败
sed -i 's/\r$//' .config
sed -i 's/^CONFIG_LOCALVERSION=.*/CONFIG_LOCALVERSION="-perf-00522-gb29f81177a79"/' .config
sed -i 's/^CONFIG_LOCALVERSION_AUTO=y/# CONFIG_LOCALVERSION_AUTO is not set/' .config
sed -i 's/^CONFIG_MODULE_SIG_ALL=y/# CONFIG_MODULE_SIG_ALL is not set/' .config

# 关键：主线 5.4.134 与 OWW211 有 3 处结构体布局差异（module / policydb /
# task_struct WALT），必须先把这些补丁打进内核树，否则编出来的模块偏移全错，
# 加载后写坏内核链表（实机表现：__wake_up_common 页错误 panic）。
echo "==> 应用 OWW211 结构体布局补丁"
KERNEL_DIR="$KERNEL" python3 "$BUILD/patch_headers.py"

KMAKE=(make -j"$(nproc)" ARCH=arm
        HOSTCC=clang CC=clang LD=ld.lld AR=llvm-ar NM=llvm-nm
        OBJCOPY=llvm-objcopy OBJDUMP=llvm-objdump STRIP=llvm-strip
        CROSS_COMPILE=arm-linux-gnueabi-)

echo "==> olddefconfig / modules_prepare"
"${KMAKE[@]}" olddefconfig
"${KMAKE[@]}" modules_prepare

# modules_prepare 不会生成 SELinux 的 flask.h / av_permissions.h，
# 而 KSU 的 ksu.c 会 include security/selinux/include/avc_ss.h。
"${KMAKE[@]}" security/selinux/

# modversions CRC 必须来自设备内核，不能用本地编出来的
tr -d '\r' < "$BUILD/Module.symvers" > ./Module.symvers

echo "==> 复制 KSU 内核源码并打 OWW211 补丁"
rm -rf "$KSU_OUT"
mkdir -p "$KSU_OUT"
cp -rL "$KSU_SRC/kernel" "$KSU_OUT/kernel"
KSU_KERNEL_DIR="$KSU_OUT/kernel" KSU_BRIDGE="$BUILD/oww211_ksym_bridge.h" \
    python3 "$BUILD/patch_ksu_oww211.py"

# 设备内核的 compile.h 在本地构建树里不存在，缺失会影响 vermagic 之外的 modinfo
if [ ! -f include/generated/compile.h ]; then
    cat > include/generated/compile.h <<'EOF'
#define UTS_MACHINE "arm"
#define UTS_VERSION "#1 SMP PREEMPT"
#define LINUX_COMPILE_BY "oww211"
#define LINUX_COMPILE_HOST "build"
#define LINUX_COMPILER "clang"
EOF
fi

echo "==> 编译 kernelsu.ko"
make -C "$KERNEL" M="$KSU_OUT/kernel" CONFIG_KSU=m ARCH=arm \
    HOSTCC=clang CC=clang LD=ld.lld AR=llvm-ar NM=llvm-nm \
    OBJCOPY=llvm-objcopy OBJDUMP=llvm-objdump STRIP=llvm-strip \
    CROSS_COMPILE=arm-linux-gnueabi- modules

echo "==> 校验（vermagic / CRC / 符号版本）"
KSU_KO="$KSU_OUT/kernel/kernelsu.ko" \
DFK_KO="$BUILD/dfk.ko" \
SYMVERS="$BUILD/Module.symvers" \
    python3 "$BUILD/verify_ko.py"

cp "$KSU_OUT/kernel/kernelsu.ko" "$ROOT/dist/kernelsu.ko"
sha256sum "$ROOT/dist/kernelsu.ko" | tee "$ROOT/dist/kernelsu.ko.sha256"
echo "==> 完成：dist/kernelsu.ko"
