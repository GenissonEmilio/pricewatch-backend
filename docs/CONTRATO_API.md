# Contrato inicial da API PriceWatch

## Convenções

Prefixo `/api/v1`; UUID como string; centavos inteiros nos campos monetários; BRL no primeiro provedor; datas ISO 8601 em UTC. A interface formata os valores no dispositivo. Nunca enviar token, credencial da fonte ou segredo como parâmetro de navegação.

Objeto único em `data`; listagem em `data` e `meta` com `page`, `pageSize` e `total`. Página começa em 1, tamanho padrão 20 e máximo 50. Erro contém `error.code`, `error.message` e, quando aplicável, `error.fields`. O contrato OpenAPI de BE-003 deverá fixar schemas, status e exemplos antes de cada integração.

## Operações previstas

| Método e rota | Uso | Responsável |
| --- | --- | --- |
| POST /auth/register | Nome, e-mail e senha; conta comum | B1 |
| POST /auth/login | Sessão com acesso e renovação | B1 |
| POST /auth/refresh | Rotação de refresh token conforme sessão | B1 |
| POST /auth/logout | Revogar renovação da sessão | B1 |
| GET /users/me | Conta autenticada sem hash de senha | B1 |
| GET /alerts | Listar inclusive pausados, com filtro de estado | B1 |
| POST /alerts | productId e targetPriceCents; identidade pelo token | B1 |
| PATCH /alerts/:id | Alterar alvo ou estado; não trocar produto | B1 |
| DELETE /alerts/:id | Excluir somente o próprio alerta | B1 |
| GET /notifications | Eventos persistidos do usuário | B1 |
| PATCH /notifications/:id/read | Marcar leitura idempotente | B1 |
| GET /categories | Categorias do catálogo | B2 |
| GET /products | Busca e paginação dos produtos elegíveis | B2 |
| GET /products/:id | Variante estável e resumo das ofertas | B2 |
| GET /products/:id/offers | Ofertas equivalentes com origem e validade | B2 |
| GET /products/:id/price-history | Capturas por período e oferta/loja | B2 |
| POST /admin/offers/:id/price-snapshots | Suporte e reprocessamento idempotente | B2 |
| Rotas /admin para catálogo e fontes | Manutenção e mapeamento em BE-029 | B2 |
| GET /health e readiness | Saúde da API; sem dados sensíveis | B1 |
| Registro/remoção de dispositivos | Contrato do incremento push em BE-032 | B1 |

## Campos de preço e busca

Produto: `id`, nome, atributos da variante, categoria e menor preço elegível. Oferta: `id`, `productId`, loja/vendedor, `priceCents`, `currency`, URL de origem, disponibilidade, fonte, `observedAt`, `fetchedAt` e validade. Não transformar marca em loja ou descartar moeda na importação.

Busca: `q`, `categoryId`, `minPriceCents`, `maxPriceCents`, `page` e `pageSize`. A faixa se aplica ao menor preço elegível do produto. Ordenação estável por preço e id; o total conta produtos, não linhas de ofertas. Histórico: `days=30|60|90`, com `offerId` opcional ou séries separadas na resposta.

## Conta e controle de acesso

JWT de acesso tem validade definida; refresh token é rotativo, com armazenamento seguro no servidor e no dispositivo. Logout revoga novas renovações. Definir concorrência de refresh, expiração, reutilização e sessões em BE-008; F1 usa o mesmo contrato.

400 para entrada inválida; 401 para autenticação inválida; 403 para papel insuficiente; 404 para recurso inexistente ou que não pertence ao usuário; 409 para conflito de integridade/idempotência. Cadastro público não escolhe papel administrativo. Consumers não escrevem capturas, catálogo ou mapeamentos.

## Coleta e alertas

Buscar a fonte fora de transações do banco. Persistir a captura e a mudança de estado do alerta/notificação de forma atômica. Uma chave de idempotência reutilizada com conteúdo diferente gera conflito; reenvio idêntico não cria outro histórico ou evento.

A condição do alerta considera a oferta recente e elegível de qualquer loja do produto. Persistir transições e um intervalo mínimo para evitar spam. A regra de rearmamento e os limites de alvo são fechados em BE-003/BE-011; não herdar automaticamente a política de uma mensagem única por versão dos planos anteriores.

## Contrato entre B1 e B2

B2 fornece `ProductPricingReader` e um adaptador de fonte normalizado. A execução agendada de B1 usa esse adaptador e coordena retentativas/lease. A persistência de captura de B2 recebe a avaliação de alertas de B1 com a mesma transação; não criar importação circular entre Catálogo e Alertas. Nenhum segredo de provedor chega ao app.

## Referências técnicas

- [OpenAPI no NestJS](https://docs.nestjs.com/openapi/introduction)
- [Agendamento no NestJS](https://docs.nestjs.com/techniques/task-scheduling)
- [Transações PostgreSQL](https://www.postgresql.org/docs/current/tutorial-transactions.html)
- [Push com Expo](https://docs.expo.dev/push-notifications/overview/)
