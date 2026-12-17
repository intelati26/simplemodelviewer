#!/usr/bin/env python3
"""Reference values for fixtures/spcpost/*.grib2 (SPC's spc_post files, JPEG 2000 packed), from GDAL's own decoder.

Usage: scripts/make_spcpost_fixtures.py fixtures/spcpost/gefsct_f084.grib2
Writes <file>.samples.txt: "# nan_count N" and "column row value" lines (row 0 = south, as the core lays a field out), about every 97th cell plus the maximum.
GDAL (gdal_translate) must be installed; the file is read through its XYZ driver, which lists the cells north to south.
"""
import subprocess, sys

path = sys.argv[1]
info = subprocess.run(["gdalinfo", path], capture_output=True, text=True, check=True).stdout
size = next(l for l in info.splitlines() if l.startswith("Size is")).split("is")[1].split(",")
nx, ny = int(size[0]), int(size[1])
import tempfile, os
with tempfile.TemporaryDirectory() as tmp:
    target = os.path.join(tmp, "out.xyz")
    subprocess.run(["gdal_translate", "-q", "-of", "XYZ", path, target], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    xyz = open(target).read().splitlines()
vals = [float(l.split()[2]) for l in xyz if l.strip()]
assert len(vals) == nx * ny, (len(vals), nx, ny)
nan = sum(1 for v in vals if v != v or v < -1e30)
out = ["# reference values of %s from GDAL (nx %d, ny %d); column row value, row 0 = south" % (path.split("/")[-1], nx, ny), "# nan_count %d" % nan]
best = max(range(len(vals)), key=lambda i: vals[i])
picks = set(range(0, len(vals), 97)) | {best}
for i in sorted(picks):
    j, c = divmod(i, nx)            # j counts rows from the north
    r = ny - 1 - j
    v = vals[i]
    out.append("%d %d %s" % (c, r, "nan" if (v != v or v < -1e30) else repr(v)))
open(path + ".samples.txt", "w").write("\n".join(out) + "\n")
print("wrote", len(out) - 2, "samples,", nan, "missing; max", vals[best])
