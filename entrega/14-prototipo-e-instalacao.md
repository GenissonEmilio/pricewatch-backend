# 14. Protótipo funcional e instalação

O protótipo é um aplicativo ligado à API e ao banco PostgreSQL. Há duas formas de avaliar.

| Forma | O que precisa |
| --- | --- |
| [Usar a versão publicada](#usar-a-versão-publicada) | Um celular Android com internet |
| [Executar no computador](#executar-no-computador) | Git, Docker, JDK 21 e Node.js 22 |

## Usar a versão publicada

1. No celular Android, baixe o [aplicativo (APK)](https://expo.dev/artifacts/eas/gMq3vQsHVNHIhJgipkFL0bWb0icvN9AQcspA3U_l6Rs.apk). O link vale até 12/01/2027.
2. Abra o arquivo e permita a instalação, se o Android pedir.
3. Abra o PriceWatch. Se aparecer a tela de espera, aguarde cerca de dois minutos: a hospedagem gratuita está iniciando.
4. Toque em **Criar conta** e use um e-mail fictício.

A API publicada responde em <https://pricewatch-api-demo.onrender.com/api/v1/health/ready>.

## Executar no computador

### 1. Baixar os repositórios

```bash
git clone https://github.com/GenissonEmilio/pricewatch-backend.git
git clone https://github.com/GenissonEmilio/pricewatch-frontend.git
cd pricewatch-backend
```

### 2. Preparar a configuração

```bash
cp .env.example .env
```

Abra o arquivo `.env`, preencha a chave que já existe e acrescente as outras linhas:

```properties
JWT_SIGNING_KEY=<resultado de: openssl rand -base64 32>
CORS_ORIGINS=http://localhost:8081
POSTGRES_PASSWORD=<uma senha local>
DATABASE_USERNAME=pricewatch
DATABASE_PASSWORD=<a mesma senha local>
```

`JWT_SIGNING_KEY` e `CORS_ORIGINS` já aparecem no arquivo, sem valor. Não repita as linhas.

### 3. Criar o banco com os dados de teste

```bash
docker compose up -d --wait db
docker compose exec -T db psql -U pricewatch -d pricewatch -v ON_ERROR_STOP=1 < entrega/sql/01_estrutura.sql
docker compose exec -T db psql -U pricewatch -d pricewatch -v ON_ERROR_STOP=1 < entrega/sql/02_dados_de_teste.sql
```

Sem Docker, siga as [instruções dos arquivos SQL](sql/README.md) em um PostgreSQL já instalado.

### 4. Iniciar a API

```bash
./mvnw spring-boot:run
```

No Windows, use `mvnw.cmd spring-boot:run`. A API está pronta quando <http://127.0.0.1:3000/api/v1/health/ready> responde `ready`.

### 5. Abrir o aplicativo

Em outro terminal, na pasta `pricewatch-frontend/mobile`, crie o arquivo `.env.local` com esta linha:

```properties
EXPO_PUBLIC_API_URL=http://localhost:3000/api/v1
```

Depois execute:

```bash
npm ci
npm run web
```

O navegador abre em <http://localhost:8081>. Entre com uma das contas de teste:

| E-mail | Perfil | Senha |
| --- | --- | --- |
| `ana@example.com` | Consumidora, com alertas e notificações | `PriceWatch-Teste-2026` |
| `bruno@example.com` | Consumidor, com um alerta | `PriceWatch-Teste-2026` |
| `admin@example.com` | Administrador | `PriceWatch-Teste-2026` |

Essas contas são fictícias e existem só no banco criado pelos arquivos SQL. Elas não funcionam na versão publicada.

## Inclusão, consulta, edição e exclusão

O cadastro de alertas mostra o ciclo completo com gravação no banco:

| Operação | No aplicativo | Na API |
| --- | --- | --- |
| Incluir | Produto, **Me avise quando baixar**, **Criar alerta** | `POST /alerts` |
| Consultar | Aba **Monitoramento** | `GET /alerts` |
| Editar | **Editar**, **Pausar** ou **Reativar** | `PATCH /alerts/{id}` |
| Excluir | Ícone da lixeira e **Confirmar exclusão** | `DELETE /alerts/{id}` |

## Se algo não funcionar

| Sintoma | O que verificar |
| --- | --- |
| A API não inicia | O `.env` tem `JWT_SIGNING_KEY`, usuário e senha do banco |
| O aplicativo fica na tela de espera | A API está em execução e o endereço em `.env.local` está certo |
| O navegador bloqueia as consultas | `CORS_ORIGINS` tem o endereço exato do aplicativo |
| A porta 5432 está ocupada | Defina `POSTGRES_PORT=5433` e ajuste `DATABASE_URL` no `.env` |
