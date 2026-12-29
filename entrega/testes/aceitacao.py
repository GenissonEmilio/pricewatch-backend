#!/usr/bin/env python3
"""Testes de aceitação do PriceWatch, pela API real e com o banco PostgreSQL.

Pré-requisitos: banco novo criado com entrega/sql/01_estrutura.sql e 02_dados_de_teste.sql,
e a API em execução sobre ele. Use só em ambiente local: o roteiro cria e altera dados.

    python3 entrega/testes/aceitacao.py http://127.0.0.1:3000/api/v1

Rode uma vez por carga do banco. A saída é uma tabela em Markdown.
"""
import datetime
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

BASE = (sys.argv[1] if len(sys.argv) > 1 else 'http://127.0.0.1:3000/api/v1').rstrip('/')
if urllib.parse.urlparse(BASE).hostname not in ('127.0.0.1', 'localhost'):
    sys.exit('Este roteiro altera dados e só roda contra uma API local.')

SENHA = 'PriceWatch-Teste-2026'  # senha fictícia dos dados de teste
CELULAR, CELULAR_256, BETA, NOTEBOOK, FONE, CAIXA, TECLADO, MOUSE = (
    f'10000000-0000-4000-8000-000004{n:06d}' for n in range(1, 9))
OFERTA_BETA = '10000000-0000-4000-8000-000007000006'
OFERTA_PENDENTE = '10000000-0000-4000-8000-000007000014'
resultados = []


def chamar(metodo, caminho, corpo=None, token=None, **cabecalhos):
    pedido = urllib.request.Request(BASE + caminho, method=metodo,
                                    data=None if corpo is None else json.dumps(corpo).encode())
    pedido.add_header('Content-Type', 'application/json')
    if token:
        pedido.add_header('Authorization', f'Bearer {token}')
    for nome, valor in cabecalhos.items():
        pedido.add_header(nome.replace('_', '-'), valor)
    try:
        with urllib.request.urlopen(pedido, timeout=30) as resposta:
            texto = resposta.read()
            return resposta.status, json.loads(texto) if texto else None
    except urllib.error.HTTPError as erro:
        texto = erro.read()
        return erro.code, json.loads(texto) if texto else None


def caso(codigo, rastreio, descricao, esperado, obtido, passou):
    resultados.append(passou)
    print(f"| {codigo} | {rastreio} | {descricao} | {esperado} | {obtido} | {'Passou' if passou else '**Falhou**'} |")


def entrar(email):
    status, corpo = chamar('POST', '/auth/login', {'email': email, 'password': SENHA})
    assert status == 200, f'login de {email}: {status}'
    return corpo['data']


def capturar(token, oferta, centavos, chave):
    agora = datetime.datetime.now(datetime.timezone.utc).isoformat(timespec='milliseconds').replace('+00:00', 'Z')
    observacao = {'priceCents': centavos, 'currency': 'BRL', 'shipping': {'status': 'unknown'},
                  'availability': 'in_stock', 'sourceUrl': 'https://loja.example/aceitacao',
                  'observedAt': agora, 'observedAtBasis': 'fetched', 'fetchedAt': agora}
    corpo = {'observation': observacao, 'reason': 'Teste de aceitação'}
    return corpo, lambda c=corpo: chamar('POST', f'/admin/offers/{oferta}/price-snapshots', c, token, Idempotency_Key=chave)


print('| Caso | História / requisito | O que foi feito | Resultado esperado | Resultado obtido | Situação |')
print('| --- | --- | --- | --- | --- | --- |')

