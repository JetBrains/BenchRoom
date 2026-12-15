# Cache housekeeping: the Bazel repository cache (repos/v1), at $TARGET.
# Level 1: the least recently written downloaded archives (content_addressable), until the cache is at 80 % of its
#          limit; the repo-contents cache (contents) stays, the external/ folders of the output bases link into it.
# Level 2: the whole repository cache; Bazel fetches again (remote repo-contents cache, package mirrors).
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
# find arguments that skip the excluded directories (also one that holds where find starts), as the positional parameters.
set --
for excluded in $EXCLUDE; do set -- "$@" \( -path "$TARGET/$excluded" -o -path "$TARGET/$excluded/*" \) -prune -o; done
if [ "$LEVEL" -ge 2 ]; then empty ""; exit 0; fi
goal=$((LIMIT_KB * 8 / 10))
size=$(size_kb)
[ -d "$TARGET/repos/v1/content_addressable" ] || exit 0
find "$TARGET/repos/v1/content_addressable" "$@" -type f -printf '%T@ %k %p\n' | sort -n | while read -r _ kb path; do
  [ "$size" -le "$goal" ] && break
  rm -f "$path"
  size=$((size - kb))
done
echo "after: $(size_kb) KB"
