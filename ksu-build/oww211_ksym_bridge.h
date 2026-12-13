// SPDX-License-Identifier: GPL-2.0-only
/*
 * OWW211 (OPPO Watch 3 Pro, ARMv7 Linux 5.4.134-perf-00522-gb29f81177a79, no KASLR)
 * Runtime unexported kernel symbol bridge for out-of-tree KernelSU LKM.
 */
#ifndef __OWW211_KSYM_BRIDGE_H
#define __OWW211_KSYM_BRIDGE_H

#define OWW211_KALLSYMS_LOOKUP_NAME_ADDR 0xc01e89fcUL

static unsigned long (*oww211_kallsyms_lookup_name_fn)(const char *name) __read_mostly;

static unsigned long oww211_kallsyms_lookup_name(const char *name)
{
	if (unlikely(!oww211_kallsyms_lookup_name_fn || !name))
		return 0;
	return oww211_kallsyms_lookup_name_fn(name);
}

/* Data pointers resolved via kallsyms at module init */
static struct selinux_state *oww211_selinux_state_ptr __read_mostly;
static struct security_hook_heads *oww211_security_hook_heads_ptr __read_mostly;
static struct lsm_blob_sizes *oww211_selinux_blob_sizes_ptr __read_mostly;
static void *oww211_sys_call_table_ptr __read_mostly;
static char *oww211_stext __read_mostly;
static char *oww211_etext __read_mostly;
static rwlock_t *oww211_tasklist_lock_ptr __read_mostly;
static struct rw_semaphore *oww211_uts_sem_ptr __read_mostly;

/* Unexported core kernel functions */
static struct user_struct *(*oww211_alloc_uid)(kuid_t uid) __read_mostly;
static void (*oww211_free_uid)(struct user_struct *up) __read_mostly;
static void (*oww211_audit_log_n_untrustedstring)(struct audit_buffer *ab, const char *string, size_t n) __read_mostly;
static void (*oww211_change_pid)(struct task_struct *task, enum pid_type type, struct pid *pid) __read_mostly;
static long (*oww211_do_mount)(const char *dev_name, const char __user *dir_name,
			       const char *type_page, unsigned long flags, void *data_page) __read_mostly;
static void (*oww211_ext4_unregister_sysfs)(struct super_block *sb) __read_mostly;
static bool (*oww211_is_module_address)(unsigned long addr) __read_mostly;
static void (*oww211_set_fs_pwd)(struct fs_struct *fs, const struct path *path) __read_mostly;

/* 造/换 root 凭据：用内核 API，避免手写 struct cred 偏移 */
static struct cred *(*oww211_prepare_kernel_cred)(struct task_struct *daemon) __read_mostly;
static int (*oww211_commit_creds)(struct cred *new) __read_mostly;

/* 地址分类用：模块/vmalloc 区取页，以及线性映射上界 */
static struct page *(*oww211_vmalloc_to_page)(const void *addr) __read_mostly;
static unsigned long *oww211_high_memory_ptr __read_mostly;

/* Unexported SELinux functions */
static int (*oww211_avc_has_perm)(struct selinux_state *state, u32 ssid, u32 tsid,
				  u16 tclass, u32 requested, struct common_audit_data *auditdata) __read_mostly;
static int (*oww211_avc_ss_reset)(struct selinux_avc *avc, u32 seqno) __read_mostly;
static int (*oww211_avtab_alloc)(struct avtab *h, u32 nrules) __read_mostly;
static void (*oww211_avtab_destroy)(struct avtab *h) __read_mostly;
static struct avtab_node *(*oww211_avtab_insert_nonunique)(struct avtab *h, struct avtab_key *key,
							   struct avtab_datum *datum) __read_mostly;
static struct avtab_node *(*oww211_avtab_search_node)(struct avtab *h, struct avtab_key *key) __read_mostly;
static struct avtab_node *(*oww211_avtab_search_node_next)(struct avtab_node *node, int specified) __read_mostly;
static int (*oww211_ebitmap_get_bit)(struct ebitmap *e, unsigned long bit) __read_mostly;
static int (*oww211_ebitmap_set_bit)(struct ebitmap *e, unsigned long bit, int value) __read_mostly;
static int (*oww211_hashtab_insert)(struct hashtab *h, void *k, void *d) __read_mostly;
static void *(*oww211_hashtab_search)(struct hashtab *h, const void *k) __read_mostly;
static struct page *(*oww211_selinux_kernel_status_page)(struct selinux_state *state) __read_mostly;
static void (*oww211_selinux_status_update_policyload)(struct selinux_state *state, int seqno) __read_mostly;
static void (*oww211_selnl_notify_policyload)(u32 seqno) __read_mostly;

