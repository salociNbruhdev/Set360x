# Registro de alterações

## Etapa 6 — Fila de transferências, FTP na interface e armazenamento do Android — 01/11/2026

### Auditoria (estado ao iniciar, ZIP `Set360x_v5_1`)
- Existia: `:conversion`, `:ftp`, `:content`, app com 5 abas. Os 62 testes JVM foram reexecutados e passaram (21 + 10 + 16 + 15).
- Não existia: fila de transferências; tela FTP (só um cartão); `:app` nem dependia de `:ftp`; sem permissão INTERNET; explorador do armazenamento.
- Compilação Android: **continua sem confirmação** (não há SDK/Gradle/kotlinc neste ambiente).

### Novo módulo `:transfer` (Java puro, testável na JVM)
- `Endpoint`: lado de uma transferência (caminhos relativos, erros em `TransferException` com categoria). Implementações: `LocalEndpoint` (java.nio), `FtpEndpoint` (usa `:ftp`; reconecta; cache de listagem descartado a cada trabalho e antes de renomear).
- `TransferQueue`: um trabalho por vez (FIFO). Pasta inteira vira lista de arquivos (+ pastas vazias); grava em `nome.x360part` e só renomeia depois de conferir; retoma parcial; falha de rede → espera crescente, reconecta e retoma; pausar mantém o parcial, cancelar apaga; falha permanente apaga o parcial e segue com os demais; `retryFailed`. Nunca sobrescreve sem `OVERWRITE`; reexecutar uma pasta pula o que já está completo (mesmo tamanho, conteúdo não comparado). Verificação `SIZE` (padrão) ou `HASH` (SHA-256, só quando os dois lados permitem releitura); o resultado diz `SIZE_MATCHED`/`HASH_MATCHED`/`UNVERIFIED`.
- Retomada assimétrica (`supportsResumeRead`/`supportsResumeWrite`): o SAF lê de um deslocamento mas não retoma gravação.

### App Android (escrito, **não compilado**)
- `SafEndpoint` (SAF), `SecretStore` (AES-GCM no Android Keystore), `FtpProfileStore`, `TransferHub` (fila + StateFlow), `TransferViewModel`, `TransferScreens` (FTP: perfis, navegação, enviar/baixar arquivo e pasta; Armazenamento: copiar entre pastas; painel da fila com pausar/retomar/cancelar/tentar de novo).
- Manifesto: permissão `INTERNET` (FTP em rede local). Gradle: `:transfer` incluído; `:app` depende de `:ftp` e `:transfer`; workflow roda `:transfer:selfTest`.

### Testes executados (JVM, `tools/run-jvm-tests.sh`) — 01/11/2026
- Transferência 19/19 e adaptador FTP 13/13 (servidor falso em loopback). Anteriores continuam: XDVDFS 21, GOD 10, FTP 16, Conteúdo 15 — total 94.
- Teste de mutação: 23 regras quebradas de propósito (sobrescrita, conferência de tamanho, limpeza de parcial, cancelar/pausar, retomada, deslocamento, rename, reconexão, backoff, retentativa, hash, nomes inseguros, refresh do cache, `retryFailed`, 550→NOT_FOUND, rename do FTP/local, validação de caminhos...). Rodada 1: 16 de 22 detectadas; as não detectadas revelaram lacunas de teste e **dois defeitos reais**, corrigidos: (1) cache de listagem do FTP reutilizado entre trabalhos (decisão de "pular" com tamanho velho); (2) guarda do `rename` do FTP consultava o cache. Rodada final: todas detectadas. A checagem de raiz do `LocalEndpoint` é redundante com `validateRelative` (mutante equivalente), por isso a mutação foi feita em `validateRelative`.
- Também achado e corrigido: `retryFailed` recolocava itens de nome inseguro.

