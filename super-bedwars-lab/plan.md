# Plano — Super BedWars

- **Estado:** os bloqueios identificados para o aldeão de melhorias, cliques dos diálogos e visibilidade entre perfis foram corrigidos. O servidor local `127.0.0.1:25575` foi reiniciado com o JAR construído por `scripts/build-paper-26.3.sh`; BedWars habilitou, registrou a bridge e os 43 diálogos, e configurou o lobby `lobby2`. Nesta revisão, as três telas foram configuradas para atualizar sem fechar; a loja recebeu seleção real de produtos, ícones vanilla e paginação horizontal. Falta testar as interações no cliente. Ilhas Nevadas segue provisionada para Solo, Duplas e Trios.
- **Estado atual do seletor/FFA:** o fluxo de chest GUI Minigames → BedWars/FFA foi implementado no módulo embutido. BedWars abre Solo/Duplas/Trios ou mapas em placas com fila/jogando; FFA abre modos e mapas. Arenas BedWars e mundo FFA usam carregamento sob demanda e descarregamento ocioso configurável (20 s por padrão). A recuperação FFA persiste snapshots para restaurar o estado após desconexão abrupta. `./scripts/build-paper-26.3.sh` passou e o JAR inclui o recurso de configuração e as classes do módulo. A validação visual no cliente/servidor está pendente. Não instalar nem reiniciar sem pedido.
- **Diretriz posterior:** manter Dialog Engine desativado por padrão e usar as
  GUIs normais de inventário/chest. As validações de diálogos descritas abaixo
  são históricas; não ativar nem gerar novos exports/resource packs sem novo
  pedido.
- **Objetivo:** experimentar uma evolução de BedWars com identidade própria,
  sem comprometer as arenas nem o fluxo estável do servidor.
- **Base existente:** o README deste fork indica Paper 26.3 e Java 25 para o
  artefato dedicado. Confirme a versão usada no servidor de teste antes de
  escolher versões de dependências.

## Direção técnica a validar

### Dialog Engine

O código de integração existe, mas a decisão atual é mantê-lo desativado por
padrão; os menus normais do BedWars permanecem como fluxo ativo. Os detalhes
abaixo registram a arquitetura já construída para eventual retomada, não uma
autorização para reativá-la nesta fase.

Usar os diálogos nativos do Minecraft para protótipos de menus interativos
(por exemplo, uma tela de preparação ou de melhorias). A interface não deve
ser responsável pelas regras da partida: cliques precisam acionar operações
validadas pelo plugin Java e respeitar estado, permissões e fase da arena.

O Dialog Engine recebe diálogos YAML ou o pacote exportado pelo Studio. Este
plano é mantido em Markdown; os JSONs do laboratório continuam como protótipos
visuais, não como recursos runtime. O plugin BedWars registra placeholders,
listas, containers read-only e ações namespaced na API pública do Dialog Engine,
e instala os arquivos Studio empacotados em `drawn/bedwarsandminigames/`.
A abertura da tela visual depende de os três exports estarem presentes; até lá,
`/rmg`, a loja e as melhorias mantêm seus menus BedWars de fallback.

### ResourcePack AI Studio

Usar o Studio para explorar a identidade visual e, se fizer sentido, criar
ícones, itens/modelos ou elementos visuais para os diálogos. A documentação
descreve o fluxo de gerar/editar, testar e exportar o pack. O Studio oferece
exportação específica para Dialog Engine; o fluxo **Test in game** descrito
para diálogos usa RP Engine, então não presumir que ele envia alterações ao
Dialog Engine. Validar o fluxo de exportação e instalação em servidor
descartável.

Um resource pack altera a apresentação, não implementa mecânicas. A lógica da
partida continua no plugin.

## Fases

1. **Definir o diferencial**
   - Registrar o problema que a novidade resolve e para quem.
   - Comparar ideias com o BedWars atual e escolher uma hipótese testável.
   - Não tratar ideias de interface como diferencial de gameplay por si só.
2. **Verificar compatibilidade**
   - Conferir versões de Paper, Java, cliente Minecraft e Dialog Engine.
   - Decidir se o Dialog Engine será dependência instalada à parte ou se a
     integração seguirá outro empacotamento; não assumir compatibilidade pelo
     nome do plugin.
3. **Prototipar uma interação**
   - Desenhar uma tela pequena no editor do Dialog Engine/Studio.
   - Exportar para Dialog Engine, instalar no servidor descartável e validar
     `/de reload`, abertura, botões, permissões e carregamento do pack.
