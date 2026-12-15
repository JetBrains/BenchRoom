# Run setup to generate .env with the correct HOST_UID
sed -i "s/olympia_uid = os.getuid()/olympia_uid = int(os.environ.get('OLYMPIA_UID', os.getuid()))/" ./scripts/setup.py
OLYMPIA_UID=9500 DOCKER_VERSION= ./scripts/setup.py
#sed -i 's/^HOST_UID=.*/HOST_UID="9500"/' .env

# Pre-create all dirs that olympia (UID 9500) writes to during make up,
# then fix ownership. The whole repo is bind-mounted so root-owned dirs
# inside the container would block writes by the olympia user.
mkdir -p deps site-static static static-build storage node_modules
chown -R 9500:9500 deps site-static static static-build storage node_modules
mkdir -p deps site-static static static-build storage node_modules backups
chown -R 9500:9500 deps site-static static static-build storage node_modules backups

# Now bring everything up
OLYMPIA_UID=9500 make up || true

# Disable Elasticsearch disk watermark thresholds (dev convenience — the
# Docker Desktop VM disk is often >90% full which puts ES into RED status).
echo "==> Disabling Elasticsearch disk watermark thresholds..."
es_retries=10
until docker exec "$(docker compose -f docker-compose.yml ps -q elasticsearch)" \
    curl -sf -X PUT 'http://localhost:9200/_cluster/settings' \
    -H 'Content-Type: application/json' \
    -d '{"transient":{"cluster.routing.allocation.disk.threshold_enabled":false}}' \
    > /dev/null 2>&1; do
    es_retries=$((es_retries - 1))
    if [ "${es_retries}" -eq 0 ]; then
        echo "WARNING: Could not disable ES disk watermark (ES may not be up yet)."
        echo "         If ES is RED, run manually inside the web container:"
        echo "         curl -X PUT 'http://elasticsearch:9200/_cluster/settings' \\"
        echo "              -H 'Content-Type: application/json' \\"
        echo "              -d '{\"transient\":{\"cluster.routing.allocation.disk.threshold_enabled\":false}}'"
        break
    fi
    sleep 3
done
echo "==> ES disk watermark disabled."
