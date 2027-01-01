"""Read-only provider adapters for the payment draft. No broadcast/spending API.

Provider responses are trusted external evidence, not independently verified
full-node proof. These adapters require live contract/availability checks in a
closed preview before accepting customer funds.
"""
from datetime import datetime
from decimal import Decimal
import json
import re
import time
import urllib.request
from urllib.parse import urlencode

from panel import NoRedirect
from payment_ledger import B58, MAX_INT, Quote, Transfer, TXID, validate_address


class ProviderError(Exception):
    pass


class JsonTransport:
    def __init__(self):
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())

    def __call__(self, url, headers=None, payload=None):
        req = urllib.request.Request(
            url, data=None if payload is None else json.dumps(payload).encode("utf-8"),
            headers={"Accept": "application/json", "Content-Type": "application/json",
                     **(headers or {})})
        try:
            with self.opener.open(req, timeout=12) as response:
                if response.status != 200:
                    raise ProviderError("unexpected provider status")
                raw = response.read(2_000_001)
                if len(raw) > 2_000_000:
                    raise ProviderError("oversized provider response")
            data = json.loads(raw, parse_float=Decimal,
                              parse_constant=lambda _: (_ for _ in ()).throw(ValueError()))
        except (OSError, ValueError) as exc:
            # Do not include URLs, API credentials or remote error bodies.
            raise ProviderError("provider unavailable") from None
        if not isinstance(data, dict):
            raise ProviderError("invalid provider response")
        return data


def address_payload(asset, address):
    validate_address(asset, address)
    n = 0
    for char in address:
        n = n * 58 + B58.index(char)
    return n.to_bytes(25, "big")[:21]


def tx_id(value):
    if not isinstance(value, str) or not TXID.fullmatch(value):
        raise ProviderError("invalid transaction identity")
    return value.lower()


def positive(value, *, allow_zero=False):
    if type(value) is not int or not (0 if allow_zero else 1) <= value <= MAX_INT:
        raise ProviderError("invalid provider integer")
    return value


def secret_header(secret):
    if not isinstance(secret, str) or not 1 <= len(secret) <= 256 or any(c.isspace() for c in secret):
        raise ValueError("invalid provider API key")
    return secret


class CoinGecko:
    """Fixed USD tariff, price per native coin from a server-only Demo API key."""
    ROOT = "https://api.coingecko.com/api/v3/simple/price"
    IDS = {"TRX": "tron", "DOGE": "dogecoin"}

    def __init__(self, key, transport=None, clock=time.time):
        self.headers = {"x-cg-demo-api-key": secret_header(key)}
        self.request = transport or JsonTransport()
        self.clock = clock

    def quote(self, asset):
        if asset not in self.IDS:
            raise ProviderError("unsupported asset")
        coin = self.IDS[asset]
        data = self.request(self.ROOT + "?" + urlencode({"ids": coin, "vs_currencies": "usd",
                            "include_last_updated_at": "true", "precision": "full"}), self.headers)
        row = data.get(coin)
        if not isinstance(row, dict):
            raise ProviderError("missing price")
        rate = row.get("usd")
        if type(rate) not in (int, Decimal):
            raise ProviderError("invalid price")
        rate = Decimal(rate)
        observed = positive(row.get("last_updated_at"))
        if (not rate.is_finite() or not Decimal("0.00000001") <= rate <= Decimal("1000000")
                or not int(self.clock()) - 120 <= observed <= int(self.clock())):
            raise ProviderError("invalid or stale price")
        return Quote(str(rate), observed)


