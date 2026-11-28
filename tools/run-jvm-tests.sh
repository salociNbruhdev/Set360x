#!/usr/bin/env bash
# Compila e executa os testes dos módulos JVM (:conversion, :ftp, :content e :transfer) usando apenas um JDK/JRE com o
# módulo jdk.compiler. Não precisa de Gradle, Android SDK nem rede.
# Uso: tools/run-jvm-tests.sh [conversion|ftp|content|transfer]   (sem argumento: todos)
set -euo pipefail
cd "$(dirname "$0")/.."
compile() { # saída, fontes...
  local out=$1; shift
  rm -rf "$out"; mkdir -p "$out"
  if command -v javac >/dev/null 2>&1; then javac -Xlint:all -source 17 -target 17 -d "$out" "$@"
  else java -m jdk.compiler/com.sun.tools.javac.Main -Xlint:all -source 17 -target 17 -d "$out" "$@"; fi
}
RUN="java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8"
rc=0
WHAT=${1:-all}
if [ "$WHAT" = all ] || [ "$WHAT" = conversion ]; then
  compile build/jvm-tests/conversion $(find conversion/src/main/java conversion/src/test/java -name '*.java')
  echo "== conversion: XDVDFS =="; $RUN -cp build/jvm-tests/conversion app.x360pocket.conversion.xdvdfs.XdvdfsSelfTest | tail -n 3 || rc=1
  echo "== conversion: GOD =="; $RUN -cp build/jvm-tests/conversion:conversion/src/main/resources app.x360pocket.conversion.god.GodSelfTest || rc=1
fi
if [ "$WHAT" = all ] || [ "$WHAT" = ftp ]; then
  if ls ftp/src/test/java/app/x360pocket/ftp/*.java >/dev/null 2>&1; then
    compile build/jvm-tests/ftp $(find ftp/src/main/java ftp/src/test/java -name '*.java')
    echo "== ftp =="; $RUN -cp build/jvm-tests/ftp app.x360pocket.ftp.FtpSelfTest || rc=1
  fi
fi
if [ "$WHAT" = all ] || [ "$WHAT" = content ]; then
  compile build/jvm-tests/content $(find content/src/main/java content/src/test/java -name '*.java')
  echo "== content =="; $RUN -cp build/jvm-tests/content:content/src/test/resources:content/src/main/resources app.x360pocket.content.ContentSelfTest || rc=1
fi
if [ "$WHAT" = all ] || [ "$WHAT" = transfer ]; then
  compile build/jvm-tests/transfer $(find ftp/src/main/java transfer/src/main/java transfer/src/test/java -name '*.java') ftp/src/test/java/app/x360pocket/ftp/FakeFtpServer.java
  echo "== transfer: fila + adaptador FTP =="; $RUN -cp build/jvm-tests/transfer app.x360pocket.transfer.AllTransferTests || rc=1
fi
exit $rc
