# 6. Requisitos funcionais

Cada requisito tem um código único, usado também na [matriz de rastreabilidade](16-rastreabilidade.md). As regras estão no [catálogo de regras de negócio](08-regras-de-negocio.md).

| Código | Requisito | Descrição | Atores | Prioridade | Regras |
| --- | --- | --- | --- | --- | --- |
| RF001 | Cadastrar conta | Criar conta de consumidor com nome, e-mail e senha. | Visitante | Alta | RN001, RN002 |
| RF002 | Autenticar | Entrar com e-mail e senha. | Consumidor, administrador | Alta | RN003 |
| RF003 | Renovar sessão | Trocar o token de renovação por uma nova sessão, sem pedir a senha. | Consumidor, administrador | Alta | RN003 |
| RF004 | Encerrar sessão | Invalidar a sessão no servidor e apagar os dados de acesso do celular. | Consumidor, administrador | Média | RN003 |
| RF005 | Consultar a conta | Mostrar nome e e-mail da pessoa conectada. | Consumidor, administrador | Média | RN004 |
| RF006 | Listar o catálogo | Listar categorias e produtos publicados, em páginas. | Todos | Alta | RN011 |
| RF007 | Buscar e filtrar produtos | Buscar por trecho do nome, categoria e faixa de preço. | Todos | Alta | RN006, RN011 |
| RF008 | Consultar produto | Mostrar os dados do produto e o menor preço válido. | Todos | Alta | RN005, RN006 |
| RF009 | Comparar ofertas | Listar as ofertas do mesmo produto com loja, frete, disponibilidade e validade. | Todos | Alta | RN006, RN007, RN019 |
| RF010 | Abrir a loja | Abrir o endereço do anúncio no navegador. | Todos | Média | RN007 |
| RF011 | Consultar histórico | Mostrar os preços observados em 30, 60 ou 90 dias, por loja. | Todos | Alta | RN008 |
| RF012 | Criar alerta | Registrar o preço desejado para um produto. | Consumidor | Alta | RN012, RN013 |
| RF013 | Consultar alertas | Listar os alertas da pessoa com preço desejado e preço atual. | Consumidor | Alta | RN004 |
| RF014 | Editar alerta | Alterar o preço desejado. | Consumidor | Alta | RN013, RN016 |
| RF015 | Pausar e reativar alerta | Suspender e retomar o acompanhamento. | Consumidor | Média | RN016 |
| RF016 | Excluir alerta | Remover o alerta após confirmação. | Consumidor | Média | RN017 |
| RF017 | Avaliar alertas | Comparar o menor preço válido com os alertas a cada novo preço. | Coletor, administrador | Alta | RN006, RN014, RN015, RN016 |
| RF018 | Consultar notificações | Listar as notificações e marcá-las como lidas. | Consumidor | Alta | RN004, RN015 |
| RF019 | Enviar aviso ao celular | Enviar a notificação aos celulares com sessão aberta. | Serviço Expo | Média | RN022 |
| RF020 | Registrar celular | Vincular ou desvincular o celular da sessão. | Consumidor | Média | RN022 |
| RF021 | Manter o catálogo | Cadastrar e atualizar categorias, produtos e lojas. | Administrador | Média | RN004, RN010, RN011 |
| RF022 | Revisar anúncio | Aprovar, rejeitar ou devolver para revisão o vínculo com um produto. | Administrador | Média | RN007, RN009 |
| RF023 | Registrar preço | Gravar um preço comprovado, com motivo. | Administrador | Baixa | RN008, RN018 |
| RF024 | Coletar preços | Buscar preços nas fontes habilitadas em intervalos definidos. | Coletor | Alta | RN008, RN018, RN020, RN021 |
| RF025 | Informar a situação da API | Dizer se a API está pronta, para o aplicativo mostrar a espera. | Todos | Média | - |

O [contrato da API](../docs/openapi.yaml) detalha as rotas, os campos e os códigos de resposta que atendem a esses requisitos.
