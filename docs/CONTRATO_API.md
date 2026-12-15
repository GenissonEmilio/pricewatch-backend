# Contrato da API PriceWatch

O [OpenAPI 3.1](openapi.yaml) define rotas, parâmetros, corpos, respostas e exemplos da BE-003. A extensão `x-implementation` distingue as operações planejadas da resposta de saúde entregue pela BE-001. Com a fundação aplicada, `GET /api/v1/health` retorna `{"data":{"status":"ok"}}`. A verificação de prontidão com PostgreSQL está planejada. As demais operações e os parâmetros abaixo são propostas para revisão por B2, F1 e F2. Os exemplos usam dados fictícios para desenvolvimento e testes.

## Convenções HTTP

- O prefixo é `/api/v1`. IDs são UUIDs, instantes usam ISO 8601 UTC com sufixo `Z` e valores monetários usam inteiros na menor unidade da moeda. BRL é a moeda comparada no MVP.
- Um recurso vem em `data`. Listas usam `data` e `meta` com `page`, `pageSize` e `total` após os filtros. A primeira página é 1 e o tamanho padrão é 20, com máximo 50. Páginas além do fim retornam `200` com lista vazia e o total filtrado.
- Entradas inválidas retornam `400`; corpos JSON rejeitam campos desconhecidos. Erros usam `error.code`, `error.message` e, quando aplicável, `error.fields`, uma lista de pares `field` e `message`. O app toma decisões por `code`, pois a mensagem pode variar. Conflitos de integridade ou idempotência retornam `409`.
- Catálogo, saúde, cadastro e login são públicos. Refresh e logout recebem `refreshToken` no corpo JSON. `GET /users/me`, alertas, notificações e administração usam `Authorization: Bearer <accessToken>`. Token ausente, inválido ou vencido retorna `401`; uma conta autenticada sem papel administrativo recebe `403` nas rotas de administração. Recurso ausente, de outro usuário ou fora da variante consultada retorna o mesmo `404`.

## Conta e sessão

- O cadastro apara nome e e-mail, normaliza o e-mail para minúsculas, valida os limites no OpenAPI e cria uma conta `consumer`. A senha é validada sem aparar caracteres. A resposta `201` traz somente a conta. E-mail duplicado após normalização retorna `EMAIL_ALREADY_REGISTERED`; o login é a etapa seguinte.
- Login e refresh devolvem o mesmo formato de sessão, com JWT de acesso por **15 minutos** e token opaco de renovação com expiração absoluta de **30 dias** a partir do login. Cada login abre uma sessão independente. O servidor guarda somente o hash do refresh token e registra o histórico de rotações até a expiração da família. O app guarda os tokens no armazenamento seguro e nunca os inclui em URLs.
- Uma rotação consome o token apresentado e emite o novo na mesma transação. O servidor serializa as rotações da mesma sessão. Se o token consumido for reapresentado enquanto a família estiver ativa, a primeira rotação pode ter respondido com sucesso. A segunda recebe `401 INVALID_REFRESH_TOKEN` e revoga a família, inclusive o token recém-emitido. O app serializa renovações e volta ao login quando o resultado da rotação se perde ou o servidor rejeita o token. O login retorna `401 INVALID_CREDENTIALS` sem distinguir conta ausente de senha incorreta.
- Logout recebe o refresh token e, se reconhecido, revoga a família. Para um token no formato previsto, a resposta é sempre `204`, inclusive se a sessão já terminou. O app apaga os tokens locais. Um JWT já emitido pode continuar válido até seu vencimento. Cadastro, login, refresh e logout aceitam `429` com `Retry-After` em segundos.

## Catálogo, ofertas e histórico

- Cada `productId` identifica uma variante publicada. Cor, memória, armazenamento, condição e kits entram na equivalência quando se aplicarem. B2 fecha as chaves por categoria em BE-029. Só entram na comparação anúncios com mapeamento aprovado. A chave do anúncio é `(sourceCode, listingExternalId, sellerExternalId)`. Quando a fonte não informa `sellerExternalId`, a chave usa a string vazia nessa posição. Se o identificador do vendedor aparecer em uma captura posterior, a associação com o anúncio já cadastrado exige revisão e preserva o histórico. Marca, vendedor e provedor representam entidades distintas.
- Cada oferta traz a última observação aceita com origem, URL HTTPS validada para a fonte, vendedor, moeda, disponibilidade e timestamps. `fetchedAt` é o instante da consulta real. `observedAt` usa o tempo confiável fornecido pelo provedor (`observedAtBasis=provider`). Quando o provedor devolve o preço corrente sem timestamp próprio, a hora da consulta real pode ser usada (`observedAtBasis=fetched`), conforme a homologação. Dados antigos, erros e reprocessamentos mantêm os timestamps originais.
- A observação é fresca enquanto `agora < validUntil`, calculado como `observedAt + validadeDaFonte` no momento da captura. Uma oferta elegível exige mapeamento ativo, disponibilidade `in_stock`, preço positivo, BRL e observação fresca. Uma observação mais antiga entra no histórico sem substituir a atual. Empate temporal usa `fetchedAt` e depois o ID da captura, com ordenação definida pela persistência. Após falha transitória, a oferta conserva a última observação e fica expirada quando a validade termina. Uma indisponibilidade explicitamente informada pela fonte atualiza a oferta quando aceita.
- Frete desconhecido usa `shipping.status=unknown`. Uma cotação explícita usa `quoted`, com `amountCents`, `totalCents=priceCents+amountCents` e a condição de entrega em `deliveryScope`. Frete grátis é cotação explícita de zero. Ordenação, faixa de preço e alvo usam o valor do item; frete e total são informativos. Uma moeda diferente de BRL continua identificada e fica fora da comparação.
- `GET /products` filtra por `q`, `categoryId` e limites inclusivos em centavos. O menor preço elegível do item determina inclusão e ordem, com desempate por ID da oferta na escolha do menor e por `productId` na listagem. Com filtro de preço, produtos sem oferta elegível ficam fora do resultado. Sem esse filtro, aparecem ao fim com `lowestEligiblePrice: null`. O total conta variantes. Um ID válido sem produto publicado retorna `404`.
- O histórico lista observações em `[agora - days × 24h, agora]`, por `observedAt` e ID decrescentes. O app agrupa por `offerId` para desenhar séries da mesma oferta, ou usa o filtro `offerId`. Capturas sem preço representam ausência de dado e não viram pontos de valor zero. O histórico preserva preço, moeda, loja e origem registrados em cada captura. Sem pontos, a lista é vazia.

