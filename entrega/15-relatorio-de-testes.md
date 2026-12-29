# 15. Relatório de testes

- **Data da execução:** 29/12/2026
- **Resultado:** todos os casos executados passaram. Há um defeito conhecido em aberto, o DF06.

| Conjunto | O que verifica | Resultado |
| --- | --- | --- |
| Aceitação | Histórias e requisitos, pela API real com PostgreSQL | 37 de 37 casos passaram |
| Banco de dados | Gravações inválidas recusadas pelas restrições | 9 de 9 recusadas |
| API | Regras, rotas, transações, concorrência e migrações | 282 de 282 testes passaram |
| Aplicativo | Telas, sessão, formulários, integração HTTP e contrato | 169 de 169 testes passaram |
| Celular | Aplicativo publicado em um Android real | 9 de 9 verificações passaram |

## Ambiente

| Item | Versão |
| --- | --- |
| API | Java 21 e 25, Spring Boot 4.2.0 |
| Banco | PostgreSQL 17.11, criado com os [arquivos SQL](sql/README.md) |
| Aplicativo | Expo SDK 58, React Native 0.88 |
| Celular | Xiaomi com Android |
| Automação | GitHub Actions: [API](https://github.com/GenissonEmilio/pricewatch-backend/actions/runs/52528726710) e [aplicativo](https://github.com/GenissonEmilio/pricewatch-frontend/actions/runs/52527991708) |

## Casos de aceitação

O roteiro [`aceitacao.py`](testes/aceitacao.py) executa estes casos e produz a tabela. Os códigos HU, RF, RN e RNF ligam cada caso à [matriz de rastreabilidade](16-rastreabilidade.md).

| Caso | História / requisito | O que foi feito | Resultado esperado | Resultado obtido | Situação |
| --- | --- | --- | --- | --- | --- |
| CT01 | HU01 / RF001 | Cadastrar conta com e-mail em maiúsculas | 201 e e-mail em minúsculas | 201, e-mail em minúsculas: sim | Passou |
| CT02 | HU01 / RN001 | Cadastrar o mesmo e-mail de novo | 409 | 409 EMAIL_ALREADY_REGISTERED | Passou |
| CT03 | HU01 / RN002 | Cadastrar com senha de 5 caracteres | 400 no campo senha | 400 em password | Passou |
| CT04 | HU02 / RF002 | Entrar com senha errada | 401 | 401 INVALID_CREDENTIALS | Passou |
| CT05 | HU02 / RF002, RF005 | Entrar e consultar a própria conta | 200 com o nome da conta | 200, Ana Souza | Passou |
| CT06 | HU02 / RF003, RN003 | Renovar a sessão e tentar usar o token antigo de novo | 200 e depois 401 | 200 e depois 401 | Passou |
| CT07 | HU03 / RF004 | Sair e tentar renovar a sessão encerrada | 204 e depois 401 | 204 e depois 401 | Passou |
| CT08 | HU04 / RF006 | Listar o catálogo com 3 itens por página | 3 itens de 7 publicados | 3 itens de 7 | Passou |
| CT09 | HU05 / RF007 | Buscar "MECANICO", sem acento e em maiúsculas | Teclado mecânico | Teclado mecânico Teclar K2 | Passou |
| CT10 | HU05 / RF007 | Filtrar de R$ 1.000 a R$ 2.000 | 2 celulares | 2 produtos | Passou |
| CT11 | HU06 / RF008, RN006 | Consultar o menor preço entre 3 lojas | R$ 1.749,00 | 1749.00 | Passou |
| CT12 | HU06 / RN005 | Produto com oferta de US$ 300 e outra de R$ 1.499 | Dólar fora: R$ 1.499,00 | 1499.00 | Passou |
| CT13 | HU06, HU14 / RF009, RN006 | Produto com a oferta mais barata sem estoque | Mostra as 2, compara só a disponível | 2 ofertas, menor 2399.00 | Passou |
| CT14 | HU14 / RN006 | Produto sem nenhuma oferta | Sem preço, sem valor inventado | preço: None | Passou |
| CT15 | HU15 / RN011 | Abrir um produto ainda em rascunho | 404 | 404 | Passou |
| CT16 | HU08 / RF011 | Histórico de 30, 60 e 90 dias em 3 lojas | 15, 27 e 39 preços | 15, 27, 39 | Passou |
| CT17 | HU09 / RF012 | Criar alerta de R$ 1.450,00 | 201 e alerta ativo | 201, active | Passou |
| CT18 | HU09 / RN012 | Criar segundo alerta para o mesmo produto | 409 | 409 ALERT_ALREADY_EXISTS | Passou |
| CT19 | HU09 / RN013 | Criar alerta com preço zero | 400 | 400 | Passou |
| CT20 | HU10 / RN004 | Outra pessoa tenta ver e excluir o alerta | 404 e 404 | 404 e 404 | Passou |
| CT21 | HU10 / RF013 | Listar alertas sem entrar na conta | 401 | 401 | Passou |
| CT22 | HU10 / RF013 | Listar os próprios alertas | 5 alertas, 1 pausado | 5 alertas, 1 pausado | Passou |
| CT23 | HU17 / RN004 | Consumidor tenta registrar um preço | 403 | 403 | Passou |
| CT24 | HU12, HU17 / RF017, RF023, RN014 | Registrar R$ 1.449,00, abaixo do alvo de Ana e acima do de Bruno | 1 aviso para Ana e 0 para Bruno | 201, 1 e 0 | Passou |
| CT25 | HU17 / RN018 | Reenviar a mesma captura | 200 e nenhum aviso novo | 200, 1 aviso | Passou |
| CT26 | HU17 / RN018 | Usar a mesma chave com outro preço | 409 | 409 IDEMPOTENCY_CONFLICT | Passou |
| CT27 | HU12 / RN015 | O preço continua abaixo do alvo em nova captura | Nenhum aviso repetido | 1 aviso | Passou |
| CT28 | HU12 / RF018, RN004 | Marcar como lida, e outra pessoa tentar o mesmo | 200 com data, e 404 | 200 com data: sim, e 404 | Passou |
| CT29 | HU11 / RF014 | Mudar o preço desejado para R$ 1.300,00 | 200 com o novo valor | 200, 1300.00 | Passou |
| CT30 | HU11 / RF015, RN016 | Pausar e depois registrar preço abaixo do alvo | Nenhum aviso enquanto pausado | paused, 1 aviso | Passou |
| CT31 | HU12 / RN014 | O mesmo preço atinge o alvo de R$ 1.400,00 de Bruno | 1 aviso para Bruno | 1 aviso | Passou |
| CT32 | HU11 / RF016, RN017 | Excluir o alerta | 204, depois 404, e o aviso antigo continua | 204, depois 404, 1 aviso | Passou |
| CT33 | HU15 / RN004 | Consumidor tenta abrir a administração | 403 | 403 | Passou |
| CT34 | HU15 / RN010 | Cadastrar celular sem armazenamento e condição | 400 | 400 | Passou |
| CT35 | HU16 / RF022, RN009 | Aprovar o anúncio que aguardava revisão | 200 e vínculo aprovado | 200, approved | Passou |
| CT36 | RNF006 | 100 consultas ao catálogo, uma por vez | 95% em até 500 ms | 95% em até 7 ms | Passou |
| CT37 | RNF003 | Tentar entrar mais de 10 vezes em um minuto | 429 nas tentativas excedentes | última resposta: 429 | Passou |

Para repetir, crie um banco novo com os arquivos SQL, inicie a API sobre ele e execute:

```bash
python3 entrega/testes/aceitacao.py http://127.0.0.1:3000/api/v1
```

## Verificações no celular

Feitas em 27 e 29/12/2026, com o APK publicado, a API no Render e o banco no Supabase.

| Caso | História | O que foi feito | Resultado esperado | Resultado obtido | Situação |
| --- | --- | --- | --- | --- | --- |
| CM01 | HU14 | Abrir o aplicativo com a API adormecida | Mostrar a espera e seguir sozinho | Seguiu após cerca de 2 minutos | Passou |
| CM02 | HU04 | Ver o catálogo logo após a espera | Categorias e produtos sem erro | Exibidos sem erro | Passou |
| CM03 | HU01, HU13 | Criar conta e ativar os avisos | Conta criada e situação "Ativados" | Conta criada e "Ativados" | Passou |
| CM04 | HU05, HU06 | Buscar "fone" e abrir o produto | Melhor preço e ofertas das lojas | Melhor preço de R$ 90,00 e duas lojas | Passou |
| CM05 | HU08 | Abrir o histórico | Preços coletados no período | Exibidos | Passou |
| CM06 | HU09, HU10 | Criar alerta 10% abaixo do preço | Alerta na aba Monitoramento | Alerta criado com alvo de R$ 81,00 | Passou |
| CM07 | HU12, HU13 | Registrar queda de preço com o aplicativo em segundo plano e fechado | Receber o aviso no celular | Aviso em 6 e em 2 segundos | Passou |
| CM08 | HU13 | Tocar no aviso | Abrir o produto com o novo preço | Produto aberto com o preço novo | Passou |
| CM09 | HU18 | Deixar a coleta automática ligada | Preços iguais aos da fonte fictícia | Fone a R$ 90,00 e teclado a R$ 189,90 | Passou |

## Defeitos encontrados

| Código | Defeito | Causa | Correção | Situação |
| --- | --- | --- | --- | --- |
| DF01 | "Falha ao carregar categorias" logo após a API acordar | A primeira consulta levou 12,7 s, e o limite do aplicativo era 10 s | Limite de 30 s nas consultas, mantendo 10 s na verificação de saúde | Corrigido e testado |
| DF02 | Mensagem técnica ao falhar a ativação dos avisos | O serviço de avisos do celular não respondia, e o texto não dizia o que fazer | Mensagem com orientação e nova tentativa. Reiniciar o celular resolveu a falha do serviço | Corrigido e testado |
| DF03 | Botão **Voltar** sob a barra de status, na tela do produto | A posição do botão ignorava o espaço da barra | Botão posicionado abaixo da barra | Corrigido |
| DF04 | Botão do alerta coberto pelo teclado | Um texto explicativo ficava entre o campo e o botão | O texto passou para depois do botão | Corrigido |
| DF05 | Cadastro sem rolagem com o teclado aberto | A tela não considerava o espaço do teclado | A tela passou a se ajustar ao teclado | Corrigido |
| DF06 | Botão **Sair** deixa de responder se o tamanho da fonte do Android mudar com o aplicativo aberto | Não identificada | Fechar e abrir o aplicativo contorna o problema | Em aberto |

## Não testado

- iPhone e outros modelos de Android.
- Uso por muitas pessoas ao mesmo tempo.
- Navegação completa com leitor de tela no celular.
- Coleta em lojas comerciais. A demonstração usa uma fonte fictícia.