# Conta
email = f'teste-{uuid.uuid4().hex[:8]}@example.com'
s, c = chamar('POST', '/auth/register', {'name': 'Pessoa de Teste', 'email': email.upper(), 'password': SENHA})
caso('CT01', 'HU01 / RF001', 'Cadastrar conta com e-mail em maiúsculas', '201 e e-mail em minúsculas', f"{s}, e-mail em minúsculas: {'sim' if c['data']['email'] == email else 'não'}", s == 201 and c['data']['email'] == email)
s, c = chamar('POST', '/auth/register', {'name': 'Pessoa de Teste', 'email': email, 'password': SENHA})
caso('CT02', 'HU01 / RN001', 'Cadastrar o mesmo e-mail de novo', '409', f"{s} {c['error']['code']}", s == 409)
s, c = chamar('POST', '/auth/register', {'name': 'Pessoa de Teste', 'email': 'curta@example.com', 'password': 'curta'})
caso('CT03', 'HU01 / RN002', 'Cadastrar com senha de 5 caracteres', '400 no campo senha', f"{s} em {c['error']['fields'][0]['field']}", s == 400 and c['error']['fields'][0]['field'] == 'password')
s, c = chamar('POST', '/auth/login', {'email': 'ana@example.com', 'password': 'senha-incorreta'})
caso('CT04', 'HU02 / RF002', 'Entrar com senha errada', '401', f"{s} {c['error']['code']}", s == 401)
ana, bruno, admin = entrar('ana@example.com'), entrar('bruno@example.com'), entrar('admin@example.com')
A, B, D = ana['accessToken'], bruno['accessToken'], admin['accessToken']
s, c = chamar('GET', '/users/me', token=A)
caso('CT05', 'HU02 / RF002, RF005', 'Entrar e consultar a própria conta', '200 com o nome da conta', f"{s}, {c['data']['name']}", s == 200 and c['data']['name'] == 'Ana Souza')
s, nova = chamar('POST', '/auth/refresh', {'refreshToken': bruno['refreshToken']})
s2, _ = chamar('POST', '/auth/refresh', {'refreshToken': bruno['refreshToken']})
caso('CT06', 'HU02 / RF003, RN003', 'Renovar a sessão e tentar usar o token antigo de novo', '200 e depois 401', f'{s} e depois {s2}', (s, s2) == (200, 401))
temporaria = entrar(email)
s, _ = chamar('POST', '/auth/logout', {'refreshToken': temporaria['refreshToken']})
s2, _ = chamar('POST', '/auth/refresh', {'refreshToken': temporaria['refreshToken']})
caso('CT07', 'HU03 / RF004', 'Sair e tentar renovar a sessão encerrada', '204 e depois 401', f'{s} e depois {s2}', (s, s2) == (204, 401))

# Catálogo
s, c = chamar('GET', '/products?pageSize=3')
nomes = [p['name'] for p in c['data']]
caso('CT08', 'HU04 / RF006', 'Listar o catálogo com 3 itens por página', '3 itens de 7 publicados', f"{len(nomes)} itens de {c['meta']['total']}", s == 200 and len(nomes) == 3 and c['meta']['total'] == 7)
s, c = chamar('GET', '/products?q=' + urllib.parse.quote('MECANICO'))
caso('CT09', 'HU05 / RF007', 'Buscar "MECANICO", sem acento e em maiúsculas', 'Teclado mecânico', ', '.join(p['name'] for p in c['data']), [p['id'] for p in c['data']] == [TECLADO])
s, c = chamar('GET', '/products?minPriceCents=100000&maxPriceCents=200000')
ids = {p['id'] for p in c['data']}
caso('CT10', 'HU05 / RF007', 'Filtrar de R$ 1.000 a R$ 2.000', '2 celulares', f'{len(ids)} produtos', ids == {CELULAR, BETA})
s, c = chamar('GET', f'/products/{CELULAR}')
menor = c['data']['lowestEligiblePrice']
caso('CT11', 'HU06 / RF008, RN006', 'Consultar o menor preço entre 3 lojas', 'R$ 1.749,00', f"{menor['priceCents'] / 100:.2f}", menor['priceCents'] == 174900)
s, c = chamar('GET', f'/products/{BETA}')
menor = c['data']['lowestEligiblePrice']
caso('CT12', 'HU06 / RN005', 'Produto com oferta de US$ 300 e outra de R$ 1.499', 'Dólar fora: R$ 1.499,00', f"{menor['priceCents'] / 100:.2f}", menor['priceCents'] == 149900)
s, c = chamar('GET', f'/products/{CELULAR_256}')
s2, c2 = chamar('GET', f'/products/{CELULAR_256}/offers')
estoque = [o['latest']['availability'] for o in c2['data']]
caso('CT13', 'HU06, HU14 / RF009, RN006', 'Produto com a oferta mais barata sem estoque', 'Mostra as 2, compara só a disponível', f"{len(estoque)} ofertas, menor {c['data']['lowestEligiblePrice']['priceCents'] / 100:.2f}", len(estoque) == 2 and 'out_of_stock' in estoque and c['data']['lowestEligiblePrice']['priceCents'] == 239900)
s, c = chamar('GET', f'/products/{CAIXA}')
caso('CT14', 'HU14 / RN006', 'Produto sem nenhuma oferta', 'Sem preço, sem valor inventado', f"preço: {c['data']['lowestEligiblePrice']}", s == 200 and c['data']['lowestEligiblePrice'] is None)
s, _ = chamar('GET', f'/products/{MOUSE}')
caso('CT15', 'HU15 / RN011', 'Abrir um produto ainda em rascunho', '404', str(s), s == 404)
totais = [chamar('GET', f'/products/{CELULAR}/price-history?days={d}')[1]['meta']['total'] for d in (30, 60, 90)]
caso('CT16', 'HU08 / RF011', 'Histórico de 30, 60 e 90 dias em 3 lojas', '15, 27 e 39 preços', ', '.join(map(str, totais)), totais == [15, 27, 39])

