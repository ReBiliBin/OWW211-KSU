#!/usr/bin/env python3
import os
import shutil
from pathlib import Path

k = Path(os.environ.get('KSU_KERNEL_DIR', '/root/build/oww211_ksu/kernel'))
_bridge = os.environ.get('KSU_BRIDGE', str(Path(__file__).with_name('oww211_ksym_bridge.h')))
shutil.copy(_bridge, k / 'oww211_ksym_bridge.h')

# 1. Patch include/util.h
util_h = k / 'include/util.h'
txt = util_h.read_text()
txt = txt.replace(
    '#if LINUX_VERSION_CODE >= KERNEL_VERSION(4, 19, 0) // ksyscall start',
    '#if LINUX_VERSION_CODE >= KERNEL_VERSION(4, 19, 0) && !defined(__arm__) // ksyscall start',
    1
)
# Remove inner extern redeclaration in direct-arg ksyscall_0..6 so bridge function-pointer macros work cleanly
old_block = '''#define ksyscall_0(name) ({						\\
	extern typeof(KSU_SYS_PREFIX(name)) KSU_SYS_PREFIX(name);	\\
	(long)KSU_SYS_PREFIX(name)();					\\
})

#define ksyscall_1(name, a) ({						\\
	extern typeof(KSU_SYS_PREFIX(name)) KSU_SYS_PREFIX(name);	\\
	(long)KSU_SYS_PREFIX(name)(a);					\\
})

#define ksyscall_2(name, a, b) ({					\\
	extern typeof(KSU_SYS_PREFIX(name)) KSU_SYS_PREFIX(name);	\\
	(long)KSU_SYS_PREFIX(name)(a, b);				\\
})

#define ksyscall_3(name, a, b, c) ({					\\
	extern typeof(KSU_SYS_PREFIX(name)) KSU_SYS_PREFIX(name);	\\
	(long)KSU_SYS_PREFIX(name)(a, b, c);				\\
})

#define ksyscall_4(name, a, b, c, d) ({					\\
	extern typeof(KSU_SYS_PREFIX(name)) KSU_SYS_PREFIX(name);	\\
	(long)KSU_SYS_PREFIX(name)(a, b, c, d);				\\
})

#define ksyscall_5(name, a, b, c, d, e) ({				\\
	extern typeof(KSU_SYS_PREFIX(name)) KSU_SYS_PREFIX(name);	\\
	(long)KSU_SYS_PREFIX(name)(a, b, c, d, e);			\\
})

#define ksyscall_6(name, a, b, c, d, e, f) ({				\\
	extern typeof(KSU_SYS_PREFIX(name)) KSU_SYS_PREFIX(name);	\\
	(long)KSU_SYS_PREFIX(name)(a, b, c, d, e, f);			\\
})'''

new_block = '''#define ksyscall_0(name) ((long)KSU_SYS_PREFIX(name)())
#define ksyscall_1(name, a) ((long)KSU_SYS_PREFIX(name)(a))
#define ksyscall_2(name, a, b) ((long)KSU_SYS_PREFIX(name)(a, b))
#define ksyscall_3(name, a, b, c) ((long)KSU_SYS_PREFIX(name)(a, b, c))
#define ksyscall_4(name, a, b, c, d) ((long)KSU_SYS_PREFIX(name)(a, b, c, d))
#define ksyscall_5(name, a, b, c, d, e) ((long)KSU_SYS_PREFIX(name)(a, b, c, d, e))
#define ksyscall_6(name, a, b, c, d, e, f) ((long)KSU_SYS_PREFIX(name)(a, b, c, d, e, f))'''

assert old_block in txt, 'ksyscall_0..6 block not found'
util_h.write_text(txt.replace(old_block, new_block, 1))

# 2. Patch downstream/syscall_table_common.h
sct_c = k / 'downstream/syscall_table_common.h'
txt = sct_c.read_text()
old_sct = 'static void *native_sct __read_mostly = (void *)sys_call_table;'
new_sct = '''#if defined(MODULE) && defined(CONFIG_ARM)
static void *native_sct __read_mostly = NULL;
#else
static void *native_sct __read_mostly = (void *)sys_call_table;
#endif'''
assert old_sct in txt
sct_c.write_text(txt.replace(old_sct, new_sct, 1))

