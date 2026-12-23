# Demonstração acadêmica com coleta pela API

O PriceWatch consulta um [catálogo HTTPS com produtos fictícios](https://genissonemilio.github.io/pricewatch-catalogo-demo/) hospedado no GitHub Pages. O agendador Spring Boot busca o [JSON da fonte](https://genissonemilio.github.io/pricewatch-catalogo-demo/catalogo.json) e usa o mesmo fluxo de captura, PostgreSQL, histórico e avaliação de alertas do aplicativo. As ofertas indicam a origem **Catálogo fictício PriceWatch**. O [repositório público da fonte](https://github.com/GenissonEmilio/pricewatch-catalogo-demo) contém a página e o JSON de demonstração.

## Rodar a demonstração

Use JDK 21 ou mais recente, Python 3 e Docker. O roteiro usa a imagem local `postgres:17.11`. Se necessário, obtenha a imagem com `docker pull postgres:17.11`.

```bash
./mvnw -DskipTests package
python3 -Bu tools/catalogo_demo_smoke.py --keep
```

No notebook do projeto, use o limitador para os dois comandos.

```bash
/home/genissonemilio/.local/bin/codex-build -- ./mvnw -DskipTests package
/home/genissonemilio/.local/bin/codex-build --memory-mib 1024 -- python3 -Bu tools/catalogo_demo_smoke.py --keep
```

O roteiro sobe a API em `http://127.0.0.1:13031/api/v1`, cria duas variantes aprovadas em um PostgreSQL descartável e aguarda duas rodadas automáticas. Ao terminar, imprime a URL do detalhe e do histórico. **Enter** encerra a execução e remove o ambiente de teste. Sem `--keep`, o roteiro encerra assim que concluir as verificações.

No frontend, deixe `EXPO_PUBLIC_API_TRANSPORT` vazio e aponte `EXPO_PUBLIC_API_URL` para essa API. No Android ligado por USB, use `adb reverse tcp:13031 tcp:13031` e abra o build pelo Metro. Para testar o frontend web, defina `CORS_ORIGINS` no processo que inicia o roteiro com a origem exata do Metro, como `http://127.0.0.1:8081`.

## Repetir a queda de preço

No repositório da fonte, edite `catalogo.json` na branch `main` e publique inicialmente o fone a 12.000 centavos. Execute o roteiro com `--initial-price 12000 --await-price 9000 --target 10000 --keep`. Depois de aparecer `CAPTURA INICIAL CONFIRMADA`, publique os 9.000 centavos. Aguarde o deployment do GitHub Pages. A execução confirma o novo preço, as duas observações no histórico e uma notificação interna para a meta de R$ 100. Se o deploy ou o cache do provedor atrasar a atualização, espere o novo preço aparecer no JSON antes de tentar outra rodada.

## Configuração da fonte

O adaptador só é registrado com `PRICEWATCH_CATALOGO_DEMO_ENABLED=true`. A API usa `https://genissonemilio.github.io/pricewatch-catalogo-demo/catalogo.json` por padrão. Para apontar para outra hospedagem, configure `PRICEWATCH_CATALOGO_DEMO_URL` com a URL HTTPS do JSON e autorize o host na fonte `catalogo-demo` no banco. A fonte precisa estar habilitada e ter uma janela de validade e limites de execução em `pricewatch.collector.sources.catalogo-demo`. O roteiro configura esses valores automaticamente para o banco descartável.

A migração V7 troca o host antigo pelo do GitHub Pages nas fontes `catalogo-demo` que o usavam. O histórico preserva os endereços observados em cada captura. Se a fonte ficou suspensa após uma falha anterior, confira a nova URL e siga o [procedimento de retomada do coletor](internal-captura.md#ativação-de-uma-fonte-autorizada).

O documento JSON usa `schemaVersion=1`, `synthetic=true` e `offers` com IDs estáveis de anúncio e vendedor, nome da loja, preço inteiro em centavos, moeda BRL e disponibilidade. A fonte fictícia é independente do [adaptador do Mercado Livre](MERCADO_LIVRE.md), que ainda depende de OAuth e autorização do provedor.
