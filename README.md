# Set360x

Ferramentas para organizar arquivos de Xbox 360, extrair jogos de imagens ISO e transferir conteúdo por FTP na rede local. O Set360x processa os arquivos no próprio dispositivo e não coleta telemetria. É um projeto independente, sem afiliação com a Microsoft.

## Versões 0.4.0

| Plataforma | Como abrir | Recursos |
| --- | --- | --- |
| Windows x64 | Extraia `set360x-0.4.0-windows-x64.zip` e abra `Set360x.exe`. O Java 17 acompanha o pacote. | Extração ISO → XEX, conversão ISO → GOD, biblioteca STFS, conquistas, FTP e fila persistente. |
| Android 8.0 ou superior | Instale `set360x-0.4.0-android.apk`. É uma compilação de teste com assinatura de depuração. | Extração ISO → XEX, biblioteca STFS, FTP e fila de transferências. A fila fica ativa durante a sessão. |
| Linux | Consulte o [guia de instalação e compilação](docs/LINUX.md). | Mesmos recursos da versão desktop. |

Abra [index.html](index.html) para ver a página do projeto.

## Compilar

**Desktop.** Com JDK 17 e as ferramentas Bash, `zip`, `unzip` e NSIS com suporte a amd64 Unicode no Linux, baixe o JRE 17 em ZIP para Windows x64 no [Eclipse Adoptium](https://adoptium.net/temurin/releases/?version=17&os=windows&arch=x64&package=jre). Gere o pacote com `bash tools/build-windows.sh caminho/para/o-jre.zip`. O ZIP sai em `dist/`.

**Android.** Com JDK 17 e Android SDK 35 configurados, execute `bash gradlew :app:assembleDebug :app:testDebugUnitTest`. O APK sai em `app/build/outputs/apk/debug/app-debug.apk`. O [workflow do Android](.github/workflows/android.yml) disponibiliza o APK de teste como artefato quando executado no GitHub Actions.

**Testes do núcleo.** Execute `bash tools/run-jvm-tests.sh` com JDK 17 para testar os módulos de conversão, conteúdo, FTP e transferências. O guia do Linux inclui o teste de interface.

O [histórico técnico](docs/ALTERACOES.md) registra as etapas anteriores do projeto.