# 3. Patch downstream/vmap_patch.h (_stext / _etext + fault-free vmap-first on ARM32)
vp_h = k / 'downstream/vmap_patch.h'
txt = vp_h.read_text()
old_st = '''\textern char _stext[], _etext[];
\tif (!(sc_addr >= (uintptr_t)_stext && sc_addr < (uintptr_t)_etext)) {'''
new_st = '''#if defined(MODULE) && defined(CONFIG_ARM)
\tif (!(sc_addr >= (uintptr_t)oww211_stext && sc_addr < (uintptr_t)oww211_etext)) {
#else
\textern char _stext[], _etext[];
\tif (!(sc_addr >= (uintptr_t)_stext && sc_addr < (uintptr_t)_etext)) {
#endif'''
assert old_st in txt
txt = txt.replace(old_st, new_st, 1)

old_patch = '''nodiscard static noinline int patch_ro_slot(uintptr_t slot_ptr, uintptr_t new_ptr)
{
\tif (!slot_ptr || !new_ptr)
\t\treturn -EINVAL;

\tif (!patch_ptr_slot_kick_cpu_safe((void **)slot_ptr, (void *)new_ptr))
\t\treturn 0;

\treturn patch_ro_slot_vmap(slot_ptr, new_ptr);
}'''
new_patch = '''nodiscard static noinline int patch_ro_slot(uintptr_t slot_ptr, uintptr_t new_ptr)
{
\tif (!slot_ptr || !new_ptr)
\t\treturn -EINVAL;

#if defined(CONFIG_ARM)
\t/* On ARM32 with CONFIG_STRICT_KERNEL_RWX, avoid triggering a kernel section
\t * permission Data Abort by mapping linear kernel pages writable via vmap first. */
\tif (virt_addr_valid((void *)slot_ptr)) {
\t\tint ret = patch_ro_slot_vmap(slot_ptr, new_ptr);
\t\tif (!ret)
\t\t\treturn 0;
\t}
#endif

\tif (!patch_ptr_slot_kick_cpu_safe((void **)slot_ptr, (void *)new_ptr))
\t\treturn 0;

\treturn patch_ro_slot_vmap(slot_ptr, new_ptr);
}'''
assert old_patch in txt, 'patch_ro_slot not found'
vp_h.write_text(txt.replace(old_patch, new_patch, 1))

# 4. Patch downstream/kallsyms_common.h (_stext / _etext)
kc_h = k / 'downstream/kallsyms_common.h'
txt = kc_h.read_text()
old_kc = '''\textern char _stext[], _etext[];
\tuintptr_t start = (uintptr_t)_stext;
\tuintptr_t end = (uintptr_t)_etext;'''
new_kc = '''#if defined(MODULE) && defined(CONFIG_ARM)
\tuintptr_t start = (uintptr_t)oww211_stext;
\tuintptr_t end = (uintptr_t)oww211_etext;
#else
\textern char _stext[], _etext[];
\tuintptr_t start = (uintptr_t)_stext;
\tuintptr_t end = (uintptr_t)_etext;
#endif'''
assert old_kc in txt
kc_h.write_text(txt.replace(old_kc, new_kc, 1))

# 5. Patch hook/lsm_hooks_list.c (remove local extern security_hook_heads)
lsm_c = k / 'hook/lsm_hooks_list.c'
txt = lsm_c.read_text()
txt = txt.replace(
    'extern struct security_hook_heads security_hook_heads;',
    '#if !(defined(MODULE) && defined(CONFIG_ARM))\nextern struct security_hook_heads security_hook_heads;\n#endif'
)
lsm_c.write_text(txt)

# 6. Patch selinux/rules.c, feature/selinux_hide.c, runtime/boot_event.c (remove local extern redeclarations)
rules_c = k / 'selinux/rules.c'
txt = rules_c.read_text()
old_avc = '''#if ((!defined(KSU_COMPAT_USE_SELINUX_STATE)) || LINUX_VERSION_CODE >= KERNEL_VERSION(6, 4, 0))
extern int avc_ss_reset(u32 seqno);
#else
extern int avc_ss_reset(struct selinux_avc *avc, u32 seqno);
#endif'''
new_avc = '''#if !(defined(MODULE) && defined(CONFIG_ARM))
#if ((!defined(KSU_COMPAT_USE_SELINUX_STATE)) || LINUX_VERSION_CODE >= KERNEL_VERSION(6, 4, 0))
extern int avc_ss_reset(u32 seqno);
#else
extern int avc_ss_reset(struct selinux_avc *avc, u32 seqno);
#endif
#endif'''
assert old_avc in txt
rules_c.write_text(txt.replace(old_avc, new_avc, 1))

