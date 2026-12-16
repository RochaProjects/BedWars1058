# BedWars: melhorias do time

## Composição preservada

Layout horizontal de 388 × 183 px: título, diamantes e fechar no cabeçalho;
seis melhorias em duas colunas, card de armadilhas e bandeja de próxima
armadilha. Cards e custos usam `sheet`, slots de item usam `dark`; cada
melhoria tem um slot 24 × 24. O JSON visual original continua intacto.

## Dados runtime

- `{bwm_diamond}` informa diamantes no inventário do jogador.
- `bedwars_upgrades` lista as melhorias normais do menu da arena atual.
  Cada linha fornece `key`/`id`, `kind`, `label`, `slot`, `cost`, `currency` e
  `maxed`.
- No desenho exportado, os campos podem ser referenciados como
  `{bwm_upgrades_1_label}`, `{bwm_upgrades_1_cost}` etc.; a lista é ordenada
  pelo slot configurado do menu.
- `bedwars_traps` lista as armadilhas configuradas em `category-traps`, com
  `key`/`id`, `kind`, `label`, `slot`, `cost`, `currency`, `queued`,
  `queue_limit` e `maxed`. Os placeholders desenhados seguem
  `{bwm_traps_1_label}`, `{bwm_traps_1_cost}` etc. O container somente leitura
  `bedwars_traps` fornece seus itens reais; vincule a bandeja de armadilhas a
  essa lista e container separados dos upgrades. As linhas seguem a ordem
  definida em `category-traps.category-content`.
- O container read-only `bedwars_upgrades` entrega o `ItemStack` real de cada
  slot do menu do grupo, incluindo meta e lore atuais. Não é uma fonte de
  permissão: cada compra é revalidada no Java.
- Os valores disponíveis vêm do `UpgradesManager` da arena e do saldo atual.
  As compras passam pelos eventos `UpgradeBuyEvent`, debitam a moeda real,
  atualizam os tiers da equipe e executam as ações já configuradas.

## Ações

- Melhoria normal: `[bedwarsandminigames:upgrade_buy] {bwm_upgrades_1_id}`.
- Armadilha: `[bedwarsandminigames:trap_buy] {bwm_traps_1_id}`.
- Fechar: `[bedwarsandminigames:close]`.
- Abertura por NPC e `/bw upgrades` tenta a tela do Dialog Engine somente para
  jogador de uma equipe em partida. Sem os recursos ou sem Dialog Engine, abre
  o inventário BedWars existente.
- Armadilhas respeitam moeda, preço dinâmico, limite da fila e efeitos
  imediatos já definidos pelo plugin. Upgrades respeitam saldo, tier máximo e
  eventos canceláveis.

## Espadas Afiadas

A árvore passa a ter dois tiers: Afiação I por 4 diamantes e Afiação II por
8 diamantes. O tier II é um default migrável para instalações existentes; uma
configuração personalizada do servidor continua prevalecendo. O custo de
8 diamantes é a premissa de balanceamento adotada nesta implementação e pode
ser ajustado posteriormente pelo dono do servidor.

## Export integrado

O export `drawn/bedwarsandminigames/melhorias-time` está incluído nos recursos
do plugin. Cards de melhorias e armadilhas chamam as ações reais, custos e
saldo são placeholders runtime e o botão de fechar não executa comandos de
outro plugin. `afterAction: none` permite atualizar custos e estados depois
das ações sem fechar a tela; o botão fechar continua sendo explícito. Export
Studio e `.built` foram regenerados junto com o manifesto de assets.
