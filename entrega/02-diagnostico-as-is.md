# 2. Diagnóstico do ambiente (AS-IS)

Este documento descreve como uma pessoa acompanha preços hoje, sem o PriceWatch. É uma descrição geral do processo manual. A equipe não fez entrevistas nem medições de tempo.

## Participantes

| Participante | Papel no processo atual |
| --- | --- |
| Consumidor | Pesquisa, anota, compara e decide a compra |
| Lojas virtuais | Publicam o anúncio, o preço, o frete e a disponibilidade |

## Ferramentas usadas

- Navegador, com uma aba para cada loja.
- Aplicativos das próprias lojas.
- Bloco de notas, planilha, capturas de tela ou a memória.

## Processo atual

```mermaid
flowchart TD
    A([Quer comprar um produto]) --> B[Abre a primeira loja e pesquisa]
    B --> C[Confere modelo, cor e capacidade]
    C --> D[Anota ou memoriza o preço]
    D --> E{Há outra loja para ver?}
    E -- Sim --> B
    E -- Não --> F[Compara as anotações]
    F --> G{O preço cabe no orçamento?}
    G -- Sim --> H([Compra])
    G -- Não --> I[Espera alguns dias]
    I --> J{Lembrou de pesquisar de novo?}
    J -- Sim --> B
    J -- Não --> K([Perde a queda de preço])
```

## Dificuldades e gargalos

| Código | Dificuldade | Efeito |
| --- | --- | --- |
| D1 | A pesquisa é repetida loja por loja | Toma tempo e desanima a comparação |
| D2 | Títulos parecidos escondem produtos diferentes | A pessoa compara 128 GB com 256 GB |
| D3 | O preço anotado envelhece | A decisão usa um valor que já mudou |
| D4 | Não há histórico | Não dá para saber se a promoção é boa |
| D5 | O acompanhamento depende da memória | A queda de preço passa despercebida |
| D6 | Frete e estoque ficam espalhados | O menor preço pode não ser uma opção real |

O principal gargalo é o ciclo de repetição: cada nova consulta recomeça a pesquisa do zero.

## Necessidades identificadas

| Código | Necessidade | Origem |
| --- | --- | --- |
| N1 | Ver as ofertas do mesmo produto em um só lugar | D1, D2 |
| N2 | Saber quando e onde cada preço foi visto | D3 |
| N3 | Consultar a evolução do preço | D4 |
| N4 | Receber um aviso ao atingir o preço desejado | D5 |
| N5 | Ver frete e disponibilidade junto do preço | D6 |
