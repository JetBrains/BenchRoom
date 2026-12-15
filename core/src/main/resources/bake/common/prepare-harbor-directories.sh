# Creates the directories Harbor writes into at grading, owned by $OWNER (uid:gid, the image's user), who cannot
# create directories under / when it is not root. $HARBOR_DIRECTORIES holds them, one per line. Runs as root.
set -e
while IFS= read -r directory; do
    [ -n "$directory" ] || continue
    mkdir -p "$directory"
    chown "$OWNER" "$directory"
    chmod u+rwx "$directory"
done <<< "$HARBOR_DIRECTORIES"