### Limites
- Servidor FTP falso reflete o meu entendimento do protocolo; **nada foi testado em console real** (nem o uso de `.x360part` + `RNFR/RNTO` nos servidores FTP de dashboards; desligável por `useTempFile(false)`).
- FTP → FTP não é suportado (UNSUPPORTED). SAF não retoma gravação. Sem FTPS/SFTP.
- Fila só vive com o processo: sem serviço em primeiro plano nem persistência; o parcial `.x360part` permite refazer o trabalho e retomar.
- Cada listagem do navegador abre uma conexão curta; consoles com limite de conexões não foram testados.
- Transferências ainda não gravam no Histórico (Room).

## Etapa 5 — Gerenciador de Conteúdo (módulo `:content`) — 01/11/2026

### O que foi feito
- Novo módulo JVM `:content` (Java puro, testável sem Android):
  - `StfsHeaderParser`: lê o cabeçalho STFS (CON/LIVE/PIRS) nos offsets confirmados no `con_header.rs` do iso2god-rs (tipo 0x344, mídia 0x354, versão 0x358, versão base 0x35C, Title ID 0x360, nomes UTF-16 em 0x411/0x1691). Lê só os primeiros 0xB000 bytes. Confere o SHA-1 do cabeçalho (0x344 até o fim do cabeçalho arredondado; regra do finalize do iso2god-rs/free60). Não verifica a assinatura RSA.
  - `ContentScanner`: varre Content/0000000000000000/{TitleID}/{Tipo}/arquivo; aceita escolher a pasta pai, Content, 0000000000000000 ou a que contém os Title IDs; casa pastas `.data` (partes do GOD) com o arquivo de cabeçalho; marca duplicados, `.data` órfã, arquivos fora do padrão, truncados e não-pacotes; progresso e cancelamento.
  - `ContentIndex`/`GameEntry`: agrupa pelo Title ID do **cabeçalho** (a pasta só é conferida); nome do jogo: manual > nome no pacote > lista embutida (4 905 títulos do iso2god-rs, sempre rotulada) > desconhecido (mostra o Title ID). Busca por nome/Title ID.
  - `ContentCopier`/`ImportPlanner`: cópia sem alterar bytes, sem sobrescrever, com releitura SHA-256 e limpeza só do arquivo criado; destino TITLEID/TIPO/arquivo só quando o cabeçalho é válido e consistente; caso contrário pede confirmação (e GOD é marcado como não suportado).
  - `ContentCodec`: cache da varredura em texto.
- App Android (escrito, **não compilado**): `SafContent.kt` (árvore e destino SAF, conferindo se o provedor manteve o nome), `ContentDatabase` (banco separado do histórico: um item por linha), `ContentViewModel`, `ContentScreens` (lista de jogos com cartões, busca, filtros, detalhe com abas Jogos/DLCs/Atualizações/Marketplace, seleção múltipla, exportação, importação com revisão, nome manual), entrada pela aba Arquivos.
- Fonte dos dados: iso2god-rs (MIT) enviado por você; aviso de licença em `content/NOTICE-iso2god-rs.txt`.

### Testes executados (JVM, `tools/run-jvm-tests.sh`) — 01/11/2026
- Conteúdo 15/15 (cabeçalhos de pacotes montados sobre o modelo LIVE real do iso2god-rs; varredura com GOD+.data, DLCs, TU, Marketplace; raízes; divergência pasta×cabeçalho; SHA-1 do cabeçalho; truncado; duplicados; nomes; arquivo gigante lido só no início; cancelamento; cópia íntegra, sobrescrita recusada, nomes inseguros, corrupção e disco cheio; plano de importação; fluxo varrer→copiar→varrer; cache).
- Teste de mutação: 7 regras quebradas de propósito (agrupar pela pasta, hash sempre OK, cópia sem verificação, sem limpeza, TU como DLC, GOD aceito, duplicados) — todas detectadas.
- Anteriores continuam passando: XDVDFS 21, GOD 10, FTP 16.

