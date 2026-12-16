# Super BedWars Lab

Área de planejamento e testes do conceito Super BedWars. Os arquivos aqui são
documentação de experimento; não são carregados pelo BedWarsAndMinigames nem pelo
Dialog Engine.

- `plan.md`: contexto, decisões e próximos passos; mantenha o plano somente
  neste Markdown.
- `diagnostico-dialogos-perfil-tablist.md`: diagnóstico das interações do NPC
  de melhorias, dos cliques dos diálogos e da visibilidade no tablist.
- Registre cada experimento futuro em `experiments/<id>.json` e suas
  observações em `experiments/<id>.md`.
- `experiments/bedwars-jogar.json` e `.md`: modelo final da tela Jogar
  com cabeçalho, total online, três cards em uma linha e dica inferior.
- `experiments/bedwars-melhorias-time.json` e `.md`: protótipo separado da tela
  de melhorias do time, com cards de upgrades e painel de armadilhas.
- `experiments/bedwars-loja-aldeao.json` e `.md`: protótipo horizontal da loja
  do aldeão com saldos, itens, categorias e detalhes de compra.

Mantenha testes de servidor em uma instalação descartável e use cópias dos
mundos/configurações. Não teste alterações experimentais no servidor principal.
