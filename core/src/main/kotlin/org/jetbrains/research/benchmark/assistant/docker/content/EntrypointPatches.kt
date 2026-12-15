package org.jetbrains.research.benchmark.assistant.docker.content

/*
 * Patches of the init script in the bake's container, so that the saved image still starts without credentials or
 * network.
 */


/**
 * Makes `apk add` / `apt-get install` lines non-fatal: their packages are already in the committed image,
 * but a later start without network would still fail fetching the package index. Build commands stay fatal.
 */
internal fun packageInstallsNonFatalScript(entrypoint: String) = """if ! grep -qE '^[[:space:]]*(apk (--no-cache )?add|apt-get( -y)? install|apt install)' $entrypoint; then
    echo '    no package-manager install lines in $entrypoint — nothing to soften'
    exit 0
fi
sed -i '/^[[:space:]]*\(apk add\|apk --no-cache add\|apt-get -y install\|apt-get install\|apt install\|apk fix\)/ { /\\${'$'}/b; s/[[:space:]]*||[[:space:]]*true[[:space:]]*${'$'}//; s/${'$'}/ || true/ }' $entrypoint
grep -nE '^[[:space:]]*(apk (--no-cache )?add|apt-get( -y)? install|apt install)' $entrypoint | sed 's/^/    now: /'
"""
