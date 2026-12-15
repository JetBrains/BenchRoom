# Pre-pulls every image the project's own Dockerfiles start FROM into the inner daemon's classic image store, so
# that the Docker-in-Docker cache saved afterwards contains them: BuildKit keeps the bases it pulls in its own
# cache, which `docker save` does not see, and an offline build of the project's image would then fail.
set -e
seen=""
aliases=""
found_any=0
dockerfiles() {
    find "$WORK_DIR" -type f \( -name Dockerfile -o -name 'Dockerfile.*' \) -print0 2>/dev/null
}
while IFS= read -r -d '' dockerfile; do
    while IFS= read -r alias; do
        [ -n "$alias" ] && aliases="$aliases $alias"
    done < <(grep -iE '^[[:space:]]*FROM[[:space:]]' "$dockerfile" \
        | sed -E 's/.*[[:space:]]+[Aa][Ss][[:space:]]+([^[:space:]]+).*/\1/;t;d')
done < <(dockerfiles)
while IFS= read -r -d '' dockerfile; do
    while IFS= read -r line; do
        image=$(echo "$line" \
            | sed -E 's/^[[:space:]]*[Ff][Rr][Oo][Mm][[:space:]]+//' \
            | sed -E 's/^--platform=[^[:space:]]+[[:space:]]+//' \
            | awk '{print $1}')
        case "$image" in
            ""|scratch|\$*) continue;;
        esac
        # A name of an earlier stage, not an image.
        case " $aliases " in *" $image "*) continue;; esac
        # Real image references contain a /, : or . ; a bare word is a stage name.
        case "$image" in
            */*|*:*|*.*) ;;
            *) continue;;
        esac
        case " $seen " in *" $image "*) continue;; esac
        seen="$seen $image"
        found_any=1
        echo "pulling $image (referenced by $dockerfile)"
        if docker pull "$image" 2>&1 | tail -3; then
            echo "pulled $image"
        else
            echo "could not pull $image"
        fi
    done < <(grep -iE '^[[:space:]]*FROM[[:space:]]' "$dockerfile")
done < <(dockerfiles)
if [ "$found_any" -eq 0 ]; then echo "no Dockerfile FROM images to pre-pull"; fi
