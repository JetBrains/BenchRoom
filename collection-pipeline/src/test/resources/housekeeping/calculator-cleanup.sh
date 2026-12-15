# Cache housekeeping test (CacheHousekeepingEndToEndTest): the scratch directory that the calculator tasks fill in the
# cache volume, at $TARGET. Every level deletes all of it but the excluded directories.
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
empty ""
echo "after: $(du -sk "$TARGET" | cut -f1) KB"
