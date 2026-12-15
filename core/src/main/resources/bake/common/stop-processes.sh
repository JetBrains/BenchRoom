# Runs each command in $STOP_COMMANDS, one per line, ignoring its failure: what the warm-up left running must not
# keep a file, or a credential, open in the container that is about to be committed. `eval` keeps the commands off
# any command line, where `pkill -f mvn` would match the shell running it.
cd "$WORK_DIR" || exit 1
while IFS= read -r command; do
    [ -n "$command" ] || continue
    eval "$command" >/dev/null 2>&1 || true
done <<< "$STOP_COMMANDS"
