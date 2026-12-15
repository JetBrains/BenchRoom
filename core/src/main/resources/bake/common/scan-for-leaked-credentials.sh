# Looks for credential values in the files of the container about to be committed: everything under $HOME_DIR outside
# the project and the build caches, and the project's dotenv, properties, settings, YAML, JSON and config files.
# $SCAN_VARIABLES names, one per line, the variables that hold the values. Every candidate called config.json is
# printed as `docker-config-candidate:<path>`, for the caller to check for Docker registry credentials, which
# `docker login` stores base64-encoded where this search for the raw values cannot find them.
# Exits 1 on a leak, and 2 when the scan could not complete, so that a file it could not read never passes as clean.
list=$(mktemp) || { echo "could not create the candidate list"; exit 2; }
trap 'rm -f "$list"' EXIT
if ! find "$HOME_DIR" -maxdepth 3 -type f \
     ! -path "$WORK_DIR/*" ! -path '*/.m2/repository/*' ! -path '*/.gradle/caches/*' -print >> "$list"; then
    echo "could not list the candidate files under $HOME_DIR"
    exit 2
fi
if ! find "$WORK_DIR" -maxdepth 4 -type f \( -name '.env*' -o -name '*.properties' \
     -o -name 'settings*.xml' -o -name 'pom.xml' -o -name '*.yml' -o -name '*.yaml' \
     -o -name '*.json' -o -name '*.conf' \) -print >> "$list"; then
    echo "could not list the candidate files under $WORK_DIR"
    exit 2
fi
echo "scanning $(wc -l < "$list") candidate file(s)"
leaked=0
incomplete=0
while IFS= read -r var; do
    [ -n "$var" ] || continue
    value="${!var}"
    hits=""
    while IFS= read -r file; do
        grep -qF -- "$value" "$file" 2>/dev/null
        case $? in
            0) hits="$hits $file" ;;
            1) ;;
            *) echo "could not read $file"; incomplete=1 ;;
        esac
    done < "$list"
    if [ -n "$hits" ]; then
        echo "LEAK: the value of $var is present in:$hits"
        leaked=1
    else
        echo "clean: no candidate file contains $var"
    fi
done <<< "$SCAN_VARIABLES"
while IFS= read -r file; do
    [ "$(basename "$file")" = config.json ] && echo "docker-config-candidate:$file"
done < "$list"
if [ "$leaked" -ne 0 ]; then exit 1; fi
if [ "$incomplete" -ne 0 ]; then exit 2; fi
