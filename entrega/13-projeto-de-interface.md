# 13. Projeto de interface

O aplicativo foi projetado para celular, em uma coluna, com três abas fixas. O catálogo abre sem conta. A pessoa só precisa entrar quando cria um alerta ou consulta os seus dados.

## Mapa de navegação

```mermaid
flowchart TD
    I([Abrir o aplicativo]) --> W{A API está pronta?}
    W -- Não --> S[Espera do servidor] --> W
    W -- Sim --> C[Catálogo]
    C <--> M[Monitoramento]
    M <--> N[Notificações]
    C --> P[Produto e ofertas]
    P --> H[Histórico de preços]
    P --> L([Site da loja])
    P --> A[Criar alerta]
    C --> A
    M --> E[Editar alerta]
    M --> X[Confirmar exclusão]
    N --> P
    C --> U[Minha conta]
    A -. sem sessão .-> G[Entrar]
    U -. sem sessão .-> G
    G <--> R[Criar conta]
    G --> U
```

Tocar em um aviso recebido no celular abre direto a tela do produto.

## Wireframes

Os wireframes resumem a estrutura de cada tela, sem cores ou ilustrações.

**Consulta de produtos**

![Wireframes do catálogo, do produto e do histórico](wireframes/consulta.svg)

**Alertas e notificações**

![Wireframes de criar alerta, monitoramento e notificações](wireframes/monitoramento.svg)

**Conta**

![Wireframes do cadastro com erros e da entrada](wireframes/conta.svg)

## Telas do protótipo

As imagens foram feitas em 29/12/2026 com o aplicativo aberto no navegador em tamanho de celular, ligado à API e ao banco criado pelos [arquivos SQL](sql/README.md). Os dados são fictícios.

### Consulta

| Catálogo | Busca e filtros | Produto |
| --- | --- | --- |
| <img src="telas/catalogo.png" width="250" alt="Catálogo com busca, categorias e cartões de produto"> | <img src="telas/busca.png" width="250" alt="Busca por celular com campos de preço mínimo e máximo"> | <img src="telas/produto.png" width="250" alt="Produto com o melhor preço e o botão para criar alerta"> |

| Ofertas por loja | Histórico | Produto sem preço |
| --- | --- | --- |
| <img src="telas/ofertas.png" width="250" alt="Ofertas de três lojas, com a menor em destaque"> | <img src="telas/historico.png" width="250" alt="Gráfico de preços dos últimos 30 dias"> | <img src="telas/sem-preco.png" width="250" alt="Produto sem preço válido"> |

### Alertas

| Criar alerta | Monitoramento | Editar alerta |
| --- | --- | --- |
| <img src="telas/novo-alerta.png" width="250" alt="Formulário com o preço desejado"> | <img src="telas/monitoramento.png" width="250" alt="Lista de alertas com preço desejado e atual"> | <img src="telas/editar-alerta.png" width="250" alt="Edição do preço desejado"> |

| Confirmar exclusão | Notificações | Espera do servidor |
| --- | --- | --- |
| <img src="telas/excluir-alerta.png" width="250" alt="Pergunta antes de excluir o alerta"> | <img src="telas/notificacoes.png" width="250" alt="Notificações lida e não lida"> | <img src="telas/espera.png" width="250" alt="Aviso de que o servidor está iniciando"> |

### Conta

| Validação do cadastro | Entrar | Minha conta | Monitoramento sem conta |
| --- | --- | --- | --- |
| <img src="telas/cadastro-validacao.png" width="200" alt="Cadastro com mensagem de erro em cada campo"> | <img src="telas/login.png" width="200" alt="Entrada com e-mail e senha"> | <img src="telas/conta.png" width="200" alt="Dados e atalhos da conta"> | <img src="telas/sem-conta.png" width="200" alt="Convite para entrar ou criar conta"> |

## Formulários e validações

| Formulário | Campo | Regra | Mensagem |
| --- | --- | --- | --- |
| Cadastro | Nome | De 2 a 120 caracteres | Informe um nome de 2 a 120 caracteres. |
| Cadastro | E-mail | Formato válido e não repetido | Informe um e-mail válido. |
| Cadastro | Senha | De 12 a 128 caracteres | Use uma senha de 12 a 128 caracteres. |
| Cadastro | Confirmação | Igual à senha | Confirme a senha. |
| Entrar | E-mail e senha | Conta existente | E-mail ou senha inválidos. |
| Filtros | Faixa de preço | Mínimo até o máximo | O preço mínimo deve ser menor ou igual ao máximo. |
| Alerta | Preço desejado | Maior que zero | Mensagem junto do campo, sem enviar o formulário |

## Estados das telas

| Estado | O que a pessoa vê |
| --- | --- |
| Carregando | Texto que diz o que está sendo carregado |
| Lista vazia | Explicação e o próximo passo |
| Falha de conexão | Mensagem e botão para tentar de novo, mantendo o que já foi carregado |
| Preço vencido ou sem estoque | Oferta identificada como fora da comparação |
| Sessão encerrada | Pedido para entrar de novo |
| Servidor iniciando | Tempo de espera e nova tentativa automática |

## Responsividade

A mesma tela foi conferida em 360, 412 e 768 pontos de largura, sem rolagem horizontal da página.

| 360 pontos | 768 pontos |
| --- | --- |
| <img src="telas/largura-360.png" width="240" alt="Catálogo em tela pequena"> | <img src="telas/largura-768.png" width="420" alt="Catálogo em tela larga"> |

## Padrões visuais

| Elemento | Definição |
| --- | --- |
| Cor de ação | Roxo `#5B45E8`, usado em botões e seleção |
| Destaque de preço | Verde-limão `#D6F74C`, usado no menor preço e na meta atingida |
| Fonte | Plus Jakarta Sans |
| Botões e campos | Altura mínima de 48 pontos |
| Exclusão | Vermelho e confirmação obrigatória |
