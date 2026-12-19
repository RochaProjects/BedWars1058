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

## Marco 2 entregue: casca + lobby2 + MacePvP

- **Dono único do jogador é o Lite.** A extensão nunca captura nem
  restaura inventário/XP do survival e nunca escreve tab, nametag
  nem scoreboard: entrar/sair vai por `sessions()` (snapshot
  completo do survival gravado pelo Lite antes de teleportar,
  restore idempotente, desconectar/crash/restart com replay
  devolvendo ao survival), tab global com contexto
  (Minigames no lobby2, MacePvP em partida), nametag cargo/tag no
  lobby2 e de modo no FFA, sidebar composta no board do Lite e
  barra de nível do minigame **só visual** vão por `presence()` /
  `showVisualLevel`. Morrer e renascer na arena não recaptura
  snapshot, não dropa nem restaura XP survival e não perde item do
  survival; sair devolve o perfil exato.
- **MacePvP jogável**: entrar pelo menu/comando/item do lobby, kit
  próprio (kit salvo antigo reaproveitado; sem ele, kit padrão de
  mace), morrer/renascer na própria arena com kit de novo, sair
  para o lobby ou direto ao survival, desconectar dentro devolve ao
  survival no replay e abre janela curta de reconexão
  (`/minigames reconectar`), recompensa de kill em moeda do
  servidor idempotente (nunca crédito), stats/nível próprios em
  `extensions/data/rocha-minigames/stats.yml`, separados do
  survival.
- **Comandos/menu no padrão Lite**: `/minigames` (aliases `mg`,
  `rmg`, `bw`) e `/entrar`, subcomandos PT/EN, TabComplete só no
  idioma do servidor e só com permissão (admin escondido sem
  `aura.minigames.admin`). Menu com paridade Java (baú) / Bedrock
  (form Floodgate, baú como fallback), mesmos itens/ordem/ações.
- **Sem passo manual**: config padrão documentado (ids em inglês,
  comentários PT/EN, edição do dono nunca sobrescrita), mundos
  `lobby2`/`minigames` existentes detectados e reaproveitados
  (spawn do lobby, arena/spawns/bounds e kit do config antigo
  migrados sem apagar dado; nível/stats antigos importados
  read-only do SQLite quando o driver é alcançável), mundo
  faltante criado com plataforma padrão jogável.
- **Casca pronta para o próximo marco**: registro de modos
  (`MinigameModes`); BedWars clássico e duelo já respondem
  honestamente "próximo marco" no menu/comando e entram como
  handlers novos reaproveitando o motor atual dentro da extensão,
  sem caminho paralelo de perfil/tab/nametag.

## Publicação

Publicada no GitLab (`auraessentials/rocha-minigames-2.0.0.jar` +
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
`target/rocha-minigames-2.0.0.jar` com testes. Sem o checkout
irmão, `AURA_API_JAR=/caminho/AuraEssentials-lite-1.0.0.jar`.

## Pendências honestas

- BedWars clássico (arenas/times/loja/upgrades/espectador/rejoin),
  duelo e demais FFA: próximo marco, reaproveitando o motor da
  `master` dentro desta casca.
- Prova em servidor/cliente real pendente: boot só com o slim
  baixando a extensão, lobby2/MacePvP Java+Bedrock, tab/nametag/
  sidebar/barra visual nos dois clientes, morte/respawn,
  desconectar e restart com sessão aberta conferindo
  item/XP/ender do survival um a um.
- NPCs do lobby2 continuam os do servidor/Lite; a extensão não
  cria NPC novo neste marco.
