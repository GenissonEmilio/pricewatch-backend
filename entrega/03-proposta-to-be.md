# 3. Proposta de solução (TO-BE)

No novo processo, o sistema assume as tarefas repetitivas. A pessoa escolhe o produto, informa quanto quer pagar e volta quando receber o aviso.

## Novo fluxo

```mermaid
flowchart TD
    subgraph Pessoa
        A([Quer comprar um produto]) --> B[Busca no PriceWatch]
        B --> C[Compara lojas e histórico]
        C --> D{O preço está bom?}
        D -- Sim --> E([Abre a loja e compra])
        D -- Não --> F[Cria um alerta com o preço desejado]
        L[Recebe o aviso e abre o produto] --> C
    end
    subgraph Sistema
        G[Coleta preços nas fontes] --> H[Grava no histórico]
        H --> I[Calcula o menor preço válido]
        I --> J{Atingiu o preço desejado?}
        J -- Não --> G
        J -- Sim --> K[Grava a notificação e envia o aviso]
    end
    F --> I
    K --> L
```

## O que muda

| Dificuldade atual | Como fica | Necessidade |
| --- | --- | --- |
| D1. Pesquisa loja por loja | Uma tela reúne as ofertas do produto | N1 |
| D2. Produtos parecidos misturados | Cada variante tem identidade própria, e o vínculo do anúncio é revisado | N1 |
| D3. Preço anotado envelhece | Cada preço mostra data, origem e validade | N2 |
| D4. Falta de histórico | Gráfico de 30, 60 ou 90 dias por loja | N3 |
| D5. Depender da memória | O sistema avalia os alertas a cada novo preço | N4 |
| D6. Frete e estoque espalhados | Frete e disponibilidade aparecem na oferta, e item sem estoque sai da comparação | N5 |

## Benefícios esperados

- Uma pesquisa inicial no lugar de consultas repetidas.
- Comparação só entre produtos equivalentes.
- Decisão apoiada no histórico, e não só no preço do dia.
- Aviso no celular sem precisar abrir o aplicativo.

## Componentes da solução

```mermaid
flowchart LR
    U[Aplicativo React Native] -- HTTPS e JSON --> A[API Spring Boot]
    A --> B[(PostgreSQL)]
    F[Fontes de preço] -- coleta agendada --> A
    A -- aviso --> P[Serviço Expo] --> U
```
