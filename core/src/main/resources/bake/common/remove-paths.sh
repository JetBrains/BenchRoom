# Removes every path in $PATHS_TO_REMOVE, one per line. With $REQUIRE_REMOVAL set to `true`, a path that is still
# there fails the script; otherwise, as for a runtime path that is a mount point, it is reported and skipped.
left=0
while IFS= read -r path; do
    [ -n "$path" ] || continue
    [ -e "$path" ] || [ -L "$path" ] || continue
    rm -rf -- "$path" 2>/dev/null
    if [ -e "$path" ] || [ -L "$path" ]; then
        echo "could not remove $path"
        left=$((left + 1))
    else
        echo "removed $path"
    fi
done <<< "$PATHS_TO_REMOVE"
[ "$left" -eq 0 ] || [ "$REQUIRE_REMOVAL" != true ]
