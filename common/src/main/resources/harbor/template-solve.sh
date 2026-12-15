#!/bin/bash
set -uo pipefail

git apply --whitespace=fix /solution/code_patch.diff
