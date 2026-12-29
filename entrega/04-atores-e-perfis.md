# 4. Atores e perfis

| Ator | Tipo | Responsabilidade |
| --- | --- | --- |
| Visitante | Pessoa sem conta | Consultar catálogo, ofertas e histórico, e criar uma conta |
| Consumidor | Pessoa com conta (`consumer`) | Criar alertas e acompanhar notificações |
| Administrador | Pessoa com conta (`admin`) | Manter o catálogo, revisar anúncios e registrar preços |
| Coletor | Processo interno da API | Buscar preços nas fontes em intervalos definidos |
| Fonte de preços | Sistema externo | Informar anúncios, preços e disponibilidade |
| Serviço Expo | Sistema externo | Entregar os avisos ao celular |

O cadastro pelo aplicativo sempre cria um consumidor. Uma conta só vira administradora pelo script [`promover-admin.sql`](../tools/db/promover-admin.sql), executado por quem opera o banco.

## Permissões

| Ação | Visitante | Consumidor | Administrador | Coletor |
| --- | :---: | :---: | :---: | :---: |
| Consultar catálogo, ofertas e histórico | Sim | Sim | Sim | Não |
| Criar conta | Sim | Não | Não | Não |
| Consultar a própria conta | Não | Sim | Sim | Não |
| Gerenciar os próprios alertas | Não | Sim | Sim | Não |
| Ler as próprias notificações | Não | Sim | Sim | Não |
| Ver dados de outra pessoa | Não | Não | Não | Não |
| Manter categorias, produtos e lojas | Não | Não | Sim | Não |
| Aprovar o vínculo de um anúncio | Não | Não | Sim | Não |
| Registrar preço | Não | Não | Sim, com motivo | Sim |

## Interações

```mermaid
flowchart LR
    V((Visitante)) --> C1[Consultar catálogo]
    V --> C2[Criar conta]
    C((Consumidor)) --> C1
    C --> C3[Gerenciar alertas]
    C --> C4[Ler notificações]
    A((Administrador)) --> C5[Manter catálogo]
    A --> C6[Revisar anúncios]
    A --> C7[Registrar preço]
    L((Coletor)) --> C8[Coletar preços]
    F((Fonte de preços)) --> C8
    C7 --> C9[Avaliar alertas]
    C8 --> C9
    C9 --> C4
    C9 --> E((Serviço Expo))
```
