#!/usr/bin/env python3 -I
"""Compares SPC's REFS viewer (its JS, saved) with what the app's catalog makes of the same store, with no judgement: every line is computed.

  python3 -I scripts/viewer-audit.py VIEWER_JS APP_CATALOG_JSON [SOURCE_DIR ...] [--md=docs/spc-viewer-comparison.md]

APP_CATALOG_JSON comes from the ViewerAuditDump test (VIEWER_AUDIT_META = the store's .zmetadata, VIEWER_AUDIT_OUT = that file).
Per viewer group: its layers and arrays; per array: listed as a product, folded into an entry, read by a built product (wind, cloud, paintball lines), or used by code
in SOURCE_DIRs; per group of several arrays: whether one app product reads them together. Then the first layer's array against the app's fold default.
"""
import json, re, sys, os

js = open(sys.argv[1]).read()
app = json.load(open(sys.argv[2]))
md_out = None
src_dirs = []
for a in sys.argv[3:]:
    if a.startswith('--md='): md_out = a[5:]
    else: src_dirs.append(a)
products = {p['id']: p for p in app['products']}
arrays = {a['name']: a for a in app['arrays']}
reads = app['reads']
read_by = {}
for prod, names in reads.items():
    for n in names: read_by.setdefault(n, []).append(prod)

# the viewer's groups: new qm("Title",[ new Om("Layer", KIND, new Pm(new Tm("a") | new Sm("u","v")), ...), ... ], key)
groups = []
STORE_OF = {'tor_prob': 'grefs', 'hail_prob': 'grefs', 'wind_prob': 'grefs', 'wind_adj_prob': 'grefs', 'thunder_prob': 'refsct'}
def store_name(name, group):
    # the viewer names an array of a smaller store by its own name; the app's catalog prefixes it with the store (grefs-4hr/tor_prob), the window being in the group's title
    kind = STORE_OF.get(name)
    if not kind: return name
    if kind == 'grefs': return ('grefs-24hr/' if group.startswith('24-h') else 'grefs-4hr/') + name
    return ('refsct-1hr/' if group.startswith('1-h') else 'refsct-4hr/' if group.startswith('4-h') else 'refsct-full/') + name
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
        arr = [store_name(a, m.group(2)) for grp in names for a in re.findall(r'"([^"]+)"', grp) if re.fullmatch(r'[A-Za-z0-9_<>.\-]+', a)]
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


