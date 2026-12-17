#!/usr/bin/env python3
"""Exercita a fila de push somente no ambiente Docker descartável do roteiro."""

import argparse
from contextlib import contextmanager
from datetime import datetime, timezone
import getpass
from http.client import HTTPConnection, HTTPException
import json
from pathlib import Path
import subprocess
import sys
from uuid import UUID, uuid4
import warnings


COMPOSE = Path(__file__).with_name('push-smoke.compose.yaml').resolve()
DATABASE = 'pricewatch_push_smoke'
MARKER = 'PriceWatch - teste local de push'
PHONE = 'celular@push-smoke.invalid'
ADMIN = 'admin@push-smoke.invalid'
TARGET_PRICE = 10000


class SmokeError(Exception):
    pass


def database(query, action):
    # Use o socket local do Docker e o socket interno do PostgreSQL, sem DSN do ambiente.
    command = [
        'docker', '--host=unix:///var/run/docker.sock', 'compose', '-p', 'pricewatch-push-smoke',
        '-f', str(COMPOSE), 'exec', '-T', 'db', 'psql', '-X', '-w', '-qAt',
        '-v', 'ON_ERROR_STOP=1', '-h', '/var/run/postgresql', '-U', DATABASE, '-d', DATABASE,
    ]
    try:
        result = subprocess.run(command, input=query, text=True, capture_output=True, timeout=15, check=True)
    except (subprocess.SubprocessError, OSError) as error:
        raise SmokeError(f'{action}: confira o Compose isolado e as migrações da API.') from error
    return result.stdout.splitlines()


def api(method, path, status, body=None, token=None, key=None):
    connection = HTTPConnection('127.0.0.1', 13030, timeout=15)
    headers = {'Accept': 'application/json'}
    if body is not None:
        headers['Content-Type'] = 'application/json'
    if token is not None:
        headers['Authorization'] = f'Bearer {token}'
    if key is not None:
        headers['Idempotency-Key'] = key
    request = f'{method} {path}'
    try:
        connection.request(method, '/api/v1' + path, json.dumps(body) if body is not None else None, headers)
        with connection.getresponse() as response:
            if response.status != status:
                request_id = response.getheader('X-Request-Id', '')
                reference = f' (X-Request-Id {request_id})' if request_id else ''
                raise SmokeError(f'{request} retornou HTTP {response.status}{reference}.')
            if status == 204:
                return None
            return json.load(response)['data']
    except (OSError, HTTPException, ValueError, KeyError, TypeError) as error:
        raise SmokeError(f'{request}: resposta inválida ou API indisponível em 127.0.0.1:13030.') from error
    finally:
        connection.close()


def environment_marker(create=False):
    if database('SELECT current_database(), current_user;', 'Identificar banco') != [f'{DATABASE}|{DATABASE}']:
        raise SmokeError('Banco ou usuário do PostgreSQL diferente do ambiente de teste.')
    unexpected = database(f"SELECT count(*) FROM users WHERE email NOT IN ('{PHONE}', '{ADMIN}');", 'Verificar contas')
    if unexpected != ['0']:
        raise SmokeError('O banco de teste contém contas além das duas reservadas para este roteiro.')
    if create:
        database(f"""
            INSERT INTO categories (name, created_at, updated_at)
            VALUES ('{MARKER}', now(), now()) ON CONFLICT DO NOTHING;
        """, 'Identificar ambiente isolado')
    rows = database(f"SELECT id FROM categories WHERE name = '{MARKER}';", 'Consultar ambiente isolado')
    if len(rows) != 1:
        raise SmokeError('Ambiente sem identificação. Execute preparar primeiro.')
    marker = UUID(rows[0])
    categories = api('GET', '/categories?page=1&pageSize=50', 200)
    if not any(category.get('id') == str(marker) and category.get('name') == MARKER for category in categories):
        raise SmokeError('A API na porta 13030 aponta para outro banco.')
    return marker


def password(email):
    # Uma senha digitada deve ficar de fora do histórico, da linha de comando e da saída do script.
    with warnings.catch_warnings():
        warnings.simplefilter('error', getpass.GetPassWarning)
        try:
            return getpass.getpass(f'Senha de {email} (conta descartável): ')
        except (getpass.GetPassWarning, EOFError) as error:
            raise SmokeError('Use um terminal interativo com entrada de senha oculta.') from error


