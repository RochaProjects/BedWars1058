# Diagnóstico: cliques dos diálogos e tablist

**Data:** 2026-12-14  
**Escopo:** correções aplicadas, builds instalados e servidor local reiniciado.
Ainda não houve teste interativo dentro do cliente Minecraft.

## Resumo direto

**Há dois problemas separados nos diálogos:**

1. **O aldeão de melhorias não abre o diálogo:** o listener genérico do BedWars
   cancela a interação com o NPC, e o listener específico de melhorias ignora
   interações já canceladas.
2. **Os botões dos diálogos não executam ações:** o perfil BedWars bloqueia
   `/dialogclick`, comando usado para enviar os cliques ao Dialog Engine.

O primeiro problema impede a tela de melhorias de abrir pelo aldeão. O segundo
impede ações depois que qualquer diálogo abre. Nenhum dos dois é falta de
permissão Bukkit.

## Correções aplicadas

- **Aldeão de melhorias:** o listener genérico não cancela a interação quando
  um jogador ativo clica no NPC durante uma partida. O `UpgradeOpenListener`
  então abre o diálogo e cancela a interação; fora desse caso, a proteção
  contra interação vanilla continua.
- **Cliques e seletor de mundos:** o perfil BedWars agora permite `dialogclick`
  e `gui`, necessários para os botões dos diálogos e `/gui mundos`.
- **Tablist entre perfis:** o Aura recalcula visibilidade ao registrar/remover
  perfis, quando um jogador entra e quando troca de mundo. Jogadores em perfis
  diferentes (inclusive perfil BedWars e mundo sem perfil) ficam ocultos entre
  si. O cálculo foi integrado ao `VanishManager` para que atualizações de
  vanish não revelem jogadores de outro perfil.

## Causa original dos cliques bloqueados

1. O jogador clica em um botão do diálogo.
2. O Dialog Engine envia um comando como `/dialogclick act ...`.
3. Antes da correção, o perfil BedWars permitia `bw`, `bedwars`,
   `bedwars1058`, `bw1058`, `rmg`, `help` e `sair`, mas não `dialogclick`.
4. O `CommandAccessListener` cancela comandos que não estejam na lista do
   perfil.
5. A ação não chega ao handler correspondente; por isso, o botão parece
   inválido ou sem lógica.

Os logs anteriores mostram tentativas de `/dialogclick act ...`. Isso confirma
que o clique gerava o comando, mas ele era cancelado antes de chegar à ação.
Agora `dialogclick` está na lista permitida do perfil BedWars.

## Causa original e correção do aldeão de melhorias

O problema original estava no fluxo do evento do NPC:

1. `Interact.onEntityInteract` identificava a posição do NPC de melhorias e
   cancelava a interação.
2. No Paper 26.3, `PlayerInteractAtEntityEvent` herda o handler list de
   `PlayerInteractEntityEvent`. Portanto, o listener genérico também recebe e
   cancelava esse evento.
3. `UpgradeOpenListener.onUpgradesOpen` começa verificando
   `if (e.isCancelled()) return;`. Como a interação já foi cancelada, ele sai
   antes de chamar `tryOpenTeamUpgradesDialog`; o diálogo customizado nunca é
   solicitado.
4. A loja funciona por uma diferença no código: `ShopOpenListener` não retorna
   quando o evento já está cancelado. Ele continua e abre a loja. Isso explica
   por que o aldeão da loja funciona e o de melhorias não.

Agora `Interact` deixa passar a interação de um jogador ativo durante uma
partida. `UpgradeOpenListener` pode então chamar
`tryOpenTeamUpgradesDialog` e cancela o evento depois de tratar o clique. Fora
de uma partida ou para não participantes, a proteção continua.

Esse era um bloqueio no fluxo do evento do NPC, não um problema no arquivo
visual do diálogo. O allowlist de `dialogclick` era uma falha separada que
afetava os botões depois que uma tela abria.

Como teste sem editar nada, perto do NPC de melhorias, `/bw upgrades` usa um
caminho alternativo que tenta abrir o mesmo diálogo sem depender da interação
com o aldeão. Se essa tela abrir pelo comando, confirma que o defeito está no
fluxo de interação do NPC.

## Estado das ações

Depois que a tela abre, os handlers usados pelas telas estão registrados:

