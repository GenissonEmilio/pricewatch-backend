# 9. DER lógico

O modelo lógico mostra as entidades do negócio, seus atributos e suas ligações, sem detalhes do PostgreSQL. O [DER físico](10-der-fisico.md) traz os tipos e índices.

## Conta, catálogo, preços e alertas

```mermaid
erDiagram
    USUARIO ||--o{ SESSAO : abre
    SESSAO ||--o{ TOKEN_RENOVACAO : renova
    SESSAO ||--o{ DISPOSITIVO : registra
    CATEGORIA ||--o{ PRODUTO : classifica
    MARCA |o--o{ PRODUTO : identifica
    FONTE ||--o{ LOJA : lista
    FONTE ||--o{ OFERTA : publica
    LOJA ||--o{ OFERTA : anuncia
    PRODUTO |o--o{ OFERTA : reune
    OFERTA ||--o{ EVENTO_VINCULO : audita
    OFERTA ||--o{ CAPTURA_PRECO : registra
    USUARIO ||--o{ ALERTA : cria
    PRODUTO ||--o{ ALERTA : monitora
    ALERTA ||--o{ NOTIFICACAO : gera
    CAPTURA_PRECO ||--o{ NOTIFICACAO : dispara
    NOTIFICACAO ||--o{ ENVIO_AVISO : origina
    DISPOSITIVO ||--o{ ENVIO_AVISO : recebe

    USUARIO {
        id id_usuario PK
        texto nome
        texto email UK
        texto resumo_senha
        texto perfil
    }
    SESSAO {
        id id_sessao PK
        id id_usuario FK
        data criada_em
        data expira_em
        data encerrada_em
    }
    TOKEN_RENOVACAO {
        id id_token PK
        id id_sessao FK
        texto resumo_token UK
        data usado_em
        id id_substituto FK
    }
    DISPOSITIVO {
        id id_dispositivo PK
        id id_sessao FK
        texto endereco_entrega UK
        texto sistema
    }
    CATEGORIA {
        id id_categoria PK
        texto nome UK
        lista atributos_obrigatorios
    }
    MARCA {
        id id_marca PK
        texto nome
        texto nome_normalizado UK
    }
    PRODUTO {
        id id_produto PK
        id id_categoria FK
        id id_marca FK
        texto nome
        texto modelo
        lista atributos_variante
        texto chave_equivalencia UK
        texto codigo_barras UK
        texto situacao
    }
    FONTE {
        id id_fonte PK
        texto codigo UK
        texto nome
        logico ativa
        numero validade_preco
    }
    LOJA {
        id id_loja PK
        id id_fonte FK
        texto codigo_externo
        texto nome
    }
    OFERTA {
        id id_oferta PK
        id id_fonte FK
        id id_loja FK
        id id_produto FK
        texto codigo_anuncio
        texto situacao_vinculo
    }
    EVENTO_VINCULO {
        id id_evento PK
        id id_oferta FK
        id id_autor FK
        texto situacao_anterior
        texto situacao_nova
        texto motivo
    }
    CAPTURA_PRECO {
        id id_captura PK
        id id_oferta FK
        numero preco
        texto moeda
        numero frete
        texto disponibilidade
        data observada_em
        data valida_ate
        texto origem
    }
    ALERTA {
        id id_alerta PK
        id id_usuario FK
        id id_produto FK
        numero preco_desejado
        texto situacao
        logico pronto_para_avisar
        data ultimo_disparo
    }
    NOTIFICACAO {
        id id_notificacao PK
        id id_alerta FK
        id id_captura FK
        numero preco_encontrado
        numero preco_desejado
        data lida_em
    }
    ENVIO_AVISO {
        id id_envio PK
        id id_notificacao FK
        id id_dispositivo FK
        texto situacao
        numero tentativas
    }
```

## Coleta automática

```mermaid
erDiagram
    FONTE ||--o{ EXECUCAO : consulta
    FONTE ||--o| CONTROLE_COLETA : protege
    FONTE ||--o| PONTO_RETOMADA : continua
    EXECUCAO ||--o{ PAGINA : le
    EXECUCAO ||--o{ OCORRENCIA : aponta
    PAGINA ||--o{ OCORRENCIA : contem
    EXECUCAO |o--o{ CAPTURA_PRECO : grava

    EXECUCAO {
        id id_execucao PK
        id id_fonte FK
        data inicio
        data fim
        texto resultado
        numero precos_aceitos
    }
    PAGINA {
        id id_pagina PK
        id id_execucao FK
        numero ordem
        texto situacao
    }
    CONTROLE_COLETA {
        id id_fonte PK, FK
        id id_processo
        data expira_em
        data proxima_coleta
    }
    PONTO_RETOMADA {
        id id_fonte PK, FK
        texto posicao
    }
    OCORRENCIA {
        id id_ocorrencia PK
        id id_execucao FK
        id id_pagina FK
        texto tipo
    }
```

## Cardinalidades principais

| Relacionamento | Leitura |
| --- | --- |
| Usuário e alerta | Um usuário cria vários alertas. Cada alerta pertence a um usuário. |
| Produto e alerta | Um produto pode ter alertas de várias pessoas. Cada pessoa tem no máximo um alerta não excluído por produto. |
| Produto e oferta | Um produto reúne ofertas de várias lojas. Uma oferta pode ainda não ter produto, enquanto espera revisão. |
| Oferta e captura | Uma oferta acumula várias capturas, que formam o histórico. |
| Alerta e notificação | Um alerta gera várias notificações ao longo do tempo, no máximo uma por captura. |
| Notificação e envio | Uma notificação gera um envio para cada celular com sessão aberta. |

## Correspondência com as tabelas

| Entidade | Tabela | Entidade | Tabela |
| --- | --- | --- | --- |
| Usuário | `users` | Captura de preço | `price_snapshots` |
| Sessão | `auth_sessions` | Alerta | `alerts` |
| Token de renovação | `refresh_tokens` | Notificação | `notifications` |
| Categoria | `categories` | Dispositivo | `push_devices` |
| Marca | `brands` | Envio de aviso | `push_outbox` |
| Produto | `products` | Execução | `collector_runs` |
| Fonte | `sources` | Página | `collector_pages` |
| Loja | `sellers` | Controle de coleta | `collector_leases` |
| Oferta | `offers` | Ponto de retomada | `collector_checkpoints` |
| Evento de vínculo | `offer_mapping_events` | Ocorrência | `collector_item_issues` |

## Normalização

- **Primeira forma normal:** cada tabela tem chave primária, e não há grupos de colunas repetidas. Os atributos variáveis do produto, como cor e armazenamento, ficam em uma coluna JSON porque mudam conforme a categoria.
- **Segunda forma normal:** as chaves primárias têm uma só coluna, então não existe dependência parcial.
- **Terceira forma normal:** categoria, marca, fonte, loja e produto ficam em tabelas próprias e são referenciados por chave.

Quatro repetições foram mantidas de propósito:

| Repetição | Motivo |
| --- | --- |
| Nome da loja e produto na captura | O histórico precisa guardar o que valia no momento, mesmo que o cadastro mude depois |
| Preço encontrado e desejado na notificação | O aviso antigo não pode mudar quando o alerta é editado |
| Última captura na oferta | Evita procurar no histórico inteiro a cada consulta de preço |
| Data de validade na captura | Mantém a validade definida na coleta, mesmo que a regra da fonte mude |