class TronGrid:
    """Mainnet solidified direct TRX TransferContract verification."""
    ROOT = "https://api.trongrid.io"

    def __init__(self, key, transport=None):
        self.headers = {"TRON-PRO-API-KEY": secret_header(key)}
        self.request = transport or JsonTransport()

    def candidates(self, destination, start, end):
        """Bounded wallet history discovery, not confirmation evidence."""
        validate_address("TRX", destination)
        params = {"only_confirmed": "true", "only_to": "true", "limit": 200,
                  "min_timestamp": start * 1000, "max_timestamp": end * 1000 + 999,
                  "order_by": "block_timestamp,asc"}
        found, markers = set(), set()
        for _ in range(5):
            page = self.request(self.ROOT + "/v1/accounts/" + destination +
                                "/transactions?" + urlencode(params), self.headers)
            rows, meta = page.get("data"), page.get("meta")
            if page.get("success") is not True or not isinstance(rows, list) or not isinstance(meta, dict):
                raise ProviderError("invalid transaction history")
            if len(rows) > 200:
                raise ProviderError("unexpected transaction page size")
            for row in rows:
                if not isinstance(row, dict):
                    raise ProviderError("invalid transaction history row")
                found.add(tx_id(row.get("txID")))
            marker = meta.get("fingerprint")
            if not marker:
                return sorted(found)
            if not isinstance(marker, str) or len(marker) > 1024 or marker in markers:
                raise ProviderError("invalid or repeating history cursor")
            markers.add(marker)
            params["fingerprint"] = marker
        raise ProviderError("history scan exceeds pilot capacity")

    def verify(self, txid, destination):
        txid = tx_id(txid)
        recipient = address_payload("TRX", destination).hex()
        tx = self.request(self.ROOT + "/walletsolidity/gettransactionbyid",
                          self.headers, {"value": txid})
        if not tx:
            return []  # Not found in the solidified view; no credit.
        if tx_id(tx.get("txID")) != txid:
            raise ProviderError("mismatching transaction")
        raw = tx.get("raw_data")
        contracts = raw.get("contract") if isinstance(raw, dict) else None
        if not isinstance(contracts, list) or len(contracts) != 1 or not isinstance(contracts[0], dict):
            raise ProviderError("unsupported transaction shape")
        contract = contracts[0]
        if contract.get("type") != "TransferContract":
            return []  # No token, internal or smart-contract transfers.
        parameter = contract.get("parameter")
        if not isinstance(parameter, dict) or parameter.get("type_url") != "type.googleapis.com/protocol.TransferContract":
            raise ProviderError("invalid transfer contract")
        value = parameter.get("value")
        if not isinstance(value, dict):
            raise ProviderError("missing transfer details")
        owner, target = value.get("owner_address"), value.get("to_address")
        if not all(isinstance(a, str) and re.fullmatch(r"41[0-9a-fA-F]{40}", a) for a in (owner, target)):
            raise ProviderError("invalid transfer addresses")
        if target.lower() != recipient or owner.lower() == recipient:
            return []  # Not an incoming payment, or self-transfer.
        amount = positive(value.get("amount"))
        ret = tx.get("ret")
        if not isinstance(ret, list) or len(ret) != 1 or not isinstance(ret[0], dict):
            raise ProviderError("missing execution result")
        if ret[0].get("contractRet") != "SUCCESS":
            return []
        info = self.request(self.ROOT + "/walletsolidity/gettransactioninfobyid",
                            self.headers, {"value": txid})
        if not info:
            return []
        if tx_id(info.get("id")) != txid:
            raise ProviderError("mismatching receipt")
        positive(info.get("blockNumber"), allow_zero=True)
        included = positive(info.get("blockTimeStamp")) // 1000
        receipt = info.get("receipt")
        if not isinstance(receipt, dict):
            raise ProviderError("missing execution receipt")
        if info.get("result") not in (None, "SUCCESS", "SUCESS") or receipt.get("result") not in (None, "SUCCESS"):
            return []
        return [Transfer("TRX", txid, 0, destination, amount, included, True, 1)]


