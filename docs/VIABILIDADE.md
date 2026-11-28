# Análise de viabilidade técnica — X360 Pocket Tools

Data: 28/10/2026. Status: **pesquisa parcial**. Itens marcados ✅ foram confirmados em fontes consultadas nesta sessão; ⚠️ são decisões de projeto ainda não testadas; ❓ não foram verificados.

## Ambiente de desenvolvimento usado
Atualizado em 28/10/2026 (etapa 2). Presente: JRE/JDK 21 **sem o binário `javac`**, mas com o módulo `jdk.compiler` (compila-se com `java -m jdk.compiler/com.sun.tools.javac.Main`; `--release` não funciona, `-source/-target` sim), Python 3 e Node. **Ausentes:** Gradle, Android SDK/NDK, kotlinc, Rust, CMake, JUnit. **Sem rede** no shell. Consequências: Java puro é compilado e testado de verdade; Kotlin/Android não compila aqui. Alternativa para APK sem computador: GitHub Actions (`.github/workflows/android.yml`, não executado).

## Fontes consultadas e licenças
| Componente | Licença | Observações |
|---|---|---|
| iso2god-rs | ✅ MIT | Rust, CLI (`--dry-run`, `--game-title`, `--trim`, `-j`). Reescrita otimizada do iso2god-cli. ❓ Não verificado se expõe API de biblioteca nem se compila para Android. |
| XGDTool | ✅ GPL-3.0 | C++/CMake (vcpkg, wxWidgets na GUI). Possui `--extract` e `--god`. Integrar ao app implicaria distribuir o app sob GPL-3.0. |
| libaums | ✅ Apache-2.0 | Acesso a armazenamento USB em massa via USB Host (SCSI); sistema de arquivos embutido: **só FAT32**. |
| Velocity-Next | ❓ | Página não consultada; licença e formatos pendentes. |
| consolemods.org (ISO2GOD) | ❓ | Não consultado. |
| Docs Android (SAF, USB Host) | ❓ | Não consultados nesta sessão. |
| Apache Commons Net (FTP) | ❓ | Candidato, não verificado nesta sessão. |

## Respostas às 8 perguntas
1. **ISO → GOD.** Caminho preferido: iso2god-rs (MIT) compilado como biblioteca nativa. ⚠️ Fallback: implementação própria em Kotlin.
2. **ISO → pasta XEX.** Leitor XDVDFS próprio em Kotlin (somente leitura, em blocos). XGDTool resolve o caso, mas pela GPL-3.0 fica como referência, não como dependência. ⚠️ Precisa de fixture sintética para validar offsets e a árvore de diretórios.
3. **ARM64.** ⚠️ `cargo-ndk` com alvo `aarch64-linux-android`, ponte JNI (crate `jni`), `.so` carregado com `System.loadLibrary`. Entrada/saída por descritores de arquivo obtidos do SAF (não por caminhos). Exige refatorar o CLI em biblioteca com callback de progresso e cancelamento.
4. **FTP estável.** ⚠️ Cliente em Kotlin (candidato: Commons Net), modo passivo por padrão, timeouts configuráveis, listagem com MLSD quando houver e fallback para LIST. Formatos de listagem e comportamento de `Hdd1:`/`Usb0:` variam por dashboard: só testes em console fecham isso. FTP ≠ FTPS/SFTP.
5. **USB não reconhecido.** ⚠️ `UsbManager` + conexão bulk-only/SCSI, com libaums como camada de bloco e leitor FATX próprio sobre `BlockDevice`. Riscos: enclosures UAS, setores de 4 KiB, permissões USB. Interface `BlockDevice` já existe no projeto.
6. **FATX seguro.** Leitura e navegação primeiro. Escrita só depois de validar o parser em hardware com mídia descartável; sem formatação e sem tocar em tabela de partições. Xbox 360 usa magic `XTAF` em big-endian; Xbox original, `FATX` em little-endian (ambos tratados no parser de superbloco).
7. **Nativo vs Kotlin.** Rust: conversão GOD (se viável). Kotlin: UI, FTP, USB, FATX, XDVDFS, STFS/XEX. C/C++ só entraria se XGDTool fosse adotado (descartado por licença).
8. **Testes em hardware pendentes:** listagem FTP por dashboard; retomada (REST); leitura de HD/pendrive FATX real; localização das partições no dispositivo; UAS vs BOT; jogo GOD gerado reconhecido pelo console; pasta XEX executando.

## Riscos principais
1. Localização das partições FATX no dispositivo (offsets não confirmados).
2. Portar iso2god-rs para biblioteca JNI com cancelamento seguro.
3. Variação entre servidores FTP de dashboards.
4. Memória/tempo de build em ambiente com 1 CPU e ~4 GB de RAM.
