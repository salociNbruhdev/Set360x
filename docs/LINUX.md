# Set360x para Linux

## Instalar

No diretório que contém o pacote, execute `sudo apt install ./set360x_0.2.0_all.deb`. O APT resolve o Java 17 para a interface gráfica. Abra **Set360x** no menu de aplicativos ou execute `set360x`.

## Validar em hardware

Use uma pasta temporária para as saídas e uma mídia de teste. O app opera sobre arquivos e pastas que o Linux consegue montar.

| Tela | O que testar | Resultado esperado |
| --- | --- | --- |
| Conversor | Analisar uma ISO Xbox 360 e extrair para uma pasta vazia | O formato e a presença de `default.xex` aparecem no resumo. Os arquivos extraídos passam pela verificação SHA-256. |
| Conversor | Cancelar uma extração em andamento, depois iniciar uma nova | O app remove a saída parcial criada pela operação cancelada. A nova extração conclui. |
| Conversor | Converter uma ISO Xbox 360 válida para GOD | O app usa o Execution ID do `default.xex`, verifica as partes e cria `TITLEID/00007000/MEDIAID` e a pasta `MEDIAID.data`. Use uma cópia de teste da biblioteca do console para validar reconhecimento e abertura. |
| FTP | Conectar ao Xbox 360, abrir uma pasta de teste, enviar e baixar um arquivo e uma pasta | A listagem atualiza ao clicar em **Atualizar**. A fila exibe o resultado e o arquivo baixado mantém os mesmos bytes. |
| Arquivos e fila | Copiar uma pasta local com subpastas e usar um pendrive montado como destino | As cópias locais exibem o resultado da verificação por SHA-256 nos detalhes da fila. |
| Arquivos e fila | Pausar, retomar e cancelar uma transferência grande | Pausar preserva o arquivo parcial. Retomar continua a cópia. Cancelar tenta limpar o parcial. A compatibilidade FTP depende do dashboard. |
| Conteúdo | Varrer uma pasta `Content/0000000000000000`, buscar um Title ID e filtrar DLCs | Os itens são agrupados pelo Title ID e o app mostra o estado de cada pacote. |
| Conteúdo | Exportar e importar um DLC e um pacote GOD | O app confere SHA-256 após a cópia e preserva arquivos existentes. Para GOD, selecione o cabeçalho com a pasta `.data` ao lado. |
| Arquivos e fila | Pausar uma cópia, fechar o app e reabrir | A transferência aparece pausada. **Retomar** reaproveita o parcial quando possível. Em FTP, informe a senha novamente. |
| FATX | Conectar um HD de Xbox 360 ou selecionar uma imagem de teste | Informe o caminho do dispositivo, detecte e abra o volume e exporte um arquivo ou pasta. Compare com uma cópia conhecida. |
| Histórico | Fechar o app e abrir de novo | O histórico recente permanece e os perfis FTP podem ser reutilizados após digitar a senha. |

O GOD segue o layout LIVE/SVOD do [iso2god-rs](https://github.com/iliazeus/iso2god-rs/blob/master/src/god/con_header.rs). A validação automatizada usa uma ISO sintética. O reconhecimento e a execução dependem da validação no Xbox 360.

O FTP usa modo passivo e envia credenciais em texto claro na rede local. A fila recupera trabalhos pendentes e com falhas como pausados. Trabalhos ativos precisam ser pausados antes de fechar. A senha fica em memória. A retomada FTP depende dos comandos aceitos pelo dashboard.

FATX abre dispositivos com permissão de leitura e imagens de partição. Detecta a partição de dados do HDD retail, a de compatibilidade do Xbox e a de unidade de memória nos offsets descritos pelo [Free60](https://github.com/gligli/Free60-Wiki/blob/MoreFixes/FATX.md#partition-locations). A exportação grava na pasta local escolhida. Use uma imagem de teste antes de experimentar com um disco real. Contêineres USB fragmentados em arquivos `DataXXXX` ficam fora desse fluxo.

## Compilar no Linux

Com JDK 17 ou posterior e `dpkg-deb`, execute na raiz do projeto:

```sh
bash tools/run-jvm-tests.sh
bash tools/build-deb.sh
```

O pacote sai em `dist/set360x_0.2.0_all.deb`. A interface desktop está em `desktop/` e usa os módulos JVM `conversion`, `content`, `ftp` e `transfer`.

Com uma sessão gráfica disponível, execute `bash tools/test-desktop.sh` para validar a interface a partir do pacote extraído. Também funciona com `xvfb-run -a bash tools/test-desktop.sh`. O teste usa arquivos sintéticos e um servidor FTP simulado em loopback.