4. **Ligar ao jogo**
   - Implementado no BedWars: abrir Jogar, melhorias e loja; conectar listas,
     contagens, recursos, custos, compra e entrada em arena.
   - Validar no cliente/servidor os exports Studio e impedir ações fora da fase
     permitida (as compras e entrada são revalidadas no Java).
5. **Avaliar**
   - Registrar resultado, evidências, problemas, custo/tempo e decisão
     (continuar, ajustar ou descartar) em um registro de experimento.
   - Só depois ampliar o protótipo para uma partida completa.

## Critérios para avançar do protótipo

- Build do fork compatível; inicialização e smoke test com os exports ainda
  precisam ser feitos em servidor descartável.
- Diálogo abre e fecha sem bloquear ou duplicar ações da partida.
- Ação de botão é validada pelo plugin e não pode ser repetida para obter
  benefício indevido.
- Pack e interface carregam para o cliente alvo sem substituir recursos
  incompatíveis do servidor.
- O diferencial é compreensível e pode ser testado por jogadores; métricas e
  critérios concretos devem ser definidos após escolher a hipótese.

## Referências consultadas

- [ResourcePack AI — documentação](https://resourcepack.ai/docs)
- [ResourcePack AI — documentação completa](https://resourcepack.ai/docs/llms-full.txt)
- [Dialogs no Studio e exportação](https://resourcepack.ai/docs/dialogs)
- [RP Engine — teste em servidor próprio](https://resourcepack.ai/docs/testing/plugin)
- [Dialog Engine — código e README](https://github.com/resourcepack-ai/dialog-engine)

Consulta inicial: 2026-12-13. Revalidar requisitos e versões antes de instalar
ou publicar dependências.

## Arquitetura solicitada — rascunho para decisão

### Componentes e responsabilidades

| Camada | Responsabilidade pretendida |
| --- | --- |
| Plugin AuraEssentials | Núcleo do servidor, APIs de extensão, políticas de mundo, isolamento de dados e backup geral. |
| Extensão AuraDialogEngine | Adaptador público para outras extensões abrirem, atualizarem e fecharem diálogos sem conhecer detalhes internos do Dialog Engine. |
| Componente lógico BedwarsAndMinigames | Nome funcional do jogo/integrador; não implica, por si só, um JAR Aura separado. |
| Plugin BedWarsAndMinigames (um único JAR) | BedWars continua como plugin host, preservando o gameplay existente; seu artefato inclui o módulo Rocha. |
| Módulo interno RochaMinigames | Área isolada no projeto BedWars para navegação BedWars pela API pública e os modos FFA Rocha. |

O repositório foi renomeado para `MinecraftJava/BedWarsAndMinigames`. O plugin
continua registrado no Bukkit como `BedWars1058` para preservar sua identidade
e pasta de dados existentes. O artefato do build agora se chama
`BedWarsAndMinigames.jar`; a versão Maven interna continua separada do nome do arquivo.

O módulo interno registra `/rmg` e integra o seletor hierárquico e o runtime
FFA com a API BedWars. `/bw gui` encaminha ao seletor Minigames; a entrada em
arena descarregada usa a fila de carregamento do BedWars e `IArena.addPlayer`.
O plugin Rocha antigo não é mais necessário como runtime.
Quando AuraEssentials está presente, BedWars registra e encerra o módulo como
extensão formal `rocha-minigames`; sem Aura, o menu funciona como componente
interno para permitir testes isolados. A bridge fica no ciclo de vida do Aura,
sem JAR Rocha separado.

### Validação atual

- `./scripts/build-paper-26.3.sh` compilou e produziu
  `bedwars-plugin/target/BedWarsAndMinigames.jar`, incluindo o módulo Rocha e
  mantendo `BedWars1058` como identidade Bukkit. `compileTestJava` também
  passou para o probe Paper 26.3.
- `mvn -DskipTests package` no AuraEssentials passou. O registro de caminhos
  usa apenas propriedades genéricas do marcador (`pluginDataFolderName`,
  `extensionId` e `extensionDataFolderName`), sem IDs ou nomes do jogo no
  código do Aura.
- Esta revisão também compilou os dois projetos: o spawn de primeiro login
  agora usa o evento Paper de spawn novo, os visuais Aura são suspensos em
  perfis e o lobby tem regras configuráveis para mobs e ciclo de dia. O smoke
  test do servidor atualizado ainda está em andamento.
- Smoke test em `Server Minigame`, iniciado no diretório padrão com
  `purpur-26.3.jar`: Aura carregou o plugin embutido, registrou
  `rocha-minigames`, e BedWars concluiu o carregamento das arenas
  `snow_islands` e `speedway`. O restaurador extrai snapshots
  diretamente para as pastas de dimensão e ignora metadados exclusivos do
  layout legado. Na execução final não houve importação/migração de pastas
  legadas, erro fatal nem recriação de `plugins/BedWars1058`; as dimensões
  permaneceram no caminho nativo após o desligamento limpo.
- Atualização do perfil: o módulo Rocha agora acompanha `ArenaEnableEvent` e
  `ArenaDisableEvent`, incluindo arenas habilitadas depois do registro inicial
  e removendo as desabilitadas. `./scripts/build-paper-26.3.sh` compilou com
  sucesso. O servidor de teste foi mantido ativo com o JAR anterior para não
  interromper a sessão em andamento. O log antigo mostra somente `[lobby2]` no
  registro inicial; instalar o JAR compilado, reiniciar e confirmar os mundos
  das arenas no log ainda estão pendentes.
- Os dados reais ficam separados em
  `plugins/AuraEssentials/Extencoes/data/BedWarsAndMinigames/BedWars1058`
  e
  `plugins/AuraEssentials/Extencoes/data/BedWarsAndMinigames/RochaMinigames`.
  O marcador genérico do JAR informa ao Aura os diretórios do plugin e da
  extensão; o Aura não contém IDs, nomes ou regras específicas do jogo. O
  caminho `plugins/BedWars1058` e a árvore temporária `data/.../worlds` estão
  ausentes. O diretório legado `data/rocha-minigames` é migrado a partir das
  propriedades do marcador. A interface `/rmg` ainda precisa de validação
  visual com um jogador conectado.

O AuraEssentials deve tratar os mundos registrados por BedwarsAndMinigames como
um contexto próprio. Os listeners e sistemas gerais do Aura devem consultar
esse contexto e ignorar esses mundos, exceto os recursos explicitamente
permitidos. Isso não deve cancelar eventos Bukkit que o próprio jogo necessita.
Survival, Nether, End e mundos sem essa marcação continuam com o comportamento
normal do Aura.

### O que o código RochaMinigames existente faz e o escopo agora

- Implementa modos FFA configurados (atualmente Mace PvP, NoDebuff e Axe PvP),
  arenas por regiões/coordenadas num mundo `minigames`, kits, spawns, placar,
  mortes/kills de sessão e comandos administrativos de configuração.
- Inclui menu BedWars/mapas; entrar em um mapa executa comandos configurados do
  BedWars, em vez de integrar diretamente com sua API.
- Mantém snapshot de inventário em memória durante a sessão do minigame. A
  desconexão remove o estado ativo sem persistir esse snapshot para restauração.
- Usa inventários Java e formulários Bedrock via Floodgate/Cumulus; a versão
  atual declara Floodgate como dependência obrigatória. Não implementa
  integração com AuraDialogEngine.

**Escopo atual:** migrar os três modos FFA para o módulo Rocha embutido no
projeto BedWarsAndMinigames e substituir o seletor de arenas por um seletor de
Minigames. Não gerar resource pack, instalar o JAR nem reiniciar o servidor
sem solicitação.

### Comparação validada e plano de migração FFA

**Referência (`Minigames/bedwars_extras/rocha-minigames`):**

- `config.yml` declara Mace PvP (`mace_pvp` → `wild_01`), NoDebuff
  (`nodebuff` → `wild_02`) e Axe PvP (`axe_pvp` → `wild_03`). Também define
  `wild_04` e `wild_05`, mas nenhum modo os referencia atualmente. Todas as
  cinco arenas usam regiões no mundo `minigames`; cada modo tem uma arena fixa
  na configuração.
- O menu principal oferece os três modos, mas não permite escolher mapa. O
  contador “Aguardando” é sempre zero; “Jogando” é contado só em memória. Kits
  são guardados por modo em `kits.yml`; spawns aceitam até dez posições por
  modo, com busca de spawn segura como fallback.
- O fluxo inclui kit, teleporte, scoreboard e kills/mortes apenas da sessão.
  `/sair` restaura snapshot de inventário/armadura/offhand/XP e gamemode; ao
  desconectar, o snapshot é descartado, e não há persistência para recuperar
  esse estado após quit/crash/restart. Saúde, fome e efeitos também não fazem
  parte do snapshot.
- O combate atual verifica se atacante e vítima estão ativos em qualquer FFA,
  não se pertencem à mesma arena. Não há limite de jogadores por arena nem
  seletor FFA de mapas. As proteções de quebra/colocação cobrem apenas o modo
  administrativo de edição; o novo módulo deve negar alterações/interações
  comuns em arenas por padrão.

**Extensão atual (`bedwars-plugin`):**

- `RochaMinigamesModule` lista todos os mapas configurados, mostra fila,
  jogadores ativos e estado, e carrega arena BedWars sob demanda pela API.
- O fluxo atual é `/rmg` ou o item `bw gui`: Minigames → BedWars/FFA; BedWars
  abre Solo/Duplas/Trios ou mapas, e FFA abre modos e mapas. Os mapas usam
  placas de carvalho, paginação e contagens. Dialog Engine continua desativado
  por padrão; não foram gerados exports Studio/RP.

**Implementação e validação, em fases:**

1. **Concluído no fonte:** embutir o runtime FFA no mesmo JAR BedWars, isolando
   classes/serviços do core. Migrar os três modos; manter `wild_04/05` sem
   atribuí-los a modos até haver configuração confirmada. Não manter o plugin
   Rocha standalone ativo junto com o módulo.
2. **Concluído no fonte:** suportar arenas múltiplas por modo, com compatibilidade
   de leitura para o campo `arena` antigo. Cada sessão guarda `modeId` e
   `arenaId`; combate, contadores, respawn e saída verificam a mesma arena.
3. **Concluído no fonte:** criar seleção hierárquica e paginação para mapas;
   BedWars usa a API pública e FFA usa os estados do runtime. Os menus
   bloqueiam movimentação/drag e revalidam a entrada no clique.
4. **Concluído no fonte:** registrar o lobby, mapas BedWars e mundo FFA no
   perfil Aura. Persistir snapshots FFA para recuperar inventário após crash;
   preservar as barreiras de autenticação/Discord existentes.
5. **Concluído no fonte:** migrar `config.yml`/`kits.yml` do Rocha antigo sem
   sobrescrever a origem. Kills/mortes continuam sendo estatísticas de sessão.
6. **Pendente:** smoke tests dos três modos e cada mapa, kits/spawns, PvP somente dentro da
   mesma arena, void/death/respawn, bloqueio de construção, `/sair`, quit e
   reconexão, transição Survival ↔ BedWars ↔ FFA, e seletor com mais de uma
   página. O build Paper 26.3 e o teste visual continuam pendentes; não instalar
   nem reiniciar servidor até autorização.

**Permissões no perfil:** OP ignora a allowlist do perfil na execução e na
visibilidade/tab-completion, exceto os comandos globais `stop`, `restart` e
`reload`, que podem derrubar/recarregar o servidor. Barreiras de autenticação
e vínculo Discord continuam valendo; para não-OP, a allowlist atual permanece.
A alteração de comandos OP continua sem instalação no servidor.

### Limites encontrados nas integrações atuais

- BedWars1058 é hoje um plugin Bukkit com ciclo de vida `JavaPlugin`; Rocha será
  um módulo seu, não outro plugin/`JavaPlugin` nem outro JAR. O BedWars continua
  sendo o host do ciclo de vida e empacota ambos os códigos no seu único JAR.
- A extensão dinâmica do Aura normalmente carrega JARs que implementam
  `AuraExtension`. Uma API `registerEmbeddedExtension` foi adicionada ao
  `ExtensionManager` para registrar o ciclo de vida do módulo Rocha no mesmo
  JAR BedWarsAndMinigames, sem fechar o classloader do plugin host. A chamada
  do BedWars para essa bridge ainda usa reflexão e deverá ser endurecida ou
  substituída por um contrato API compartilhado antes de outras extensões
  dependerem dela.
- `AuraExtensionContext` agora oferece registro genérico de perfis de mundo,
  associado ao ciclo de vida da extensão. A extensão BedWars registra
  explicitamente `lobby2`, os mundos BedWars configurados e o mundo FFA
  configurado;
  os eventos públicos de habilitação/desabilitação mantêm esse conjunto
  sincronizado após o registro inicial. O mundo FFA também integra esse perfil.
  APIs de diálogos, exclusões de backup e perfis de inventário ainda precisam
  ser revisitadas.
- O perfil fornece allowlist de comandos; o Aura também ignora nesses mundos
  proteções de terreno/área, autopickup e bloqueios de portal/spawn. Isso é
  uma política inicial, não uma cobertura de todos os sistemas globais.
- A entrada pelo card Minigames guarda a posição anterior durante a sessão;
  selecionar Survival pelo menu retorna à posição exata. Essa posição ainda
  não é persistida como posição de retorno após reinício. O playerdata vanilla,
  por outro lado, mantém o último mundo em que o jogador saiu; se saiu em
  `lobby2`, deve voltar ao perfil nesse mundo ao reconectar.
- No primeiro login, se o evento de spawn identificar um jogador novo e o
  spawn calculado cair em um perfil, o Aura define o spawn antes de criar a
  sessão do jogador, usando o primeiro mundo carregado fora de perfis (neste
  teste, `world`). Jogadores retornando mantêm a dimensão salva pelo servidor;
  quem saiu em `lobby2` continua voltando ao perfil nesse mundo.
- Em mundos de perfil, o Aura não aplica seu sidebar, glyphs nem cores de cargo
  em nametag, chat ou tab. Ao sair do perfil, os visuais Aura são reaplicados;
  o scoreboard e as cores de equipe do BedWars continuam sob controle do jogo.
- O lobby BedWars tem opções próprias `lobby-settings.disable-mob-spawning`
  e `lobby-settings.disable-daylight-cycle`, habilitadas por padrão. O plugin
  aplica as regras ao carregar o mundo e bloqueia spawns não customizados nele;
  os bloqueios existentes de construção, quebra e clima permanecem.
- O backup atual percorre mundos carregados e pastas de mundos descarregados;
  em armazenamento moderno de dimensões, uma dimensão pode ficar aninhada
  dentro da pasta do mundo principal. A exclusão deve filtrar caminhos/entradas
  individuais, sem excluir acidentalmente o mundo pai e suas outras dimensões.
  o cache de mapas continua sujeito à política de backup existente e deve ser
  verificado separadamente.
- Aura já tem importação de mundo por ZIP com verificações SSRF, Zip Slip,
  Zip Bomb, redirects e limites de tamanho. O fluxo atual importa um mundo para
  o world container e não valida um SHA-256 esperado; deve ser avaliado antes
  de reutilizar para mapas hospedados, especialmente para o armazenamento
  moderno de dimensões. O instalador de extensões, por sua vez, valida SHA-256
  e descritor, mas só conhece atualmente DialogEngine e Relíquias como
  dependências gerenciadas.
- BedWars já possui snapshots de `PlayerGoods` durante partidas, incluindo
  inventário, armadura, ender chest, experiência, efeitos, modo de jogo e
  flight. Esse fluxo deve ser coordenado com o isolamento Survival ↔
  BedwarsAndMinigames para evitar snapshots duplicados ou restauração fora de
  ordem; o componente de jogo será hospedado pelo plugin BedWars.
- O seletor AuraDialogEngine usa o mundo de entrada do perfil
  `bedwarsandminigames` para o card “Minigames”; se o perfil não estiver
  registrado, o card fica indisponível. Não há fallback para o mundo FFA
  `minigames`. A escolha de Survival retorna à localização anterior salva
  durante a sessão. Ao reconectar, o playerdata vanilla preserva o último
  mundo salvo, inclusive `lobby2`.
- O listener de entrada do BedWars não deve mover nem limpar jogadores que
  entram em mundos normais. Ao entrar em `lobby2`, a integração pode ativar a
  sidebar do lobby, mas não apaga inventários nem concede itens que limpem o
  inventário.

### Preparação e nomes dos mundos

- O mundo principal permanece em `Server Minigame/world`; as dimensões
  `lobby2`, `minigames`, `snow_islands` e `speedway` ficam em
  `Server Minigame/world/dimensions/minecraft/`, que é o caminho nativo do
  Purpur/Paper. Não se usa `--world-container` apontado para os dados da
  extensão nem se mantém uma estrutura `worlds/world`.
- As cópias de hospedagem preservam `level.dat`, `paper-world.yml`, `region`,
  `entities`, `poi`, `data` e demais arquivos necessários às construções.
  Foram removidos somente `playerdata`, `stats`, `advancements`,
  `session.lock`, backups antigos de `level.dat`, o ZIP de backup do lobby,
  regiões fora das coordenadas configuradas e estados runtime regeneráveis
  (`raids`, `scoreboard`, sequências aleatórias, tickets e villages).
- A cópia que o script de teste inicia fica em
  `MinecraftJava/Minigames/Server Minigame/.compat-bedwars-26.3`; as pastas em
  `MinecraftJava/Minigames/bedwars` são a árvore-fonte dos mundos e configs.
- Há mundos chamados `world`, `airshow`, `minigames`, `lobby` e mapas BedWars.
  A configuração atual usa `lobby` para o lobby e `minigames` para as arenas
  Rocha; BedWars também referencia os mapas por seus nomes próprios.
- A cópia de teste guarda dados de jogadores em `world/players`; a árvore-fonte
  contém `playerdata`, `stats` e `advancements` em alguns mundos. Para o teste
  de primeiro login, os arquivos de jogador e registros pessoais da conta de
  teste foram resetados; a conta foi mantida como OP. Construções, outras
  contas e dados globais de arenas não foram alterados.
- Para a preparação inicial, usar a cópia de teste como alvo e manter a
  árvore-fonte intacta. Preservar construções, `region`, `level.dat`, regras
  úteis do mundo e dados não relacionados ao jogador; remover apenas os dados
  de jogadores que forem confirmados como obsoletos. Não criar o backup limpo
  definitivo antes do teste do usuário.
- Os nomes novos ainda não foram definidos. Renomear requer atualizar, em
  conjunto, `server.properties`, `lobbyLoc`, configurações de arenas, Rocha,
  dimensões e quaisquer caminhos de mundo; não renomear até existir um mapa
  explícito nome antigo → nome novo.
- Na fase inicial, colocar os mundos manualmente na pasta do servidor. O
  importador por URL ficará para depois e deverá verificar origem, tamanho,
  checksum e caminhos antes de instalar um mapa.

### APIs do AuraEssentials a avaliar

1. **API de diálogos:** integração BedWars já usa a API pública do Dialog
   Engine por reflexão/classloader, sem depender de classes internas. Um
   contrato compartilhado tipado pode substituir a reflexão numa etapa futura.
2. **Registro de mundos e políticas:** o registro genérico de perfil e a
   allowlist de comandos já estão disponíveis no `AuraExtensionContext`.
   Vários listeners já ignoram mundos registrados; ainda é necessário revisar
   os demais módulos e definir capacidades Aura permitidas. Não existe um
   cancelamento global seguro de todos os eventos Bukkit.
3. **Exclusões de backup:** a API atual recebe fontes de restauração por mundo.
   O backup só exclui a dimensão exata quando a fonte é um ZIP legível e não
   vazio dentro da pasta de dados do Aura; fontes ausentes/inválidas mantêm o
   mundo no backup global. O cache de mapas baixados não está coberto por essa
   regra. Ainda validar dimensões carregadas/descarregadas e restauração real.
4. **Contexto de jogador/inventário:** serviço que salva o contexto normal e
   troca para o contexto de jogo na entrada; arenas do mesmo grupo não devem
   causar nova troca. Definir o que o snapshot inclui e como se recupera após
   quit, crash ou restart.

### Próximas verificações

1. Em servidor descartável e com autorização, validar o fluxo `/bw gui` →
   Minigames → BedWars/FFA, fila de carregamento, descarregamento após 20 s e
   retorno ao lobby.
3. Testar os kits e spawns dos três modos, PvP restrito à mesma arena,
   respawn/void, bloqueios de construção e proteção do snapshot durante quit,
   reconexão e reinício.
4. Confirmar no cliente a paginação e as contagens dos menus com múltiplos
   mapas; verificar contadores FFA, que não possui uma fila de matchmaking
   configurada e portanto permanece em zero.
5. Não instalar o artefato nem reiniciar o servidor real sem pedido explícito.

### Decisões ainda abertas

- Lista definitiva de mundos pertencentes à extensão, incluindo relação entre
  `lobbyLoc` do BedWars, `lobby.world` do Rocha, `world: minigames` e mundos das
  arenas BedWars.
- Escopo do estado isolado: inventário/armadura/mão secundária, ender chest,
  XP, efeitos, saúde, fome, modo de jogo, estatísticas e/ou outros dados.
- Hospedagem, formato, verificação por hash e política de atualização dos
  arquivos de mundos/mapas.
- Para não-OP, lista de comandos e funcionalidades gerais do Aura explicitamente
  permitida dentro dos mundos da extensão; OP ignora somente a allowlist do
  perfil, sem bypass de autenticação ou vínculo Discord.

### Direção confirmada e premissas de trabalho

- O pedido atual inclui migração dos três modos FFA e do seletor; a
  implementação está no fonte. A build/instalação do artefato para esta revisão
  e o teste visual continuam pendentes.
- Manter BedWars como `JavaPlugin` e o módulo Rocha no mesmo projeto e JAR;
  Rocha deve ser registrada formalmente como extensão Aura por uma bridge
  explícita, sem gerar JAR próprio. O registro inicial existe; a forma de
  descoberta ainda depende de reflexão e requer endurecimento.
- Limpar somente dados de jogadores da cópia de teste, preservar construções e
  a árvore-fonte; produzir o backup-base depois do teste do usuário.
- Instalar mapas manualmente agora; importação por URL fica para etapa futura.
- O perfil `bedwarsandminigames` registra o lobby efetivo, os mundos
  configurados das arenas e o mundo FFA configurado.
- Separar inventário, armadura, offhand, ender chest, XP, saúde/fome, efeitos,
  gamemode e voo; BedWarsAndMinigames controla o conteúdo de cada fase.
- Excluir dos backups os mundos/dimensões registrados e os arquivos de mapas
  baixáveis; preservar configuração e dados de jogador/estatísticas da extensão.
- A API de diálogos abre/fecha, atualiza placeholders, registra listas,
  containers e callbacks namespaced no plugin BedWars, sem editar o plugin
  AuraDialogEngine.
- Aplicar deny-by-default aos recursos Aura em mundos do jogo, com allowlist
  explícita; não cancelar globalmente eventos Bukkit.

### Estado e validação do perfil

- Implementados: registro explícito do lobby `lobby2` e mundos das arenas,
  rota do card Minigames sem fallback para `minigames`, retorno à localização
  anterior durante a sessão, primeiro login protegido contra spawn em perfil e
  reconexão no último mundo persistido (inclusive perfil), allowlist inicial de
  comandos, bypass de sistemas Aura selecionados e filtro de backup por dimensão
  com ZIP de recuperação válido.
- Verificados nesta revisão: build Maven do Aura e da extensão DialogEngine,
  build Paper 26.3 do BedWars e verificações JShell de busca sem distinção de
  maiúsculas/minúsculas, exclusão de `minigames`, caminhos de recuperação,
  conflito de registro e limpeza ao descarregar a extensão.
- Ainda sem smoke test do fluxo em jogo: abrir Minigames e chegar ao `lobby2`,
  retornar via Survival, verificar comandos em perfil e confirmar backup/
  restauração no servidor. O servidor de teste está ligado com o estado pessoal
  da conta de teste limpo para validar o spawn de primeiro login; esse login
  ainda precisa ser confirmado no cliente.
- Isolamento de inventário Survival ↔ BedWars não está implementado. Itens do
  Survival ainda podem acompanhar o jogador ao lobby. A posição exata de
  entrada no perfil não sobrevive a reinícios; após login, usa-se a última
  posição Survival salva ou o destino configurado.

Os modelos visuais existentes continuam sendo originais de referência e não
devem ser sobrescritos por arquivos de teste:
[tela Jogar](./experiments/bedwars-jogar.json),
[melhorias do time](./experiments/bedwars-melhorias-time.json) e
[loja do aldeão](./experiments/bedwars-loja-aldeao.json).

## Integração Dialog Engine já implementada — atualmente pausada

O conteúdo desta seção descreve o código e exports existentes antes da decisão
de manter Dialog Engine desligado por padrão. Não os ativar, regenerar ou
modificar durante a fase de migração FFA; manter o fallback de inventário.

### Ponte runtime

- Namespace/IDs: `bedwarsandminigames:jogar`,
  `bedwarsandminigames:melhorias-time` e
  `bedwarsandminigames:loja-aldeao`.
- A bridge é `BedWarsDialogBridge`, dentro do JAR BedWars; ela localiza o
  plugin `DialogEngine`, obtém `DialogEngineAPI` pelo classloader dele e
  registra-se como proprietária dos recursos. O JAR não tem dependência
  compilada do Dialog Engine.
- Ações registradas: `bedwarsandminigames:open`, `:join`,
  `:shop_category`, `:shop_select`, `:shop_page`, `:shop_buy`, `:upgrade_buy`,
  `:trap_buy`, `:refresh` e `:close`.
- Placeholders usam prefixo `bwm`: `online`, `solo_playing`,
  `solo_queued`, `solo_arenas`, `solo_maps`, os equivalentes `duplas_*` e
  `trios_*`, além de `iron`, `gold`, `diamond` e `emerald`. Para componentes
  desenhados, os campos das linhas são expostos por índice, por exemplo
  `{bwm_modes_1_label}`; Studio deve usar esses placeholders em vez de assumir
  expansão automática de listas.
- Listas registradas: `bedwars_modes`, `bedwars_arenas`,
  `bedwars_shop_categories`, `bedwars_shop_items`, `bedwars_upgrades` e
  `bedwars_traps`. A aba `quick-buy` é a primeira categoria da loja.
  Containers `bedwars_shop`, `bedwars_upgrades` e `bedwars_traps` entregam
  `ItemStack`s reais, inclusive quantidades/metadados configurados, sem permitir
  mover itens.
- `/rmg` tenta abrir Jogar; `ShopOpenEvent` intercepta a loja quando o export
  existir; NPC e `/bw upgrades` tentam abrir melhorias. Se uma tela não estiver
  instalada ou o Dialog Engine estiver indisponível, o fluxo antigo continua.
- O `pom.xml` inclui `src/main/resources/drawn/**` sem filtragem. Para ativar a
  UI, os exports Studio foram organizados em
  `bedwars-plugin/src/main/resources/drawn/bedwarsandminigames/`, incluindo
  `files.txt`, `dialog.yml`, `dialogs.json` e os assets referenciados. Os IDs
  foram alinhados a `jogar`, `melhorias-time` e `loja-aldeao`, os comandos de
  template foram removidos e as ações/placeholders foram vinculados à bridge.
  Os exports dos três diálogos foram regenerados no Studio; `files.txt` e
  `.built` refletem os assets/documentos atuais. O engine envia o resource pack
  quando o jogador abre a tela, não no login.

### Contrato dos três protótipos

1. **Jogar:** `bedwars_modes` produz `key/mode`, `group`, `label`, `playing`,
   `queued`, `arenas` e `maps`. A ação do card envia `solo`, `duplas` ou
   `trios`; o Java converte para `Solo`, `Doubles` ou `Trios` e usa
   `joinRandomFromGroup`. Contagens separam jogadores em arenas `playing` dos
   que estão em `waiting/starting`. Sem arenas, a contagem fica zero e a ação
   informa que o modo está indisponível sem redirecionar para outro grupo.
2. **Melhorias:** `bedwars_upgrades` entrega identificação, tipo, rótulo,
   posição e custo/moeda/tier; `bedwars_traps` fornece os itens de armadilha,
   posição e limite da fila. Os containers são somente visuais; compras chamam
   os métodos reais de `MenuUpgrade`/`MenuBaseTrap`, respeitam `UpgradeBuyEvent`,
   saldo, limite e ações da equipe. A progressão de Espadas Afiadas agora tem
   Afiação I (4 diamantes) e II (8 diamantes). O valor do nível II é uma
   premissa de balanceamento adotada nesta versão, não um valor já confirmado
   pelo dono do servidor.
3. **Loja:** `bedwars_shop_categories` seleciona categoria; a troca atualiza
   `category`, reseta a página/seleção e redesenha o mesmo diálogo sem fechá-lo.
   `bedwars_shop_items` fornece os itens reais, ícones vanilla, custo e moeda.
   A grade horizontal mostra 14 produtos por página; selecionar um tile atualiza
   detalhes, indicador de seleção e opções 1x/2x/4x/Máx. `shop_page` navega
   páginas sem scroll vertical. `shop_buy` recebe o ID selecionado e a
   quantidade; itens com tiers só avançam um nível por ação, itens de tier
   único permitem compras repetidas até 64, limitadas pelo saldo. A compra
   continua emitindo `ShopBuyEvent` e usa a regra já existente.

### Modos de Ilhas Nevadas

- A arena fonte `snow_islands` permanece em Duplas. Antes de carregar as
  arenas, o BedWars habilita o grupo `Trios` e provisiona
  `snow_islands_solo` (`Solo`, 1 jogador/time) e
  `snow_islands_trios` (`Trios`, 3 jogadores/time).
- Para cada variante, o provisionador copia o snapshot ZIP interno se existir;
  sem ZIP, pode clonar um mundo-fonte já restaurado. Não sobrescreve configs
  ou pastas de mundo preexistentes que não tenham sido marcadas como geradas.
- Speedway continua como Solo. Os três modos usam arenas/mundos distintos
  para que partidas possam ocorrer ao mesmo tempo.

### Validação desta implementação

- `./scripts/build-paper-26.3.sh` (BedWars) e `mvn -DskipTests package`
  (AuraEssentials) concluíram com sucesso; os exports Studio estão no JAR
  BedWars. O projeto Aura não contém fontes de teste automatizado.
- Nesta revisão, `mvn -pl bedwars-plugin -am -DskipTests package` concluiu com
  sucesso, mas esse JAR Maven isolado não incluía o adapter Paper 26.3; o
  primeiro startup registrou `I can't run on your version: 26.3` e desabilitou
  BedWars. O artefato foi reconstruído pelo script de distribuição, que inclui
  o adapter, instalado na extensão Aura e validado no JAR.
- O Studio regenerou os três exports; os comandos foram conferidos contra os
  documentos-fonte, o manifesto contém 114 recursos e os hashes `.built` /
  `.shipped` correspondem aos arquivos instalados. Após o novo restart, o log
  confirma Paper 26.3, BedWars habilitado, lobby `lobby2`, bridge conectada e
  43 diálogos registrados.
- Ainda falta validar no cliente a abertura pelo aldeão, seleção/paginação/
  compras da loja, cliques das três telas e a separação do tablist entre perfis.
  A pessoa conectada durante o startup inválido precisa reconectar para passar
  pelo fluxo de entrada do lobby. Também permanecem os testes das arenas
  derivadas e de uma partida em cada grupo.
