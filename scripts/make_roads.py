#!/usr/bin/env python3
"""Makes the highway lines (androidApp/src/main/assets/roads.f32) from two federal sources in the public domain.

  1. Census Bureau, TIGER/Line primary and secondary roads (current, but a stretch may be there only under its street's name). For every state code NN, into tiger/:
       https://www2.census.gov/geo/tiger/TIGER2026/PRISECROADS/tl_2026_NN_prisecroads.zip        (56 files, 280 MB)
  2. Bureau of Transportation Statistics, North American Roads (compiled in 2020, every route numbered and classed), as GeoJSON pages into bts/:
       https://services.arcgis.com/xOi1kZaI0eWDREZv/arcgis/rest/services/NTAD_North_American_Roads/FeatureServer/0/query
       where=COUNTRY=2 AND ((CLASS IN (2,3) AND ROADNUM<>' ') OR ROADNUM LIKE 'U%'), outFields=ROADNUM,CLASS,NHS,JURISNAME, outSR=4326, geometryPrecision=5,
       orderByFields=OBJECTID, resultRecordCount=2000, resultOffset=0, 2000, ..., f=geojson
  python3 -I scripts/make_roads.py tiger bts androidApp/src/main/assets/roads.f32 [wX's app/src/main/res/raw/hwv4]

Laid in this order, each only where no line lies yet: interstates, US routes and freeways of the Census; then of the second source the US routes (they close the
Census's breaks) and the state routes that are main roads of the National Highway System. No business, alternate, spur or old routes. Two carriageways, and two
routes on one road, become one line. The lines stay within TOL km of the road. Written as 4 floats a segment, latitude and longitude west, twice:
little-endian here, big-endian for wX (whose code holds the number of floats, in RadarGeomInfo and CanvasMain).
"""
import glob, json, math, os, re, struct, sys, zipfile
from array import array
from concurrent.futures import ProcessPoolExecutor

TOL = 0.1          # km a simplified line may stray from the road
NEAR = 0.25        # km within which a line along another is the same road
GAP = 0.8          # km a line may stop short of another and still be drawn to it
STEP = 0.12        # km between the points at which that is looked at
OUTSIDE = {"02", "15", "72"}         # Alaska, Hawaii, Puerto Rico: few or no US routes, so their own of one or two digits
STATE_NHS = (1, 3, 4, 7)            # not 10: principal arterials added in 2012, mostly city streets
CODES = dict(zip("""Alabama,Alaska,Arizona,Arkansas,California,Colorado,Connecticut,Delaware,District of Columbia,Florida,Georgia,Hawaii,Idaho,Illinois,Indiana,Iowa,Kansas,
Kentucky,Louisiana,Maine,Maryland,Massachusetts,Michigan,Minnesota,Mississippi,Missouri,Montana,Nebraska,Nevada,New Hampshire,New Jersey,New Mexico,New York,North Carolina,
North Dakota,Ohio,Oklahoma,Oregon,Pennsylvania,Rhode Island,South Carolina,South Dakota,Tennessee,Texas,Utah,Vermont,Virginia,Washington,West Virginia,Wisconsin,Wyoming,
Puerto Rico""".replace("\n", "").split(","), """01 02 04 05 06 08 09 10 11 12 13 15 16 17 18 19 20 21 22 23 24 25 26 27 28 29 30 31 32 33 34 35 36 37 38 39 40 41 42 44 45 46 47 48 49 50 51 53 54 55 56
72""".split()))
SKIP = re.compile(r"\b(bus|business|lp|loop|alt|alternate|spr|spur|scn|frontage|svc|service|old|hst|historic|truck|trk|con|conn|connector|hov|express|toll|local|byp|bypass|ramp|collector)\b", re.I)
INTERSTATE = re.compile(r"\bI\s*-[\s-]*(?:Rte )?(H-?)?(\d{1,3})\s?([NSEW]?)\b", re.I)
US = re.compile(r"\bUS (?:Hwy|Rte|Highway|Route)?\s*(?:Route )?((?:\d{1,3}[NSEW]?\b[\s/&-]*)+)(?![A-Z]\b)", re.I)
OWN = re.compile(r"^(?:AK Rte|State Hwy|State Rte|Hwy|Pr-|Carr(?: Num| Pr-)?) ?(\d{1,2})$", re.I)


def rank(name, cls, state):
    """0 interstate, 1 US route or freeway, None not wanted."""
    if SKIP.search(name): return None
    if INTERSTATE.search(name): return 0
    if US.search(name.replace("US Rte One", "US Rte 1")) or cls == "S1100" or (state in OUTSIDE and OWN.match(name)): return 1
    return None


