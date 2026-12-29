# 5. Histórias de usuário

O backlog está ordenado por assunto. A prioridade segue o valor para quem usa o aplicativo:

- **Alta:** sem ela, o fluxo principal não funciona.
- **Média:** completa a experiência ou protege a qualidade dos dados.
- **Baixa:** apoia a operação.

As 18 histórias foram implementadas. As histórias HU15 a HU18 funcionam pela API, sem tela no aplicativo.

| História | Título | Prioridade | Requisitos |
| --- | --- | --- | --- |
| [HU01](#hu01) | Criar conta | Alta | RF001 |
| [HU02](#hu02) | Entrar na conta | Alta | RF002, RF003, RF005 |
| [HU03](#hu03) | Sair da conta | Média | RF004, RF020 |
| [HU04](#hu04) | Ver o catálogo | Alta | RF006 |
| [HU05](#hu05) | Buscar e filtrar | Alta | RF007 |
| [HU06](#hu06) | Comparar ofertas | Alta | RF008, RF009 |
| [HU07](#hu07) | Abrir a loja | Média | RF010 |
| [HU08](#hu08) | Ver o histórico | Alta | RF011 |
| [HU09](#hu09) | Criar alerta | Alta | RF012 |
| [HU10](#hu10) | Acompanhar alertas | Alta | RF013 |
| [HU11](#hu11) | Gerenciar alertas | Alta | RF014, RF015, RF016 |
| [HU12](#hu12) | Receber notificação | Alta | RF017, RF018 |
| [HU13](#hu13) | Receber aviso no celular | Média | RF019, RF020 |
| [HU14](#hu14) | Entender a falta de preço | Média | RF008, RF009, RF025 |
| [HU15](#hu15) | Manter o catálogo | Média | RF021 |
| [HU16](#hu16) | Revisar anúncios | Média | RF022 |
| [HU17](#hu17) | Registrar um preço | Baixa | RF023, RF017 |
| [HU18](#hu18) | Coletar preços automaticamente | Alta | RF024, RF017 |

<a id="hu01"></a>
## HU01. Criar conta

Como **visitante**, quero **criar uma conta com nome, e-mail e senha**, para **guardar meus alertas de preço**.

**Prioridade:** Alta

**Critérios de aceitação**

- O e-mail é gravado em minúsculas e não pode se repetir.
- A senha tem de 12 a 128 caracteres e precisa ser confirmada.
- Cada campo inválido mostra sua própria mensagem.

<a id="hu02"></a>
## HU02. Entrar na conta

Como **consumidor**, quero **entrar com e-mail e senha e continuar conectado**, para **não digitar a senha toda vez**.

**Prioridade:** Alta

**Critérios de aceitação**

- E-mail ou senha errados mostram uma única mensagem, sem dizer qual dos dois falhou.
- A sessão é renovada sozinha por até 30 dias.
- A tela da conta mostra nome e e-mail.

<a id="hu03"></a>
## HU03. Sair da conta

Como **consumidor**, quero **encerrar minha sessão**, para **proteger meus dados se outra pessoa usar o celular**.

**Prioridade:** Média

**Critérios de aceitação**

- Depois de sair, as áreas privadas pedem nova entrada.
- O celular deixa de receber avisos daquela conta.

<a id="hu04"></a>
## HU04. Ver o catálogo

Como **visitante**, quero **ver os produtos com o menor preço atual**, para **escolher o que quero acompanhar**.

**Prioridade:** Alta

**Critérios de aceitação**

- A lista carrega em páginas, sem repetir produtos.
- É possível consultar sem ter conta.
- Uma falha oferece nova tentativa.

<a id="hu05"></a>
## HU05. Buscar e filtrar

Como **visitante**, quero **buscar por nome e filtrar por categoria e faixa de preço**, para **encontrar o produto mais rápido**.

**Prioridade:** Alta

**Critérios de aceitação**

- A busca ignora acentos e maiúsculas.
- Os filtros podem ser combinados e limpos.
- O preço mínimo não pode ser maior que o máximo.

<a id="hu06"></a>
## HU06. Comparar ofertas

Como **visitante**, quero **ver as ofertas de várias lojas para o mesmo produto**, para **saber onde está mais barato**.

**Prioridade:** Alta

**Critérios de aceitação**

- A comparação só reúne ofertas da mesma variante.
- A menor oferta válida aparece em destaque.
- Cada oferta mostra loja, preço, frete, disponibilidade e data.

<a id="hu07"></a>
## HU07. Abrir a loja

Como **visitante**, quero **abrir o anúncio na loja**, para **concluir a compra**.

**Prioridade:** Média

**Critérios de aceitação**

- O botão abre o endereço original do anúncio.
- Só endereços HTTPS são aceitos.

<a id="hu08"></a>
## HU08. Ver o histórico

Como **visitante**, quero **ver a evolução do preço em 30, 60 ou 90 dias**, para **saber se o preço atual é bom**.

**Prioridade:** Alta

**Critérios de aceitação**

- Cada loja tem o seu próprio gráfico.
- Só aparecem preços realmente observados.
- Sem dados no período, a tela informa isso.

<a id="hu09"></a>
## HU09. Criar alerta

Como **consumidor**, quero **informar quanto quero pagar por um produto**, para **ser avisado quando o preço chegar lá**.

**Prioridade:** Alta

**Critérios de aceitação**

- O valor vai de R$ 0,01 a R$ 21.474.836,47.
- Há no máximo um alerta por produto em cada conta.
- O alerta começa ativo.

<a id="hu10"></a>
## HU10. Acompanhar alertas

Como **consumidor**, quero **ver meus alertas com o preço atual e o desejado**, para **saber quanto falta para a meta**.

**Prioridade:** Alta

**Critérios de aceitação**

- Alertas ativos e pausados aparecem separados.
- Cada alerta mostra se a meta foi atingida.
- Ninguém vê alertas de outra pessoa.

<a id="hu11"></a>
## HU11. Gerenciar alertas

Como **consumidor**, quero **editar, pausar, reativar e excluir alertas**, para **manter só o que ainda me interessa**.

**Prioridade:** Alta

**Critérios de aceitação**

- Um alerta pausado não gera aviso.
- A exclusão pede confirmação.
- Notificações já recebidas continuam na lista após a exclusão.

<a id="hu12"></a>
## HU12. Receber notificação

Como **consumidor**, quero **ver no aplicativo quando um preço atingiu minha meta**, para **decidir a compra a tempo**.

**Prioridade:** Alta

**Critérios de aceitação**

- A notificação guarda produto, preço, loja e data.
- O mesmo preço não gera aviso repetido.
- É possível marcar como lida.

<a id="hu13"></a>
## HU13. Receber aviso no celular

Como **consumidor**, quero **receber um aviso mesmo com o aplicativo fechado**, para **não depender de abrir o aplicativo**.

**Prioridade:** Média

**Critérios de aceitação**

- O aplicativo só pede a permissão depois de um toque da pessoa.
- Tocar no aviso abre o produto correto.
- Se o envio falhar, a notificação interna continua disponível.

<a id="hu14"></a>
## HU14. Entender a falta de preço

Como **visitante**, quero **saber quando um preço venceu ou o produto está indisponível**, para **não decidir com informação errada**.

**Prioridade:** Média

**Critérios de aceitação**

- Produto sem oferta válida aparece como sem preço, nunca com valor zero.
- Oferta sem estoque aparece fora da comparação.
- Se a API estiver iniciando, o aplicativo mostra a espera e continua tentando.

<a id="hu15"></a>
## HU15. Manter o catálogo

Como **administrador**, quero **cadastrar categorias, produtos e lojas**, para **manter o catálogo organizado**.

**Prioridade:** Média

**Critérios de aceitação**

- Um consumidor não acessa essas funções.
- A categoria define quais atributos são obrigatórios.
- Só produtos publicados aparecem no aplicativo.

<a id="hu16"></a>
## HU16. Revisar anúncios

Como **administrador**, quero **aprovar ou rejeitar o vínculo entre anúncio e produto**, para **evitar comparação entre produtos diferentes**.

**Prioridade:** Média

**Critérios de aceitação**

- Todo anúncio novo espera revisão.
- A decisão guarda motivo, autor e data.

<a id="hu17"></a>
## HU17. Registrar um preço

Como **administrador**, quero **registrar um preço comprovado**, para **corrigir uma falha da coleta**.

**Prioridade:** Baixa

**Critérios de aceitação**

- O motivo é obrigatório.
- Reenviar o mesmo registro não cria outro preço.

<a id="hu18"></a>
## HU18. Coletar preços automaticamente

Como **administrador**, quero **que os preços sejam atualizados em intervalos definidos**, para **manter comparações e alertas em dia**.

**Prioridade:** Alta

**Critérios de aceitação**

- Só uma coleta por fonte roda de cada vez.
- Uma falha da fonte não apaga nem inventa preços.
- A coleta continua de onde parou após uma falha.
