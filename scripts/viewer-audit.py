#!/usr/bin/env python3 -I
"""Compares SPC's REFS viewer (its JS, saved) with what the app's catalog makes of the same store, with no judgement: every line is computed.

  python3 -I scripts/viewer-audit.py VIEWER_JS APP_CATALOG_JSON [SOURCE_DIR ...]

APP_CATALOG_JSON comes from the ViewerAuditDump test (VIEWER_AUDIT_META = the store's .zmetadata, VIEWER_AUDIT_OUT = that file).
Per viewer group: its layers and arrays; per array: listed as a product, folded into an entry, read by a built product (wind, cloud, paintball lines), or used by code
in SOURCE_DIRs; per group of several arrays: whether one app product reads them together. Then the first layer's array against the app's fold default.
"""
import json, re, sys, os

js = open(sys.argv[1]).read()
app = json.load(open(sys.argv[2]))
src_dirs = sys.argv[3:]
products = {p['id']: p for p in app['products']}
arrays = {a['name']: a for a in app['arrays']}
reads = app['reads']
read_by = {}
for prod, names in reads.items():
    for n in names: read_by.setdefault(n, []).append(prod)

# the viewer's groups: new qm("Title",[ new Om("Layer", KIND, new Pm(new Tm("a") | new Sm("u","v")), ...), ... ], key)
groups = []
for m in re.finditer(r'new qm\((["`])(.+?)\1,\[', js):
    i, depth = m.end(), 1
    while i < len(js) and depth:
        depth += (js[i] == '[') - (js[i] == ']'); i += 1
    body = js[m.end():i - 1]
    starts = [x.start() for x in re.finditer(r'new Om\(', body)]
    layers = []
    for k, st in enumerate(starts):
        seg = body[st:(starts[k + 1] if k + 1 < len(starts) else len(body))]
        title = re.match(r'new Om\((["`])(.*?)\1', seg)
        names = re.findall(r'new (?:Tm|Sm)\(([^)]*)\)', seg)
        arr = [a for grp in names for a in re.findall(r'"([^"]+)"', grp) if re.fullmatch(r'[A-Za-z0-9_<>.\-]+', a)]
        kind = re.match(r'new Om\((?:["`]).*?(?:["`]),(\w+),', seg)
        layers.append(dict(title=title.group(2) if title else '?', kind=kind.group(1) if kind else '?', arrays=arr, off='visible_default:!1' in seg))
    groups.append(dict(title=m.group(2), layers=layers))

# code that names an array (outside the catalog's own lists)
code = {}
for d in src_dirs:
    for root, _, files in os.walk(d):
        for f in files:
            if f.endswith('.kt') and f not in ('CuratedList.kt',):
                text = open(os.path.join(root, f), errors='ignore').read()
                for a in arrays:
                    if '"' + a + '"' in text: code.setdefault(a, set()).add(f)

def status(a):
    if a not in arrays: return 'NOT IN STORE'
    tags = []
    if a in products: tags.append('product')
    if arrays[a]['fold']: tags.append('fold:' + arrays[a]['fold'])
    if a in read_by: tags.append('read by ' + ','.join(read_by[a]))
    if a in code: tags.append('code:' + ','.join(sorted(code[a])))
    return ' | '.join(tags) if tags else 'NOT LISTED'

viewer_arrays = sorted({a for g in groups for l in g['layers'] for a in l['arrays']})
print(f'viewer: {len(groups)} groups, {sum(len(g["layers"]) for g in groups)} layers, {len(viewer_arrays)} distinct arrays; store: {len(arrays)} arrays; app: {len(products)} products, {len(reads)} built from several arrays')
empty = [(g['title'], l['title']) for g in groups for l in g['layers'] if not l['arrays']]
print(f'layers with no array name parsed (computed in the viewer): {len(empty)}')
for t, l in empty: print('   ', t, '|', l)

print('\n== 1. every viewer array: how the app has it')
bad = [(a, status(a)) for a in viewer_arrays if status(a) in ('NOT IN STORE', 'NOT LISTED')]
print('not listed / not in store:', bad if bad else 'none')
only_listed = [a for a in viewer_arrays if status(a).startswith('product') and ' | ' not in status(a) and a not in products or False]
print('store arrays the viewer never names:', sorted(a for a in arrays if a not in viewer_arrays and arrays[a]['dims'] >= 3 and not a.startswith(('latitude', 'longitude'))))

print('\n== 2. viewer groups of several arrays: does one app product read them together?')
n_together = n_part = n_sep = n_fold = 0
for g in groups:
    ga = sorted({a for l in g['layers'] for a in l['arrays']})
    if len(ga) < 2: continue
    best = max(reads.items(), key=lambda kv: len(set(kv[1]) & set(ga)), default=None)
    cover = set(best[1]) & set(ga) if best else set()
    if cover >= set(ga): n_together += 1; tag = f'TOGETHER in {best[0]}'
    elif len(cover) >= 2: n_part += 1; tag = f'PARTLY in {best[0]} ({len(cover)} of {len(ga)}); not: ' + ', '.join(sorted(set(ga) - cover))
    else:
        entries = {}
        for a in ga: entries.setdefault(arrays.get(a, {}).get('fold') or a, []).append(a)
        if len(entries) == 1: n_fold += 1; tag = f'ONE FOLD ENTRY ({next(iter(entries))}): the choices are its chips'
        else: n_sep += 1; tag = 'SEVERAL ENTRIES, not read together: ' + ' + '.join(k + ('[code]' if any(a in code for a in v) else '') for k, v in entries.items())
    print(f'- {g["title"]}: {tag}')
print(f'multi-array groups: together {n_together}, partly {n_part}, one fold entry {n_fold}, several entries {n_sep}; single-array groups: {sum(1 for g in groups if len({a for l in g["layers"] for a in l["arrays"]}) < 2)}')

print('\n== 3. first layer of each group against the app\'s fold default')
for g in groups:
    first = next((l for l in g['layers'] if l['arrays']), None)
    if not first: continue
    a = first['arrays'][0]
    f = arrays.get(a, {}).get('fold')
    if f:
        d = arrays[a]['foldDefault']
        print(f'- {g["title"]}: viewer opens {a}; app entry {f} opens {d}' + ('' if d == a else '   <-- differs'))
print('\n== 4. layers the viewer has switched off by default (visible_default:false)')
for g in groups:
    off = [l['title'] for l in g['layers'] if l['off']]
    if off: print(f'- {g["title"]}: ' + '; '.join(off))