def second(path):
    """The second source's routes by state: (US routes, state routes), each a list of lines."""
    by = {}
    for f in sorted(glob.glob(os.path.join(path, "*.json"))):
        for x in json.load(open(f))["features"]:
            p, g = x["properties"], x["geometry"]; num = p["ROADNUM"].strip()
            if not g: continue
            us = re.fullmatch(r"U\d+ ?[NSEW]?", num)
            if not us and not (re.fullmatch(r"[A-HJ-Z]\d+[A-Z]?", num) and p["CLASS"] in (2, 3) and p["NHS"] in STATE_NHS): continue
            for l in g["coordinates"] if g["type"] == "MultiLineString" else [g["coordinates"]]:
                if len(l) > 1: by.setdefault(CODES[p["JURISNAME"]], ({}, {}))[0 if us else 1].setdefault(num, []).append([tuple(q) for q in l])
    return by


def shapes(path):
    z = zipfile.ZipFile(path)
    n = next(x for x in z.namelist() if x.endswith(".shp"))
    b, d = z.read(n), z.read(n[:-3] + "dbf")
    head, size = struct.unpack("<HH", d[8:12])
    at, off, p = {}, 1, 32
    while d[p] != 13:
        at[d[p:p + 11].split(b"\0")[0].decode()] = (off, off + d[p + 16]); off += d[p + 16]; p += 32
    p, i = 100, 0
    while p < len(b):
        ln = struct.unpack(">i", b[p + 4:p + 8])[0] * 2; r = b[p + 8:p + 8 + ln]; p += 8 + ln
        rec = d[head + i * size:head + (i + 1) * size]; i += 1
        f = lambda k: rec[slice(*at[k])].decode("utf-8", "replace").strip()
        if struct.unpack("<i", r[:4])[0] != 3: continue
        parts, pts = struct.unpack("<2i", r[36:44])
        first = list(struct.unpack("<%di" % parts, r[44:44 + 4 * parts])) + [pts]
        xy = struct.unpack("<%dd" % (2 * pts), r[44 + 4 * parts:44 + 4 * parts + 16 * pts])
        for k in range(parts):
            yield f("FULLNAME"), f("RTTYP"), f("MTFCC"), [(xy[2 * j], xy[2 * j + 1]) for j in range(first[k], first[k + 1])]


def dist(a, b): return math.hypot((a[0] - b[0]) * 111.2 * math.cos(math.radians(a[1])), (a[1] - b[1]) * 111.2)
def length(l): return sum(dist(l[i], l[i + 1]) for i in range(len(l) - 1))


def dense(l):
    out = [l[0]]
    for a, b in zip(l, l[1:]):
        n = max(1, math.ceil(dist(a, b) / STEP))
        out += [(a[0] + (b[0] - a[0]) * k / n, a[1] + (b[1] - a[1]) * k / n) for k in range(1, n + 1)]
    return out


