# Saves the inner daemon's images into the Docker-in-Docker cache the init script loads on start: the daemon's
# own storage is a volume, which `docker commit` leaves out.
docker info --format 'ServerVersion={{.ServerVersion}}' 2>&1 || { echo "inner docker daemon not reachable"; exit 1; }
mapfile -t images < <(docker images --format '{{.Repository}}:{{.Tag}}' | grep -v '<none>')
if [ "${#images[@]}" -eq 0 ]; then echo "no images to save"; exit 0; fi
echo "saving: ${images[*]}"
docker save "${images[@]}" -o "$DOCKER_CACHE"
