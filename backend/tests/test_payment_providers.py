"""Synthetic wire fixtures only; no network, keys, wallet or real transfers."""
from copy import deepcopy
from datetime import datetime, timezone
from decimal import Decimal
import unittest

from payment_providers import CoinGecko, Dogecoin, ProviderError, TronGrid, address_payload
from test_payment_ledger import fixture_address


TX = "ab" * 32
NOW = 100000


class Wire:
    def __init__(self, responses):
        self.responses = list(responses)
        self.calls = []

    def __call__(self, url, headers=None, body=None):
        self.calls.append((url, headers, body))
        return deepcopy(self.responses.pop(0))


class ProviderTests(unittest.TestCase):
    def setUp(self):
        self.trx = fixture_address(0x41)
        self.doge = fixture_address(0x1e)
        self.sender_trx = fixture_address(0x41, 8)
        self.sender_doge = fixture_address(0x1e, 8)
        self.tron_tx = {
            "txID": TX, "ret": [{"contractRet": "SUCCESS"}],
            "raw_data": {"contract": [{"type": "TransferContract", "parameter": {
                "type_url": "type.googleapis.com/protocol.TransferContract",
                "value": {"owner_address": address_payload("TRX", self.sender_trx).hex(),
                          "to_address": address_payload("TRX", self.trx).hex(), "amount": 4_000_000}
            }}]},
        }
        self.tron_info = {"id": TX, "blockNumber": 10, "blockTimeStamp": NOW * 1000,
                          "receipt": {"net_usage": 200}}
        self.doge_tx = {
            "hash": TX, "confirmations": 6, "double_spend": False, "block_hash": "bc" * 32,
            "block_height": 10, "confirmed": datetime.fromtimestamp(NOW, timezone.utc).isoformat(),
            "vin_sz": 1, "vout_sz": 2, "inputs": [{"addresses": [self.sender_doge]}],
            "outputs": [
                {"addresses": [self.sender_doge],
                 "script": "76a914" + address_payload("DOGE", self.sender_doge)[1:].hex() + "88ac",
                 "script_type": "pay-to-pubkey-hash", "value": 123},
                {"addresses": [self.doge],
                 "script": "76a914" + address_payload("DOGE", self.doge)[1:].hex() + "88ac",
                 "script_type": "pay-to-pubkey-hash", "value": 400_000_000},
            ]
        }

    def test_quote_decimal_and_freshness(self):
        wire = Wire([{"tron": {"usd": Decimal("0.24757824"), "last_updated_at": NOW - 30}}])
        q = CoinGecko("fixture", wire, lambda: NOW).quote("TRX")
        self.assertEqual(q.usd_per_coin, "0.24757824")
        self.assertEqual(q.observed_at, NOW - 30)
        self.assertIn("ids=tron", wire.calls[0][0])
        self.assertIn("include_last_updated_at=true", wire.calls[0][0])
        self.assertEqual(wire.calls[0][1], {"x-cg-demo-api-key": "fixture"})
        for invalid in (None, "0.1", Decimal("NaN"), Decimal("0")):
            with self.assertRaises(ProviderError):
                CoinGecko("fixture", Wire([{"dogecoin": {"usd": invalid, "last_updated_at": NOW}}]),
                          lambda: NOW).quote("DOGE")
        with self.assertRaises(ProviderError):
            CoinGecko("fixture", Wire([{"dogecoin": {"usd": 1, "last_updated_at": NOW - 121}}]),
                      lambda: NOW).quote("DOGE")

    def test_tron_native_solidified_receipt(self):
        wire = Wire([self.tron_tx, self.tron_info])
        evidence = TronGrid("fixture", wire).verify(TX.upper(), self.trx)
        self.assertEqual(len(evidence), 1)
        self.assertEqual(evidence[0].amount_units, 4_000_000)
        self.assertEqual(evidence[0].included_at, NOW)
        self.assertTrue(evidence[0].finalized)
        self.assertEqual([c[0] for c in wire.calls], [
            "https://api.trongrid.io/walletsolidity/gettransactionbyid",
            "https://api.trongrid.io/walletsolidity/gettransactioninfobyid"])
        self.assertEqual(wire.calls[0][2], {"value": TX})

    def test_tron_failure_not_solidified_wrong_asset_or_self_payment(self):
        self.assertEqual(TronGrid("fixture", Wire([{}])).verify(TX, self.trx), [])
        self.assertEqual(TronGrid("fixture", Wire([self.tron_tx, {}])).verify(TX, self.trx), [])
        for kind in ("TriggerSmartContract", "TransferAssetContract"):
            changed = deepcopy(self.tron_tx)
            changed["raw_data"]["contract"][0]["type"] = kind
            self.assertEqual(TronGrid("fixture", Wire([changed])).verify(TX, self.trx), [])
        changed = deepcopy(self.tron_tx)
        changed["raw_data"]["contract"][0]["parameter"]["value"]["owner_address"] = address_payload("TRX", self.trx).hex()
        self.assertEqual(TronGrid("fixture", Wire([changed])).verify(TX, self.trx), [])
        changed = deepcopy(self.tron_info)
        changed["receipt"]["result"] = "REVERT"
        self.assertEqual(TronGrid("fixture", Wire([self.tron_tx, changed])).verify(TX, self.trx), [])
        changed = deepcopy(self.tron_info)
        changed["id"] = "cc" * 32
        with self.assertRaises(ProviderError):
            TronGrid("fixture", Wire([self.tron_tx, changed])).verify(TX, self.trx)

    def test_doge_outpoint_script_and_value(self):
        wire = Wire([self.doge_tx])
        evidence = Dogecoin(wire).verify(TX, self.doge)
        self.assertEqual(len(evidence), 1)
        self.assertEqual(evidence[0].output_index, 1)
        self.assertEqual(evidence[0].amount_units, 400_000_000)
        self.assertEqual(evidence[0].included_at, NOW)
        self.assertTrue(evidence[0].finalized)
        self.assertEqual(wire.calls[0][0], "https://api.blockcypher.com/v1/doge/main/txs/" + TX + "?limit=100")

    def test_doge_unconfirmed_double_spend_and_self_change(self):
        for key, value in (("confirmations", 5), ("double_spend", True),
                           ("inputs", [{"addresses": [self.doge]}])):
            changed = deepcopy(self.doge_tx)
            changed[key] = value
            self.assertEqual(Dogecoin(Wire([changed])).verify(TX, self.doge), [])

    def test_doge_partial_and_wrong_script_fail_closed(self):
        for key, value in (("vout_sz", 3), ("next_outputs", "unexpected"),
                           ("block_hash", None), ("confirmed", "invalid")):
            changed = deepcopy(self.doge_tx)
            changed[key] = value
            with self.assertRaises(ProviderError):
                Dogecoin(Wire([changed])).verify(TX, self.doge)
        changed = deepcopy(self.doge_tx)
        changed["outputs"][1]["script"] = changed["outputs"][0]["script"]
        with self.assertRaises(ProviderError):
            Dogecoin(Wire([changed])).verify(TX, self.doge)

    def test_tron_history_cursor_is_bounded_and_query_remains_fixed(self):
        wire = Wire([
            {"success": True, "data": [{"txID": TX}], "meta": {"fingerprint": "next"}},
            {"success": True, "data": [{"txID": "cc" * 32}], "meta": {}},
        ])
        self.assertEqual(TronGrid("fixture", wire).candidates(self.trx, NOW-60, NOW),
                         [TX, "cc" * 32])
        self.assertIn("only_confirmed=true", wire.calls[0][0])
        self.assertTrue(wire.calls[1][0].startswith(wire.calls[0][0] + "&fingerprint="))
        loop = {"success": True, "data": [], "meta": {"fingerprint": "same"}}
        with self.assertRaises(ProviderError):
            TronGrid("fixture", Wire([loop, loop])).candidates(self.trx, NOW-60, NOW)

    def test_doge_candidate_history_rejects_partial(self):
        stamp = datetime.fromtimestamp(NOW, timezone.utc).isoformat()
        row = {"tx_hash": TX, "tx_output_n": 1, "confirmations": 6, "confirmed": stamp}
        data = {"address": self.doge, "n_tx": 1, "txrefs": [row]}
        self.assertEqual(Dogecoin(Wire([data])).candidates(self.doge, NOW-60, NOW), [TX])
        data["hasMore"] = True
        with self.assertRaises(ProviderError):
            Dogecoin(Wire([data])).candidates(self.doge, NOW-60, NOW)
