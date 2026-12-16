# BedWars: loja do aldeão

## Composição preservada

Layout horizontal de 388 × 183 px: cabeçalho com recursos e fechar; categorias
e uma grade de 14 produtos por página à esquerda; detalhes da seleção à direita.
Não há scroll vertical. A paleta clara e os fundos escuros dos tiles foram
preservados; os ícones exibem as texturas vanilla dos materiais.

## Dados runtime

- `{bwm_iron}`, `{bwm_gold}`, `{bwm_emerald}` e `{bwm_diamond}` contam os
  recursos do inventário atual.
- `bedwars_shop_categories` lista as categorias carregadas, com `key`, `name`,
  `label`, `material`, ícone `item:<material>` e `selected_icon` para destacar
  a aba ativa.
- `bedwars_shop_items` lista o conteúdo real da categoria em `category`, com
  `key`/`id`, `label`, `material`, `amount`, `price`, `currency`,
  `currency_label`, `currency_icon`, ícone e `selected_icon`.
- Para os elementos desenhados no Studio, as linhas usam placeholders
  numerados: `{bwm_shop_categories_1_label}` e
  `{bwm_shop_items_1_label}` (também disponíveis `id`, ícones, `price`,
  `currency`, `amount` e `slot`). Os dados do item selecionado são expostos em
  `{bwm_shop_selected_label}`, `id`, `icon`, `amount`, `price`,
  `currency_label` e `currency_icon`; `{bwm_shop_page}` e
  `{bwm_shop_pages}` mostram a paginação. Quick Buy vem primeiro; as demais
  categorias seguem seus slots BedWars.
- O container read-only `bedwars_shop` fornece os ItemStacks de preview
  calculados pelo `CategoryContent`, incluindo os metadados configurados e o
  tier/custo atual. O container não entrega itens ao jogador.

## Ações e compras

- Trocar aba: `[bedwarsandminigames:shop_category] {bwm_shop_categories_2_key}`.
  A bridge atualiza os valores da sessão e redesenha o mesmo diálogo, sem
  fechá-lo nem exibir o mundo entre ações. `quick-buy` é sempre a primeira aba.
- Selecionar tile:
  `[bedwarsandminigames:shop_select] {bwm_shop_items_1_id}`; valida que o item
  pertence à página/categoria visível e atualiza os detalhes à direita.
- Paginar: `[bedwarsandminigames:shop_page] prev` ou `next`; a página mantém
  14 tiles horizontais e seleciona o primeiro item da página exibida.
- Comprar:
  `[bedwarsandminigames:shop_buy] {bwm_shop_selected_id} {quantity}`; os botões
  1x/2x/4x/Máx sempre usam o produto selecionado.
- `max` calcula o número de compras pelo saldo e limita a 64. Conteúdos com
  mais de um tier avançam apenas um nível por ação, para não pular níveis; o
  seletor deve ficar em 1x nesses itens.
- Cada compra usa o cache e as regras de `CategoryContent`, dispara
  `ShopBuyEvent`, debita a moeda e entrega os itens pelo fluxo BedWars. O
  handler exige jogador em arena e cache de loja ativo. Um clique inválido não
  compra nem transfere itens; a tela é atualizada após a ação.
- `ShopOpenEvent` abre esta tela quando o export está disponível; caso
  contrário, o inventário atual continua sendo usado.

## Export integrado

O export `drawn/bedwarsandminigames/loja-aldeao` foi regenerado no Studio e
está incluído nos recursos do plugin, junto com `files.txt` e o hash `.built`.
As três telas usam `afterAction: none`: seleção, paginação, compras e refresh
mantêm o diálogo aberto; ações de fechar/join continuam fechando explicitamente.
O cliente Minecraft e o servidor ainda precisam confirmar o comportamento
visual e os cliques em jogo.