def account(email):
    rows = database(f"SELECT id, role FROM users WHERE email = '{email}';", 'Identificar conta de teste')
    if not rows:
        return None
    identifier, role = rows[0].split('|')
    return UUID(identifier), role


def prepare():
    environment_marker(create=True)
    for email, name, role in [(PHONE, 'Celular de teste', 'consumer'), (ADMIN, 'Admin de teste', 'admin')]:
        existing = account(email)
        if existing is None:
            secret = password(email)
            if not 12 <= len(secret) <= 128:
                raise SmokeError('Use uma senha descartável de 12 a 128 caracteres.')
            user = api('POST', '/auth/register', 201, {'name': name, 'email': email, 'password': secret})
            existing = account(email)
            if existing != (UUID(user['id']), 'consumer'):
                raise SmokeError('A conta cadastrada pela API diverge do banco isolado.')
        user_id, existing_role = existing
        if role == 'admin' and existing_role == 'consumer':
            database(f"""
                UPDATE users SET role = 'admin', updated_at = now()
                WHERE id = '{user_id}' AND email = '{ADMIN}';
            """, 'Promover administrador de teste')
        elif existing_role != role:
            raise SmokeError(f'Papel incorreto para {email}. Recrie o ambiente de teste.')
        print(f'Conta {role}: {email}')
    print(f'Entre no app com {PHONE} e autorize o push na tela de teste.')


@contextmanager
def login(email, role):
    saved = account(email)
    if saved is None or saved[1] != role:
        raise SmokeError(f'Execute preparar para configurar {email}.')
    session = api('POST', '/auth/login', 200, {'email': email, 'password': password(email)})
    try:
        if session['user']['id'] != str(saved[0]) or session['user']['role'] != role:
            raise SmokeError('A sessão retornada pela API diverge do banco isolado.')
        yield saved[0], session['accessToken']
    finally:
        try:
            api('POST', '/auth/logout', 204, {'refreshToken': session['refreshToken']})
        except SmokeError:
            print('Não foi possível encerrar uma sessão temporária do terminal.', file=sys.stderr)


def device(user_id, platform):
    rows = database("""
        SELECT d.id, s.user_id, d.platform
        FROM push_devices d JOIN auth_sessions s ON s.id = d.session_id
        WHERE d.expo_token IS NOT NULL AND s.revoked_at IS NULL AND s.expires_at > statement_timestamp();
    """, 'Verificar dispositivo autorizado')
    if len(rows) != 1:
        raise SmokeError(f'Esperado um único dispositivo ativo no ambiente. Encontrados: {len(rows)}.')
    device_id, owner, actual_platform = rows[0].split('|')
    if owner != str(user_id) or actual_platform != platform:
        raise SmokeError('O dispositivo ativo pertence a outra conta ou plataforma.')
    return UUID(device_id)


def fixture(category, admin):
    product_id, source_id, seller_id, offer_id = (uuid4() for _ in range(4))
    label = f'Teste de push {product_id.hex[:8]}'
    database(f"""
        BEGIN;
        INSERT INTO products (id, category_id, name, equivalence_key, status, created_at, updated_at)
        VALUES ('{product_id}', '{category}', '{label}', '{product_id.hex}{offer_id.hex}', 'published', now(), now());
        INSERT INTO sources (id, code, name, enabled, validity_seconds, allowed_hosts, created_at, updated_at)
        VALUES ('{source_id}', 'push-smoke-{source_id.hex}', 'Fonte de teste', false, 86400,
                ARRAY['push-smoke.invalid'], now(), now());
        INSERT INTO sellers (id, source_id, name, created_at, updated_at)
        VALUES ('{seller_id}', '{source_id}', 'Loja de teste', now(), now());
        INSERT INTO offers (id, source_id, listing_external_id, seller_id, product_id, mapping_status,
                            mapping_reviewed_by, mapping_reviewed_at, created_at, updated_at)
        VALUES ('{offer_id}', '{source_id}', '{offer_id}', '{seller_id}', '{product_id}', 'approved',
                '{admin}', now(), now(), now());
        COMMIT;
    """, 'Preparar produto e oferta de teste')
    print(f'Produto {label} ({product_id})', flush=True)
    return product_id, offer_id


