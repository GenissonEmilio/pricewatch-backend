# Teste de push no celular

Use uma instância descartável da API e um único aparelho. O roteiro cria duas contas fictícias e, a cada disparo, uma variante publicada, uma fonte de coleta desabilitada e uma oferta aprovada. A queda de R$ 120,00 para R$ 90,00 cruza o alerta de R$ 100,00 pelo endpoint administrativo. A API grava a notificação e a fila pela lógica normal de captura, alerta e push.

## Banco e API isolados

No diretório do backend, em um terminal com Docker Compose, JDK 21+ e Python 3, defina uma senha temporária e suba o PostgreSQL exclusivo do teste.

```bash
export PRICEWATCH_PUSH_SMOKE_DB_PASSWORD="$(openssl rand -hex 24)"
docker --host=unix:///var/run/docker.sock compose -p pricewatch-push-smoke \
  -f tools/push-smoke.compose.yaml up -d --wait db
```

Inicie a API no mesmo terminal. A API estará pronta quando `/api/v1/health/ready` retornar 200. A porta `13030` é fixa para o script e o banco atende apenas em `127.0.0.1:15432`. Execute `./mvnw -DskipTests package` para gerar o JAR se ele ainda não existir.

```bash
APP_ENV=development PORT=13030 HOST=127.0.0.1 \
  DATABASE_URL=jdbc:postgresql://127.0.0.1:15432/pricewatch_push_smoke \
  DATABASE_USERNAME=pricewatch_push_smoke \
  DATABASE_PASSWORD="$PRICEWATCH_PUSH_SMOKE_DB_PASSWORD" \
  JWT_SIGNING_KEY="$(openssl rand -base64 32)" \
  PRICEWATCH_PUSH_ENABLED=false \
  java -Xmx384m -XX:ActiveProcessorCount=2 \
  -jar target/pricewatch-api-0.0.1-SNAPSHOT.jar --spring.config.import=
```

No notebook do projeto, execute a compilação com `/home/genissonemilio/.local/bin/codex-build -- ./mvnw -DskipTests package`. O argumento `--spring.config.import=` isola a API da configuração `.env` do projeto. O script compara o identificador de um registro do PostgreSQL descartável com a resposta da API e recusa outra instância.

Para Android por USB com depuração ativa, execute `adb reverse tcp:13030 tcp:13030` e configure `http://127.0.0.1:13030/api/v1` no app de desenvolvimento. Para Wi-Fi, conecte o computador e o aparelho à mesma rede local de confiança, inicie a API com `HOST=0.0.0.0` e use `http://<IP_DO_COMPUTADOR>:13030/api/v1` no app de desenvolvimento. Para uma URL HTTP, use o perfil de desenvolvimento que permite esse acesso. [Preparar a build e as credenciais do app](https://github.com/GenissonEmilio/pricewatch-frontend/blob/main/docs/FE-024.md)

Mantenha `PRICEWATCH_PUSH_ENABLED=false` para validar a persistência e a fila sem chamar o Expo. Para testar a entrega, inicie uma rodada em um banco descartável recém-criado com `PRICEWATCH_PUSH_ENABLED=true`. Se o projeto Expo exige autenticação de push, forneça `PRICEWATCH_PUSH_EXPO_ACCESS_TOKEN` só no ambiente da API. Reativar o despachante em um banco usado na validação da fila libera as mensagens pendentes desse banco.

## Conta, aparelho e captura

Em outro terminal, prepare as contas. O script consulta o PostgreSQL pelo socket interno do container do teste.

```bash
python3 tools/push_smoke.py preparar
```

1. Escolha uma senha descartável de 12 a 128 caracteres para cada conta quando solicitada. O terminal oculta a entrada. O comando pode ser repetido e preserva as senhas das contas já criadas.
2. No app, entre com `celular@push-smoke.invalid`, abra a tela de teste de push, permita as notificações do sistema e conclua o registro. Use apenas o aparelho que receberá a mensagem. A conta `admin@push-smoke.invalid` fica reservada ao comando do terminal.
3. Execute o disparo com a plataforma do aparelho. Informe as senhas das contas quando solicitadas. O comando confere se há exatamente um dispositivo registrado e ativo no banco isolado, valida a conta e a plataforma desse registro e revisa o alerta da variante antes da captura de R$ 90,00.

```bash
python3 tools/push_smoke.py disparar --plataforma android
# Para iPhone, use --plataforma ios.
```

O resultado mostra `notification_id`, `product_id`, `device_id` e o estado da fila, sem consultar nem imprimir o token do Expo. Com o envio habilitado, abra a notificação do sistema e confirme que o app navega para o produto de teste indicado pelo comando. A cada novo disparo é criada uma variante, sem depender do intervalo de rearme do alerta anterior.

## Fila, recibo e limpeza

Copie `notification_id` do disparo para acompanhar o estado.

```bash
python3 tools/push_smoke.py status <NOTIFICATION_ID>
```

| Estado | Significado |
| --- | --- |
| `pending` | Na fila. Com o despachante desabilitado, fica neste estado com zero tentativas. Com envio habilitado, `available_at` pode indicar a próxima tentativa ou uma reserva em andamento. |
| `accepted` | Expo aceitou o envio e devolveu um ticket. O primeiro recibo pode ser consultado após cerca de 15 minutos. |
| `handed_off` | O recibo do Expo confirma o repasse ao FCM ou APNs. Confirme a exibição no aparelho. |
| `failed` ou `cancelled` | A linha encerrou por falha ou perda de vínculo. Observe as tentativas e confirme a sessão, a permissão e a configuração de push no ambiente de teste. |

Depois de salvar os IDs e evidências necessários, saia da conta no celular, pare a API descartável e remova apenas o volume do Compose de teste. Isso também remove a credencial de dispositivo associada, as contas, a oferta, a notificação e a fila. Se usou o encaminhamento USB, remova-o com `adb reverse --remove tcp:13030`.

```bash
docker --host=unix:///var/run/docker.sock compose -p pricewatch-push-smoke \
  -f tools/push-smoke.compose.yaml down --volumes
unset PRICEWATCH_PUSH_SMOKE_DB_PASSWORD
```

A operação do despachante e as condições de repetição estão em [Operação de push](PUSH.md).
