#!/bin/bash
set -uo pipefail

mkdir -p /logs/verifier

test_files=("src/test/java/OldTest.java" "src/test/java/NewTest.java")

# We need to make sure that the agents changes to the tests do not result in the patch being unapplicable.
# Therefore, we need to return all test files to their original state before the agents implementation.
# If the agent modified/deleted a file:
#   We restore it to HEAD and then apply the test changes
# If the agent added a test file that was also added in the test patch:
#   We try to revert it to HEAD, but this fails because the file does not exist at HEAD
#   Because it fails, we remove the file
for f in "${test_files[@]}"; do
    if git restore --source=HEAD -- "$f" 2>/dev/null; then
        continue
    fi

    git rm --cached -f -- "$f" 2>/dev/null || true
    rm -f -- "$f" || exit 1
done

git apply --whitespace=fix /tests/test_patch.diff


FAIL_TO_PASS=( "mvn test -Dtest=FooTest" )
PASS_TO_PASS=( "mvn test -Dtest=BarTest" )

exit_code=0
for cmd in "${FAIL_TO_PASS[@]}" "${PASS_TO_PASS[@]}"; do
  bash -c "$cmd" || exit_code=1
done

if [ "$exit_code" -eq 0 ]; then
  echo 1 > /logs/verifier/reward.txt
else
  echo 0 > /logs/verifier/reward.txt
fi
exit "$exit_code"
