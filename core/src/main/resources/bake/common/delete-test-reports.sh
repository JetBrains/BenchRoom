# Deletes the warm-up's test reports, which nothing reads. $REPORT_DIRECTORIES holds the report directories, one
# path pattern per line, matched by their full path in an output directory, so a source directory that happens to
# be called `reports` is kept. $OUTPUT_TREES holds the output directories swept for stray JUnit XML.
set -e
cd "$WORK_DIR"
deleted=0
while IFS= read -r pattern; do
    [ -n "$pattern" ] || continue
    while IFS= read -r -d '' directory; do
        rm -rf "$directory"
        deleted=$((deleted + 1))
        if [ "$deleted" -le 10 ]; then echo "removed $directory"; fi
    done < <(find . -type d -path "$pattern" -print0 2>/dev/null)
done <<< "$REPORT_DIRECTORIES"
if [ "$deleted" -gt 10 ]; then echo "and $((deleted - 10)) more"; fi
echo "report directories removed: $deleted"
while IFS= read -r tree; do
    [ -n "$tree" ] || continue
    find . -path "$tree" -name 'TEST-*.xml' -delete 2>/dev/null || true
done <<< "$OUTPUT_TREES"