/* Unexported ARM32 direct-arg syscalls used by ksyscall_* */
static asmlinkage long (*oww211_sys_close)(unsigned int fd) __read_mostly;
static asmlinkage long (*oww211_sys_execve)(const char __user *filename,
					    const char __user *const __user *argv,
					    const char __user *const __user *envp) __read_mostly;
static asmlinkage long (*oww211_sys_munmap)(unsigned long addr, size_t len) __read_mostly;
static asmlinkage long (*oww211_sys_setns)(int fd, int nstype) __read_mostly;
static asmlinkage long (*oww211_sys_umount)(char __user *name, int flags) __read_mostly;
static asmlinkage long (*oww211_sys_unshare)(unsigned long unshare_flags) __read_mostly;

/* Inline replacements for objsec.h helpers to avoid extern selinux_blob_sizes */
static inline struct task_security_struct *oww211_selinux_cred(const struct cred *cred)
{
	return cred->security + oww211_selinux_blob_sizes_ptr->lbs_cred;
}

static inline struct inode_security_struct *oww211_selinux_inode(const struct inode *inode)
{
	return inode->i_security + oww211_selinux_blob_sizes_ptr->lbs_inode;
}

static inline struct file_security_struct *oww211_selinux_file(const struct file *file)
{
	return file->f_security + oww211_selinux_blob_sizes_ptr->lbs_file;
}

static inline u32 oww211_current_sid(void)
{
	const struct task_security_struct *tsec = oww211_selinux_cred(current_cred());
	return tsec->sid;
}

static int __init oww211_ksym_bridge_init(void)
{
	char symbuf[KSYM_NAME_LEN];

	/* Safety check: verify 0xc01e89fc really is kallsyms_lookup_name on this kernel */
	memset(symbuf, 0, sizeof(symbuf));
	sprint_symbol_no_offset(symbuf, OWW211_KALLSYMS_LOOKUP_NAME_ADDR);
	if (strcmp(symbuf, "kallsyms_lookup_name") != 0) {
		pr_err("ksu-oww211: kernel mismatch! 0x%lx is '%s', expected 'kallsyms_lookup_name'\n",
		       OWW211_KALLSYMS_LOOKUP_NAME_ADDR, symbuf);
		return -ENOENT;
	}
	oww211_kallsyms_lookup_name_fn = (void *)OWW211_KALLSYMS_LOOKUP_NAME_ADDR;
	pr_info("ksu-oww211: verified kallsyms_lookup_name @ 0x%lx\n", OWW211_KALLSYMS_LOOKUP_NAME_ADDR);

#define RESOLVE_SYM(dst, symname) do { \
	unsigned long __a = oww211_kallsyms_lookup_name(symname); \
	if (!__a) { \
		pr_err("ksu-oww211: failed to resolve symbol '%s'\n", symname); \
		return -ENOENT; \
	} \
	*(void **)&(dst) = (void *)__a; \
} while (0)

	/* Data */
	RESOLVE_SYM(oww211_selinux_state_ptr, "selinux_state");
	RESOLVE_SYM(oww211_security_hook_heads_ptr, "security_hook_heads");
	RESOLVE_SYM(oww211_selinux_blob_sizes_ptr, "selinux_blob_sizes");
	RESOLVE_SYM(oww211_sys_call_table_ptr, "sys_call_table");
	RESOLVE_SYM(oww211_stext, "_stext");
	RESOLVE_SYM(oww211_etext, "_etext");
	RESOLVE_SYM(oww211_tasklist_lock_ptr, "tasklist_lock");
	RESOLVE_SYM(oww211_uts_sem_ptr, "uts_sem");

	/* Core functions */
	RESOLVE_SYM(oww211_alloc_uid, "alloc_uid");
	RESOLVE_SYM(oww211_free_uid, "free_uid");
	RESOLVE_SYM(oww211_audit_log_n_untrustedstring, "audit_log_n_untrustedstring");
	RESOLVE_SYM(oww211_change_pid, "change_pid");
	RESOLVE_SYM(oww211_do_mount, "do_mount");
	RESOLVE_SYM(oww211_ext4_unregister_sysfs, "ext4_unregister_sysfs");
	RESOLVE_SYM(oww211_is_module_address, "is_module_address");
	RESOLVE_SYM(oww211_set_fs_pwd, "set_fs_pwd");
	RESOLVE_SYM(oww211_prepare_kernel_cred, "prepare_kernel_cred");
	RESOLVE_SYM(oww211_commit_creds, "commit_creds");
	RESOLVE_SYM(oww211_vmalloc_to_page, "vmalloc_to_page");
	RESOLVE_SYM(oww211_high_memory_ptr, "high_memory");

	/* SELinux functions */
	RESOLVE_SYM(oww211_avc_has_perm, "avc_has_perm");
	RESOLVE_SYM(oww211_avc_ss_reset, "avc_ss_reset");
	RESOLVE_SYM(oww211_avtab_alloc, "avtab_alloc");
	RESOLVE_SYM(oww211_avtab_destroy, "avtab_destroy");
	RESOLVE_SYM(oww211_avtab_insert_nonunique, "avtab_insert_nonunique");
	RESOLVE_SYM(oww211_avtab_search_node, "avtab_search_node");
	RESOLVE_SYM(oww211_avtab_search_node_next, "avtab_search_node_next");
	RESOLVE_SYM(oww211_ebitmap_get_bit, "ebitmap_get_bit");
	RESOLVE_SYM(oww211_ebitmap_set_bit, "ebitmap_set_bit");
	RESOLVE_SYM(oww211_hashtab_insert, "hashtab_insert");
	RESOLVE_SYM(oww211_hashtab_search, "hashtab_search");
	RESOLVE_SYM(oww211_selinux_kernel_status_page, "selinux_kernel_status_page");
	RESOLVE_SYM(oww211_selinux_status_update_policyload, "selinux_status_update_policyload");
	RESOLVE_SYM(oww211_selnl_notify_policyload, "selnl_notify_policyload");

	/* Direct-arg ARM32 syscalls */
	RESOLVE_SYM(oww211_sys_close, "sys_close");
	RESOLVE_SYM(oww211_sys_execve, "sys_execve");
	RESOLVE_SYM(oww211_sys_munmap, "sys_munmap");
	RESOLVE_SYM(oww211_sys_setns, "sys_setns");
	RESOLVE_SYM(oww211_sys_umount, "sys_umount");
	RESOLVE_SYM(oww211_sys_unshare, "sys_unshare");