class Dogecoin:
    """BlockCypher DOGE mainnet TX lookup; verifies P2PKH script and output index.

    No assertion of payer ownership. Never use a transaction ID supplied by an
    app as proof without this lookup and matching the account's invoice.
    """
    ROOT = "https://api.blockcypher.com/v1/doge/main/txs/"

    def __init__(self, transport=None, confirmations=6):
        if type(confirmations) is not int or confirmations < 6:
            raise ValueError("minimum confirmation policy is six")
        self.request = transport or JsonTransport()
        self.confirmations = confirmations

    def candidates(self, destination, start, end):
        """Restricted low-volume pilot: never silently ignore pagination.

        A high-volume address needs a separately reviewed fully paginated
        address index. This adapter deliberately stops if the response is partial.
        """
        validate_address("DOGE", destination)
        page = self.request("https://api.blockcypher.com/v1/doge/main/addrs/" +
                            destination + "?limit=200")
        if page.get("address") != destination or page.get("hasMore") is True:
            raise ProviderError("address history mismatch or exceeds pilot capacity")
        count = positive(page.get("n_tx"), allow_zero=True)
        refs = page.get("txrefs", [])
        if not isinstance(refs, list) or (count and not refs):
            raise ProviderError("missing confirmed transaction references")
        found = set()
        for row in refs:
            if not isinstance(row, dict) or type(row.get("tx_output_n")) is not int:
                raise ProviderError("malformed transaction reference")
            if row["tx_output_n"] < 0:
                continue  # input/outgoing
            if positive(row.get("confirmations"), allow_zero=True) < self.confirmations:
                continue
            try:
                stamp = datetime.fromisoformat(row["confirmed"].replace("Z", "+00:00"))
                if stamp.tzinfo is None:
                    raise ValueError()
                when = int(stamp.timestamp())
            except (KeyError, AttributeError, ValueError, OverflowError, OSError):
                raise ProviderError("invalid reference time") from None
            if start <= when <= end:
                found.add(tx_id(row.get("tx_hash")))
        return sorted(found)

    def verify(self, txid, destination):
        txid = tx_id(txid)
        script = "76a914" + address_payload("DOGE", destination)[1:].hex() + "88ac"
        tx = self.request(self.ROOT + txid + "?limit=100")
        if tx_id(tx.get("hash")) != txid:
            raise ProviderError("mismatching transaction")
        depth = positive(tx.get("confirmations"), allow_zero=True)
        if depth < self.confirmations or tx.get("double_spend") is not False:
            return []
        tx_id(tx.get("block_hash"))
        positive(tx.get("block_height"))
        confirmed = tx.get("confirmed")
        try:
            stamp = datetime.fromisoformat(confirmed.replace("Z", "+00:00"))
            if stamp.tzinfo is None:
                raise ValueError()
            included = positive(int(stamp.timestamp()))
        except (AttributeError, ValueError, OverflowError, OSError):
            raise ProviderError("invalid block time") from None
        inputs, outputs = tx.get("inputs"), tx.get("outputs")
        if (not isinstance(inputs, list) or not isinstance(outputs, list)
                or len(inputs) != positive(tx.get("vin_sz"))
                or len(outputs) != positive(tx.get("vout_sz"))
                or tx.get("next_inputs") or tx.get("next_outputs")
                or len(inputs) > 100 or len(outputs) > 100):
            raise ProviderError("partial or oversized transaction; operator review required")
        for entry in inputs:
            if not isinstance(entry, dict):
                raise ProviderError("invalid input")
            addresses = entry.get("addresses")
            if (not isinstance(addresses, list) or not addresses
                    or any(not isinstance(a, str) for a in addresses)):
                raise ProviderError("unsupported input; operator review required")
            if destination in addresses:
                return []  # Do not treat a wallet's own change as a payment.
        result = []
        for index, output in enumerate(outputs):
            if not isinstance(output, dict):
                raise ProviderError("invalid output")
            if output.get("script") != script:
                if destination in (output.get("addresses") or []):
                    raise ProviderError("recipient and script disagree")
                continue
            if output.get("addresses") != [destination] or output.get("script_type") != "pay-to-pubkey-hash":
                raise ProviderError("recipient and script disagree")
            amount = positive(output.get("value"))
            result.append(Transfer("DOGE", txid, index, destination, amount, included, True, depth))
        return result
