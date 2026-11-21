# Guia de implementação do PriceWatch

O PriceWatch compara ofertas de produtos equivalentes, acompanha capturas reais de preço e avisa o usuário quando uma oferta elegível atende ao seu alvo. O trabalho é dividido em dois repositórios e quatro pessoas. As issues definem o que implementar; sua criação não significa que o aplicativo ou a API estejam prontos.

## Equipe

| Papel | Integrante | Domínio | Revisão principal |
| --- | --- | --- | --- |
| F1 | [Jośe Herbert](https://github.com/Jose-Herbert-13) | Conta, sessão, home, alertas e notificações | Augusto |
| F2 | [Jóse Augusto](https://github.com/Augusto-Junior12) | Catálogo, busca, comparação e histórico | Herbert |
| B1 | [Genisson Emilio](https://github.com/GenissonEmilio) | API comum, conta, segurança, alertas, notificações e execução do coletor | Felipe |
| B2 | [Felipe Menezes](https://github.com/felipmz) | Dados, catálogo, ofertas, integração da fonte, histórico e captura | Genisson |

F1/B1 integram conta e monitoramento. F2/B2 integram catálogo e preços. B1 coordena a execução periódica usando o adaptador de fonte de B2; os dois revisam captura, transação e avaliação do alerta. A contagem de issues não equivale a horas; redistribuir tarefas de suporte após medir o primeiro ciclo.

## Primeiros passos

1. B1 inicia BE-001 e BE-003; B2 inicia BE-002 e BE-027. O acesso à fonte real precisa ser comprovado antes de prometer a cobertura de um marketplace.
2. Herbert inicia FE-001 e Augusto FE-002; ambos revisam contrato e tipos antes de integrar serviços.
3. Preparar migrações, configuração, componentes e fixtures de teste. Os serviços simulados seguem o mesmo contrato, sem fallback silencioso no aplicativo em uso.
4. Entregar conta e catálogo em paralelo; depois ligar captura real, execução periódica, histórico e alertas.
5. Encerrar o primeiro ciclo com uma fatia integrada, verificando origem, moeda, variante e idade do preço. Testes começam em cada tarefa.

## Marcos

| Marco | Resultado |
| --- | --- |
| M0 Base e contratos | Estrutura e API combinadas; fonte real validada |
| M1 Conta e catálogo | Sessão e catálogo de variantes utilizáveis |
| M2 Monitoramento de preços e alertas | Fonte real, atualização periódica, histórico, alertas e notificações internas |
| M3 Integração e primeira versão | App instalável e API operável, com falhas e atualização do banco verificadas |
| M4 Notificações push | Incremento com consentimento, dispositivos, tentativas e abertura do produto |

Marcos agrupam entregas; não são datas presumidas. O grafo de dependências das issues define a ordem efetiva, inclusive entre os dois repositórios.

## Arquivos compartilhados

| Área | Consolidação | Revisão |
| --- | --- | --- |
| Navegação, HTTP e dependências do app | Herbert | Augusto |
| Tipos, fixtures e componentes comuns | Augusto | Herbert; B1/B2 revisam contratos |
| Bootstrap, erros, guards e OpenAPI | Genisson | Felipe |
| Schema, migrações e índices | Felipe | Genisson |
| Adaptador da fonte e normalização | Felipe | Genisson |
| Coletor agendado e rotinas de operação | Genisson | Felipe |

Alteração de contrato ou migração entra antes do código que depende dela. Cada domínio tem um autor principal e outro revisor; editar arquivos comuns exige combinar com o responsável, não criar cópias divergentes.

## Trabalho paralelo e revisão

Uma branch por issue, PR pequeno para main e revisão de outra pessoa. A branch principal deve manter os checks implementados funcionando. A revisão por PR é um acordo de trabalho; proteção automática de branch não foi configurada nesta preparação.

O frontend começa com fixtures para avançar enquanto endpoints são implementados; o aceite final de integração usa a API real. A consulta de fonte em produção não é substituída por fixture quando falha. Cada issue inclui objetivo, responsável, revisão, prioridade, dependências e aceite.

O contrato e este guia ficam centralizados no backend; o frontend aponta para eles. Os projetos Flutter/Express anteriores são referência de comportamento e não são substituídos ou alterados por esta preparação.

## Encerramento de uma tarefa

Critérios atendidos; validação real descrita; contrato atualizado; migrações compatíveis; sem credenciais no Git; revisão concluída. Limpar somente arquivos temporários próprios após verificar seu uso. Não apagar banco, volume ou dependência de outro trabalho.

Consulte [escopo](ESCOPO.md), [contrato](CONTRATO_API.md), [backlog do backend](BACKLOG.md) e [backlog do frontend](https://github.com/GenissonEmilio/pricewatch-frontend/blob/main/docs/BACKLOG.md).