#undef RESOLVE_SYM

	pr_info("ksu-oww211: all unexported kernel symbols resolved! sct=%px lsm=%px selinux=%px\n",
		oww211_sys_call_table_ptr, oww211_security_hook_heads_ptr, oww211_selinux_state_ptr);
	return 0;
}

/* Transparent macro redirections for unity build */
#define kallsyms_lookup_name		oww211_kallsyms_lookup_name
#define selinux_state			(*oww211_selinux_state_ptr)
#define security_hook_heads		(*oww211_security_hook_heads_ptr)
#define selinux_blob_sizes		(*oww211_selinux_blob_sizes_ptr)
#define selinux_cred(c)			oww211_selinux_cred(c)
#define selinux_inode(i)		oww211_selinux_inode(i)
#define selinux_file(f)			oww211_selinux_file(f)
#define current_sid()			oww211_current_sid()
#define tasklist_lock			(*oww211_tasklist_lock_ptr)
#define uts_sem				(*oww211_uts_sem_ptr)

#define alloc_uid			oww211_alloc_uid
#define free_uid			oww211_free_uid
#define audit_log_n_untrustedstring	oww211_audit_log_n_untrustedstring
#define change_pid			oww211_change_pid
#define do_mount			oww211_do_mount
#define ext4_unregister_sysfs		oww211_ext4_unregister_sysfs
#define is_module_address		oww211_is_module_address
#define set_fs_pwd			oww211_set_fs_pwd
#define prepare_kernel_cred		oww211_prepare_kernel_cred
#define commit_creds			oww211_commit_creds
#define oww211_high_memory		(*oww211_high_memory_ptr)

#define avc_has_perm			oww211_avc_has_perm
#define avc_ss_reset			oww211_avc_ss_reset
#define avtab_alloc			oww211_avtab_alloc
#define avtab_destroy			oww211_avtab_destroy
#define avtab_insert_nonunique		oww211_avtab_insert_nonunique
#define avtab_search_node		oww211_avtab_search_node
#define avtab_search_node_next		oww211_avtab_search_node_next
#define ebitmap_get_bit			oww211_ebitmap_get_bit
#define ebitmap_set_bit			oww211_ebitmap_set_bit
#define hashtab_insert			oww211_hashtab_insert
#define hashtab_search			oww211_hashtab_search
#define selinux_kernel_status_page	oww211_selinux_kernel_status_page
#define selinux_status_update_policyload oww211_selinux_status_update_policyload
#define selnl_notify_policyload		oww211_selnl_notify_policyload

#define sys_close			oww211_sys_close
#define sys_execve			oww211_sys_execve
#define sys_munmap			oww211_sys_munmap
#define sys_setns			oww211_sys_setns
#define sys_umount			oww211_sys_umount
#define sys_unshare			oww211_sys_unshare

#endif /* __OWW211_KSYM_BRIDGE_H */
