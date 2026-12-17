# Regras de alerta

A política de domínio cobre as transições das BE-010 e BE-011. A criação começa ativa e armada. A mudança efetiva de alvo e a reativação armam a regra e preservam o último disparo. Um PATCH com os mesmos dados preserva os horários originais. Se alvo e status mudarem juntos, o status final determina se a avaliação pode ocorrer.

A avaliação roda quando o serviço de captura aceita uma observação corrente. A política recebe o menor preço elegível da variante, que pode vir de outra loja. O preço vale até imediatamente antes de `validUntil`. Um alerta armado dispara quando o preço é menor ou igual ao alvo e o intervalo mínimo, de 24 horas por padrão, já decorreu. Um preço acima do alvo rearma a regra. Uma avaliação sem mudança preserva todo o estado.

Configure `ALERT_MINIMUM_TRIGGER_INTERVAL` com uma duração ISO 8601, como `PT12H`. O padrão é `PT24H`.

A [integração transacional da BE-017](internal-captura.md#regras-da-fronteira-transacional) coordena a seleção do menor preço elegível, o bloqueio por produto e o descarte de reenvios idempotentes. A captura disparadora e a oferta com menor preço são identificadas separadamente. A integração grava estado e notificação na mesma transação e garante unicidade do par alerta e captura disparadora.
