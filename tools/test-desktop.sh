#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

package=${1:-dist/set360x_0.5.0_all.deb}
stage=$(mktemp -d "${TMPDIR:-/tmp}/set360x-desktop-test.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT
dpkg-deb -x "$package" "$stage/package"
jar="$stage/package/usr/share/set360x/set360x.jar"
"$stage/package/usr/bin/set360x" --version

mkdir -p "$stage"/{test-classes,preferences,fixtures}
javac --release 17 -encoding UTF-8 -cp "$jar" -d "$stage/test-classes" \
    conversion/src/test/java/app/x360pocket/conversion/xdvdfs/XdvdfsImageBuilder.java \
    content/src/test/java/app/x360pocket/content/StfsPackageBuilder.java \
    ftp/src/test/java/app/x360pocket/ftp/FakeFtpServer.java \
    desktop/src/test/java/app/x360pocket/desktop/DesktopSmokeTest.java

java -Djava.util.prefs.userRoot="$stage/preferences" -Dset360x.tests.ignoreMountedDrives=true -Dset360x.queue.dir="$stage/preferences/queue" \
    -cp "$jar:$stage/test-classes:content/src/test/resources" \
    app.x360pocket.desktop.DesktopSmokeTest "$stage/fixtures" "${SET360X_PREVIEW_DIR:-}"
