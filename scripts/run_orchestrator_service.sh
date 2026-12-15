#!/bin/sh
set -eu

cd "$(dirname "$0")/../orchestrator" || exit 1
docker compose up --build -d