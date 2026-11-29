#!/usr/bin/env bash
set -euo pipefail
umask 022
cd "$(dirname "$0")/.."

version=0.5.0
for tool in javac jar dpkg-deb; do
    command -v "$tool" >/dev/null || { printf 'Ferramenta ausente: %s\n' "$tool" >&2; exit 1; }
done

mkdir -p build dist
stage=$(mktemp -d "$PWD/build/set360x-package.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT
package="$stage/package"
mkdir -p "$package"/{DEBIAN,usr/bin,usr/share/{applications,set360x,doc/set360x,icons/hicolor/256x256/apps}}

bash tools/build-desktop-jar.sh "$package/usr/share/set360x/set360x.jar"
install -m 755 desktop/linux/set360x "$package/usr/bin/set360x"
install -m 644 desktop/linux/app.x360pocket.desktop "$package/usr/share/applications/app.x360pocket.desktop"
install -m 644 desktop/src/main/resources/app/x360pocket/desktop/set360x.png \
    "$package/usr/share/icons/hicolor/256x256/apps/app.x360pocket.png"
install -m 644 content/NOTICE-iso2god-rs.txt "$package/usr/share/doc/set360x/NOTICE-iso2god-rs.txt"
install -m 644 docs/LINUX.md "$package/usr/share/doc/set360x/LINUX.md"

printf '%s\n' \
    'Package: set360x' \
    "Version: $version" \
    'Architecture: all' \
    'Section: utils' \
    'Priority: optional' \
    'Maintainer: Set360x Project' \
    'Depends: openjdk-17-jre | java17-runtime' \
    'Description: Desktop tools for managing Xbox 360 files' \
    ' Convert XDVDFS images, organize GOD and STFS content and queue transfers.' \
    > "$package/DEBIAN/control"

dpkg-deb --root-owner-group --build "$package" "dist/set360x_${version}_all.deb"
