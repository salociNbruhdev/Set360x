#!/usr/bin/env bash
set -euo pipefail

runtime_zip=$(realpath "${1:?Informe o ZIP do Temurin 17 JRE para Windows x64}")
cd "$(dirname "$0")/.."
stage=$(mktemp -d "${TMPDIR:-/tmp}/set360x-windows.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT

package="$stage/Set360x"
mkdir -p "$package/app" "$stage/runtime" dist
unzip -q "$runtime_zip" -d "$stage/runtime"
runtimes=("$stage"/runtime/*)
runtime="${runtimes[0]}"
if [[ "${#runtimes[@]}" != 1 || ! -f "$runtime/bin/javaw.exe" || ! -f "$runtime/release" ]]; then
    printf 'O ZIP deve conter o Temurin 17 JRE para Windows x64.\n' >&2
    exit 1
fi
runtime_info=$(tr -d '\r' < "$runtime/release")
if ! grep -qx 'OS_NAME="Windows"' <<< "$runtime_info" \
        || ! grep -qx 'OS_ARCH="x86_64"' <<< "$runtime_info" \
        || ! grep -q '^JAVA_VERSION="17[."]' <<< "$runtime_info"; then
    printf 'O ZIP deve conter o Temurin 17 JRE para Windows x64.\n' >&2
    exit 1
fi
mv "$runtime" "$package/runtime"

bash tools/build-desktop-jar.sh "$package/app/set360x.jar"
version=$(java -jar "$package/app/set360x.jar" --version)
version=${version#Set360x }
install -m 644 content/NOTICE-iso2god-rs.txt "$package/NOTICE-iso2god-rs.txt"
install -m 644 desktop/windows/NOTICE-NSIS.txt "$package/NOTICE-NSIS.txt"
makensis -V2 "-DSET360X_LAUNCHER=$package/Set360x.exe" desktop/windows/Set360x.nsi
sed 's/$/\r/' desktop/windows/LEIA-ME.txt > "$package/LEIA-ME.txt"

installer="set360x-$version-windows-x64-setup.exe"
makensis -V2 "-DSET360X_PACKAGE=$package" "-DSET360X_INSTALLER=$stage/$installer" \
    "-DSET360X_VERSION=$version" desktop/windows/Installer.nsi
mv "$stage/$installer" dist/

(cd "$stage" && zip -qr "set360x-$version-windows-x64.zip" Set360x)
mv "$stage/set360x-$version-windows-x64.zip" dist/
printf 'dist/set360x-%s-windows-x64.zip\n' "$version"
printf 'dist/%s\n' "$installer"