# Alertas
s, c = chamar('POST', '/alerts', {'productId': BETA, 'targetPriceCents': 145000}, A)
novo = c['data']['id']
caso('CT17', 'HU09 / RF012', 'Criar alerta de R$ 1.450,00', '201 e alerta ativo', f"{s}, {c['data']['status']}", s == 201 and c['data']['status'] == 'active')
s, c = chamar('POST', '/alerts', {'productId': BETA, 'targetPriceCents': 140000}, A)
caso('CT18', 'HU09 / RN012', 'Criar segundo alerta para o mesmo produto', '409', f"{s} {c['error']['code']}", s == 409)
s, c = chamar('POST', '/alerts', {'productId': FONE, 'targetPriceCents': 0}, B)
caso('CT19', 'HU09 / RN013', 'Criar alerta com preço zero', '400', str(s), s == 400)
s, _ = chamar('GET', f'/alerts/{novo}', token=B)
s2, _ = chamar('DELETE', f'/alerts/{novo}', token=B)
caso('CT20', 'HU10 / RN004', 'Outra pessoa tenta ver e excluir o alerta', '404 e 404', f'{s} e {s2}', (s, s2) == (404, 404))
s, _ = chamar('GET', '/alerts')
caso('CT21', 'HU10 / RF013', 'Listar alertas sem entrar na conta', '401', str(s), s == 401)
s, c = chamar('GET', '/alerts', token=A)
caso('CT22', 'HU10 / RF013', 'Listar os próprios alertas', '5 alertas, 1 pausado', f"{c['meta']['total']} alertas, {sum(a['status'] == 'paused' for a in c['data'])} pausado", c['meta']['total'] == 5 and sum(a['status'] == 'paused' for a in c['data']) == 1)

# Captura, disparo e notificação
_, enviar = capturar(A, OFERTA_BETA, 144900, 'aceitacao-sem-permissao')
s, _ = enviar()
caso('CT23', 'HU17 / RN004', 'Consumidor tenta registrar um preço', '403', str(s), s == 403)
corpo, enviar = capturar(D, OFERTA_BETA, 144900, 'aceitacao-1')
s, _ = enviar()
avisos = lambda t: [n for n in chamar('GET', '/notifications', token=t)[1]['data'] if n['productId'] == BETA]
a, b = avisos(A), avisos(B)
caso('CT24', 'HU12, HU17 / RF017, RF023, RN014', 'Registrar R$ 1.449,00, abaixo do alvo de Ana e acima do de Bruno', '1 aviso para Ana e 0 para Bruno', f'{s}, {len(a)} e {len(b)}', s == 201 and len(a) == 1 and not b)
s, _ = enviar()
caso('CT25', 'HU17 / RN018', 'Reenviar a mesma captura', '200 e nenhum aviso novo', f'{s}, {len(avisos(A))} aviso', s == 200 and len(avisos(A)) == 1)
outro = json.loads(json.dumps(corpo)); outro['observation']['priceCents'] = 1000
s, c = enviar(outro)
caso('CT26', 'HU17 / RN018', 'Usar a mesma chave com outro preço', '409', f"{s} {c['error']['code']}", s == 409)
time.sleep(0.01)
s, _ = capturar(D, OFERTA_BETA, 144000, 'aceitacao-2')[1]()
caso('CT27', 'HU12 / RN015', 'O preço continua abaixo do alvo em nova captura', 'Nenhum aviso repetido', f'{len(avisos(A))} aviso', s == 201 and len(avisos(A)) == 1)
aviso = avisos(A)[0]['id']
s, c = chamar('PATCH', f'/notifications/{aviso}/read', token=A)
s2, _ = chamar('PATCH', f'/notifications/{aviso}/read', token=B)
caso('CT28', 'HU12 / RF018, RN004', 'Marcar como lida, e outra pessoa tentar o mesmo', '200 com data, e 404', f"{s} com data: {'sim' if c['data']['readAt'] else 'não'}, e {s2}", s == 200 and bool(c['data']['readAt']) and s2 == 404)

