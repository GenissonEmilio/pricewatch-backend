# Operação de push

A BE-032 oferece registro e remoção por sessão no [OpenAPI](openapi.yaml). A notificação interna permanece disponível mesmo quando o envio termina em falha. A V5 cria `push_devices` e `push_outbox` sem reenviar notificações que já estavam no banco.

O cadastro explícito após a permissão do sistema autoriza novos envios. O banco associa o token do Expo à sessão autenticada. Remoção, logout e rejeição do token limpam o token no banco. A expiração da sessão impede novos envios e permite que uma sessão ativa cadastre novamente o token. Os registros da fila guardam a sessão original, inclusive quando o token volta a ser cadastrado.

## Despacho

A gravação da notificação inclui uma linha de fila por dispositivo ativo na mesma transação. O despachante reserva uma linha por vez em PostgreSQL com prazo de um minuto e revalida o vínculo antes de chamar o Expo fora da transação. Somente a reserva atual pode atualizar o resultado. A fila continua disponível depois de reiniciar a aplicação.

O envio tenta até cinco vezes, com intervalos crescentes após falha transitória. Um ticket confirmado é guardado para consultar o recibo a partir de 15 minutos depois, com até cinco consultas por ticket. A rejeição `DeviceNotRegistered` remove o token do dispositivo. Uma falha encerra somente a entrega daquela linha. Uma chamada já iniciada ou aceita pelo provedor pode chegar ao aparelho após logout.

A fila tem uma linha por notificação e dispositivo. Uma queda entre o envio e a gravação do ticket pode repetir a entrega. A mensagem mantém o mesmo `notificationId` para o app reconhecer o mesmo evento. O recibo confirma o repasse ao FCM ou APNs. A entrega ao aparelho depende do provedor e do sistema operacional. [Documentação do Expo](https://docs.expo.dev/push-notifications/sending-notifications/).

## Ativação

O envio remoto fica desabilitado por padrão. Defina `PRICEWATCH_PUSH_ENABLED=true` no ambiente da API para habilitar o despachante. Se o projeto Expo usa segurança de push aprimorada, forneça `PRICEWATCH_PUSH_EXPO_ACCESS_TOKEN` pelo ambiente da API. Mantenha essa credencial e os tokens de dispositivo fora de versionamento, URLs e logs.

Os testes simulam a resposta do Expo. A entrega remota, a abertura do produto no aparelho e a compatibilidade com a FE-024 fazem parte do [checklist integrado do M4](VALIDACAO_RELEASE.md).
