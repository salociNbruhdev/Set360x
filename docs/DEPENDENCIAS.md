# Dependências e licenças

| Componente | Uso | Licença | Situação |
|---|---|---|---|
| Módulo `conversion` (este projeto) | Leitor XDVDFS | do projeto (a definir) | Código próprio, sem cópia de terceiros |
| AndroidX (Compose, Navigation, Lifecycle, Room, DocumentFile, Activity) | App | Apache-2.0 (conhecimento geral; não reverificado nesta sessão) | Em uso |
| Kotlin / kotlinx-coroutines | App | Apache-2.0 (idem) | Em uso |
| iso2god-rs | Planejado: ISO → GOD via JNI | MIT (verificado na página do repositório) | Não integrado |
| libaums | Planejado: camada de bloco USB | Apache-2.0 (verificado em resultados de busca) | Não integrado |
| XGDTool | Apenas referência | GPL-3.0 (verificado) | Não usado: copiar/ligar obrigaria o app a ser GPL |
| Velocity-Next | Referência FATX/STFS | ❓ não consultada | Pendente |

Nenhum código de XGDTool, iso2god-rs ou Velocity-Next foi copiado para este projeto.

## Fontes consultadas para o GOD (somente leitura, sem cópia de código)
- DeepWiki do iso2god-rs (páginas "Part File Generation", "Hash Lists and MHT", "CON Header", "Conversion Pipeline"): documentação gerada a partir do código do iso2god-rs (MIT). Usada para constantes e layout.
- **Pendente para o cabeçalho CON:** modelo `empty_live.bin` do iso2god-rs (MIT; exige manter o aviso de copyright ao incluir) e documentação do formato XEX.
- free60.org (STFS): consultada só nos resultados de busca.

## Dados do iso2god-rs incluídos (MIT)
- `content/src/main/resources/.../titles.tsv`: lista Title ID → nome (derivada de `src/game_list/titles.jsonl`).
- `content/src/test/resources/empty_live.bin`: modelo de cabeçalho LIVE, **somente para testes**.
- Aviso de copyright e licença: `content/NOTICE-iso2god-rs.txt`. Procedência original dos nomes: não verificada.
- `empty_live.bin` e `con_header.rs` também são a base para o cabeçalho CON do GOD (ainda não implementado).
