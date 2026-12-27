#!/usr/bin/env python3
"""Homologa o backend com preços reais do Open Prices em um PostgreSQL descartável.

Com --previous-jar, também instala a versão anterior primeiro e atualiza o mesmo banco.
"""
import argparse
from base64 import b64encode
from contextlib import contextmanager
from datetime import date, timedelta
import json
import os
from pathlib import Path
import secrets
import signal
import subprocess
import tempfile
from urllib.request import Request, urlopen
from uuid import uuid4

from catalogo_demo_smoke import DEFAULT_JAR, api, command, interrupt, wait_for

DB = 'pricewatch_smoke'
HOST = 'prices.openfoodfacts.org'
AGENT = 'PRICEWATCH_OPEN_PRICES_USER_AGENT'
SCOPE = 'pricewatch.collector.sources.open-prices'
DOCKER = ['docker', '--host=unix:///var/run/docker.sock']
COUNTS = '''SELECT (SELECT count(*) FROM users) || ',' || (SELECT count(*) FROM products) || ',' ||
  (SELECT count(*) FROM offers) || ',' || (SELECT count(*) FROM price_snapshots) || ',' ||
  (SELECT count(*) FROM alerts) || ',' || (SELECT count(*) FROM notifications)'''


@contextmanager
def server(jar, port, env, workspace, options=()):
    with (workspace / f'{uuid4().hex}.log').open('w+') as log:
        app = subprocess.Popen(['java', '-Xmx384m', '-XX:ActiveProcessorCount=2', '-jar', str(jar),
                                '--spring.config.import=', *options],
                               cwd=workspace, env=env, stdout=log, stderr=subprocess.STDOUT)

        def ready():
            if app.poll() is not None:
                return True
            try:
                return api(port, 'GET', '/health/ready')['status'] == 'ready'
            except (OSError, ValueError):
                return False

        try:
            wait_for(ready, 60)
            if app.poll() is not None:
                raise RuntimeError('A API não iniciou.')
            yield
        except Exception:
            log.seek(0)
            print(log.read()[-4000:], flush=True)
            raise
        finally:
            app.terminate()
            try:
                app.wait(timeout=15)
            except subprocess.TimeoutExpired:
                app.kill()
                app.wait(timeout=8)