class Laid:
    """The lines laid so far, by place."""
    CELL = 0.004
    def __init__(self): self.g = {}
    def add(self, l):
        for i, p in enumerate(l):
            a, b = l[max(0, i - 1)], l[min(len(l) - 1, i + 1)]
            c = math.cos(math.radians(p[1])); dx, dy = (b[0] - a[0]) * c, b[1] - a[1]; h = math.hypot(dx, dy) or 1
            self.g.setdefault((int(p[0] // self.CELL), int(p[1] // self.CELL)), []).append((p[0], p[1], dx / h, dy / h))
    def at(self, p, dx, dy, near=NEAR, along=0.87):
        c = math.cos(math.radians(p[1])); ry = int(near / 111.2 / self.CELL) + 1; rx = int(near / 111.2 / c / self.CELL) + 1
        X, Y = int(p[0] // self.CELL), int(p[1] // self.CELL); best, hit = near, None
        for x in range(X - rx, X + rx + 1):
            for y in range(Y - ry, Y + ry + 1):
                for q in self.g.get((x, y), ()):
                    if abs(q[2] * dx + q[3] * dy) < along: continue
                    e = math.hypot((q[0] - p[0]) * c, q[1] - p[1]) * 111.2
                    if e < best: best, hit = e, (q[0], q[1])
        return hit


def lay(lines, laid):
    """[lines] less what lies along lines already laid: the parts of their own, tied to the line they leave."""
    out = []
    for l in sorted(lines, key=length, reverse=True):
        d = dense(l); hits = []
        for i, p in enumerate(d):
            a, b = d[max(0, i - 1)], d[min(len(d) - 1, i + 1)]
            c = math.cos(math.radians(p[1])); dx, dy = (b[0] - a[0]) * c, b[1] - a[1]; h = math.hypot(dx, dy) or 1
            hits.append(laid.at(p, dx / h, dy / h))
        runs, i = [], 0
        while i < len(d):
            if hits[i]: i += 1; continue
            j = i
            while j + 1 < len(d) and not hits[j + 1]: j += 1
            if runs and (i - runs[-1][1]) * STEP < 0.5: runs[-1][1] = j
            else: runs.append([i, j])
            i = j + 1
        for i, j in runs:
            r = d[i:j + 1]; open_end = i == 0 or j == len(d) - 1
            if not open_end and length(r) < 1.0: continue
            if i > 0: r = [hits[i - 1]] + r
            if j < len(d) - 1: r = r + [hits[j + 1]]
            if len(r) > 1: out.append(r); laid.add(r)
    return out


def join(lines):
    """Lines that meet end to end, and no third there, as one."""
    key = lambda p: (round(p[0], 4), round(p[1], 4))
    ends = {}
    for i, l in enumerate(lines):
        for e in (0, -1): ends.setdefault(key(l[e]), []).append(i)
    used, out = set(), []
    for i in range(len(lines)):
        if i in used: continue
        used.add(i); l = list(lines[i])
        for _ in range(2):
            while True:
                nxt = [k for k in ends[key(l[-1])] if k not in used] if len(ends.get(key(l[-1]), ())) == 2 else []
                if not nxt: break
                used.add(nxt[0]); m = lines[nxt[0]]
                l += (m if key(m[0]) == key(l[-1]) else m[::-1])[1:]
            l.reverse()
        out.append(l)
    return out


def tidy(lines):
    """Ends that stop short of another line are drawn to it (two passes: the second for what the first dropped); short pieces that still lead nowhere go."""
    for shortest in (2.0, 6.0):
        g, cell = {}, 0.01
        for n, l in enumerate(lines):
            for p in l: g.setdefault((int(p[0] // cell), int(p[1] // cell)), []).append((p, n))
        out = []
        for n, l in enumerate(lines):
            l, loose = list(l), 0
            for e in (0, -1):
                p = l[e]; best, hit = GAP, None; X, Y = int(p[0] // cell), int(p[1] // cell)
                for x in (X - 1, X, X + 1):
                    for y in (Y - 1, Y, Y + 1):
                        for q, m in g.get((x, y), ()):
                            if m != n and (d := dist(p, q)) < best: best, hit = d, q
                if hit is None: loose += 1
                elif best > 0.001: l = [hit] + l if e == 0 else l + [hit]
            if not loose or length(l) > shortest: out.append(l)
        lines = out
    return lines


def simple(l):
    c = math.cos(math.radians(l[0][1])) * 111.2; q = [(x * c, y * 111.2) for x, y in l]
    keep = {0, len(l) - 1}; todo = [(0, len(l) - 1)]
    while todo:
        a, b = todo.pop(); (ax, ay), (bx, by) = q[a], q[b]; dx, dy = bx - ax, by - ay; n = dx * dx + dy * dy; worst, at = TOL, None
        for i in range(a + 1, b):
            t = max(0, min(1, ((q[i][0] - ax) * dx + (q[i][1] - ay) * dy) / n)) if n else 0
            e = math.hypot(q[i][0] - ax - t * dx, q[i][1] - ay - t * dy)
            if e > worst: worst, at = e, i
        if at: keep.add(at); todo += [(a, at), (at, b)]
    return [l[i] for i in sorted(keep)]


def state(job):
    path, us, own = job; code = re.search(r"_(\d\d)_prisec", path).group(1); by = ({}, {})
    for name, kind, cls, l in shapes(path):
        r = rank(name, cls, code)
        if r is not None and len(l) > 1: by[r].setdefault(name, []).append(l)
    laid, kept = Laid(), []
    for source in (*by, us, own): kept += lay([l for lines in source.values() for l in join(lines)], laid)
    return [s for s in map(simple, join(tidy(join(kept)))) if length(s) > 0.3]


def write(path, lines, order):
    v = array("f")
    for l in lines:
        for a, b in zip(l, l[1:]): v.extend((a[1], -a[0], b[1], -b[0]))
    n = len(v)
    if order != sys.byteorder: v.byteswap()
    with open(path, "wb") as f: v.tofile(f)
    print(f"{path}: {n // 4} segments, {n} floats, {4 * n} bytes, {sum(map(length, lines)):.0f} km")


if __name__ == "__main__":
    tiger, bts, out, *wx = sys.argv[1:]
    more = second(bts)
    jobs = [(p, *more.get(re.search(r"_(\d\d)_prisec", p).group(1), ({}, {}))) for p in sorted(glob.glob(os.path.join(tiger, "*_prisecroads.zip")))]
    with ProcessPoolExecutor(6) as ex: lines = [l for got in ex.map(state, jobs) for l in got]
    write(out, lines, "little")
    if wx: write(wx[0], lines, "big")
