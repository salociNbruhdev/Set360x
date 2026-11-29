# Set360x

Ferramentas para organizar arquivos de Xbox 360, extrair jogos de imagens ISO e transferir conteúdo por FTP na rede local. O Set360x processa os arquivos no próprio dispositivo e não coleta telemetria. É um projeto independente, sem afiliação com a Microsoft.

## Versão 0.5.0

| Plataforma | Como abrir |
| --- | --- |
| Windows x64 | Execute `set360x-0.5.0-windows-x64-setup.exe`. O instalador adiciona um atalho no menu Iniciar e registra a desinstalação em Aplicativos instalados. A opção portátil é o ZIP. Extraia-o por inteiro e abra `Set360x.exe`. O Java acompanha os dois pacotes. |
| Android 8.0 ou superior | Abra `set360x-0.5.0-android.apk` no celular para instalar. A compilação de teste usa assinatura de depuração. |
| Linux | Consulte o [guia de instalação e compilação](docs/LINUX.md). |

Abra a página do projeto para acessar os downloads. [index.html](index.html)

## Fluxos do aplicativo

- **Arquivos e FTP.** Revise a origem, o destino, o total de bytes, o espaço livre informado pelo armazenamento e os conflitos antes de enfileirar. O botão **Testar conexão** verifica as credenciais e a leitura da pasta do console.
- **Fila e histórico.** Transferências interrompidas reaparecem pausadas. **Ver arquivos e falhas** mostra os motivos e permite repetir os itens com erro. A retomada do arquivo parcial depende do destino e do servidor FTP. O FTP do desktop pede a senha novamente para trabalhos recuperados.
- **Biblioteca.** Selecione vários títulos no Android ou várias linhas ou capas no desktop. Exporte jogos, DLCs e atualizações em lote. Os pacotes GOD incluem a pasta de partes `.data`.
- **Conversor.** Extraia uma ISO para XEX ou converta para GOD. No Android, o conversor calcula o tamanho do pacote e confere o espaço conhecido antes de gravar. A conversão usa espaço temporário interno e confere os dados copiados para a pasta escolhida.

## Compilar

**Desktop.** Com JDK 17 e as ferramentas Bash, `zip`, `unzip` e NSIS com suporte a amd64 Unicode no Linux, baixe o JRE 17 em ZIP para Windows x64. Gere o instalador e a edição portátil com `bash tools/build-windows.sh caminho/para/o-jre.zip`. Os dois pacotes saem em `dist/`. [Eclipse Adoptium](https://adoptium.net/temurin/releases/?version=17&os=windows&arch=x64&package=jre)

**Android.** Com JDK 17 e Android SDK 35 configurados, execute `bash gradlew :app:assembleDebug :app:testDebugUnitTest`. O APK sai em `app/build/outputs/apk/debug/app-debug.apk`.

**Testes do núcleo.** Execute `bash tools/run-jvm-tests.sh` com JDK 17 para testar conversão, conteúdo, FTP e recuperação da fila. O guia do Linux inclui o teste de interface.

O histórico técnico registra as etapas anteriores do projeto. [Histórico de alterações](docs/ALTERACOES.md)
