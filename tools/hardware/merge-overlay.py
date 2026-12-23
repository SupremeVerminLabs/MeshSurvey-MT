"""Folds a WisBlock overlay pack (Astra's pack 14) into the hardware pack that ships with the app.

Run by hand when an overlay arrives, never by CI, after re-packing its standard models with standard-tier.mjs:
    python3 -I tools/hardware/merge-overlay.py <unpacked overlay> <re-packed standard models> <bundled pack folder>
It replaces the catalog and manifest with the overlay's (records merged by id), copies the base files and review data,
adds the re-packed standard models with their own size and checksum (the overlay's Draco checksum is kept as
sourceSha256), and rewrites files.txt and SHA256SUMS.txt for the folder. Pack 13's other files stay as they are.
"""
import hashlib, json, os, shutil, sys

overlay, std, dest = sys.argv[1:4]
sha = lambda p: hashlib.sha256(open(p, 'rb').read()).hexdigest()
records = json.load(open(os.path.join(overlay, 'hardware/index.json')))
for r in records:
    st = (r.get('lods') or {}).get('standard')
    if not st: continue
    f = os.path.join(std, st['file'])
    shutil.copyfile(f, os.path.join(dest, 'hardware', st['file']))
    st['sourceSha256'] = st.get('sha256'); st['sourceBytes'] = st.get('bytes')
    st['sha256'] = sha(f); st['bytes'] = os.path.getsize(f)
    st['requiredExtensions'] = ['EXT_meshopt_compression', 'KHR_mesh_quantization']
    st['repacked'] = 'positions only, 14-bit quantized, meshopt compressed; triangles and poses unchanged'
json.dump(records, open(os.path.join(dest, 'hardware/index.json'), 'w'), indent=1)
m = json.load(open(os.path.join(overlay, 'manifest.json')))
m['standard'].update({'bytes': sum(r['lods']['standard']['bytes'] for r in records if r.get('lods', {}).get('standard')),
                      'requiredExtensions': ['EXT_meshopt_compression', 'KHR_mesh_quantization']})
json.dump(m, open(os.path.join(dest, 'manifest.json'), 'w'), indent=1)
os.makedirs(os.path.join(dest, 'bases'), exist_ok=True)
for b in m['bases'].values(): shutil.copyfile(os.path.join(overlay, b), os.path.join(dest, b))
for f in ('placement-review.json', 'tier.csv'): shutil.copyfile(os.path.join(overlay, f), os.path.join(dest, f))
lines = []
for root, _, files in os.walk(dest):
    for f in files:
        p = os.path.relpath(os.path.join(root, f), dest).replace('\\', '/')
        if p not in ('files.txt', 'SHA256SUMS.txt'): lines.append(sha(os.path.join(dest, p)) + '  ' + p)
lines.sort(key=lambda l: l[66:])
open(os.path.join(dest, 'files.txt'), 'w').write('\n'.join(lines) + '\n')
open(os.path.join(dest, 'SHA256SUMS.txt'), 'w').write('\n'.join(lines) + '\n')
print(len(lines), 'files')
