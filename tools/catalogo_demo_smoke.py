#!/usr/bin/env python3
"""Valida a coleta agendada do catálogo HTTPS com produtos declaradamente fictícios."""
import argparse
from base64 import b64encode
from http.client import HTTPConnection
import json
import os
from pathlib import Path
import re
import secrets
import signal
import socket
import subprocess
import tempfile
import time
from urllib.parse import urlsplit
from uuid import UUID, uuid4


BACKEND = Path(__file__).resolve().parents[1]
DEFAULT_JAR = BACKEND / 'target/pricewatch-api-0.0.1-SNAPSHOT.jar'
DB = 'pricewatch_demo'
EMAIL = 'conta@pricewatch-demo.invalid'
DEFAULT_FEED = 'https://genissonemilio.github.io/pricewatch-catalogo-demo/catalogo.json'
SCOPE = 'pricewatch.collector.sources.catalogo-demo'
HOSTNAME = re.compile(r'[a-z0-9.-]+')


def command(arguments, **kwargs):
    return subprocess.run(arguments, check=True, timeout=40, **kwargs)


def api(port, method, route, expected=200, body=None, token=None):
    connection = HTTPConnection('127.0.0.1', port, timeout=4)
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    try:
        connection.request(method, '/api/v1' + route, json.dumps(body) if body else None, headers)
        response = connection.getresponse()
        if response.status != expected:
            raise ValueError(f'{route} retornou HTTP {response.status}; esperado {expected}.')
        return json.load(response)['data'] if expected != 204 else None
    finally:
        connection.close()


def wait_for(callback, seconds=35):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        result = callback()
        if result:
            return result
        time.sleep(0.4)
    raise RuntimeError(f'O ambiente não atingiu o estado esperado em {seconds} segundos.')


def fixture(sql, user, headset, keyboard, feed_host):
    category, source, seller = (str(uuid4()) for _ in range(3))
    sql(f"""
      BEGIN;
      INSERT INTO categories (id,name,created_at,updated_at)
      VALUES ('{category}','Demonstração fictícia',now(),now());
      INSERT INTO products (id,category_id,name,equivalence_key,status,created_at,updated_at)
      VALUES ('{headset}','{category}','Fone Bluetooth Série A · Demonstração',
              '{headset.hex}{headset.hex}','published',now(),now()),
             ('{keyboard}','{category}','Teclado compacto Série B · Demonstração',
              '{keyboard.hex}{keyboard.hex}','published',now(),now());
      INSERT INTO sources (id,code,name,enabled,validity_seconds,allowed_hosts,created_at,updated_at)
      VALUES ('{source}','catalogo-demo','Catálogo fictício PriceWatch',false,86400,ARRAY['{feed_host}'],now(),now());
      INSERT INTO sellers (id,source_id,external_id,name,created_at,updated_at)
      VALUES ('{seller}','{source}','loja-demo','Loja Fictícia PriceWatch',now(),now());
      INSERT INTO offers (source_id,listing_external_id,seller_external_id,seller_id,product_id,mapping_status,
                          mapping_reviewed_by,mapping_reviewed_at,created_at,updated_at)
      VALUES ('{source}','fone-serie-a','loja-demo','{seller}','{headset}','approved',
              '{user}',now(),now(),now()),
             ('{source}','teclado-serie-b','loja-demo','{seller}','{keyboard}','approved',
              '{user}',now(),now(),now());
      COMMIT;
    """)
    return source


def catalog_feed():
    value = os.environ.get('PRICEWATCH_CATALOGO_DEMO_URL', DEFAULT_FEED)
    invalid = 'Configure PRICEWATCH_CATALOGO_DEMO_URL com HTTPS, sem credenciais, consulta, fragmento ou porta não padrão.'
    try:
        url = urlsplit(value)
        host = url.hostname
        if (url.scheme != 'https' or not host or not HOSTNAME.fullmatch(host)
                or url.netloc.lower() not in (host, f'{host}:443')
                or not 0 < len(value) <= 2048 or any(char.isspace() or ord(char) < 32 for char in value)
                or any(char in value for char in ('?', '#', '\\'))):
            raise ValueError
    except ValueError:
        raise SystemExit(invalid) from None
    return value, host


