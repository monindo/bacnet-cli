#!/bin/sh
# Builds the container image of the bacnet command from the self-contained jar of this checkout.
# Run `mvn -B verify` first. Usage: container/build.sh [TAG]   (default tag: bacnet-serve)
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
tag=${1:-bacnet-serve}
jar=$(ls "$root"/target/bacnet-cli-*-all.jar 2>/dev/null | head -n 1)
if [ -z "$jar" ]; then
    echo "no self-contained jar in $root/target: run mvn -B verify first" >&2
    exit 2
fi
context=$(mktemp -d)
trap 'rm -rf "$context"' EXIT
cp "$root/container/Dockerfile" "$context/Dockerfile"
cp "$jar" "$context/bacnet.jar"
docker build -t "$tag" "$context"
echo "built $tag from $(basename "$jar")"
