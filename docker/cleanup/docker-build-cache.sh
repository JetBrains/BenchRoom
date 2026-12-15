# Cache housekeeping: the build cache of the current buildx builder, the one `docker buildx build` uses (Dockerfile
# validation, the agent images). Runs on the host with the docker CLI. `docker builder prune` would only reach the
# daemon's own builder, not a docker-container builder selected with `docker buildx use`.
# Level 1: what was not used in the last 24 hours. Level 2: all of it; the next build of an image starts without it.
# KEEP_USED_WITHIN: the level 1 window instead of 24h (for tests, which cannot wait a day).
set -eu
if [ "$LEVEL" -ge 2 ]; then docker buildx prune -af; else docker buildx prune -f --filter "until=${KEEP_USED_WITHIN:-24h}"; fi