- **Jogar:** `join`, com os modos Solo, Duplas e Trios.
- **Loja:** `shop_category` e `shop_buy`.
- **Melhorias:** `upgrade_buy` e `trap_buy`.
- **Fechar/atualizar:** handlers `close` e `refresh`.

Os identificadores de upgrades e armadilhas das telas também correspondem aos
identificadores configurados pelo BedWars. Não encontrei uma exigência
`commandPermission` nos diálogos nem evidência de tags sem handler. Antes da
correção, o perfil bloqueava `dialogclick` antes de as ações chegarem aos
handlers; agora o comando está permitido.

## Tablist: causa e correção separadas

Antes da correção, o perfil de mundos organizava mundos, comandos e contexto
do jogador, mas não ocultava jogadores de outros perfis. O BedWars formata
nomes no tablist, mas não fazia esse isolamento. O Aura agora sincroniza a
visibilidade ao carregar/remover perfis, ao entrar no servidor e ao trocar de
mundo. A visibilidade combina isolamento de perfil com vanish.

Para perfis diferentes, incluindo BedWars e mundos sem perfil, a regra usa
`hidePlayer`, que remove o jogador da visão e do tablist do outro perfil.
`/gui` também foi permitido no perfil para que `/gui mundos` possa abrir o
seletor; o comando mantém as próprias verificações de permissão.

## Validação e teste final

- `./scripts/build-paper-26.3.sh` (BedWars) e `mvn -DskipTests package`
  (AuraEssentials) concluíram com sucesso. O projeto Aura não contém fontes de
  teste automatizado.
- Os JARs foram instalados no servidor local `127.0.0.1:25575` e o servidor foi
  reiniciado. O log confirma o carregamento de 43 diálogos, a conexão da bridge
  BedWars ao Dialog Engine e o registro do perfil BedWars. O servidor está
  ativo.
- O startup também registrou o aviso `Falha ao iniciar Bedrock forms`
  (`org/geysermc/cumulus/form/util/FormBuilder`). BedWars e os diálogos Java
  carregaram normalmente; o aviso pode afetar menus baseados em Forms para
  clientes Bedrock e fica fora destas correções.
- As ações seguintes precisam de um cliente conectado: testar o aldeão de
  melhorias; testar botões, páginas e fechamento nas três telas; confirmar
  `/gui mundos`; e verificar a visibilidade com jogadores em perfis diferentes
  e no mesmo perfil.
- `/bw upgrades` perto do NPC continua disponível como teste alternativo para
  distinguir o caminho de comando do caminho de interação com o aldeão.

## Arquivos consultados

- [RochaMinigamesModule.java](../bedwars-plugin/src/main/java/com/andrei1058/bedwars/rocha/RochaMinigamesModule.java)
  — comandos permitidos no perfil BedWars.
- [CommandAccessListener.java](../../Plugin_e_Complementares/auraessentials_plugin/src/main/java/com/rogih/kingdoms/listeners/CommandAccessListener.java)
  — cancelamento de comandos fora da lista do perfil.
- [BedWarsDialogBridge.java](../bedwars-plugin/src/main/java/com/andrei1058/bedwars/rocha/BedWarsDialogBridge.java)
  — registro e execução dos handlers dos diálogos.
- [Interact.java](../bedwars-plugin/src/main/java/com/andrei1058/bedwars/listeners/Interact.java)
  — cancela a interação com os NPCs de loja e melhorias.
- [UpgradeOpenListener.java](../bedwars-plugin/src/main/java/com/andrei1058/bedwars/upgrades/listeners/UpgradeOpenListener.java)
  — retorna quando a interação já está cancelada.
- [ShopOpenListener.java](../bedwars-plugin/src/main/java/com/andrei1058/bedwars/shop/listeners/ShopOpenListener.java)
  — abre a loja mesmo com a interação cancelada.
- [BedWars.java](../bedwars-plugin/src/main/java/com/andrei1058/bedwars/BedWars.java)
  — registra o listener genérico antes da inicialização de melhorias.
- [WorldProfileManager.java](../../Plugin_e_Complementares/auraessentials_plugin/src/main/java/com/rogih/kingdoms/managers/WorldProfileManager.java)
  — gerenciamento dos perfis de mundo.
- [BwTabList.java](../bedwars-plugin/src/main/java/com/andrei1058/bedwars/sidebar/BwTabList.java)
  — formatação do tablist do BedWars.
- [latest.log](../../Minigames/Server%20Minigame/logs/latest.log)
  — registro de comandos de clique e pausas do watchdog durante os testes.