### Limites
- Os pacotes de teste são sintéticos (cabeçalho real do modelo + campos gravados por mim); nenhum pacote real de console foi lido. A regra do hash e a leitura do nome vêm do código do iso2god-rs, não de um pacote de console.
- Não há leitura de FATX/USB aqui: o conteúdo precisa estar numa pasta que o Android consiga abrir (cópia do HD, pendrive reconhecido).
- Exportar/importar jogos GOD (cabeçalho + `.data`) não é suportado; importação com destino indeterminado é bloqueada (não há escolha manual de destino ainda).
- Lista embutida: procedência original dos nomes não verificada.
- Interface escrita, não compilada nem testada em aparelho.

## Etapas 3 e 4 (parcial) — GOD (camada de dados) e cliente FTP (núcleo) — 29/10/2026

### Auditoria (estado ao iniciar)
- Existia: UI de 5 abas, histórico (Room), extração ISO→pasta XEX (núcleo testado + integração Android não compilada), parser de superbloco FATX, cliente FTP escrito mas **sem nenhum teste**.
- Não existia: qualquer conversão GOD, tela/perfis de FTP, fila de transferências, acesso USB/FATX além da interface `BlockDevice`, explorador do armazenamento do celular.
- "Rede RTP": o termo não aparece no código nem na documentação do projeto. A especificação do projeto trata de **FTP**. RTP (Real-time Transport Protocol) é de streaming de áudio/vídeo e não se aplica. Mantido FTP.

### GOD — camada de dados (`conversion/.../god`)
- `GodWriter`: gera `Data0000…` no layout documentado pelo iso2god-rs (lista mestra 0x1000 + [lista do subtrecho 0x1000 + 204 blocos de 0x1000], 203 subtrechos por parte, SHA-1), com encadeamento das listas mestras entre partes e hash raiz. Leitura em blocos de ~0,8 MiB; progresso real; cancelamento; remoção das partes em falha.
- `GodVerifier`: releitura independente do escritor (tamanhos, hashes de bloco, listas, encadeamento, raiz, conteúdo contra a origem).
- `GodConverter`: ISO XDVDFS → partes, com opção de redução (padrão desligado) e avisos.
- **Não implementado (bloqueio):** cabeçalho CON. O iso2god-rs monta o cabeçalho a partir de um modelo binário (`empty_live.bin`) que não consegui obter neste ambiente (rede restrita; o site consolemods bloqueou a leitura). Faltam também: leitura do `default.xex` (title id/media id), nome do jogo e a estrutura de pastas `{titleId}/{tipo}/{mediaId}.data`. **O resultado atual NÃO é um pacote GOD utilizável pelo console** e a UI não oferece o botão.
- Fonte do formato: páginas do DeepWiki sobre o iso2god-rs (documentação gerada a partir do código, MIT). Nenhum código foi copiado.
- Suposição não confirmada: último bloco parcial é preenchido com zeros.

### FTP — núcleo (`ftp/`)
- `FtpClient` (já existia) agora testado: login, erros categorizados (rede, tempo esgotado, protocolo, credenciais, recusa do servidor), listagem MLSD com fallback para LIST (Unix/DOS), linhas não entendidas reportadas, navegação, criar/renomear/apagar, envio e download com progresso e cancelamento, retomada via REST (e erro claro quando o servidor não suporta), verificação por SIZE (`SIZE_MATCHED` vs `UNVERIFIABLE`, sem chamar de "verificado" o que não foi), download truncado detectado, senha nunca no registro de comandos.
- Só modo passivo; sem FTPS/SFTP; sem fila de transferências nem reconexão automática (a retomada manual está testada).

### Testes executados na JVM (`tools/run-jvm-tests.sh`) — 29/10/2026
- XDVDFS 21/21, GOD 10/10, FTP 16/16.
- Teste de mutação: quebrei regras do código de propósito (encadeamento, preenchimento, rollback, verificação, senha no log, REST, tamanho) e os testes falharam em cada caso; duas lacunas encontradas (preenchimento de bloco e verificação de tamanho) viraram testes novos.
- Os testes de FTP usam um servidor falso que reflete meu entendimento do protocolo; os de GOD verificam o layout documentado, não um pacote real aceito por console.

