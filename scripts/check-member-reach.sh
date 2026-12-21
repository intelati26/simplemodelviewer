#!/bin/bash
# Measures how many forecast hours each member of SPC's REFS store really has (a chunk with no data is 248 bytes) and compares it with
# Palettes.memberReach (shared/.../Palettes.kt). Run it now and then, or when a member list looks wrong: it exits 1 on a difference.
# usage: scripts/check-member-reach.sh [YYYYMMDD HH]      (default: the newest run found, looking back up to 24 hours)
set -u
names=(HRRR RRFS "REFS M01" "REFS M02" "REFS M03" "REFS M05" "HRRR TL06" "RRFS TL06" "HRRR TL12" "RRFS TL12")
expected=(48 60 60 60 60 60 42 60 36 60)          # keep in step with Palettes.memberReach
if [ $# -ge 2 ]; then day=$1; hh=$2; else
  for back in 0 6 12 18 24; do
    t=$(date -u -d "$back hours ago" +%Y%m%d' '%H); day=${t% *}; hh=$(printf %02d $(( 10#${t#* } / 6 * 6 ))); 
    url=https://www.spc.noaa.gov/exper/refs/data/${day:0:4}/${day:4:2}/${day:6:2}/refs-spc_${day}_${hh}00.zarr
    [ "$(curl -s -o /dev/null -w '%{http_code}' -I $url/.zgroup)" = 200 ] && break
  done
fi
url=https://www.spc.noaa.gov/exper/refs/data/${day:0:4}/${day:4:2}/${day:6:2}/refs-spc_${day}_${hh}00.zarr
echo "run $day ${hh}Z"
bad=0
for m in $(seq 0 9); do
  # the last index with data, by probing every hour (index t is forecast hour t+1)
  last=$(seq 0 59 | xargs -P 16 -I{} sh -c "s=\$(curl -s -I $url/cref/$m.{}.0.0 | tr -d '\r' | awk 'tolower(\$1)==\"content-length:\"{print \$2}'); echo {} \${s:-0}" | awk '$2>1000{if($1+1>l)l=$1+1}END{print l+0}')
  flag=ok; [ "$last" = "${expected[$m]}" ] || { flag="DIFFERENT (table says ${expected[$m]})"; bad=1; }
  echo "${names[$m]}: to f$last  $flag"
done
exit $bad
