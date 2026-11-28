# X360 Pocket Tools (nome de trabalho)

## Set360x para Linux

A versão desktop reutiliza os módulos Java do projeto e inclui conversão ISO → XEX e GOD, biblioteca STFS, cópia de conjuntos GOD, fila persistente local e FTP e leitura de volumes FATX. Consulte [instalação, compilação e roteiro de testes no Linux](docs/LINUX.md).

Aplicativo Android nativo (Kotlin, Jetpack Compose, Material 3) para gerenciar o Xbox 360 pelo celular. Não é produto da Microsoft. Processamento 100% local, sem telemetria.

## Estado atual (01/11/2026) — núcleos testados na JVM; app Android sem confirmação de compilação

| Funcionalidade | Estado |
|---|---|
| Extração ISO → pasta XEX (`:conversion`) | Núcleo testado na JVM (21 testes, imagens sintéticas); integração Android escrita, não compilada |
| GOD: partes de dados + hashes + encadeamento + verificação | Testado na JVM (10 testes). **Sem cabeçalho CON: não gera pacote utilizável** |
| Gerenciador de Conteúdo (`:content`) | Núcleo testado na JVM (15 testes, pacotes sintéticos); telas/SAF escritos, não compilados |
| Cliente FTP (`:ftp`) | Núcleo testado contra servidor falso (16 testes) |
| **Fila de transferências (`:transfer`)**: pastas inteiras, parcial `.x360part`, retomada, retentativas com reconexão, pausa/cancelar, políticas de conflito, verificação SIZE/SHA-256 | **Núcleo testado na JVM (19 testes) + adaptador FTP contra servidor falso (13 testes); 23 mutações detectadas** |
| FTP na interface: perfis (senha no Keystore), navegação, enviar/baixar arquivo e pasta, painel da fila | Escrito, **não compilado**, sem teste em console |
| Armazenamento do Android (SAF): copiar arquivo/pasta entre interno, SD e USB visível ao Android | Escrito, **não compilado**, sem teste em aparelho |
| Fila persistente após o app ser fechado / serviço em primeiro plano / histórico das transferências | Não implementado |
| Acesso USB direto / explorador FATX | Não implementado (parser de superbloco + interface `BlockDevice`) |
| Testes em hardware (console, HD, aparelho) | Todos pendentes |

Detalhes e limitações: `docs/ALTERACOES.md`.

## Rodar os testes do núcleo sem Gradle nem Android (qualquer JVM com `jdk.compiler`)
```
./tools/run-jvm-tests.sh
```
Compila `conversion/`, `ftp/`, `content/` e `transfer/` e executa todos os testes (94). Não precisa de rede. Aceita `conversion`, `ftp`, `content` ou `transfer` como argumento.

## Desenvolvimento só pelo celular
- Aqui no chat: o código-fonte e os testes de JVM são escritos e executados no ambiente do Claude; o projeto sai em ZIP a cada etapa.
- APK sem computador: o workflow `.github/workflows/android.yml` compila, testa e publica o APK como artefato no GitHub Actions (navegador do celular). **Não foi executado ainda.**

## Como compilar (qualquer ambiente com Android SDK)
1. Abra a pasta no Android Studio (versão recente) e aceite instalar o SDK 35.
2. Confira/atualize as versões em `gradle/libs.versions.toml` (não foram verificadas online).
3. Gere o wrapper: `gradle wrapper` (ou deixe o Android Studio fazer).
4. Testes: `./gradlew :app:testDebugUnitTest`. APK debug: `./gradlew :app:assembleDebug` (saída em `app/build/outputs/apk/debug/`).

## Próximos passos
Compilar e testar no aparelho (corrigir o que o compilador apontar); fila persistente + serviço em primeiro plano; USB/FATX; depois o cabeçalho CON do GOD. Ver `docs/VIABILIDADE.md`.
