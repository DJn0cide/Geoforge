# Dev-only fix: Loom remaps Iris mixin targets written as "owner;name" (no descriptor) into a form
# the dev Mixin cannot parse (NPE "desc is null"). This adds the full descriptor from Iris's refmap.
# Usage: python patch_iris_dev.py <original iris jar> <output jar>   (keep the original in mod/libs/perf-orig/)
import sys, zipfile, json, re, struct, shutil
src, dst = sys.argv[1], sys.argv[2]
zin = zipfile.ZipFile(src)
ref = json.loads(zin.read('iris.refmap.json'))
full = {}
for cls, m in ref['mappings'].items():
    for k, v in m.items():
        mm = re.match(r'^(L[\w/$]+;[\w$<>]+)(\(.*)$', v)
        if mm: full.setdefault(mm.group(1), set()).add(v)
pat = re.compile(r'^L[\w/$]+;[\w$<>]+$')
def patch(data):
    assert data[:4] == b'\xca\xfe\xba\xbe'
    n = struct.unpack('>H', data[8:10])[0]; i = 10; out = bytearray(data[:10]); k = 1; changed = []
    while k < n:
        t = data[i]
        if t == 1:
            l = struct.unpack('>H', data[i+1:i+3])[0]; s = data[i+3:i+3+l].decode('utf-8', 'surrogateescape')
            if pat.match(s) and s in full and len(full[s]) == 1:
                ns = next(iter(full[s])); changed.append(s + ' -> ' + ns); b = ns.encode()
                out += bytes([1]) + struct.pack('>H', len(b)) + b
            else: out += data[i:i+3+l]
            i += 3 + l
        else:
            sz = {7:3,8:3,16:3,19:3,20:3,15:4,3:5,4:5,9:5,10:5,11:5,12:5,17:5,18:5,5:9,6:9}[t]
            out += data[i:i+sz]; i += sz
            if t in (5, 6): k += 1
        k += 1
    out += data[i:]; return bytes(out), changed
zout = zipfile.ZipFile(dst, 'w', zipfile.ZIP_DEFLATED)
total = 0
for it in zin.infolist():
    d = zin.read(it.filename)
    if it.filename.endswith('.class') and '/mixin/' in it.filename:
        d, ch = patch(d)
        for c in ch: print(it.filename.split('/')[-1], c)
        total += len(ch)
    zout.writestr(it, d)
zout.close(); print('patched', total)
