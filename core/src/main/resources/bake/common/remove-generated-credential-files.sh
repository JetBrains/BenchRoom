# Removes credential files an init script generates inside the project tree: every `.env` file, and the paths in
# $PROJECT_CREDENTIAL_FILES, one per line, relative to the project. A file git tracks was not generated, so it is
# kept. A generated file that cannot be removed fails the script.
cd "$WORK_DIR" || exit 0
left=0
while IFS= read -r file; do
    [ -n "$file" ] && [ -f "$file" ] || continue
    if git ls-files --error-unmatch "$file" >/dev/null 2>&1; then
        echo "kept tracked project file $file"
    elif rm -f "$file" && [ ! -e "$file" ]; then
        echo "removed generated credential file $file"
    else
        echo "could not remove generated credential file $file"
        left=$((left + 1))
    fi
done < <(find . -maxdepth 3 -name .env -type f 2>/dev/null | sed 's|^\./||'; printf '%s\n' "$PROJECT_CREDENTIAL_FILES")
[ "$left" -eq 0 ]
