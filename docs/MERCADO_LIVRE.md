# Avaliação do Mercado Livre como fonte

Em 17 de dezembro de 2026, uma consulta ao endpoint oficial de anúncio sem token retornou HTTP 403. O DevCenter descreve as APIs como integrações para vendedores gerenciarem os próprios dados. Novos aplicativos passam por análise antes de obter tokens. O PriceWatch precisa de autorização para o escopo exato de exibição, comparação e retenção de preços. [Criação de aplicativo](https://developers.mercadolivre.com.br/crie-uma-aplicacao-no-mercado-livre) · [Termos do programa](https://developers.mercadolivre.com.br/pt_br/termos-e-condicoes)

## Prova de acesso

1. Use um aplicativo habilitado no DevCenter e uma conta vendedora autorizada no OAuth. Solicite acesso de leitura aos recursos de publicações e preços. [OAuth](https://developers.mercadolivre.com.br/pt_br/obtencao-do-access-token) · [Permissões](https://developers.mercadolivre.com.br/pt_br/permissoes-funcionais)
2. Configure o token no ambiente local por meio do seu gerenciador de segredos. Em um terminal Bash interativo, `read -rs MERCADO_LIVRE_ACCESS_TOKEN` e `export MERCADO_LIVRE_ACCESS_TOKEN` permitem informá-lo sem eco. Execute a partir da raiz do backend, substituindo o exemplo por um ID do vendedor autorizado.

   ```bash
   python3 tools/verify-mercado-livre.py MLB123456789
   unset MERCADO_LIVRE_ACCESS_TOKEN
   ```

3. Guarde a saída sanitizada. O script verifica a conta em `/users/me`, confirma a autoria do anúncio e tenta ler o preço do canal marketplace em `/items/{id}/sale_price`. Mostra somente data, fonte, moeda e centavos. Não segue redirecionamentos, não grava no PriceWatch e não imprime a resposta bruta. [Endpoint oficial de preços](https://developers.mercadolivre.com.br/pt_br/autenticacao-e-autorizacao/api-de-precos)

Um HTTP 401 exige revisar a validade do token. HTTP 403 exige revisar a aprovação, o consentimento e os recursos permitidos para o aplicativo. Em HTTP 429, aguarde o prazo informado pelo provedor antes de repetir.

## Critérios para ligar o coletor

Registre a autorização do escopo, a consulta bem-sucedida, os limites de frequência e as condições de retenção. Comece por anúncios aprovados e vinculados a variantes e vendedores no catálogo. Use o preço corrente do canal confirmado, preserve BRL e registre frete como desconhecido até haver cotação aplicável. A associação e a validade da observação seguem o [contrato do coletor](internal-captura.md).

A prova de leitura cobre o vínculo entre o vendedor e o anúncio consultado. Registre as condições de uso na [BE-027](https://github.com/GenissonEmilio/pricewatch-backend/issues/24) e a captura automática com a API real na [BE-028](https://github.com/GenissonEmilio/pricewatch-backend/issues/26) e na [BE-030](https://github.com/GenissonEmilio/pricewatch-backend/issues/27).

### Configurar o ambiente de homologação

1. Use um banco de homologação. Cadastre a fonte `mercado-livre` com os hosts exatos `api.mercadolibre.com` e `produto.mercadolivre.com.br` e a validade aprovada para os dados. Aprove o vínculo entre cada anúncio autorizado, seu vendedor e a variante correspondente. Uma oferta descoberta sem essa associação fica pendente de revisão.
2. Configure as variáveis abaixo no ambiente do servidor. O token OAuth de leitura fica em um arquivo regular fora do projeto, com acesso restrito ao usuário da API. O adaptador lê o arquivo a cada página. Ao renovar a autorização pelo fluxo oficial, substitua esse arquivo atomicamente. Configure a renovação antes de manter a coleta ligada por mais tempo que a validade do token.

   | Variável | Valor |
   | --- | --- |
   | `PRICEWATCH_MERCADO_LIVRE_ENABLED` | `true` após a homologação. O padrão é `false`. |
   | `PRICEWATCH_MERCADO_LIVRE_SELLER_ID` | Identificador numérico do vendedor autorizado, conferido em `/users/me`. |
   | `PRICEWATCH_MERCADO_LIVRE_LISTING_IDS` | IDs de anúncios próprios autorizados, separados por vírgulas, no formato `MLB123456789`. |
   | `PRICEWATCH_MERCADO_LIVRE_ACCESS_TOKEN_FILE` | Caminho absoluto do arquivo que contém somente o token de acesso. |

3. Configure `pricewatch.collector.sources.mercado-livre` com os limites autorizados na [configuração do agendador](internal-captura.md#ativação-de-uma-fonte-autorizada). Cada página cobre um anúncio e pode fazer até três consultas autenticadas no mesmo orçamento de tempo. Conte essa rajada no limite de requisições e mantenha a lista de anúncios dentro dos limites de itens e páginas da execução.
4. Habilite a fonte no banco e inicie o Spring Boot. Aguarde um ciclo agendado e confira `collector_runs` para o código `mercado-livre`. Registre a execução bem-sucedida, o identificador da variante e o preço em centavos da observação em `price_snapshots` com origem `collector`. Confirme a correspondência com o preço lido no canal marketplace. Uma nova leitura pode obter o mesmo preço do anúncio.

Em caso de HTTP 401 ou 403, verifique a autorização e o arquivo do token antes de liberar a suspensão conforme o [contrato do coletor](internal-captura.md#ativação-de-uma-fonte-autorizada). Uma captura de demonstração ou resposta controlada cobre apenas a lógica local.
