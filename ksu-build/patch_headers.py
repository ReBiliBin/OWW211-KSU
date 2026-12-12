#!/usr/bin/env python3
import os
from pathlib import Path

kdir = Path(os.environ.get('KERNEL_DIR', '/root/build/linux-5.4.134'))

# 1. Patch include/linux/module.h (add 36B pad after kobj in struct module_kobject)
mod_h = kdir / 'include/linux/module.h'
txt = mod_h.read_text()
if '__oww211_mkobj_pad' not in txt:
    old = 'struct module_kobject {\n\tstruct kobject kobj;'
    new = 'struct module_kobject {\n\tstruct kobject kobj;\n\tchar __oww211_mkobj_pad[36];'
    assert old in txt, 'module_kobject not found'
    mod_h.write_text(txt.replace(old, new, 1))
    print('Patched include/linux/module.h')

# 2. Patch security/selinux/ss/policydb.h (add 8B pad after mls_enabled)
pdb_h = kdir / 'security/selinux/ss/policydb.h'
txt = pdb_h.read_text()
if '__oww211_pdb_pad' not in txt:
    old = 'struct policydb {\n\tint mls_enabled;'
    new = 'struct policydb {\n\tint mls_enabled;\n\tu32 __oww211_pdb_pad[2];'
    assert old in txt, 'policydb not found'
    pdb_h.write_text(txt.replace(old, new, 1))
    print('Patched security/selinux/ss/policydb.h')

# 3. Patch include/linux/sched.h (add WALT +296 before mm, +8 before pid, +8 before ptracer_cred)
sched_h = kdir / 'include/linux/sched.h'
txt = sched_h.read_text()
if '__oww211_walt_pad' not in txt:
    old1 = '\tstruct mm_struct\t\t*mm;'
    new1 = '\tchar\t\t\t\t__oww211_walt_pad[296];\n\tstruct mm_struct\t\t*mm;'
    assert old1 in txt, 'task->mm not found'
    txt = txt.replace(old1, new1, 1)

    old2 = '\tpid_t\t\t\t\tpid;'
    new2 = '\tchar\t\t\t\t__oww211_mm_pad[8];\n\tpid_t\t\t\t\tpid;'
    assert old2 in txt, 'task->pid not found'
    txt = txt.replace(old2, new2, 1)

    old3 = '\t/* Objective and real subjective task credentials (COW): */'
    new3 = '\tchar\t\t\t\t__oww211_pid_pad[8];\n\t/* Objective and real subjective task credentials (COW): */'
    assert old3 in txt, 'task->cred comment not found'
    txt = txt.replace(old3, new3, 1)

    sched_h.write_text(txt)
    print('Patched include/linux/sched.h')
