#!/usr/bin/env bash
set -euo pipefail

output=$(realpath -m "${1:?Informe o caminho do JAR de saída}")
cd "$(dirname "$0")/.."
stage=$(mktemp -d "${TMPDIR:-/tmp}/set360x-jar.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT

mkdir -p "$stage/classes" "$(dirname "$output")"
mapfile -d '' -t sources < <(find {desktop,conversion,content,ftp,transfer}/src/main/java -name '*.java' -print0)
javac --release 17 -Xlint:all -encoding UTF-8 -d "$stage/classes" "${sources[@]}"
jar --create --file "$output" --main-class app.x360pocket.desktop.DesktopApp \
    -C "$stage/classes" . -C content/src/main/resources . -C conversion/src/main/resources . -C desktop/src/main/resources .
