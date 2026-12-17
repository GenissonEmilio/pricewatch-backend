#!/usr/bin/env python3
"""Comprova acesso de leitura a um anúncio do vendedor autorizado."""

import argparse
from datetime import datetime, timezone
from decimal import Decimal
import json
import os
import re
import sys
from urllib.error import HTTPError, URLError
from urllib.request import HTTPRedirectHandler, Request, build_opener

API = "https://api.mercadolibre.com"
MAX_RESPONSE_BYTES = 1024 * 1024


class NoRedirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class ProbeError(Exception):
    pass


def read_resource(opener, path, token):
    request = Request(
        API + path,
        headers={"Accept": "application/json", "Authorization": "Bearer " + token},
    )
    try:
        with opener.open(request, timeout=10) as response:
            body = response.read(MAX_RESPONSE_BYTES + 1)
    except HTTPError as error:
        # A resposta do provedor pode trazer detalhes da conta ou da credencial.
        with error:
            retry_after = error.headers.get("Retry-After", "")
            delay = f". Retry-After: {retry_after} s" if re.fullmatch(r"[0-9]{1,9}", retry_after) else ""
            raise ProbeError(f"Mercado Livre respondeu HTTP {error.code}{delay}") from None
    except (URLError, TimeoutError, OSError):
        raise ProbeError("Falha de rede durante a consulta ao Mercado Livre") from None
    if len(body) > MAX_RESPONSE_BYTES:
        raise ProbeError("Resposta acima do limite da prova de acesso")
    try:
        result = json.loads(body, parse_float=Decimal)
    except (ValueError, UnicodeError):
        raise ProbeError("O Mercado Livre retornou um JSON inválido") from None
    if not isinstance(result, dict):
        raise ProbeError("Formato de resposta inesperado")
    return result


def verify(item_id, token):
    opener = build_opener(NoRedirects)
    account = read_resource(opener, "/users/me", token)
    item = read_resource(opener, f"/items/{item_id}", token)
    seller_id = account.get("id")
    if not isinstance(seller_id, int) or seller_id <= 0 or seller_id != item.get("seller_id"):
        raise ProbeError("Use um anúncio que pertença ao vendedor que autorizou o aplicativo")
    if item.get("id") != item_id or item.get("site_id") != "MLB":
        raise ProbeError("O anúncio retornado não corresponde ao ID brasileiro solicitado")
    price = read_resource(opener, f"/items/{item_id}/sale_price?context=channel_marketplace", token)
    amount = price.get("amount")
    if isinstance(amount, bool) or not isinstance(amount, (int, Decimal)):
        raise ProbeError("A resposta não contém um preço numérico")
    amount = Decimal(amount)
    if price.get("currency_id") != "BRL" or not amount.is_finite() or not 0 < amount <= Decimal("21474836.47"):
        raise ProbeError("O preço precisa estar em BRL e caber no campo de centavos do PriceWatch")
    monetary_amount = amount.quantize(Decimal("0.01"))
    if monetary_amount != amount:
        raise ProbeError("O preço tem mais de duas casas decimais")
    return {
        "source": "mercado-livre",
        "checkedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "site": "MLB",
        "sellerOwnershipVerified": True,
        "salePriceCurrency": "BRL",
        "salePriceCents": int(monetary_amount * 100),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("item_id", help="ID MLB de um anúncio do vendedor autorizado")
    args = parser.parse_args()
    if not re.fullmatch(r"MLB[0-9]{1,20}", args.item_id):
        parser.error("use um ID brasileiro no formato MLB seguido de dígitos")
    token = os.environ.get("MERCADO_LIVRE_ACCESS_TOKEN", "")
    if not re.fullmatch(r"[A-Za-z0-9._~+/=-]{1,4096}", token):
        parser.error("configure MERCADO_LIVRE_ACCESS_TOKEN no ambiente local")
    try:
        print(json.dumps(verify(args.item_id, token), ensure_ascii=False))
    except ProbeError as failure:
        print(str(failure), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