sh_c = k / 'feature/selinux_hide.c'
txt = sh_c.read_text()
txt = txt.replace(
    'extern struct selinux_state selinux_state;',
    '#if !(defined(MODULE) && defined(CONFIG_ARM))\nextern struct selinux_state selinux_state;\n#endif'
)
sh_c.write_text(txt)

be_c = k / 'runtime/boot_event.c'
txt = be_c.read_text()
txt = txt.replace(
    'extern void ext4_unregister_sysfs(struct super_block *sb);',
    '#if !(defined(MODULE) && defined(CONFIG_ARM))\nextern void ext4_unregister_sysfs(struct super_block *sb);\n#endif'
)
be_c.write_text(txt)

# 7. Rewrite hook/syscall_table_hook_arm.c cleanly for direct-arg ARM32 + saved original fn pointers + late-load safety
sct_arm = k / 'hook/syscall_table_hook_arm.c'
sct_arm.write_text('''// SPDX-License-Identifier: GPL-2.0-only
/*
 * ARM32 (EABI) syscall table hook for KernelSU LKM (Linux 5.4 / OWW211).
 * On ARM32, sys_call_table entries ALWAYS take direct register/stack arguments
 * (never pt_regs wrappers), and LKM must call the saved original syscall pointers
 * rather than unexported extern sys_* symbols.
 */

#ifndef CONFIG_ARM
#error "only meant for ARM"
#endif

#define __ARMEABI_reboot	88
#define __ARMEABI_execve	11
#define __ARMEABI_execveat	387
#define __ARMEABI_faccessat	334
#define __ARMEABI_fstatat64	327
#define __ARMEABI_fstat64	197
#define __ARMEABI_read		3

static asmlinkage long (*armeabi_reboot)(int magic1, int magic2, unsigned int cmd, void __user *arg) __read_mostly = nullptr;
static asmlinkage long hook_armeabi_reboot(int magic1, int magic2, unsigned int cmd, void __user *arg)
{
	ksu_handle_sys_reboot(magic1, magic2, cmd, &arg);
	return armeabi_reboot(magic1, magic2, cmd, arg);
}

static asmlinkage long (*armeabi_execve)(const char __user *filename, const char __user *const __user *argv, const char __user *const __user *envp) __read_mostly = nullptr;
static asmlinkage long hook_armeabi_execve(const char __user *filename, const char __user *const __user *argv, const char __user *const __user *envp)
{
	ksu_handle_sys_execve(&filename, (void ***)&argv, (void ***)&envp);
	return armeabi_execve(filename, argv, envp);
}

static asmlinkage long (*armeabi_execveat)(int fd, const char __user *filename, const char __user *const __user *argv, const char __user *const __user *envp, int flags) __read_mostly = nullptr;
static asmlinkage long hook_armeabi_execveat(int fd, const char __user *filename, const char __user *const __user *argv, const char __user *const __user *envp, int flags)
{
	ksu_handle_sys_execveat(&fd, &filename, (void ***)&argv, (void ***)&envp, &flags);
	return armeabi_execveat(fd, filename, argv, envp, flags);
}

static asmlinkage long (*armeabi_faccessat)(int dfd, const char __user *filename, int mode) __read_mostly = nullptr;
static asmlinkage long hook_armeabi_faccessat(int dfd, const char __user *filename, int mode)
{
	ksu_handle_faccessat(&dfd, &filename, &mode, NULL);
	return armeabi_faccessat(dfd, filename, mode);
}

static asmlinkage long (*armeabi_fstatat64)(int dfd, const char __user *filename, struct stat64 __user *statbuf, int flag) __read_mostly = nullptr;
static asmlinkage long hook_armeabi_fstatat64(int dfd, const char __user *filename, struct stat64 __user *statbuf, int flag)
{
	ksu_handle_stat(&dfd, &filename, &flag);
	return armeabi_fstatat64(dfd, filename, statbuf, flag);
}

static asmlinkage long (*armeabi_fstat64)(unsigned long fd, struct stat64 __user *statbuf) __read_mostly = nullptr;
static asmlinkage long hook_armeabi_fstat64_ret(unsigned long fd, struct stat64 __user *statbuf)
{
	long ret = armeabi_fstat64(fd, statbuf);
	ksu_handle_fstat64_ret(&fd, &statbuf);
	return ret;
}

static asmlinkage long (*armeabi_read)(unsigned int fd, char __user *buf, size_t count) __read_mostly = nullptr;
static asmlinkage long hook_armeabi_read(unsigned int fd, char __user *buf, size_t count)
{
	ksu_handle_sys_read_fd(fd);
	return armeabi_read(fd, buf, count);
}

static int ksu_syscall_table_restore(void *data)
{
	set_user_nice(current, 19);

loop_start:
	msleep(1000);

	if (*(volatile bool *)&ksu_vfs_read_hook)
		goto loop_start;

	restore_syscall((void *)&armeabi_fstat64, __ARMEABI_fstat64, (void *)hook_armeabi_fstat64_ret, native_sct);
	restore_syscall((void *)&armeabi_read, __ARMEABI_read, (void *)hook_armeabi_read, native_sct);

	return 0;
}

static DEFINE_MUTEX(sucompat_toggle_mutex);

static void syscall_table_sucompat_enable(void)
{
	if (!native_sct)
		return;
	guarded_mutex_lock(&sucompat_toggle_mutex);

	replace_syscall((void *)&armeabi_execve, __ARMEABI_execve, (void *)hook_armeabi_execve, native_sct);
	replace_syscall((void *)&armeabi_execveat, __ARMEABI_execveat, (void *)hook_armeabi_execveat, native_sct);
	replace_syscall((void *)&armeabi_faccessat, __ARMEABI_faccessat, (void *)hook_armeabi_faccessat, native_sct);
	replace_syscall((void *)&armeabi_fstatat64, __ARMEABI_fstatat64, (void *)hook_armeabi_fstatat64, native_sct);
}

static void syscall_table_sucompat_disable(void)
{
	if (!native_sct)
		return;
	guarded_mutex_lock(&sucompat_toggle_mutex);

	restore_syscall((void *)&armeabi_execve, __ARMEABI_execve, (void *)hook_armeabi_execve, native_sct);
	restore_syscall((void *)&armeabi_execveat, __ARMEABI_execveat, (void *)hook_armeabi_execveat, native_sct);
	restore_syscall((void *)&armeabi_faccessat, __ARMEABI_faccessat, (void *)hook_armeabi_faccessat, native_sct);
	restore_syscall((void *)&armeabi_fstatat64, __ARMEABI_fstatat64, (void *)hook_armeabi_fstatat64, native_sct);
}

static void syscall_table_ksud_hook_init(void)
{
	if (!native_sct)
		return;
	replace_syscall((void *)&armeabi_reboot, __ARMEABI_reboot, (void *)hook_armeabi_reboot, native_sct);

	/* For late-loaded LKM (pid != 1), init.rc is already done — skip hot read/fstat64 hooks! */
	if (current->pid == 1) {
		replace_syscall((void *)&armeabi_fstat64, __ARMEABI_fstat64, (void *)hook_armeabi_fstat64_ret, native_sct);
		replace_syscall((void *)&armeabi_read, __ARMEABI_read, (void *)hook_armeabi_read, native_sct);
		kthread_run(ksu_syscall_table_restore, NULL, "unhook");
	}
}

static __init int ksu_syscall_table_hook_init(void)
{
	syscall_table_sucompat_enable();
	syscall_table_ksud_hook_init();
	return 0;
}
''')

