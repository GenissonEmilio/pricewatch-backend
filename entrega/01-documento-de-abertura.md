# 1. Documento de abertura

- **Projeto:** PriceWatch, comparador e monitor de preços
- **Disciplina:** Projeto Integrador 2026/02, Sistemas de Informação, IFS
- **Professor:** George Leite
- **Equipe:** Genisson Emilio, Felipe Menezes, José Herbert e José Augusto

## Problema

Quem quer comprar um produto pela internet costuma abrir várias lojas, anotar preços e repetir a pesquisa nos dias seguintes. O trabalho é manual e deixa três dúvidas:

- O preço de hoje é bom, ou já esteve mais baixo?
- As lojas estão vendendo exatamente o mesmo produto?
- Quando o preço vai chegar ao valor que a pessoa pode pagar?

## Justificativa

Sem histórico e sem aviso, a pessoa decide com pouca informação ou perde a queda de preço. Um aplicativo que reúne ofertas do mesmo produto, guarda o histórico e avisa quando o preço desejado aparece reduz essa repetição. O tema também exercita os conteúdos do curso: análise de processo, requisitos, banco de dados relacional, API, aplicativo e testes.

## Objetivo geral

Desenvolver um aplicativo de celular que compare ofertas do mesmo produto, mostre o histórico de preços e avise o usuário quando o preço desejado for atingido.

## Objetivos específicos

1. Permitir cadastro e acesso seguro à conta.
2. Oferecer catálogo com busca, categorias e faixa de preço.
3. Comparar apenas ofertas da mesma variante do produto.
4. Guardar cada preço observado, com data e origem.
5. Avaliar os alertas a cada novo preço e avisar sem repetição.
6. Documentar e testar o sistema, com rastreabilidade entre histórias, requisitos e testes.

## Público-alvo

Consumidores que compram pela internet e preferem esperar por um preço melhor. Um segundo público, interno, é o administrador que mantém o catálogo.

## Escopo

| Incluído | Descrição |
| --- | --- |
| Conta | Cadastro, entrada, renovação da sessão e saída |
| Catálogo | Produtos, categorias, busca, filtros e paginação |
| Comparação | Ofertas da mesma variante, com loja, frete e disponibilidade |
| Histórico | Preços dos últimos 30, 60 ou 90 dias, por loja |
| Alertas | Criar, consultar, editar, pausar, reativar e excluir |
| Avisos | Notificação dentro do app e aviso no celular Android |
| Administração | Manutenção do catálogo e revisão de anúncios pela API |
| Coleta | Captura automática de preços em fontes autorizadas |

## Fora do escopo

- Pagamento ou compra dentro do aplicativo.
- Recuperação de senha e entrada com redes sociais.
- Telas de administração: essas funções existem só na API.
- Publicação em loja de aplicativos e versão para iPhone.

## Limitações

- A demonstração usa produtos e preços fictícios. A API também tem um adaptador para o Open Prices, uma base pública de preços reais, que vem desligado.
- A hospedagem é gratuita. A API adormece após 15 minutos sem uso e leva cerca de dois minutos para voltar. O aplicativo mostra uma tela de espera nesse período.
- O sistema avisa sobre preços observados. Ele não garante que a loja manterá o preço até a compra.

## Tecnologias

| Parte | Tecnologia |
| --- | --- |
| Aplicativo | React Native, Expo e TypeScript |
| API | Java 21 e Spring Boot |
| Banco de dados | PostgreSQL 17, com migrações Flyway |
| Hospedagem | Render (API) e Supabase (banco) |
