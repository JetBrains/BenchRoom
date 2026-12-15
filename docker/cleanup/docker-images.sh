# Cache housekeeping: the Docker images BenchRoom builds itself. Runs on the host with the docker CLI.
# Level 1: the per-task images of Dockerfile validation and untagged images. Level 2: also the agent environment
# images (benchmark-agent-env-*), built again from their base image at the next task. Base images (pulled ones, e.g.
# custom-project-base) and images of other tools are never removed. An image a container still uses stays.
# IMAGE_PREFIXES_1, IMAGE_PREFIXES_2: the image name prefixes level 1 and level 2 remove; PRUNE_UNTAGGED=no keeps the
# untagged images (both for tests, which must not touch the images of the machine they run on).
set -eu
level1="${IMAGE_PREFIXES_1:-dockerfile-validation-}"
level2="${IMAGE_PREFIXES_2:-benchmark-agent-env-}"
prefixes="$level1"
[ "$LEVEL" -lt 2 ] || prefixes="$level1 $level2"
docker image ls --format '{{.Repository}}:{{.Tag}}' | while read -r image; do
  for prefix in $prefixes; do
    case "$image" in "$prefix"*) docker image rm "$image" >/dev/null 2>&1 && echo "removed $image" || echo "kept $image (in use)" ;; esac
  done
done
[ "${PRUNE_UNTAGGED:-yes}" = no ] || docker image prune -f >/dev/null
