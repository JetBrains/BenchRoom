# Runs in the helper container of DockerDiskProbe.measure, as `sh -c <this> measure <spec>...`.
# Each spec is `<target index>|<root index>|<subdir>|<excluded dirs separated by ':'>`; roots are mounted at /m/<root index>.
# Excluded directories are subtracted from the size of the subdir, a missing subdir is reported as missing.
df -Pk / | awk 'NR==2 {print "free", $4}'
for spec in "$@"; do
  i=${spec%%|*}; rest=${spec#*|}
  root=${rest%%|*}; rest=${rest#*|}
  sub=${rest%%|*}; excl=${rest#*|}
  dir="/m/$root/$sub"
  [ -d "$dir" ] || { echo "missing $i"; continue; }
  size=$(du -sk "$dir" | cut -f1)
  old_ifs=$IFS; IFS=:
  for e in $excl; do
    [ -d "$dir/$e" ] && size=$((size - $(du -sk "$dir/$e" | cut -f1)))
  done
  IFS=$old_ifs
  echo "size $i $size"
done
