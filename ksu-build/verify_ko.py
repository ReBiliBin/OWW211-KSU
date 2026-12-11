#!/usr/bin/env python3
import os
import struct, subprocess
from pathlib import Path

_here = Path(__file__).parent
ko_path = os.environ.get('KSU_KO', '/root/build/oww211_ksu/kernel/kernelsu.ko')
dfk_path = os.environ.get('DFK_KO', str(_here / 'dfk.ko'))
symvers_path = os.environ.get('SYMVERS', str(_here / 'Module.symvers'))

def parse_elf32(path):
    d = open(path, 'rb').read()
    e_type, e_machine, e_version, e_entry, e_phoff, e_shoff, e_flags, e_ehsize, e_phentsize, e_phnum, e_shentsize, e_shnum, e_shstrndx = struct.unpack_from('<HHIIIIIHHHHHH', d, 16)
    shstr_off = struct.unpack_from('<I', d, e_shoff + e_shstrndx * e_shentsize + 16)[0]
    secs = {}
    for i in range(e_shnum):
        off = e_shoff + i * e_shentsize
        sh_name, sh_type, sh_flags, sh_addr, sh_offset, sh_size, sh_link, sh_info, sh_addralign, sh_entsize = struct.unpack_from('<10I', d, off)
        name = d[shstr_off + sh_name : d.index(b'\x00', shstr_off + sh_name)].decode()
        secs[name] = (sh_offset, sh_size, sh_type, sh_flags)
    return d, {'type': e_type, 'machine': e_machine, 'flags': e_flags}, secs

d_ksu, hdr_ksu, secs_ksu = parse_elf32(ko_path)
d_dfk, hdr_dfk, secs_dfk = parse_elf32(dfk_path)

print('=== 1. ELF Header Comparison ===')
print(f'  dfk.ko     : type={hdr_dfk["type"]} machine={hdr_dfk["machine"]} flags=0x{hdr_dfk["flags"]:x}')
print(f'  kernelsu.ko: type={hdr_ksu["type"]} machine={hdr_ksu["machine"]} flags=0x{hdr_ksu["flags"]:x}')

def get_modinfo(d, secs):
    off, sz, _, _ = secs['.modinfo']
    return [x.decode('utf-8', 'replace') for x in d[off:off+sz].split(b'\x00') if x]

mi_dfk = get_modinfo(d_dfk, secs_dfk)
mi_ksu = get_modinfo(d_ksu, secs_ksu)
vm_dfk = [x for x in mi_dfk if x.startswith('vermagic=')][0]
vm_ksu = [x for x in mi_ksu if x.startswith('vermagic=')][0]
print('\n=== 2. Vermagic & Modinfo ===')
print(f'  dfk.ko vermagic     : {vm_dfk!r}')
print(f'  kernelsu.ko vermagic: {vm_ksu!r}')
print(f'  EXACT MATCH?        : {vm_dfk == vm_ksu}')
for x in mi_ksu:
    print(f'  modinfo: {x}')

print('\n=== 3. Critical Sections ===')
for s in ('.gnu.linkonce.this_module', '.plt', '.init.plt', '.pv_table', '.alt.smp.init', '__versions'):
    print(f'  {s:28s}: {secs_ksu.get(s, "MISSING")}')

print('\n=== 4. this_module relocations ===')
out = subprocess.check_output(['llvm-readelf', '-r', ko_path], text=True)
in_tm = False
rel_types = {}
for l in out.splitlines():
    if l.startswith("Relocation section '"):
        in_tm = ('.rel.gnu.linkonce.this_module' in l)
    if in_tm:
        print(' ', l)
    parts = l.split()
    if len(parts) >= 3 and parts[2].startswith('R_ARM_'):
        rel_types[parts[2]] = rel_types.get(parts[2], 0) + 1

print('\n=== 5. All Relocation Types Used ===')
# Supported by Linux 5.4 arch/arm/kernel/module.c:
supported = {
    'R_ARM_NONE', 'R_ARM_PC24', 'R_ARM_CALL', 'R_ARM_JUMP24', 'R_ARM_ABS32',
    'R_ARM_V4BX', 'R_ARM_PREL31', 'R_ARM_MOVW_ABS_NC', 'R_ARM_MOVT_ABS',
    'R_ARM_MOVW_PREL_NC', 'R_ARM_MOVT_PREL'
}
for rt, cnt in sorted(rel_types.items()):
    ok = 'OK' if rt in supported else 'UNSUPPORTED!!!'
    print(f'  {rt:24s}: {cnt:5d}  [{ok}]')

print('\n=== 6. __versions CRC & Namespace Audit ===')
sv = {}
for l in open(symvers_path):
    p = l.rstrip('\n').split('\t')
    sv[p[1]] = (int(p[0], 16), p[3], p[4] if len(p) > 4 else '')

off, sz, _, _ = secs_ksu['__versions']
pos = off
n_ver = 0
bad_crc = []
needed_ns = set()
while pos + 64 <= off + sz:
    crc, = struct.unpack_from('<I', d_ksu, pos)
    sym = d_ksu[pos+4:pos+64].split(b'\x00', 1)[0].decode()
    n_ver += 1
    if sym not in sv:
        bad_crc.append((sym, crc, None))
    else:
        exp_crc, exp_type, ns = sv[sym]
        if crc != exp_crc:
            bad_crc.append((sym, crc, exp_crc))
        if ns:
            needed_ns.add((sym, ns))
    pos += 64
print(f'  Checked {n_ver} __versions entries. Mismatches: {len(bad_crc)}')
for b in bad_crc:
    print('  BAD CRC:', b)
print('  Imported namespaces needed:', needed_ns)
imported_ns = set(x.split('=', 1)[1] for x in mi_ksu if x.startswith('import_ns='))
print('  modinfo import_ns:', imported_ns)

# Also verify ALL UND symbols are in __versions
nm_out = subprocess.check_output(['llvm-nm', '-u', ko_path], text=True)
und = sorted(set(l.strip().split()[-1] for l in nm_out.splitlines() if l.strip()))
ver_syms = set()
pos = off
while pos + 64 <= off + sz:
    ver_syms.add(d_ksu[pos+4:pos+64].split(b'\x00', 1)[0].decode())
    pos += 64
unversioned = [u for u in und if u not in ver_syms]
print(f'  Total UND symbols: {len(und)}, unversioned: {unversioned}')

# CI 门禁：vermagic / CRC / 未版本化符号任一不符就失败
import sys

failures = []
if vm_dfk != vm_ksu:
    failures.append('vermagic mismatch: %r != %r' % (vm_ksu, vm_dfk))
if bad_crc:
    failures.append('%d CRC mismatch(es)' % len(bad_crc))
if unversioned:
    failures.append('%d unversioned symbol(s): %s' % (len(unversioned), ','.join(unversioned[:5])))
if failures:
    print('\nVERIFY FAILED: ' + '; '.join(failures))
    sys.exit(1)
print('\nVERIFY OK: vermagic / CRCs / symbol versions all match the device kernel')
