# Escopo funcional do PriceWatch

## Primeira versão utilizável

- Conta real com login, renovação e encerramento de sessão.
- Catálogo de produtos e variantes; ofertas por loja/vendedor com origem, moeda, URL, disponibilidade e data de observação.
- Busca e comparação das ofertas elegíveis, com paginação e tratamento de preço desatualizado.
- Histórico real por oferta e período; o preço anterior não recebe falsamente a data da captura nova.
- Alvos de preço por produto, com criação/edição/pausa/reativação/exclusão e isolamento por usuário.
- Notificações internas persistidas e estado de leitura; ciclo e intervalo mínimo evitam mensagens repetidas.
- Fonte real validada e atualizações periódicas com limites, novas tentativas e exclusão de execuções concorrentes.
- Configuração de operação, migrações preservando dados, verificações automatizadas, logs sem segredos e instalação reproduzível.

## Critérios para dados de preço

Produto e oferta têm identidades distintas. Cor, armazenamento, condição, kits e outros atributos relevantes fazem parte da equivalência. Correspondência incerta é revisada antes de entrar na comparação; igualdade de títulos não basta.

Cada preço informa origem e datas. BRL é o escopo inicial; moeda diferente exige uma regra explícita antes de entrar na comparação. Preço do produto e frete ficam separados; total só é mostrado quando a condição de entrega for conhecida. Não inferir frete grátis de um campo ausente.

Se o provedor falhar, manter o último dado com sua idade e estado ou informar indisponibilidade. Preço vencido não dispara novo alerta de queda. O período de validade e a frequência de coleta dependem da fonte homologada em BE-027.

A escrita manual de preço serve para suporte e reprocessamento. A primeira versão depende do coletor automático configurado com uma fonte de acesso real. Fixtures só servem ao desenvolvimento e aos testes e não contam como integração em funcionamento.

## Incremento posterior

Push entra em M4, após o fluxo persistido estar estável, com permissão do usuário e registro seguro do dispositivo. A notificação interna continua existindo quando o provedor de push falhar.

Pagamento, checkout, recomendações por IA, vários provedores simultâneos e um painel administrativo móvel não são requisitos da primeira versão. A manutenção de catálogo e mapeamentos pode usar endpoints administrativos documentados. A arquitetura deve permitir adicionar outro provedor sem alterar as telas ou as regras centrais.

## Decisões da equipe

React Native com Expo e TypeScript no app, Java 21 com Spring Boot na API, PostgreSQL com Spring Data JPA/Hibernate e migrações Flyway. Uma API modular e a coordenação persistida do coletor atendem o início do produto; infraestrutura adicional precisa de uma necessidade medida. Versões e hospedagem são fechadas nas issues de fundação e operação.

Estas decisões e o backlog versionado em novembro de 2026 substituem as limitações orientadas à avaliação dos planos anteriores. Documentação exigida para operar, testar e manter o produto continua fazendo parte das tarefas.
