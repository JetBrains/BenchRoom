# Cache housekeeping: the Bazel output bases under an --output_user_root, at $TARGET (example:
# ~/.cache/sample-workspace/bazel-output/<hash>). Runs between tasks: no Bazel server is running.
# Level 1: the build outputs and the action cache of each output base, like `bazel clean`; external/ stays, so
#          nothing is fetched again. Level 2: the output bases themselves, like `bazel clean --expunge`.
set -eu
[ -d "$TARGET" ] || exit 0
# The directories in $EXCLUDE (relative to $TARGET) and what is in them stay, at every level.
# remove <dir>: deletes $TARGET/<dir>, except the excluded directories in it; nothing if it is in one.
remove() {
  for excluded in $EXCLUDE; do
    case "$1" in "$excluded" | "$excluded"/*) return 0 ;; esac
  done
  for excluded in $EXCLUDE; do
    case "$excluded" in "$1"/*) if [ -d "$TARGET/$1" ] && [ ! -L "$TARGET/$1" ]; then empty "$1"; return 0; fi ;; esac
  done
  rm -rf "${TARGET:?}/$1"
}
# empty <dir>: deletes what is in $TARGET/<dir> ($TARGET itself for ""), except the excluded directories.
empty() {
  dir="$TARGET${1:+/$1}"
  for entry in "$dir"/* "$dir"/.[!.]* "$dir"/..?*; do
    [ -e "$entry" ] || [ -L "$entry" ] || continue
    remove "${1:+$1/}${entry##*/}"
  done
}
# size_kb: the size BenchRoom measures, $TARGET without the excluded directories.
size_kb() {
  size=$(du -sk "$TARGET" | cut -f1)
  for excluded in $EXCLUDE; do
    if [ -d "$TARGET/$excluded" ]; then size=$((size - $(du -sk "$TARGET/$excluded" | cut -f1))); fi
  done
  echo "$size"
}
for base in "$TARGET"/*/; do
  [ -d "$base" ] || continue
  name=$(basename "$base")
  # install/ is the install base: small, extracted again by the next Bazel start
  if [ "$LEVEL" -ge 2 ] || [ "$name" = install ]; then remove "$name"; else remove "$name/execroot"; remove "$name/action_cache"; fi
done
echo "after: $(size_kb) KB"
