# Fails unless the image's user can write into and enter every directory in $HARBOR_DIRECTORIES, one per line.
left=0
while IFS= read -r directory; do
    [ -n "$directory" ] || continue
    if [ ! -d "$directory" ] || [ ! -w "$directory" ] || [ ! -x "$directory" ]; then
        echo "Harbor directory is not writable: $directory"
        left=$((left + 1))
    fi
done <<< "$HARBOR_DIRECTORIES"
[ "$left" -eq 0 ]