def run(args):
    for jar in filter(None, (args.jar, args.previous_jar)):
        if not jar.is_file():
            raise SystemExit(f'JAR não encontrado: {jar}')
    container = f'pricewatch-open-prices-{uuid4().hex}'
    password = secrets.token_urlsafe(24)
    with tempfile.TemporaryDirectory(prefix='pricewatch-open-prices.') as temp:
        workspace = Path(temp)
        try:
            command([*DOCKER, 'run', '--detach', '--rm', '--pull', 'never', '--name', container, '--memory', '384m',
                     '--publish', '127.0.0.1::5432', '--env', 'POSTGRES_PASSWORD', '--env', f'POSTGRES_USER={DB}',
                     'postgres:17.11'], env={**os.environ, 'POSTGRES_PASSWORD': password}, capture_output=True)
            wait_for(lambda: subprocess.run([*DOCKER, 'exec', container, 'pg_isready', '-h', '127.0.0.1', '-U', DB],
                                            stdout=subprocess.DEVNULL, timeout=5).returncode == 0)
            address = command([*DOCKER, 'port', container, '5432/tcp'], capture_output=True, text=True).stdout.strip()

            def sql(statement, database=DB):
                return command([*DOCKER, 'exec', '-i', container, 'psql', '-X', '-qAt', '-v', 'ON_ERROR_STOP=1',
                                '-U', DB, '-d', database], input=statement, capture_output=True, text=True).stdout.strip()

            env = {key: value for key, value in os.environ.items() if not key.startswith(('PRICEWATCH_', 'SPRING_'))}
            env.update(APP_ENV='development', HOST='127.0.0.1', PORT=str(args.port),
                       DATABASE_URL=f'jdbc:postgresql://{address}/{DB}', DATABASE_USERNAME=DB,
                       DATABASE_PASSWORD=password, JWT_SIGNING_KEY=b64encode(secrets.token_bytes(32)).decode())
            if os.environ.get(AGENT):
                env[AGENT] = os.environ[AGENT]
            evidence = {'source': 'open-prices', 'synthetic': False}
            account = {'email': 'conta@pricewatch-smoke.invalid', 'password': secrets.token_hex(18)}
            version = 'SELECT max(version::int) FROM flyway_schema_history WHERE success'

            def login():
                return api(args.port, 'POST', '/auth/login', body=account)['accessToken']

            def register():
                api(args.port, 'POST', '/auth/register', 201, {'name': 'Conta de homologação', **account})

            if args.previous_jar:
                with server(args.previous_jar, args.port, env, workspace):
                    register()
                evidence['schema_before'] = int(sql(version))
                backup(container)

            options = ['--pricewatch.open-prices.enabled=true', '--pricewatch.collector.poll-interval=PT1S',
                       f'--{SCOPE}.interval=PT10S', f'--{SCOPE}.max-run-duration=PT60S',
                       f'--{SCOPE}.request-timeout=PT20S', f'--{SCOPE}.min-request-interval=PT1S',
                       f'--{SCOPE}.retry-base-delay=PT2S', f'--{SCOPE}.retry-max-delay=PT30S',
                       f'--{SCOPE}.max-pages=5', f'--{SCOPE}.max-items=200', f'--{SCOPE}.max-attempts=3']
            with server(args.jar, args.port, env, workspace, options):
                if not args.previous_jar:
                    register()
                sql("UPDATE users SET role = 'admin'")
                token = login()
                evidence['schema_after'] = int(sql(version))
                sql(f"""INSERT INTO sources (code,name,enabled,validity_seconds,allowed_hosts,created_at,updated_at)
                        VALUES ('open-prices','Open Prices (Open Food Facts, ODbL)',true,2592000,ARRAY['{HOST}'],
                                now(),now())""")
                wait_for(lambda: runs(sql) >= 1, 90)
                assert sql('SELECT count(*) FROM price_snapshots') == '0', 'Anúncio sem revisão não pode gravar preço.'
                evidence['listings_pending_review'] = int(sql(
                    "SELECT count(*) FROM offers WHERE mapping_status = 'pending_review'"))

                offer = api(args.port, 'GET', '/admin/offers?mappingStatus=pending_review&pageSize=50', token=token)
                chosen = [row for row in offer if row['listingExternalId'] == args.code]
                assert chosen, f'O código {args.code} não apareceu na janela de 90 dias. Informe outro em --code.'
                chosen = chosen[0]
                category = api(args.port, 'POST', '/admin/categories', 201,
                               {'name': 'Bebidas', 'requiredAttributes': []}, token)
                product = api(args.port, 'POST', '/admin/products', 201,
                              {'categoryId': category['id'], 'name': f'Produto {args.code}', 'gtin': args.code,
                               'variantAttributes': chosen['variantAttributes'],
                               'status': 'published'}, token)
                api(args.port, 'POST', '/alerts', 201,
                    {'productId': product['id'], 'targetPriceCents': 2147483647}, token)
                before = runs(sql)
                mapped = api(args.port, 'PUT', f"/admin/offers/{chosen['id']}/mapping",
                             body={'status': 'approved', 'productId': product['id'],
                                   'reason': 'Mesmo código de barras e quantidade'}, token=token)
                assert mapped['mappingStatus'] == 'approved'
                wait_for(lambda: runs(sql) >= before + 3, 150)

                history = api(args.port, 'GET', f"/products/{product['id']}/price-history?days=90")
                offers = api(args.port, 'GET', f"/products/{product['id']}/offers")
                notifications = api(args.port, 'GET', '/notifications', token=token)
                expected = provider(args.code, chosen, env)
                actual = [(row['observation']['sourceUrl'].rsplit('/', 1)[1], row['observation']['priceCents'])
                          for row in history]
                assert sorted(actual) == sorted(expected), (actual, expected)
                assert len(offers) == 1 and offers[0]['collection']['status'] == 'ok', offers
                assert offers[0]['source']['code'] == 'open-prices'
                assert sql("SELECT count(*) FROM price_snapshots WHERE origin <> 'collector'") == '0'
                latest = offers[0]
                if latest['eligible']:
                    detail = api(args.port, 'GET', f"/products/{product['id']}")
                    assert detail['lowestEligiblePrice']['priceCents'] == latest['latest']['priceCents']
                    assert len(notifications) == 1, notifications
                evidence.update(successful_runs=runs(sql), code=args.code,
                                history=[{key: row['observation'][key] for key in
                                          ('priceCents', 'currency', 'availability', 'observedAt', 'sourceUrl')}
                                         for row in history],
                                freshness=latest['freshness'], eligible=latest['eligible'],
                                notifications=len(notifications))

            counts = sql(COUNTS)
            dump = backup(container)
            command([*DOCKER, 'exec', container, 'createdb', '-U', DB, 'restaurado'], capture_output=True)
            command([*DOCKER, 'exec', container, 'pg_restore', '-U', DB, '--no-owner', '--exit-on-error',
                     '--dbname=restaurado', dump], capture_output=True)
            assert sql(COUNTS, 'restaurado') == counts
            restored = {**env, 'DATABASE_URL': f'jdbc:postgresql://{address}/restaurado'}
            with server(args.jar, args.port, restored, workspace):
                login()
                again = api(args.port, 'GET', f"/products/{product['id']}/price-history?days=90")
                assert again == history
            evidence['restored_counts'] = counts
            print(json.dumps(evidence, ensure_ascii=False, indent=2), flush=True)
        finally:
            subprocess.run([*DOCKER, 'rm', '-f', '-v', container], capture_output=True, timeout=30)


def backup(container):
    command([*DOCKER, 'exec', container, 'pg_dump', '-U', DB, '--format=custom', '--file=/tmp/copia.dump', DB],
            capture_output=True)
    command([*DOCKER, 'exec', container, 'pg_restore', '--list', '/tmp/copia.dump'], capture_output=True)
    return '/tmp/copia.dump'


def runs(sql):
    return int(sql("SELECT count(*) FROM collector_runs WHERE status = 'succeeded'"))


def provider(code, offer, env):
    """Consulta independente do adaptador, para comparar com o que a API gravou."""
    agent = env.get(AGENT, 'academic-price-monitor/1.0')
    url = f'https://{HOST}/api/v1/prices?currency=BRL&type=PRODUCT&product_code={code}&size=100'
    with urlopen(Request(url, headers={'User-Agent': agent}), timeout=30) as response:
        rows = json.load(response)['items']
    since = str(date.today() - timedelta(days=90))
    return [(str(row['id']), round(row['price'] * 100)) for row in rows
            if row['date'] >= since and row['location']['osm_name'] == offer['seller']['name']]


if __name__ == '__main__':
    signal.signal(signal.SIGTERM, interrupt)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=lambda value: Path(value).resolve(), default=DEFAULT_JAR)
    parser.add_argument('--previous-jar', type=lambda value: Path(value).resolve())
    parser.add_argument('--port', type=int, default=13032)
    parser.add_argument('--code', default='0070847022206', help='Código de barras com preço em BRL nos últimos 90 dias.')
    try:
        run(parser.parse_args())
    except KeyboardInterrupt:
        raise SystemExit(130) from None