### Limitações / pendências
- App Android (Kotlin) ainda sem confirmação de compilação; sem teste em aparelho.
- FTP: sem tela, perfis, armazenamento seguro de credenciais (Keystore), adaptador SAF para enviar/receber, teste em dashboard real.
- Integração conversor → FTP, USB/FATX, explorador do armazenamento do celular: não iniciados nesta etapa.

## Etapa 2 — Leitor XDVDFS (ISO → pasta do jogo) — 28/10/2026

### Novo módulo `:conversion` (Java puro, sem Android)
Pacote `app.x360pocket.conversion.xdvdfs`:
- `XdvdfsImage`: detecta o layout (XISO, XGD1, XGD2, XGD3), lê o descritor de volume e percorre as tabelas de diretório (árvore binária) com pilha explícita, validando limites de leitura, nomes, ciclos, duplicatas, profundidade (64), entradas (500 000) e tamanho de tabela (16 MiB).
- `XdvdfsExtractor`: extração em blocos de 1 MiB, progresso em bytes, cancelamento cooperativo, rollback do que foi criado em qualquer falha, SHA-256 de cada arquivo lido da imagem e releitura do destino para conferir tamanho e hash.
- `ExtractionSink` / `DirectorySink`: destino abstrato; recusa sobrescrita e caminhos fora da raiz.
- `RandomAccessSource` / `FileChannelSource`: leitura posicional (nunca a imagem inteira na RAM).
- Por que Java e não Kotlin: o ambiente de desenvolvimento atual tem JVM com o compilador Java embutido, mas não tem `kotlinc`. Em Java o módulo é compilado e testado de verdade aqui. Para o app Android, Java e Kotlin convivem normalmente.

### Integração Android (escrita, NÃO compilada)
- `storage/SafStorage.kt`: ISO por descritor de arquivo (seletor do Android) e destino via Storage Access Framework (confere se o provedor manteve o nome pedido).
- `ConverterViewModel` + `ConverterScreen`: seleção de ISO e pasta, análise, nome da pasta editável, progresso real por etapa, cancelar, resultado, histórico.
- Histórico: operações "em andamento" que ficarem órfãs viram "interrompidas" na próxima abertura.
- Gradle: módulo `:conversion`, dependência `androidx.documentfile`, workflow de compilação em nuvem (`.github/workflows/android.yml`, não executado).

### Testes executados (JVM, `tools/run-jvm-tests.sh`)
21 de 21 passaram em 28/10/2026: 4 layouts com estrutura e SHA-256 conferidos; leitura de arquivo real via `FileChannelSource` com deslocamento de 34 MB; progresso monotônico até o total; ISO sem `default.xex` (aviso); arquivo aleatório e vazio; imagem truncada; tamanho absurdo; falha de leitura e de gravação no meio (destino restaurado); cancelamento; espaço insuficiente; destino não vazio; 4 nomes maliciosos; ciclo; duplicatas; profundidade; corrupção detectada pela releitura.
Teste de mutação: removi rollback, verificação, checagem de limites, detecção de ciclo, validação de nomes e proteção de destino, um de cada vez; os testes correspondentes falharam em todos os casos.

### Limitações conhecidas
- Todas as imagens de teste são sintéticas, geradas pelo mesmo entendimento do formato que o leitor usa. Compatibilidade com ISOs reais não está provada (precisa de uma ISO homebrew/autorizada).
- Os deslocamentos de layout (XGD1/2/3) vêm de conhecimento da comunidade, não de uma especificação consultada nesta sessão.
- Espaço livre não é mensurável pelo seletor de pastas; falta de espaço é detectada na gravação (com limpeza).
- Sem serviço em primeiro plano: sair do app encerra a extração (com limpeza).
- Não exibe o nome do jogo (exigiria ler metadados do XEX).
- Encaminhar a pasta ao FTP: pendente (FTP não existe ainda).
- App Android: não compilado; sem teste em aparelho.

## Etapa 1 — Fundação — 28/10/2026
Tema, navegação de 5 abas, histórico (Room), parser de superbloco FATX/XTAF com testes JUnit (não executados), interface `BlockDevice`.
