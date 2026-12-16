# Plano de migracao do BedWars1058 para Minecraft/Paper 26.3

## Objetivo e limites

Levar o fork local do BedWars1058 a iniciar e executar partidas em Paper para
Minecraft 26.3, preservando as customizacoes Rocha apenas depois de o core
funcionar. O artefato dedicado compila e inicia em Purpur 26.3 com BedWars
habilitado. Os mapas agora importam para a estrutura de dimensoes e as arenas
recusam mundos vazios; entrada de jogador e partida completa seguem pendentes.

O alvo confirmado e Paper 26.3, atualmente publicado no canal estavel (a pagina
de downloads consultada mostra build #277). A documentacao do Paper indica
Java 25 para Minecraft 26.1 ou superior. Fixar no build os artefatos realmente
usados; nao depender de versoes dinamicas em builds reproduziveis. [Paper 26.3](https://papermc.io/news/26-3/), [downloads](https://papermc.io/downloads/paper), [requisito Java](https://docs.papermc.io/paper/getting-started/).

## Estado real do fork

- Checkout local em `BedWarsAndMinigames`, HEAD base `ef1d19c4d5d4e8d01b135b645cb5d58f183b341d` (`upstream/master`); POM raiz e `bedwars-plugin` agora declaram `26.3-SNAPSHOT`.
- O build e Maven multi-modulo. O POM raiz configura compilacao `source/target 11`, enquanto workflows GitHub usam JDK 21. Paper 26.3 requer Java 25 para executar; alinhar toolchain, compilador e CI em Java 25 e uma tarefa inicial, sem assumir que basta trocar a dependencia.
- Existem adaptadores legados versionados de `1_8_R3` ate `v1_20_R4`, alem do novo adapter Paper `v26_3` compilado separadamente pelo Gradle. O carregador identifica `Server#getMinecraftVersion()` e instancia `Paper263VersionSupport` em 26.3; as versoes antigas continuam usando o identificador CraftBukkit versionado.
- O codigo comum depende extensamente da interface `VersionSupport` (66 metodos abstratos). O adapter 26.3 usa Paper/Bukkit para operacoes comuns e NMS Mojang-mapped para mudar resistencia de explosao. O SidebarLib legado nao reconhece pacotes sem versao; o fork injeta um provider de scoreboard Bukkit especifico para 26.3.
- Tambem ha dependencia Bukkit/Spigot no plugin e dependencias externas opcionais (Citizens, PlaceholderAPI, Vault, Party APIs e adaptadores Slime/ASWM). Compatibilidade do core, dos hooks opcionais e dos adaptadores de reset sao entregas/testes separados.
- README ja documenta o build Paper 26.3 e Java 25; revisar ainda as recomendacoes antigas de reset e hooks opcionais antes do release final.
- O repositorio nao tem fontes `src/test` identificadas. CI atual faz build/deploy Maven e usa JDK 21, nao uma matriz de compatibilidade nem testes de servidor.
- Runtime smoke test do artefato deste checkout em 2026-12-13: Purpur `26.3-2662`, Java 25, `-Xms256M -Xmx768M -XX:ActiveProcessorCount=2`, `--nojline --noconsole`. BedWars detectou 26.3, ativou o plugin, o provider Paper do sidebar inicializou e nao houve erro de resistencia TNT. O teste confirmou boot e enable; nao configurou lobby/arena, nao conectou jogador e nao executou partida.
- Correcao de armazenamento: o BedWars agora resolve mundos carregados e descarregados pelo diretorio de dimensoes Paper 26.1+ (`world/dimensions/<namespace>/<chave>`), preserva `level.dat` de backups legados para o importador do Paper, restaura snapshots ja migrados diretamente na dimensao e exclui dados de jogador/sessao dos snapshots. A deteccao da arena valida a existencia de `.mca` antes de habilita-la, evitando marcar como disponivel um mundo vazio. A lista de mapas de setup passa a ler dimensoes que contem regioes.
- Teste com os dados reais em copia isolada: copiados os mundos e `plugins/BedWars1058` de `Minigames/bedwars`, sem `playerdata`, `players`, `advancements`, `stats` ou `session.lock`. O primeiro boot revelou conflito entre `world/data/raids.dat` e `world/dimensions/minecraft/overworld/data/minecraft/raids.dat`; o arquivo de destino foi preservado como `.pre-migration` somente na copia descartavel, permitindo ao Paper mover o arquivo antigo. Nenhum mundo original foi alterado. Boot Purpur `26.3-2662`, Java 25, `-Xms256M -Xmx768M -XX:ActiveProcessorCount=2`: `nc_bedwars_solo_duos_4` importada com 21 regioes, `speedway` com 4 e `lobby` com 26 em `world/dimensions/minecraft/<nome>/region`; nao restam pastas desses mapas na raiz da copia. BedWars habilitou as duas arenas e o lobby sem erro nos logs do processo. Servidor em `127.0.0.1:25575`; log filtrado em `Server Minigame/.compat-bedwars-26.3/logs/bedwars-only.log`. A entrada de jogador/GUI/partida ainda precisa de confirmacao manual.
- Reinicializacao repetida da copia descartavel apos o build atual: o plugin foi habilitado, `nc_bedwars_solo_duos_4` e `speedway` concluiram o carregamento e o servidor anunciou modo MULTIARENA, sem erros do BedWars. O probe runtime isolado passou para pocao de invisibilidade customizada/base, falso positivo de agua, leitura/escrita de tags de pocoes, classificacao de experience bottle, splash/lingering potions e wind charge como projeteis, dano de espadas/machados, metadata da cabeca (nome, lore, encantamento e PDC proprio), dado PDC do BedWars, conversao de vidro tingido/vidro colorido, valores configurados de resistencia TNT para end stone/vidros/paineis e direcionamento de silverfish/golem para mobs da equipe adversaria, sem alvo da propria equipe. Tambem alterou um bloco somente na copia descartavel, invocou o restart normal da arena e confirmou a restauracao do snapshot ZIP e o reload de `nc_bedwars_solo_duos_4`. A verificacao de resistencia le os valores dos blocos, nao simula explosao. O probe esta em `paper-26.3/src/test` e pode ser empacotado com `adapterProbeJar`. A visibilidade de respawn foi portada para APIs Paper/Bukkit com escopo de arena, espectadores e armadura invisivel, mas ainda exige teste com dois jogadores. Reset apos partida real, consumo em jogo, explosoes reais e renderizacao da GUI ainda requerem validacao funcional.
- `plugin.yml` agora declara `api-version: '26.3'`. O artefato e direcionado a servidores Paper API 26.3+; isso nao e validacao para Spigot ou versoes mais antigas.
- Dependencias e baseline Maven: removido de `bedwars-api/pom.xml` o repositorio FuseSource indisponivel e a dependencia obsoleta `google-collect:1.0`; a API do Spigot ja traz Guava. Atualizados os artefatos SidebarLib para `24.2`, removidas duas declaracoes duplicadas de `sidebar-v1_20_R4`, e fixado `bungeecord-chat` em `1.21-R0.4` do Maven Central. Como o repositorio oficial nao publica mais os modulos SidebarLib pedidos, `scripts/bootstrap-sidebarlib.sh` clona o tag upstream 24.2 pelo commit `78805df8e9d49db3679e05d9e77a8bb57644ff14`, ajusta o versionamento interno do POM e PlaceholderAPI 2.11.3 para 2.11.6, e instala os modulos no Maven local. Bootstrap verificado com `BUILD SUCCESS`.
- Build de referencia legado foi produzido em 25.2 antes da mudanca de versao. Agora `scripts/build-paper-26.3.sh` monta o plugin `26.3-SNAPSHOT`: Maven compila/shade o core, Gradle/paperweight compila o adapter com bundle fixo `26.3.build.277-stable` e Java 25, e `zip` insere classes Java 25 depois do shade (Shade 3.5 nao entende classfile major 69). O bootstrap SidebarLib requer rede; demais builds locais ja passaram.
- Primeiro adapter funcional cobre os 66 metodos de `VersionSupport`, incluindo NBT substituido por PersistentDataContainer, API de scoreboard Bukkit e ajuste NMS de blast resistance. O smoke test comprovou enable, nao a semantica de todos os metodos dentro de partida.

## Arquitetura aplicada e contexto upstream

Paper 26.3 removeu o pacote CraftBukkit versionado e usa mappings Mojang.
O fork preserva o core Maven e compila um adapter Paperweight isolado contra
o dev bundle fixo. Operacoes comuns usam Bukkit/Paper; o NMS fica limitado ao
que a API nao fornece, como resistencia de explosoes. O SidebarLib legado
recebe um provider Bukkit para 26.3 por injecao no carregador existente.

O PR upstream #1075 introduz `server_platform` e suporte Paper/Spigot 1.21 R1-R4,
mas e um PR draft, grande e com checks reportados como falhos no momento da
avaliacao. Serve para estudar separacao de plataforma, nao como base pronta nem
como suporte a 26.3. PR #1105 foi fechado sem merge; #1134 aborda uma versao
anterior. Revisar qualquer codigo reaproveitado contra o HEAD local e o alvo
26.3.

**Decisao de suporte:** a primeira entrega e Paper 26.3+ somente. `plugin.yml`
declara API 26.3; as classes antigas permanecem empacotadas para reduzir a
reestruturacao do core, mas esse artefato nao anuncia compatibilidade com
Spigot nem com servidores abaixo de 26.3.

## Plano de trabalho

| Fase | Trabalho verificavel | Saida/criterio de aceite |
|---|---|---|
| 0. Baseline | Registrar commit-base, Paper build fixo, JDK 25, dependencias e comandos reproduziveis. | Concluida para o core e o adapter: build gera JAR alvo 26.3; bootstrap SidebarLib requer rede. |
| 1. Prova de compatibilidade | Validar API/dev bundle, deteccao sem pacote versionado, acesso NMS e plugin loading. | Concluida para boot em Purpur 26.3; a matriz Paper/Purpur e APIs opcionais continua aberta. |
| 2. Build e runtime | Empacotar core Maven e adapter Paperweight como artefato unico; Java 25 no adapter e runtime. | Build integrado concluido localmente; CI dedicado usa Java 25, instala SidebarLib fixada, compila o probe de regressao, verifica o JAR e armazena o artefato sem publicar em repositorios externos. |
| 3. Plataforma/core | Implementar `VersionSupport`, scoreboard moderno, inicializacao, itens, entidades, comandos e NMS. | Adapter compila, habilita e carrega ambas as arenas; probe runtime valida tags/dano e classificacao de projeteis, pocoes, metadata de cabeca, valores de blast resistance e selecao de alvos dos mobs utilitarios. Visibilidade de respawn portada, ainda requer teste com jogadores. Validar em partida consumo de pocoes, GUI, explosoes reais, reset e eventos. |
| 4. Integracoes e reset | Testar reset interno por ZIP e hooks opcionais um a um em Paper 26.3. | Importacao de snapshots legados, armazenamento em dimensoes e um ciclo isolado de restart/restauracao por ZIP validados; reset apos partida real, repeticoes adicionais e hooks opcionais ainda pendentes. |
| 5. Customizacoes Rocha | Comparar o patch de engenharia reversa e os projetos `bedwars_extras` com o core migrado; portar por conjuntos independentes, preservando autoria/licencas e removendo duplicacoes. | Cada customizacao tem diff rastreavel e verificacao propria; nada e reaplicado como JAR opaco. |
| 6. Validacao funcional | Roteiro manual em servidor: load/disable, setup/cancel/save, lobby/join, partida, destruicao da cama, morte/respawn, fim, reconexao, estatisticas, GUI e reset. | Boot, importacao de tres mundos e carregamento das duas arenas reais concluidos em copia isolada; pendentes conexao de jogador, GUI, partida completa, destruicao da cama, morte/respawn (incluindo visibilidade), fim, reconexao e reset. |
| 7. Release/docs | Revisar lista final de versoes, instrucoes, avisos GPL e CI; produzir artefato identificado. | README, build e CI de verificacao atualizados; release e revisao das licencas das customizacoes seguem pendentes. |

## Riscos e estimativa

O risco imediato agora e a semantica de partida, ainda nao validada. O conflito
de `raids.dat` foi resolvido apenas na copia descartavel e o boot com dados
reais passou. Testar itens, dano de armas, mobs utilitarios, retorno de jogador,
reset de mundos e hooks opcionais com arenas copiadas. O Java 25 e requisito
do servidor e do adapter Gradle; o core Maven continua compilado para Java 11.
Logs anteriores tambem registraram `HorriblePlayerLoginEventHack`: listeners
legados de `PlayerLoginEvent` tornam indisponiveis as APIs de reconfiguracao do
Paper. Isso nao indica falha de enable; a migracao do controle de entrada deve
ser avaliada separadamente, sem mover verificacoes que dependem do jogador para
o evento async de pre-login sem revisar o fluxo Bungee/VIP/rejoin. A API Paper
26.3 inspecionada oferece `PlayerPreLoginEvent`/`AsyncPlayerPreLoginEvent` com
nome, UUID e endereco, mas nao um objeto `Player`; os handlers Bungee atuais
consultam permissoes e podem expulsar um jogador online para abrir vaga VIP.
Portanto nao e uma troca mecanica de evento: seria preciso redesenhar/cachear
essas decisoes e validar Bungee, VIP, lotacao e rejoin antes de remover o aviso.

Estimativa inicial, condicionada a prova da fase 1 e a revisao do patch local:

- Core Paper 26.3, sem customizacoes: **3-6 semanas**.
- Portar e validar as customizacoes Rocha/Aura e hooks necessarios: **mais 2-4
  semanas**.
- Se for necessario redesenhar a camada NMS/plataforma ou manter varias
  versoes/Spigot: reestimar depois do prototipo; pode ultrapassar esses prazos.

O pacote completo, portanto, e um projeto de varias semanas. Nao e responsavel
prometer uma atualizacao rapida antes de concluir a prova de compatibilidade.

## Criterios de continuidade e seguranca dos dados

1. Baseline registrado; `scripts/build-paper-26.3.sh` gera o JAR integrado. O bootstrap SidebarLib modifica apenas clone temporario e repositorio Maven local. O workflow `paper-26.3.yml` executa o mesmo build com Java 25 e nao publica nos repositorios do upstream.
2. Decidido Paper 26.3+; `plugin.yml` agora limita o alvo de runtime.
3. O smoke test e a reinicializacao confirmam enable e carregamento das arenas reais `nc_bedwars_solo_duos_4` e `speedway`; a validacao de partida completa continua pendente. O log filtrado do plugin fica em `logs/bedwars-only.log` dentro do servidor isolado.
4. Testar apenas em servidor descartavel e copias de mapas/configuracoes. Paper
   alerta que mundos atualizados para 26.3 nao podem voltar a versoes anteriores;
   manter backups integrais e nao abrir os mapas originais no servidor de teste.
5. Nao substituir o servidor de producao nem distribuir o JAR ate completar os
   criterios da fase 6 e revisar os requisitos GPL-3.0. O CI armazena somente o
   artefato de verificacao; nao publica release nem envia artefatos externos.

## Referencias tecnicas consultadas

- [Minecraft Java 26.3](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-3)
- [Anuncio Paper 26.3](https://papermc.io/news/26-3/)
- [Builds Paper](https://papermc.io/downloads/paper)
- [Requisitos Java do Paper](https://docs.papermc.io/paper/getting-started/)
- [Paper API 26.3 Javadocs](https://jd.papermc.io/paper/26.3/)
- [Upstream PR #1075](https://github.com/andrei1058/BedWars1058/pull/1075)
- [Upstream PR #1105](https://github.com/andrei1058/BedWars1058/pull/1105)
- [Upstream PR #1134](https://github.com/andrei1058/BedWars1058/pull/1134)

## Licenca

O upstream declara GPL-3.0. Antes de distribuir artefatos combinados com
RochaMinigames e/ou Aura, revisar compatibilidade das licencas, avisos e
disponibilizacao do codigo-fonte correspondentes.
