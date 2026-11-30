#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
docker run --rm -v "$PWD/src/sdk/java:/workspace" -w /workspace maven:3.9-eclipse-temurin-21 \
  mvn -B -ntp test