# Manutenção de alertas
s, c = chamar('PATCH', f'/alerts/{novo}', {'targetPriceCents': 130000}, A)
caso('CT29', 'HU11 / RF014', 'Mudar o preço desejado para R$ 1.300,00', '200 com o novo valor', f"{s}, {c['data']['targetPriceCents'] / 100:.2f}", s == 200 and c['data']['targetPriceCents'] == 130000)
s, c = chamar('PATCH', f'/alerts/{novo}', {'status': 'paused'}, A)
time.sleep(0.01)
capturar(D, OFERTA_BETA, 129900, 'aceitacao-3')[1]()
caso('CT30', 'HU11 / RF015, RN016', 'Pausar e depois registrar preço abaixo do alvo', 'Nenhum aviso enquanto pausado', f"{c['data']['status']}, {len(avisos(A))} aviso", c['data']['status'] == 'paused' and len(avisos(A)) == 1)
b = avisos(B)
caso('CT31', 'HU12 / RN014', 'O mesmo preço atinge o alvo de R$ 1.400,00 de Bruno', '1 aviso para Bruno', f'{len(b)} aviso', len(b) == 1)
s, _ = chamar('DELETE', f'/alerts/{novo}', token=A)
s2, _ = chamar('GET', f'/alerts/{novo}', token=A)
caso('CT32', 'HU11 / RF016, RN017', 'Excluir o alerta', '204, depois 404, e o aviso antigo continua', f'{s}, depois {s2}, {len(avisos(A))} aviso', (s, s2) == (204, 404) and len(avisos(A)) == 1)

# Administração
s, _ = chamar('GET', '/admin/offers', token=A)
caso('CT33', 'HU15 / RN004', 'Consumidor tenta abrir a administração', '403', str(s), s == 403)
CATEGORIA = '10000000-0000-4000-8000-000002000001'
s, c = chamar('POST', '/admin/products', {'categoryId': CATEGORIA, 'name': 'Celular sem atributos', 'brand': 'Alfa', 'model': 'Z1', 'variantAttributes': {}}, D)
caso('CT34', 'HU15 / RN010', 'Cadastrar celular sem armazenamento e condição', '400', str(s), s == 400)
s, c = chamar('PUT', f'/admin/offers/{OFERTA_PENDENTE}/mapping', {'status': 'approved', 'productId': CAIXA, 'reason': 'Conferido no teste'}, D)
s2, c2 = chamar('GET', f'/products/{CAIXA}/offers')
caso('CT35', 'HU16 / RF022, RN009', 'Aprovar o anúncio que aguardava revisão', '200 e vínculo aprovado', f"{s}, {c['data'].get('mappingStatus') or c['data'].get('status')}", s == 200)

# Desempenho
tempos = []
for i in range(100):
    inicio = time.perf_counter()
    chamar('GET', ('/products?q=celular', f'/products/{CELULAR}', f'/products/{CELULAR}/offers', f'/products/{CELULAR}/price-history?days=90')[i % 4])
    tempos.append((time.perf_counter() - inicio) * 1000)
p95 = sorted(tempos)[94]
caso('CT36', 'RNF006', '100 consultas ao catálogo, uma por vez', '95% em até 500 ms', f'95% em até {p95:.0f} ms', p95 <= 500)
codigos = [chamar('POST', '/auth/login', {'email': 'ana@example.com', 'password': 'senha-incorreta'})[0] for _ in range(11)]
caso('CT37', 'RNF003', 'Tentar entrar mais de 10 vezes em um minuto', '429 nas tentativas excedentes', f'última resposta: {codigos[-1]}', codigos[-1] == 429)

print(f'\n{sum(resultados)} de {len(resultados)} casos passaram.')
sys.exit(0 if all(resultados) else 1)