# 8. Patch ksu.c
ksu_c = k / 'ksu.c'
txt = ksu_c.read_text()

old_guard = '''#ifdef MODULE
#ifndef CONFIG_ARM64
#error "LKM is only supported on ARM64!"
#endif

// for OOT builds like on ddk, just enable everything
#ifndef CONFIG_KSU_HEURISTIC_IN_TREE_BUILD
\t// #define LSM_USES_BRANCH_LINK 1
\t#define CONFIG_KSU_LSM_SECURITY_HOOKS 1
\t#define CONFIG_KSU_HACK_ARM64_BRANCH_LINK 1
\t#define CONFIG_KSU_FEATURE_ADBROOT 1
\t#define CONFIG_KSU_THRONE_TRACKER_ALWAYS_THREADED 1
#endif // CONFIG_KSU_HEURISTIC_IN_TREE_BUILD'''

new_guard = '''#ifdef MODULE
#if !defined(CONFIG_ARM64) && !defined(CONFIG_ARM)
#error "LKM is only supported on ARM64 or ARM!"
#endif

// for OOT builds like on ddk, just enable everything
#ifndef CONFIG_KSU_HEURISTIC_IN_TREE_BUILD
\t#define CONFIG_KSU_LSM_SECURITY_HOOKS 1
#ifdef CONFIG_ARM64
\t#define CONFIG_KSU_HACK_ARM64_BRANCH_LINK 1
#elif defined(CONFIG_ARM)
\t#define CONFIG_KSU_TAMPER_SYSCALL_TABLE 1
#endif
\t#define CONFIG_KSU_FEATURE_ADBROOT 1
\t#define CONFIG_KSU_THRONE_TRACKER_ALWAYS_THREADED 1
#endif // CONFIG_KSU_HEURISTIC_IN_TREE_BUILD'''

