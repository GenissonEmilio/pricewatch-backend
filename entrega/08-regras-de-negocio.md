# 8. Catálogo de regras de negócio

A última coluna mostra onde a regra é garantida: em uma restrição do banco, na API ou nos dois.

| Código | Regra | Descrição | Onde é garantida |
| --- | --- | --- | --- |
| RN001 | E-mail único | Cada e-mail pertence a uma única conta, sem diferenciar maiúsculas. | `users_email_key` |
| RN002 | Tamanho da senha | A senha tem de 12 a 128 caracteres. | API e aplicativo |
| RN003 | Token de uso único | Cada token de renovação vale uma vez. O reuso encerra a sessão inteira. | `refresh_tokens_one_current_idx` e API |
| RN004 | Acesso aos próprios dados | Cada pessoa acessa só a própria conta, alertas e notificações. Funções administrativas exigem o perfil de administrador. | API: 404 para dados de outra pessoa e 403 sem o perfil |
| RN005 | Moeda | Só preços em real (BRL) entram na comparação e nos alertas. | API |
| RN006 | Oferta válida | Entra na comparação a oferta com vínculo aprovado, em estoque, com preço e dentro da validade da fonte. | API |
| RN007 | Mesma variante | Só ofertas da mesma variante são comparadas. Um celular de 128 GB não se mistura com o de 256 GB. | `products_equivalence_key_key` |
| RN008 | Histórico verdadeiro | Cada preço observado é gravado com data e origem e não é alterado. A falta de preço nunca vira zero. | Restrições de `price_snapshots` |
| RN009 | Vínculo revisado | Anúncio novo fica fora da comparação até um administrador aprovar o vínculo. | `offers.mapping_status` |
| RN010 | Atributos obrigatórios | O produto precisa informar os atributos exigidos pela categoria. | `categories.required_attributes` e API |
| RN011 | Produto publicado | Só produtos publicados aparecem no aplicativo. | `products.status` |
| RN012 | Um alerta por produto | Cada pessoa tem no máximo um alerta não excluído por produto. | `alerts_user_product_idx` |
| RN013 | Faixa do preço desejado | O valor vai de R$ 0,01 a R$ 21.474.836,47. | Restrição de `alerts` |
| RN014 | Disparo do alerta | O alerta dispara quando o menor preço válido é igual ou menor que o desejado. | API |
| RN015 | Sem repetição | Depois de disparar, o alerta só volta a avisar se o preço subir acima do desejado e cair de novo, com intervalo mínimo de 24 horas. | `alerts.armed` e API |
| RN016 | Pausa e retomada | Alerta pausado não avisa. Reativar ou mudar o preço desejado prepara o alerta para um novo disparo. | `alerts.status` e API |
| RN017 | Exclusão do alerta | A exclusão tira o alerta da lista e preserva as notificações já recebidas. | `alerts.deleted_at` |
| RN018 | Captura sem duplicação | Reenviar a mesma captura devolve o registro original. A mesma chave com outro conteúdo é recusada. | Chave única em `price_snapshots` |
| RN019 | Frete separado | Preço e frete são guardados separados. O total só aparece quando o frete é conhecido. | Restrições de `price_snapshots` |
| RN020 | Uma coleta por fonte | Só um processo por vez coleta cada fonte. | `collector_leases` |
| RN021 | Falha da fonte | Falha na coleta não apaga o último preço nem cria um novo. O preço vence ao fim da validade. | API |
| RN022 | Aviso complementar | O aviso no celular complementa a notificação interna e só vai para celulares com sessão aberta. | `push_outbox` e gatilhos |

## Ciclo do alerta

```mermaid
stateDiagram-v2
    state "Pronto para avisar" as Pronto
    state "Já avisou" as Avisou
    state "Pausado" as Pausado
    [*] --> Pronto: criar
    Pronto --> Avisou: preço atinge a meta
    Avisou --> Pronto: preço sobe acima da meta ou a meta muda
    Pronto --> Pausado: pausar
    Avisou --> Pausado: pausar
    Pausado --> Pronto: reativar
    Pronto --> [*]: excluir
    Avisou --> [*]: excluir
    Pausado --> [*]: excluir
```
