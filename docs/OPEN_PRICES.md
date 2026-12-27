# Fonte real de preços: Open Prices

O [Open Prices](https://prices.openfoodfacts.org/) é a base aberta de preços do Open Food Facts. Consumidores registram preços a partir de cupons fiscais e etiquetas de prateleira. O PriceWatch usa os registros em BRL como fonte real. A fonte fica desligada por padrão.

## Decisão (BE-027)

| Item | Resultado conferido em 27/12/2026 |
| --- | --- |
| Acesso | `GET https://prices.openfoodfacts.org/api/v1/prices` responde 200 sem conta, token ou segredo. |
| Licença | [ODbL](https://opendatacommons.org/licenses/odbl/1-0/): exige crédito ao Open Food Facts e impõe condições a quem redistribui uma base derivada. |
| Limite | A documentação pede no máximo 2 requisições por segundo por IP e responde 429 com `Retry-After`. |
| Identificação do cliente | A documentação pede um `User-Agent` com o nome do aplicativo e um contato. |
| Moeda | Campo `currency`. O adaptador pede e aceita somente `BRL`, sem conversão. |
| Produto e loja | Código de barras em `product_code` e loja física em `location.id`. |
| Data | Campo `date`, com precisão de um dia. |
| Paginação | `page` e `size`, com `total` na resposta. |
| Cobertura | 57 preços em BRL desde 2025, dos quais 21 nos últimos 90 dias, quase todos de um supermercado de Cariacica (ES). |

O Mercado Livre continua como alternativa: a busca pública sem token respondeu 403, e o [adaptador](MERCADO_LIVRE.md) espera um aplicativo autorizado.

### Limites desta escolha

- A cobertura brasileira é pequena, de alimentos e bebidas. Serve para comprovar coleta, histórico e alertas com preços reais. Não sustenta uma comparação ampla entre lojas.
- Os preços são de lojas físicas. O link da oferta abre o registro no Open Prices, não uma página de compra.
- O `robots.txt` do site desautoriza robôs em `/api/`, enquanto a documentação oficial convida a usar a API. A coleta aqui é um cliente da API, com intervalo de horas entre execuções. Confirme com o Open Food Facts antes de um uso público ou intenso.
- Antes de publicar o app, mostre o crédito "Open Prices, Open Food Facts, ODbL" e avalie a licença ao combinar esses dados com outra fonte.

## Regras do adaptador

- Consulta os registros dos últimos 90 dias, ordenados pelo ID.
- Cada par de código de barras e loja é um anúncio. O ID do registro vira `price:<id>`: reler a fonte não duplica o histórico.
- Um registro por quilo, duplicado, sem loja, em outra moeda ou com preço inválido conta como item inválido e não entra no catálogo.
- Cupom fiscal vale como `in_stock`. Etiqueta de prateleira fica `unknown` e, por isso, não dispara alerta.
- A observação começa à meia-noite de São Paulo no dia informado, para não parecer mais nova do que é.
- Quem registrou o preço e a imagem do cupom não são lidos nem gravados.
- Um anúncio novo entra como `pending_review`. O preço só é gravado depois que um administrador [aprova o vínculo](CONTRATO_API.md#manutenção-do-catálogo) com a variante.

## Ligar a fonte

1. Configure o ambiente do servidor. Não há credencial.

   | Variável | Valor |
   | --- | --- |
   | `PRICEWATCH_OPEN_PRICES_ENABLED` | `true` |
   | `PRICEWATCH_OPEN_PRICES_USER_AGENT` | Nome do aplicativo e um contato público da equipe. |

2. Informe os limites do agendador, no ambiente ou em argumentos da aplicação:

   ```properties
   pricewatch.collector.sources.open-prices.interval=PT6H
   pricewatch.collector.sources.open-prices.max-run-duration=PT2M
   pricewatch.collector.sources.open-prices.request-timeout=PT20S
   pricewatch.collector.sources.open-prices.min-request-interval=PT2S
   pricewatch.collector.sources.open-prices.retry-base-delay=PT30S
   pricewatch.collector.sources.open-prices.retry-max-delay=PT30M
   pricewatch.collector.sources.open-prices.max-pages=5
   pricewatch.collector.sources.open-prices.max-items=200
   pricewatch.collector.sources.open-prices.max-attempts=3
   ```

3. Cadastre a fonte no banco. A validade de 30 dias é uma decisão do projeto, porque a comunidade registra preços com pouca frequência:

   ```sql
   INSERT INTO sources (code, name, enabled, validity_seconds, allowed_hosts, created_at, updated_at)
   VALUES ('open-prices', 'Open Prices (Open Food Facts, ODbL)', true, 2592000,
           ARRAY['prices.openfoodfacts.org'], now(), now());
   ```

4. Reinicie a API e confira `collector_runs`. Depois revise os anúncios em `GET /api/v1/admin/offers?mappingStatus=pending_review`.

## Diagnosticar

`GET /products/{id}/offers` traz `collection.status` e `collection.lastSuccessAt`. O último preço continua visível com a sua idade quando a fonte falha. Para ver a causa:

```sql
SELECT r.started_at, r.status, r.failure_category, r.items_pending_mapping, r.items_invalid
FROM collector_runs r JOIN sources s ON s.id = r.source_id
WHERE s.code = 'open-prices' ORDER BY r.started_at DESC LIMIT 10;
```

Resposta 401 ou 403 suspende a fonte. A [liberação](internal-captura.md#ativação-de-uma-fonte-autorizada) é manual, depois de corrigir a causa.

## Homologar com preços reais

O roteiro usa um PostgreSQL descartável, faz a coleta pela internet e verifica tudo por HTTP. Ele fica fora do `verify`, que só usa respostas controladas.

```bash
docker pull postgres:17.11
./mvnw -DskipTests package
python3 -Bu tools/open_prices_smoke.py
```

Com `--previous-jar <arquivo>`, instala primeiro a versão anterior, cria uma conta, faz backup e atualiza o mesmo banco. Em qualquer modo, o roteiro coleta os anúncios, aprova um vínculo pela API, espera três coletas, compara o histórico com uma consulta separada à fonte, confere alerta e notificação e restaura um backup em outro banco. O código de barras precisa ter preço nos últimos 90 dias; escolha outro com `--code`.

Resultado de 27/12/2026, atualizando da versão com o schema 7 para o 8:

| Verificação | Resultado |
| --- | --- |
| Anúncios reais aguardando revisão na primeira coleta | 20, sem nenhum preço gravado |
| Coletas concluídas | 4 |
| Histórico do código 0070847022206 | R$ 9,99 em 08/10/2026 ([registro 342989](https://prices.openfoodfacts.org/prices/342989)) e R$ 10,99 em 10/12/2026 ([registro 375568](https://prices.openfoodfacts.org/prices/375568)) |
| Coletas repetidas | Nenhuma observação duplicada |
| Alerta | Uma notificação interna |
| Backup restaurado | Mesmas contagens e mesmo histórico; a conta criada na versão anterior entrou normalmente |

O alerta do roteiro usa uma meta acima de qualquer preço, só para provar o disparo com o preço coletado. Nada aqui substitui a [homologação com o app](VALIDACAO_RELEASE.md).