assert old_guard in txt
txt = txt.replace(old_guard, new_guard, 1)

# Include oww211_ksym_bridge.h right after SELinux headers
old_inc = '#ifndef KSU_COMPAT_USE_SELINUX_STATE\n#include "avc.h"\n#endif'
new_inc = '''#ifndef KSU_COMPAT_USE_SELINUX_STATE
#include "avc.h"
#endif

#if defined(MODULE) && defined(CONFIG_ARM)
#include "oww211_ksym_bridge.h"
#endif'''
assert old_inc in txt
txt = txt.replace(old_inc, new_inc, 1)

# Patch kernelsu_lkm_init() to initialize symbol bridge first and support enforce_selinux param
old_lkm_init = '''static int __init kernelsu_lkm_init(void)
{
\tkernelsu_init();

\t// list_del(&THIS_MODULE->list);
\tkobject_del(&THIS_MODULE->mkobj.kobj); // tiann/KernelSU fefb02e

\tif (current->pid == 1)
\t\treturn 0;

\tksu_late_loaded = true;

\tstop_init_rc_hook();
\tapply_kernelsu_rules();
\tcache_sid();
\tsetup_ksu_cred();
\tescape_to_root_forced();

\ttrack_throne(false);
\ton_post_fs_data();
\ton_boot_completed();

\tksu_feature_apply_forced();
\tkthread_run(ksu_disable_preinit_branch, nullptr, "kthread");

\tif (!!getenforce())
\t\treturn 0;
\tpr_info("Permissive SELinux, enforcing\\n");
\tsetenforce(true);

\treturn 0;
}'''