## Alertas e notificações

- Há um alerta por par usuário × variante, inclusive quando pausado. O usuário vem do token e o produto é imutável. Criação começa ativa; alvos são de **1 a 2.147.483.647 centavos**. Repetir a criação retorna `409 ALERT_ALREADY_EXISTS`. Alertas e notificações são visíveis apenas ao dono. A exclusão do alerta preserva notificações já emitidas.
- Uma criação, mudança efetiva de alvo ou reativação arma a avaliação. Repetir o mesmo PATCH preserva estado e timestamps. Pausar impede avaliação; se preço e status mudarem juntos, vale o estado final. A primeira avaliação acontece na próxima atualização corrente aceita para o produto, inclusive quando a observação vem de outra loja. Consultas HTTP, passagem do tempo e replay idempotente não disparam avaliação.
- Com alerta ativo e armado, menor preço elegível **menor ou igual** ao alvo gera uma notificação e desarma a regra. Uma nova avaliação com menor preço **acima** do alvo rearma. Ausência de preço elegível, falha da fonte e expiração não rearmam nem disparam a regra.
- O intervalo mínimo proposto é **24 horas**, configurável em BE-011. Alterações de alvo e reativação preservam `lastTriggeredAt`. Se uma atualização atende ao alvo durante o intervalo, o alerta permanece armado. A próxima atualização corrente que ainda atenda ao alvo após o intervalo pode disparar. Estado e notificação são persistidos juntos.
- Uma notificação grava o preço, alvo, moeda, IDs e instante da observação usados no disparo. `readAt: null` representa uma notificação não lida. O PATCH de leitura mantém o primeiro instante de leitura em chamadas repetidas. Push e registro de dispositivos ficam na BE-032.

## Captura e operação

- A [interface entre módulos](internal-captura.md) descreve coletor periódico, acesso à fonte, normalização, idempotência e transação. O [modelo de dados](MODELO_DADOS.md) define as tabelas, chaves, índices e retenção que sustentam essas regras.
- Uma captura administrativa exige `Idempotency-Key`, observação documentada e motivo para auditoria. A fonte e o vendedor vêm do mapeamento existente. O servidor valida URL, moeda, datas e frete, inclusive `observedAt ≤ fetchedAt ≤ agora`, antes de persistir. Quando `observedAtBasis=fetched`, os dois instantes são iguais. Reprocessar exige a observação original; erros do provedor não produzem observações.
- A primeira gravação devolve `201`. Repetir a mesma chave com conteúdo normalizado idêntico devolve `200` e a captura original. Conteúdo diferente para a mesma chave retorna `409 IDEMPOTENCY_CONFLICT`. O escopo da chave administrativa é a oferta, independentemente do administrador; a chave interna do coletor usa um espaço separado e identifica uma observação da fonte.
- BE-029 fecha manutenção de produtos, lojas e mapeamentos sob papel de administração. Essas operações preservam o vínculo histórico e tratam correspondências incertas como pendentes para revisão. Os endpoints dessa manutenção serão detalhados com B2.

## Conferência

```sh
npm ci --prefix tools/contract
npm run check --prefix tools/contract
```

A validação automatizada verifica OpenAPI, referências e exemplos de parâmetros, requisições e respostas, e cobre formas inválidas e conflitos representados no contrato. Os testes HTTP da BE-001 verificam a resposta executável de saúde. Autorizações, concorrência e rollback dependem dos testes das respectivas implementações com PostgreSQL. A consulta real via provedor pertence a BE-027/BE-033; a comprovação pelo app real fica no [checklist da versão integrada](VALIDACAO_RELEASE.md). BE-023/BE-024 validam o backend por HTTP, sem depender de telas prontas.
