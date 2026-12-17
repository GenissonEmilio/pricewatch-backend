# Credenciais de conta

O cadastro apara nome e e-mail por `String.strip()` e converte o e-mail para minúsculas por `Locale.ROOT`. O PostgreSQL garante a unicidade do e-mail normalizado inclusive sob cadastros concorrentes. O cadastro cria contas `consumer` e devolve apenas os quatro campos públicos definidos em OpenAPI.

`PasswordHashes` usa PBKDF2-HMAC-SHA256 por SunJCE no Java 21. O custo é de 600 mil iterações, com sal aleatório individual de 16 bytes e chave derivada de 32 bytes. O banco guarda o formato `$pbkdf2-sha256$v1$600000$<sal hex>$<hash hex>`. O login verifica uma derivação de mesmo custo para um e-mail ausente e retorna `INVALID_CREDENTIALS` tanto nesse caso quanto para senha incorreta. Uma futura mudança dos parâmetros deve preservar a leitura de hashes anteriores. [OWASP Password Storage](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html#pbkdf2) · [Provedores do Java 21](https://docs.oracle.com/en/java/javase/21/security/oracle-providers.html) · [Implementação UTF-8 do OpenJDK 21](https://github.com/openjdk/jdk21u/blob/master/src/java.base/share/classes/com/sun/crypto/provider/PBKDF2KeyImpl.java)

Cada login grava uma sessão no PostgreSQL com expiração absoluta de 30 dias. `RefreshTokens.issue` gera 32 bytes por `SecureRandom` e os representa em Base64 URL sem preenchimento. O banco guarda somente o digest SHA-256 do texto ASCII do token. Cada renovação bloqueia primeiro a linha da sessão e relê o token sob esse bloqueio. Consumir o token e registrar seu sucessor formam uma única transação. Uma repetição do token consumido revoga a família antes da resposta `401 INVALID_REFRESH_TOKEN`. Logout usa o mesmo bloqueio e devolve `204` para qualquer token no formato contratado. [SecureRandom no Java 21](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/security/SecureRandom.html)

## Chave de assinatura e rotas

Defina `JWT_SIGNING_KEY` com 32 a 64 bytes aleatórios codificados em Base64 padrão e use `openssl rand -base64 32` para gerar o valor. Mantenha uma chave exclusiva por ambiente e a mesma chave entre instâncias desse ambiente. A substituição da chave invalida os JWTs de acesso assinados com a chave anterior. As famílias de renovação continuam no PostgreSQL.

Spring Security valida JWTs de acesso assinados com HS256, emitidos para `pricewatch-api` e com validade de 15 minutos. As rotas de conta privada, alertas, notificações, dispositivos e administração usam o UUID da conta autenticada. A administração exige o papel `admin` no JWT. Logout revoga a renovação da família e o JWT de acesso pode continuar válido até vencer. [Spring Security OAuth2 Resource Server](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)

## Limites de autenticação

Cada instância aplica uma janela de um minuto por operação, com um teto por endereço remoto e um teto agregado. A resposta `429 RATE_LIMITED` informa os segundos restantes em `Retry-After`.

| Operação | Por endereço remoto | Por instância |
| --- | ---: | ---: |
| Cadastro | 5 | 60 |
| Login | 10 | 120 |
| Refresh | 30 | 600 |
| Logout | 30 | 600 |

O contador começa antes da validação JSON e usa o endereço remoto observado pelo servidor. Atrás de proxy, clientes podem compartilhar o mesmo endereço e limite. Aplique também limites na borda para coordenar múltiplas instâncias.