new_lkm_init = r'''static bool enforce_selinux = false;
module_param(enforce_selinux, bool, 0);

static void __init oww211_step_ksu_init(void) { kernelsu_init(); }
static void __init oww211_step_kobj_del(void) { kobject_del(&THIS_MODULE->mkobj.kobj); }
static void __init oww211_step_stop_rc(void) { stop_init_rc_hook(); }
static void __init oww211_step_rules(void) { apply_kernelsu_rules(); }
static void __init oww211_step_cache_sid(void) { cache_sid(); }
static void __init oww211_step_ksu_cred(void) { setup_ksu_cred(); }
static void __init oww211_step_escape(void) { escape_to_root_forced(); }
static void __init oww211_step_throne(void) { track_throne(false); }
static void __init oww211_step_post_fs(void) { on_post_fs_data(); }
static void __init oww211_step_boot_done(void) { on_boot_completed(); }
static void __init oww211_step_features(void) { ksu_feature_apply_forced(); }

static unsigned long oww211_guard_actual[2];

static noinline void __init oww211_run_guarded(const char *tag, void (*fn)(void))
{
	volatile unsigned long guard[16];
	int i;
	for (i = 0; i < 16; i++)
		guard[i] = 0xc0ffee00UL + i;

	oww211_guard_actual[0] = 0;
	oww211_guard_actual[1] = 0;
	asm volatile(
		"push {r4, r5, r6, lr}\n\t"
		"mov r6, %0\n\t"
		"mov r4, %1\n\t"
		"ldr r5, =0xc1a07408\n\t"
		"push {r4, r5}\n\t"
		"ldr r4, =0xc0102fb0\n\t"
		"push {r4, r5}\n\t"
		"ldr r12, [sp, #8]\n\t"
		"blx r12\n\t"
		"pop {r4, r5}\n\t"
		"add sp, sp, #8\n\t"
		"str r4, [r6, #0]\n\t"
		"str r5, [r6, #4]\n\t"
		"pop {r4, r5, r6, lr}\n\t"
		:
		: "r"(oww211_guard_actual), "r"(fn)
		: "r0", "r1", "r2", "r3", "r4", "r5", "r6", "ip", "lr", "cc", "memory"
	);
	if (oww211_guard_actual[0] != 0xc0102fb0UL || oww211_guard_actual[1] != 0xc1a07408UL) {
		pr_err("ksu-oww211: STACK CORRUPTED IN [%s]: w0=0x%08lx w1=0x%08lx\n",
		       tag, oww211_guard_actual[0], oww211_guard_actual[1]);
	} else {
		pr_info("ksu-oww211: step [%s] OK\n", tag);
	}
	for (i = 0; i < 16; i++) {
		if (guard[i] != 0xc0ffee00UL + i)
			pr_err("ksu-oww211: guard[%d] corrupted in [%s]: 0x%08lx\n", i, tag, guard[i]);
	}
}

static int __init kernelsu_lkm_init(void)
{
#if defined(MODULE) && defined(CONFIG_ARM)
	int bridge_ret = oww211_ksym_bridge_init();
	if (bridge_ret)
		return bridge_ret;
	native_sct = oww211_sys_call_table_ptr;
#endif

	oww211_run_guarded("kernelsu_init", oww211_step_ksu_init);
	oww211_run_guarded("kobject_del", oww211_step_kobj_del);

	if (current->pid == 1)
		return 0;

	ksu_late_loaded = true;

	/*
	 * 只装钩子 + 应用特性。setup_ksu_cred / escape_to_root / track_throne
	 * 会按我们打过补丁的 task_struct 偏移去写凭据和任务链表，实测它们一开，
	 * 几十秒内 binder 的 rbtree 就会被写坏（rb_insert_color 空指针）。
	 */
	oww211_run_guarded("apply_kernelsu_rules", oww211_step_rules);
	oww211_run_guarded("on_post_fs_data", oww211_step_post_fs);
	oww211_run_guarded("on_boot_completed", oww211_step_boot_done);

	if (enforce_selinux && !getenforce()) {
		pr_info("Permissive SELinux, enforcing\n");
		setenforce(true);
	}

	pr_info("ksu-oww211: kernelsu_lkm_init returning 0 cleanly!\n");
	return 0;
}'''

assert old_lkm_init in txt, 'kernelsu_lkm_init not found'
txt = txt.replace(old_lkm_init, new_lkm_init, 1)

# 4b. escape_to_root：不再手写 cred 字段，改用内核 API 造 root 凭据
ap_c = k / 'policy/app_profile.c'
apt = ap_c.read_text()
if 'OWW211_ESCAPE_BY_API' not in apt:
    old_body_start = 'static int escape_to_root(bool is_forced)\n{'
    i = apt.find(old_body_start)
    assert i >= 0, 'escape_to_root not found'
    j = apt.find('\n}\n', i)
    assert j > i, 'escape_to_root body end not found'
    new_body = ('static int escape_to_root(bool is_forced)\n{\n'
                '\t/* OWW211_ESCAPE_BY_API: 用 prepare_kernel_cred + commit_creds，\n'
                '\t * 不依赖 struct cred 的字段偏移（手写偏移会写坏内核堆）。 */\n'
                '\tstruct cred *new_cred;\n'
                '\t(void)is_forced;\n'
                '\tif (!prepare_kernel_cred || !commit_creds)\n'
                '\t\treturn -ENOSYS;\n'
                '\tnew_cred = prepare_kernel_cred(NULL);\n'
                '\tif (!new_cred)\n'
                '\t\treturn -ENOMEM;\n'
                '\tcommit_creds(new_cred);\n'
                '\treturn 0;')
    apt = apt[:i] + new_body + apt[j:]
    ap_c.write_text(apt)
    print('Applied OWW211_ESCAPE_BY_API')

    print('Applied OWW211_ESCAPE_BY_API')

