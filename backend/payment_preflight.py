"""Read-only provider preflight. Does not create invoices or mutate 3x-ui."""
import os
import sys
import time

from payment_ledger import validate_address
from payment_providers import CoinGecko, Dogecoin, ProviderError, TronGrid


def main():
    try:
        trx_address = os.environ["PAYMENT_TRX_ADDRESS"]
        doge_address = os.environ["PAYMENT_DOGE_ADDRESS"]
        cg_key = os.environ["COINGECKO_DEMO_API_KEY"]
        tron_key = os.environ["TRONGRID_API_KEY"]
        validate_address("TRX", trx_address)
        validate_address("DOGE", doge_address)
        quotes = CoinGecko(cg_key)
        trx_price = quotes.quote("TRX")
        doge_price = quotes.quote("DOGE")
        now = int(time.time())
        tron = TronGrid(tron_key)
        doge = Dogecoin()
        # Read-only recent-history probes. They do not prove that the providers
        # can index a future payment or that a transfer will be credited.
        tron.candidates(trx_address, now - 86400, now)
        doge.candidates(doge_address, now - 86400, now)
        print("Receiving addresses: valid native mainnet formats")
        print("CoinGecko: TRX and DOGE USD quotes fresh")
        print("TronGrid: authenticated TRX history request succeeded")
        print("BlockCypher: DOGE address-history request succeeded")
        print("Preflight passed. No invoice, transfer, panel write or quota change was made.")
        print("Prices USD/native coin: TRX=" + trx_price.usd_per_coin + ", DOGE=" + doge_price.usd_per_coin)
    except KeyError:
        print("Preflight failed: required payment environment variable is missing.", file=sys.stderr)
        raise SystemExit(2)
    except (ValueError, ProviderError):
        print("Preflight failed: address, key, clock, or provider check failed. No secrets were printed.", file=sys.stderr)
        raise SystemExit(1)


if __name__ == "__main__":
    main()
