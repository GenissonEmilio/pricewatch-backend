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

A prova de leitura de um vendedor cobre somente o acesso àquele anúncio. A coleta periódica com anúncios autorizados e a publicação do histórico ainda precisam da homologação da fonte e do adaptador. [BE-027](https://github.com/GenissonEmilio/pricewatch-backend/issues/24) · [BE-028](https://github.com/GenissonEmilio/pricewatch-backend/issues/26) · [BE-030](https://github.com/GenissonEmilio/pricewatch-backend/issues/27)