ksu_c.write_text(txt)
print('All OWW211 ARMv7 5.4.134 LKM patches applied cleanly!')

# 5. ARM32 正确改写只读内核函数指针
#    上游的 vmap 别名思路本身没问题，错在取页：phys_to_page(__pa(base)) 只对
#    线性映射地址成立。ARM32 上模块的 .rodata 在模块区（vmalloc/模块段），
#    用 __pa 会算出垃圾 pfn，vmap 别名就映射到随机物理页 —— 这正是之前
#    「加载后几秒在无关函数里 Oops - undefined instruction」的来源。
#    set_memory_* 也不能用：ARM32 不拆 1MB section，碰到 section 会写坏页表。
vp_h2 = k / 'downstream/vmap_patch.h'
txt = vp_h2.read_text()
if 'OWW211_PAGE_OF_OK' not in txt:
    head = '#ifndef __KSU_H_VMAP_PATCH\n#define __KSU_H_VMAP_PATCH\n'
    if head in txt:
        txt = txt.replace(head, head + '\n#define OWW211_PAGE_OF_OK 1\n', 1)
    else:
        txt = '#define OWW211_PAGE_OF_OK 1\n' + txt

    helper = (
        '#ifdef OWW211_PAGE_OF_OK\n'
        '#if defined(CONFIG_ARM)\n'
        '/* 按地址区间取页：线性映射用 virt_to_page，模块/vmalloc 用 vmalloc_to_page */\n'
        'static struct page *oww211_page_of(uintptr_t addr)\n'
        '{\n'
        '\tuintptr_t page = addr & PAGE_MASK;\n'
        '\tstruct page *pg;\n'
        '\tif (page >= (uintptr_t)PAGE_OFFSET && page < oww211_high_memory)\n'
        '\t\tpg = virt_to_page((void *)page);\n'
        '\telse\n'
        '\t\tpg = oww211_vmalloc_to_page((void *)page);\n'
        '\tif (!pg || !pfn_valid(page_to_pfn(pg)))\n'
        '\t\treturn NULL;\n'
        '\treturn pg;\n'
        '}\n'
        '#endif\n'
        '#endif\n\n'
    )
    anchor = 'nodiscard static int patch_ro_slot_vmap(uintptr_t slot_ptr, uintptr_t new_ptr)'
    assert anchor in txt, 'patch_ro_slot_vmap not found'
    txt = txt.replace(anchor, helper + anchor, 1)

    old_page = '\tstruct page *page = phys_to_page(__pa(base));'
    new_page = ('#if defined(CONFIG_ARM) && defined(OWW211_PAGE_OF_OK)\n'
                '\tstruct page *page = oww211_page_of(base);\n'
                '#else\n'
                '\tstruct page *page = phys_to_page(__pa(base));\n'
                '#endif')
    assert old_page in txt, 'phys_to_page line not found'
    txt = txt.replace(old_page, new_page, 1)
    vp_h2.write_text(txt)
    print('Applied OWW211_PAGE_OF_OK (classified page lookup)')

# 5b. 页身份校验：vmap 出来的别名必须和原页内容一致，否则拒绝写入。
#     这样即使取页逻辑再出错，也只是钩子没装上，不会静默写坏内核内存。
txt = vp_h2.read_text()
if 'OWW211_GUARD_OK' not in txt:
    txt = txt.replace('#define OWW211_PAGE_OF_OK 1',
                      '#define OWW211_PAGE_OF_OK 1\n#define OWW211_GUARD_OK 1', 1)
    old_slot = '\tvoid **target_slot = (void **)((uintptr_t)writable_addr + offset);'
    new_slot = ('\tif (memcmp(writable_addr, (const void *)base, 64) != 0) {\n'
                '\t\tpr_err("OWW211: vmap alias mismatch slot=0x%lx page=0x%lx, skip\\n",\n'
                '\t\t       (unsigned long)slot_ptr, (unsigned long)base);\n'
                '\t\tvunmap(writable_addr);\n'
                '\t\treturn -EFAULT;\n'
                '\t}\n\n'
                + old_slot)
    assert old_slot in txt, 'target_slot anchor not found'
    txt = txt.replace(old_slot, new_slot, 1)
    vp_h2.write_text(txt)
    print('Applied OWW211_GUARD_OK (page identity guard)')