def capture(admin_token, offer, price):
    timestamp = datetime.now(timezone.utc).isoformat().replace('+00:00', 'Z')
    body = {
        'reason': 'Teste integrado local de push',
        'observation': {
            'priceCents': price, 'currency': 'BRL', 'shipping': {'status': 'unknown'},
            'availability': 'in_stock', 'sourceUrl': f'https://push-smoke.invalid/ofertas/{offer}',
            'observedAt': timestamp, 'observedAtBasis': 'fetched', 'fetchedAt': timestamp,
        },
    }
    result = api('POST', f'/admin/offers/{offer}/price-snapshots', 201, body, admin_token, f'push-smoke-{uuid4()}')
    return UUID(result['id'])


def queue(identifier, *, by_snapshot=False):
    criterion = 'n.trigger_snapshot_id' if by_snapshot else 'n.id'
    rows = database(f"""
        SELECT row_to_json(status) FROM (
            SELECT n.id AS notification_id, n.product_id, n.user_id, n.alert_id, q.device_id, q.state,
                   q.send_attempts, q.receipt_attempts, q.ticket_id IS NOT NULL AS ticket_registrado, q.available_at
            FROM notifications n JOIN offers o ON o.id = n.offer_id
            JOIN sources s ON s.id = o.source_id AND s.code LIKE 'push-smoke-%'
            LEFT JOIN push_outbox q ON q.notification_id = n.id
            WHERE {criterion} = '{identifier}'
        ) status;
    """, 'Consultar fila de push')
    return [json.loads(row) for row in rows]


def show_status(rows):
    if not rows:
        raise SmokeError('Nenhuma notificação de teste encontrada para esse ID.')
    print(json.dumps(rows, ensure_ascii=False, indent=2))


def trigger(platform):
    category = environment_marker()
    phone = account(PHONE)
    if phone is None or phone[1] != 'consumer':
        raise SmokeError('Execute preparar e entre com a conta de teste no celular.')
    target = device(phone[0], platform)
    print(f'Dispositivo selecionado: {target} ({platform})')
    with login(ADMIN, 'admin') as (admin_id, admin_token), login(PHONE, 'consumer') as (phone_id, consumer_token):
        product, offer = fixture(category, admin_id)
        capture(admin_token, offer, 12000)
        alert = api('POST', '/alerts', 201, {'productId': str(product), 'targetPriceCents': TARGET_PRICE},
                    consumer_token)
        alert_id = UUID(alert['id'])
        active = database(f"""
            SELECT id, user_id, armed FROM alerts
            WHERE product_id = '{product}' AND status = 'active' AND deleted_at IS NULL;
        """, 'Verificar alerta de teste')
        if active != [f'{alert_id}|{phone_id}|t'] or device(phone_id, platform) != target:
            raise SmokeError('O alerta ou o dispositivo mudou antes da captura que dispara a notificação.')
        snapshot = capture(admin_token, offer, 9000)
        print(f'Captura de R$ 90,00: {snapshot}', flush=True)
        rows = queue(snapshot, by_snapshot=True)
        show_status(rows)
        if (len(rows) != 1 or rows[0]['user_id'] != str(phone_id) or rows[0]['device_id'] != str(target)
                or rows[0]['alert_id'] != str(alert_id) or rows[0]['product_id'] != str(product)):
            raise SmokeError('A captura não gerou exatamente uma notificação enfileirada para o aparelho selecionado.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    subcommands = parser.add_subparsers(dest='command', required=True)
    subcommands.add_parser('preparar', help='criar as contas descartáveis')
    send = subcommands.add_parser('disparar', help='gerar uma notificação para o aparelho de teste')
    send.add_argument('--plataforma', choices=('android', 'ios'), required=True)
    status = subcommands.add_parser('status', help='consultar a fila e o recibo de uma notificação')
    status.add_argument('notificacao', type=UUID)
    args = parser.parse_args()
    try:
        if args.command == 'preparar':
            prepare()
        elif args.command == 'disparar':
            trigger(args.plataforma)
        else:
            environment_marker()
            show_status(queue(args.notificacao))
    except (SmokeError, ValueError, KeyError, TypeError, AttributeError) as error:
        print(f'Falha no teste: {error if isinstance(error, SmokeError) else "dados inesperados no ambiente isolado."}',
              file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        return 130
    return 0


if __name__ == '__main__':
    sys.exit(main())