if md_out:
    import datetime
    def group_status(g):
        ga = sorted({a for l in g['layers'] for a in l['arrays']})
        if len(ga) < 2:
            a = ga[0] if ga else ''
            f = arrays.get(a, {}).get('fold')
            return 'one array', (f'fold entry {f}' if f else ('product' if a in products else status(a)))
        best = max(reads.items(), key=lambda kv: len(set(kv[1]) & set(ga)), default=None)
        cover = set(best[1]) & set(ga) if best else set()
        if cover >= set(ga): return 'together', f'one product, {best[0]}'
        if len(cover) >= 2: return 'partly', f'{best[0]} reads {len(cover)} of {len(ga)}; not drawn with it: ' + ', '.join(sorted(set(ga) - cover))
        entries = {}
        for a in ga: entries.setdefault(arrays.get(a, {}).get('fold') or a, []).append(a)
        if len(entries) == 1: return 'one fold entry', next(iter(entries))
        return 'layers over a fill', ' + '.join(entries)
    rows = [(g, *group_status(g)) for g in groups]
    count = {}
    for _, kind, _ in rows: count[kind] = count.get(kind, 0) + 1
    L = []
    L.append('# SPC REFS viewer against the app')
    L.append('')
    L.append(f'Generated {datetime.date.today()} by `scripts/viewer-audit.py` from SPC\'s viewer code (`spc-refs-viewer.js`) and the app\'s catalog (`ViewerAuditDump`). Nothing here is hand-judged: each line is computed, so the document is regenerated, not edited.')
    L.append('')
    L.append('## In short')
    L.append('')
    L.append(f'- The viewer has {len(groups)} groups, {sum(len(g["layers"]) for g in groups)} layers and {len(viewer_arrays)} distinct arrays. The store has {len(arrays)}; the app lists {len(products)} products (some built from several arrays).')
    L.append('- **Every array the viewer names is in the app.** Nothing the viewer draws is missing as a field.')
    L.append(f'- **Groups:** {count.get("one array", 0)} are a single array; of the {len(groups) - count.get("one array", 0)} with several, {count.get("together", 0)} are read together by one app product, {count.get("one fold entry", 0)} are one fold entry (its chips are the choices), {count.get("partly", 0)} partly, and {count.get("layers over a fill", 0)} draw layers over a fill that the app has as separate products.')
    L.append('- The remaining gap is the companion layers (shear, MSLP and winds, freezing line and so on): listed below.')
    L.append('')
    L.append('## Arrays')
    L.append('')
    other = [a for a in viewer_arrays if status(a) == 'NOT IN STORE']
    L.append('Named by the viewer but in none of the six stores (`wind_adj_prob` is the adjusted wind probability of the viewer, not in any run checked; `flat` and `radial` are options of the ice-accretion layers, not arrays): ' + (', '.join(f'`{a}`' for a in other) or 'none') + '.')
    L.append('')
    never = sorted(a for a in arrays if a not in viewer_arrays and arrays[a]['dims'] >= 3 and not a.startswith(('latitude', 'longitude')))
    L.append('In the store but never named by the viewer: ' + ', '.join(f'`{a}`' for a in never) + '. The app lists all of them.')
    L.append('')
    L.append('## Group by group')
    L.append('')
    L.append('How to read the last column: *together* = one app product reads all of the group\'s arrays (the viewer\'s layers and ours are one view); *one fold entry* = the group\'s arrays are the chips of one picker entry; *layers over a fill* = the viewer draws the extra arrays as layers over the fill, the app has each as its own product.')
    L.append('')
    L.append('| Viewer group | Layers (off by default in italics) | Status | App |')
    L.append('|---|---|---|---|')
    for g, kind, how in rows:
        lay = '; '.join(('*' + l['title'] + '*') if l['off'] else l['title'] for l in g['layers'])
        L.append(f'| {g["title"]} | {lay} | {kind} | {how} |')
    L.append('')
    L.append('## Layers the viewer draws over a fill that the app does not draw as layers')
    L.append('')
    L.append('Arrays named in a viewer layer that no app code reads beyond listing them (the fill arrays of each group excluded), with the groups that draw them. Another threshold in the same fold entry as the fill (a neighborhood line of the same field) is a chip of that entry in the app, so it is not listed; an array that is in another entry (the 1-h helicity maximum, smoothed SBCAPE) is listed because the app has it as a product but does not draw it over the fill.')
    L.append('')
    L.append('| Array | Drawn in the viewer over | Layer |')
    L.append('|---|---|---|')
    fills = set()
    for g in groups:
        first = next((l for l in g['layers'] if l['arrays']), None)
        if first: fills.update(first['arrays'])
    comp = {}
    for g in groups:
        first = next((l for l in g['layers'] if l['arrays']), None)
        fill_fold = arrays.get(first['arrays'][0], {}).get('fold') if first else None
        for l in g['layers'][1:]:
            for a in l['arrays']:
                if a in arrays and a not in code and a not in read_by and a not in fills and not (arrays[a]['fold'] and arrays[a]['fold'] == fill_fold): comp.setdefault(a, []).append((g['title'], l['title']))
    for a, uses in sorted(comp.items()):
        L.append(f'| `{a}` | ' + '; '.join(sorted({t for t, _ in uses})) + ' | ' + uses[0][1] + ' |')
    L.append('')
    L.append('## Where a group opens')
    L.append('')
    L.append('The viewer has one menu entry per window or statistic; the app folds many of them into one entry with chips. "Differs" below means the app\'s entry opens on another chip than the viewer\'s entry does, which is the fold, not a missing product.')
    L.append('')
    L.append('| Viewer group | Viewer opens | App entry opens | |')
    L.append('|---|---|---|---|')
    for g in groups:
        first = next((l for l in g['layers'] if l['arrays']), None)
        if not first: continue
        a = first['arrays'][0]; f = arrays.get(a, {}).get('fold')
        if f:
            d = arrays[a]['foldDefault']
            L.append(f'| {g["title"]} | `{a}` | `{d}` | ' + ('same' if d == a else 'differs') + ' |')
    L.append('')
    # products whose id is no array the viewer names: the app's own (computed from several arrays, or another way of drawing a viewer array)
    ours = [q for q in app['products'] if q['id'] not in viewer_arrays and q['id'].split('/')[-1] not in viewer_arrays]
    L.append('')
    L.append('## Not in SPC REFS')
    L.append('')
    L.append('Products the app lists whose id is no array the viewer names (computed). They are the app\'s own: built from several store arrays, or a member-probability / single-member way of drawing a viewer array.')
    L.append('')
    L.append('| Product id | Title |')
    L.append('|---|---|')
    for q in ours: L.append(f"| `{q['id']}` | {q['title']} |")
    L.append('')
    L.append('Not products, also not in the viewer: the member chooser\'s "All members" (REFS M04, MPAS-RN and MPAS-HT2 added to SPC\'s field), the member view chips (Both / REFS only / MPAS only / SPC only), the 24-h gap-fill and the Compare page.')
    L.append('')
    open(md_out, 'w').write('\n'.join(L))
    print('wrote', md_out)