def run(args):
    feed, feed_host = catalog_feed()
    protected_build = Path.home() / '.local/bin/codex-build'
    if protected_build.is_file() and not os.environ.get('CODEX_BUILD_SCOPE', '').startswith('codex-build'):
        raise SystemExit('Neste computador, execute a demonstração com o codex-build.')
    if not args.jar.is_file():
        raise SystemExit('Empacote a API ou informe um JAR empacotado em --jar.')
    if args.await_price is not None and not 0 < args.await_price <= args.target < args.initial_price:
        raise SystemExit('Informe uma queda que cruze o preço-alvo.')
    with socket.socket() as listener:
        listener.bind(('127.0.0.1', args.port))
    docker = ['docker', '--host=unix:///var/run/docker.sock']
    label = 'pricewatch-demo-run'
    nonce = uuid4().hex
    container = f'{label}-{nonce}'
    db_password = secrets.token_urlsafe(24)
    app = None
    with tempfile.TemporaryDirectory(prefix='pricewatch-catalogo-demo.') as temp:
        workspace = Path(temp)
        try:
            command([*docker, 'run', '--detach', '--rm', '--pull', 'never',
                     '--name', container, '--label', f'{label}={nonce}', '--memory', '320m',
                     '--memory-swap', '320m', '--cpus', '1', '--publish', '127.0.0.1::5432',
                     '-e','POSTGRES_PASSWORD','-e',f'POSTGRES_USER={DB}','-e',f'POSTGRES_DB={DB}',
                     'postgres:17.11'],
                    env={**os.environ, 'POSTGRES_PASSWORD': db_password}, capture_output=True)
            wait_for(lambda: subprocess.run([*docker,'exec',container,'pg_isready','-h','127.0.0.1','-U',DB],
                                             stdout=subprocess.DEVNULL, timeout=5).returncode == 0)
            port_record = command([*docker,'port',container,'5432/tcp'],capture_output=True,text=True).stdout.strip()
            host, db_port = port_record.split(':')
            assert host == '127.0.0.1'

            def sql(statement):
                return command([*docker,'exec','-i',container,'psql','-X','-qAt','-v','ON_ERROR_STOP=1','-U',DB,
                                '-d',DB], input=statement, capture_output=True, text=True).stdout.strip()

            env = {key: val for key, val in os.environ.items()
                   if not key.startswith(('PRICEWATCH_', 'SPRING_', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS'))}
            env.update(APP_ENV='development', HOST='127.0.0.1', PORT=str(args.port),
                       DATABASE_URL=f'jdbc:postgresql://127.0.0.1:{db_port}/{DB}',
                       DATABASE_USERNAME=DB, DATABASE_PASSWORD=db_password,
                       PRICEWATCH_CATALOGO_DEMO_URL=feed,
                       JWT_SIGNING_KEY=b64encode(secrets.token_bytes(32)).decode())
            with (workspace/'api.log').open('w+') as log:
                app = subprocess.Popen(['java','-Xmx384m','-XX:ActiveProcessorCount=2',
                    '-jar', str(args.jar),
                    '--spring.config.import=', '--pricewatch.push.enabled=false',
                    '--pricewatch.mercado-livre.enabled=false', '--pricewatch.catalogo-demo.enabled=true',
                    '--pricewatch.collector.poll-interval=PT1S',
                    f'--{SCOPE}.interval=PT5S', f'--{SCOPE}.max-run-duration=PT10S',
                    f'--{SCOPE}.request-timeout=PT8S', f'--{SCOPE}.min-request-interval=PT0.1S',
                    f'--{SCOPE}.retry-base-delay=PT0.1S', f'--{SCOPE}.retry-max-delay=PT1S',
                    f'--{SCOPE}.max-pages=1', f'--{SCOPE}.max-items=2', f'--{SCOPE}.max-attempts=1'],
                    cwd=workspace,env=env,stdout=log,stderr=subprocess.STDOUT)

                def ready():
                    if app.poll() is not None:
                        log.seek(0)
                        raise RuntimeError('Falha ao iniciar Spring Boot.\n'+log.read()[-5000:])
                    try:
                        health = api(args.port,'GET','/health/ready')
                        return health['status'] == 'ready' and sql('SELECT current_database()') == DB
                    except OSError:
                        return False

                wait_for(ready)
                credentials = {'email': EMAIL, 'password': secrets.token_hex(18)}
                user = api(args.port,'POST','/auth/register',201,{'name':'Conta fictícia',**credentials})
                session = api(args.port,'POST','/auth/login',body=credentials)
                assert user['id'] == session['user']['id']
                product, keyboard = uuid4(), uuid4()
                source = fixture(sql, UUID(user['id']), product, keyboard, feed_host)
                assert api(args.port,'GET',f'/products/{product}')['name'].endswith('Demonstração')
                if args.await_price is not None:
                    api(args.port,'POST','/alerts',201,{'productId':str(product),'targetPriceCents':args.target},
                        session['accessToken'])
                assert api(args.port,'GET','/notifications',token=session['accessToken']) == []
                if args.keep:
                    print(f'Abra http://127.0.0.1:{args.port}/api/v1/products/{product} no navegador.',flush=True)
                sql(f"UPDATE sources SET enabled = true WHERE id = '{source}'")
                print(f'Fonte fictícia habilitada. Agendador consultando por HTTPS: {feed}',
                      flush=True)

                def observed(cents, rounds):
                    runs = successful_runs(sql, source)
                    if len(runs) < rounds:
                        return None
                    history = api(args.port,'GET',f'/products/{product}/price-history')
                    prices = [row['observation']['priceCents'] for row in history]
                    return (runs, prices) if prices and prices[0] == cents else None

                try:
                    wait_for(lambda: observed(args.initial_price, 1 if args.await_price else 2))
                    print(f'CAPTURA INICIAL CONFIRMADA: {args.initial_price} centavos.',flush=True)
                    if args.await_price is not None:
                        wait_for(lambda: observed(args.await_price, 2), 360)
                except RuntimeError:
                    log.seek(0)
                    print(log.read()[-4300:],flush=True)
                    raise
                sql(f"UPDATE sources SET enabled = false WHERE id = '{source}'")
                wait_for(lambda: sql(f"""SELECT count(*) FROM collector_runs
                        WHERE source_id = '{source}' AND status = 'running'""") == '0')
                snapshots = sql(f"""SELECT price_cents,currency,origin FROM price_snapshots
                         WHERE source_id = '{source}' AND product_id = '{product}'
                         ORDER BY observed_at DESC""").splitlines()
                runs = successful_runs(sql, source)
                history = api(args.port,'GET',f'/products/{product}/price-history')
                prices = [row['observation']['priceCents'] for row in history]
                assert all(row['observation']['sourceUrl'] == feed for row in history)
                detail = api(args.port,'GET',f'/products/{product}')
                notifications = api(args.port,'GET','/notifications',token=session['accessToken'])
                current = args.await_price or args.initial_price
                assert snapshots[:len(prices)] == [f'{cents}|BRL|collector' for cents in prices], snapshots
                assert detail['lowestEligiblePrice']['priceCents'] == current, detail
                if args.await_price is not None:
                    assert args.initial_price in prices
                    assert len(notifications) == 1 and notifications[0]['priceCents'] == current
                evidence = {
                    'source': 'catalogo-demo', 'feed': feed,
                    'synthetic': True, 'collections': len(runs), 'offers_per_collection': 2,
                    'snapshots_cents': prices, 'snapshot_origin': 'collector', 'current_price_cents': current,
                    'target_cents': args.target if args.await_price is not None else None,
                    'notification_count': len(notifications), 'product_id': str(product)
                }
                print(json.dumps(evidence, ensure_ascii=False), flush=True)
                if args.keep:
                    print(f'Histórico: http://127.0.0.1:{args.port}/api/v1/products/{product}/price-history',flush=True)
                    input('Enter para encerrar o ambiente descartável. ')
                api(args.port,'POST','/auth/logout',204,{'refreshToken':session['refreshToken']})
        finally:
            if app is not None and app.poll() is None:
                app.terminate()
                try:
                    app.wait(timeout=14)
                except subprocess.TimeoutExpired:
                    app.kill()
                    app.wait(timeout=8)
            owner = subprocess.run([*docker,'inspect','--format',f'{{{{ index .Config.Labels "{label}" }}}}',
                                    container],capture_output=True,text=True,timeout=8)
            if owner.returncode == 0 and owner.stdout.strip() == nonce:
                command([*docker,'rm','-f','-v',container],capture_output=True)


def successful_runs(sql, source):
    return sql(f"""SELECT status,items_accepted FROM collector_runs
                    WHERE source_id = '{source}' AND status = 'succeeded' AND items_accepted = 2
                    ORDER BY started_at""").splitlines()


def interrupt(*_):
    raise KeyboardInterrupt()


if __name__ == '__main__':
    signal.signal(signal.SIGTERM, interrupt)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=lambda value: Path(value).resolve(), default=DEFAULT_JAR)
    parser.add_argument('--port',type=int,default=13031)
    parser.add_argument('--initial-price',type=int,default=9000, help='Preço inicial do fone no feed, em centavos.')
    parser.add_argument('--await-price',type=int,help='Aguarda este novo preço no feed e valida o disparo do alerta.')
    parser.add_argument('--target',type=int,default=10000,help='Preço-alvo quando --await-price é informado.')
    parser.add_argument('--keep',action='store_true')
    try:
        run(parser.parse_args())
    except KeyboardInterrupt:
        raise SystemExit(130) from None
