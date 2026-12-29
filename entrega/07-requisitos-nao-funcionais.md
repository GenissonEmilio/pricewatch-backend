# 7. Requisitos não funcionais

Cada requisito tem um critério que pode ser verificado e a evidência correspondente. Os nomes em `código` são testes automáticos dos repositórios, e os códigos CT estão no [relatório de testes](15-relatorio-de-testes.md).

| Código | Categoria | Requisito | Critério de verificação | Evidência |
| --- | --- | --- | --- | --- |
| RNF001 | Segurança | A senha é guardada como resumo PBKDF2-SHA256 com sal e 600 mil iterações. | A coluna `password_hash` não contém a senha | `PasswordHashesTest` |
| RNF002 | Segurança | O acesso expira em 15 minutos, a sessão dura no máximo 30 dias e o banco guarda só o resumo do token de renovação. | Token vencido recebe 401 | `AccessTokensTest`, `RefreshTokensTest`, CT06 |
| RNF003 | Segurança | Cada endereço de rede pode fazer até 10 entradas e 5 cadastros por minuto. | A tentativa excedente recebe 429 | `AuthRateLimitFilterTest`, CT37 |
| RNF004 | Segurança | A versão publicada usa somente HTTPS, e nenhuma credencial fica no repositório. | Busca por segredos no histórico do Git sem ocorrências | Conferência de 29/12/2026 |
| RNF005 | Segurança | Os registros da API não incluem senha, token nem endereço completo da consulta. | O registro mostra só o modelo da rota | `RequestLogHttpTest` |
| RNF006 | Desempenho | 95% das consultas ao catálogo respondem em até 500 ms em ambiente local. | 100 consultas seguidas | CT36 |
| RNF007 | Desempenho | O aplicativo desiste de uma consulta após 30 segundos e oferece nova tentativa. | A tela não fica presa | `http-client.test.ts` |
| RNF008 | Disponibilidade | A API informa se está pronta para uso, inclusive a conexão com o banco. | `/health/ready` responde 200 ou 503 | `HealthHttpTest` |
| RNF009 | Disponibilidade | Com a API adormecida, o aplicativo mostra a espera e segue sozinho quando ela volta. | A tela de espera desaparece sem ação da pessoa | `espera-servidor.test.tsx` |
| RNF010 | Usabilidade | Os erros aparecem em português e junto do campo que precisa de correção. | Formulário vazio mostra uma mensagem por campo | `cadastro.test.tsx`, `login.test.tsx` |
| RNF011 | Usabilidade | Toda ação que apaga dados pede confirmação. | Cancelar mantém o alerta | `monitoramento-acoes.test.tsx` |
| RNF012 | Acessibilidade | Botões e campos têm ao menos 48 pontos de altura e nome para o leitor de tela. | Medida e nome presentes no componente | `acessibilidade.test.tsx` |
| RNF013 | Acessibilidade | O contraste entre texto e fundo é de pelo menos 4,5 para 1. | Menor contraste medido na paleta: 4,66 para 1 | Cálculo sobre `theme.ts` |
| RNF014 | Responsividade | As telas funcionam a partir de 360 pontos de largura, sem rolagem horizontal. | Conferência em 360, 412 e 768 pontos | [Projeto de interface](13-projeto-de-interface.md#responsividade) |
| RNF015 | Compatibilidade | O aplicativo é compilado para Android 7 (API 24) ou superior. | Versão mínima definida na compilação | Uso real conferido em um aparelho Xiaomi |
| RNF016 | Integridade | O banco recusa dados que violem chaves, domínios e unicidade. | 9 gravações inválidas recusadas | [`03_consultas_e_restricoes.sql`](sql/03_consultas_e_restricoes.sql) |
| RNF017 | Manutenção | Toda mudança passa por compilação e testes automáticos antes de entrar na versão principal. | Verificação aprovada no GitHub Actions | 282 testes na API e 169 no aplicativo |
| RNF018 | Manutenção | A estrutura do banco evolui por migrações numeradas, sem perder dados. | Atualização entre versões testada | `DatabaseMigrationsIT` |

## Limites conhecidos

- A hospedagem gratuita adormece após 15 minutos sem uso. A primeira consulta pode levar cerca de dois minutos.
- O critério de desempenho foi medido em um computador local, com poucos dados. Ele não representa carga com muitos usuários.
- O aplicativo foi conferido em um aparelho Android. Não houve teste em iPhone nem avaliação completa com leitor de tela.
