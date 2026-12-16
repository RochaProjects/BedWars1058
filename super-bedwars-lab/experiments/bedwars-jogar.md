# BedWars: Jogar

## Composição preservada

Layout horizontal de 320 × 170 px, sem rolagem: cabeçalho com título e total
online, três cards em uma linha e uma dica discreta. Duplas e Trios têm 100 px;
Solo tem 112 px; intervalos de 4 px. Os ícones, cores, textos-base e composição
do JSON original não são alterados por esta integração.

## Dados runtime

O placeholder resolver `bwm` fornece:

| Placeholder | Valor |
| --- | --- |
| `{bwm_online}` | Jogadores online no lobby ou em qualquer mundo de arena BedWars. |
| `{bwm_solo_playing}` / `{bwm_duplas_playing}` / `{bwm_trios_playing}` | Jogadores em arenas do modo com estado `playing`. |
| `{bwm_solo_queued}` / `{bwm_duplas_queued}` / `{bwm_trios_queued}` | Jogadores em arenas `waiting` ou `starting`. |
| `{bwm_<modo>_arenas}` | Quantidade de arenas carregadas para o modo. |
| `{bwm_<modo>_maps}` | Nomes das arenas carregadas, separados por vírgula. |

A lista `bedwars_modes` fornece uma linha por modo, com `key`, `mode`, `group`,
`label`, `playing`, `queued`, `arenas` e `maps`. Os valores são recalculados
quando a tela é aberta/atualizada; não são contagens fixas do JSON.
No export desenhado, os campos de linha usam placeholders numerados:
`{bwm_modes_1_label}`, `{bwm_modes_1_playing}` etc. A ordem é Solo (linha 1),
Duplas (linha 2), Trios (linha 3), para manter o desenho original com Duplas
à esquerda e Solo no card central.

## Ações e validações

- Solo: ação `bedwarsandminigames:join solo`.
- Duplas: ação `bedwarsandminigames:join duplas`.
- Trios: ação `bedwarsandminigames:join trios`.
- No campo de comando do Studio, usar a sintaxe de ação
  `[bedwarsandminigames:join] {bwm_modes_2_mode}` (ajustar o índice conforme o
  card); a bridge recebe o valor da linha que foi desenhada.
- A bridge converte esses identificadores para os grupos BedWars `Solo`,
  `Doubles` e `Trios` e chama `joinRandomFromGroup`. Não escolhe uma arena
  aleatória manualmente, não ignora os estados de arena e não manda o jogador
  para outro modo se o solicitado estiver indisponível.
- Quando não há arena elegível, o jogador recebe mensagem e a tela continua
  aberta para escolher outra opção.
- `/rmg` tenta abrir esta tela. Se o export Studio/engine estiver ausente,
  mantém o seletor de arenas Java já existente.

## Export integrado

O export `drawn/bedwarsandminigames/jogar` está incluído nos recursos do plugin.
Os três botões chamam `bedwarsandminigames:join` com `duplas`, `solo` e `trios`;
os contadores e o total online usam os placeholders reais. `afterAction: none`
mantém a tela aberta quando um modo está indisponível; ao entrar, a bridge fecha
explicitamente o diálogo. Export Studio e `.built` foram regenerados junto com
o manifesto de assets. O JSON do laboratório continua sendo apenas a referência
visual original.
