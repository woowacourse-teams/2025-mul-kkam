#!/usr/bin/env bash
# 사용법: build-image.sh <backend 경로> <이미지 태그>
# 측정 도구(perf 프로필 클래스와 설정)를 대상 코드에 복사해 jar를 만들고 이미지로 굽는다.
set -euo pipefail
BACKEND=$(cd "$1" && pwd); TAG=$2
HARNESS=$(cd "$(dirname "$0")/.." && pwd)
cp -R "$HARNESS/src/." "$BACKEND/src/"
(cd "$BACKEND" && ./gradlew bootJar -q -x test)
CTX=$(mktemp -d)
cp "$BACKEND"/build/libs/*-SNAPSHOT.jar "$CTX/app.jar"
cp "$HARNESS/perf/Dockerfile" "$CTX/"
docker build -q -t "$TAG" "$CTX" >/dev/null
rm -rf "$CTX"
echo "built $TAG from $(cd "$BACKEND" && git rev-parse --short HEAD)"
