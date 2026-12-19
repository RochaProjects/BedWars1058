# BedWars & Minigames — extensão do AuraEssentials Lite

Branch `rewrite-lite`. A `master` continua o plugin standalone
(BedWars1058 + módulo Rocha) como referência do que roda hoje e não
é editada por esta branch. Aqui o BedWars vira **extensão de
verdade** do Lite: jar em `plugins/AuraEssentials/extensions/`, com
`aura-extension.properties` + classe `AuraExtension`
(`rocha.minigames.RochaMinigamesExtension`, id `rocha-minigames`, o
mesmo do jar embutido antigo, para o catálogo do Lite baixar,
atualizar e remover o jar antigo pelo id). Sem `plugin.yml` como
caminho de carga e sem reflection para o Aura antigo (só pontes
opcionais Floodgate/Cumulus e driver SQLite, quando presentes).

## Dono único do jogador é o Lite

A extensão nunca captura nem restaura inventário/XP do survival e
nunca escreve tab, nametag nem scoreboard (auditado por grep: zero
escrita de XP/tab/board). Entrar/sair vai por `sessions()`
(snapshot completo do survival gravado pelo Lite antes de
teleportar, restore idempotente, desconectar/crash/restart com
replay devolvendo ao survival), tab global com contexto
(Minigames no lobby2, MacePvP/BedWars/Duelo em partida, Espectador
identificado), nametag cargo/tag no lobby2 e de time em partida,
sidebar composta no board do Lite e barra de nível do minigame
**só visual** vão por `presence()` / `showVisualLevel`.
Recompensas são moeda do servidor idempotente (nunca crédito) e
stats/nível ficam em `extensions/data/rocha-minigames/`, separados
do survival.

## Marco 3 entregue: BedWars clássico + duelo

- **BedWars clássico jogável**: arenas detectadas no formato da
  master (`Arenas/*.yml` + mundo existente, reaproveitadas sem
  apagar dado; arena incompleta ou sem mundo é registrada e não
  fingida) e arena padrão gerada de 4 times quando não há arena,
  sem passo manual. Fila/lobby de espera com escolha de time,
  contagem, geradores de ferro/ouro/diamante/esmeralda, loja e
  melhorias de time (NPC + `/minigames loja|melhorias`, baú Java /
  form Bedrock, mesmo catálogo/preço), cama (quebrar a do inimigo,
  própria protegida), morte com respawn tendo cama, eliminação sem
  cama virando espectador, fim com recompensa idempotente, sair/
  desconectar com janela de reconexão na partida e reset de arena
  (blocos colocados/quebrados journalados e restaurados, NPCs/
  itens/baús virtuais limpos). Baú de time e baú do fim são
  virtuais por partida; kit permanente não dropa nem guarda;
  explosão só quebra bloco colocado por jogador.
- **Duelo jogável**: desafio direto (`/minigames duelo <jogador>`,
  menu com seletor) com aceite/recusa em form modal Bedrock e tela
  Java (fechar recusa nos dois), fila que pareia dois jogadores,
  arena padrão gerada + arenas antigas de duelo reaproveitadas
  quando existem, kit próprio (salvo antigo ou padrão, admin
  `savekitduel`), contagem congelado, vitória/derrota/empate por
  tempo, sair/desconectar resolve para o oponente e o perfil
  survival volta exato pelo Lite, recompensa idempotente.
- **Migração com backup**: antes de adotar qualquer arquivo antigo
  (config/arenas/shop do BedWars, config/kits do RochaMinigames e
  o config da extensão), cópia em
  `extensions/data/rocha-minigames/backups/legacy-before-marco3/`
  e relatório em `migration-report.txt` dizendo o que migrou e o
  que não migrou (preços customizados do `shop.yml` antigo não são
  importados; a loja usa o catálogo padrão documentado). Originais
  e mundos nunca são alterados ou apagados. Stats/nível antigos
  seguem importados read-only do SQLite quando o driver é
  alcançável (Marco 2).
- Comandos/menu no padrão Lite (`/minigames`, `/entrar`),
  subcomandos PT/EN, TabComplete só no idioma do servidor e só com
  permissão (admin escondido sem `aura.minigames.admin`), config
  documentado com ids em inglês e edição do dono preservada.

## Marcos anteriores

- Marco 2: casca da extensão, lobby2 + MacePvP jogáveis sobre os
  contratos, publicada no GitLab e baixada/atualizada sozinha pelo
  Lite ao trocar só o jar slim.
- Marco 1 (no Lite): contratos de sessão/presença e publicação
  genérica de extensão pelo GitLab.

## Publicação

Publicada no GitLab (`auraessentials/rocha-minigames-2.1.0.jar` +
manifesto `.versions.json`, chave `bedwarsandminigames_extension`).
O Lite instala/atualiza sozinho antes de carregar (política
install-if-missing, desligável em `extensions.yml`) e remove o jar
antigo de mesmo id. Entrega de teste continua sendo só o jar slim
do Lite.

## Build

Maven (Gradle do Lite não roda neste ambiente; espelho Maven):

```
./aura-extension/build.sh
```

Compila a API do Lite do checkout irmão `../AuraEssentials_Lite`
(compile-only; o host fornece em runtime) e empacota
`target/rocha-minigames-2.1.0.jar` com testes. Sem o checkout
irmão, `AURA_API_JAR=/caminho/AuraEssentials-lite-1.0.0.jar`.

## Pendências honestas

- Não portado do motor da master nesta passada: party, quick-buy
  personalizável, cosméticos, eventos especiais (dragão etc.),
  itens especiais (silverfish/golem/torre/ponte de ovo), demais
  modos FFA (NoDebuff/AxePvP) e setup de arena por comando
  (arena nova entra pelo formato `Arenas/*.yml` + mundo, ou a
  padrão gerada). O clássico entregue é o ciclo completo de
  partida; esses extras são o restante do plano.
- Prova em servidor/cliente real pendente: boot só com o slim
  baixando a extensão 2.1.0, partida clássica e duelo completos
  Java+Bedrock, tab/nametag/sidebar/barra visual nos dois
  clientes, cama/respawn/eliminação/espectador, rejoin,
  desconectar e restart conferindo item/XP total/ender do
  survival um a um.
- NPCs do lobby2 continuam os do servidor/Lite.
