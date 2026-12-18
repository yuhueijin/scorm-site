#!/bin/bash
# 用 Docker 裡的 Maven + Temurin 21 跑 mvn（本機不需要裝 Maven、JDK 21）。
#   scripts/mvn.sh test
# 依賴快取放在 Docker volume scorm-site-m2。
set -euo pipefail
cd "$(dirname "$0")/../api"
exec docker run --rm -m 1500m \
  -v "$PWD":/src -v scorm-site-m2:/root/.m2 -w /src \
  maven:3.9-eclipse-temurin-21 mvn -B "$@"
