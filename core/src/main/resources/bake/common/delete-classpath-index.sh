# Deletes the IntelliJ classloader's `classpath.index` files the warm-up wrote. The classloader trusts such an
# index without checking it, so classes the test patch adds later could not be loaded.
set -e
cd "$WORK_DIR"
found=$(find . -name classpath.index 2>/dev/null | wc -l)
find . -name classpath.index -delete 2>/dev/null || true
left=$(find . -name classpath.index 2>/dev/null | wc -l)
echo "classpath.index removed: $found, remaining: $left"
[ "$left" -eq 0 ]
