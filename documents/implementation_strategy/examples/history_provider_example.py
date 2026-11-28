#!/usr/bin/env python3
"""
A minimal history provider for the alert-service backtest, in Python with pyzmq (pip install pyzmq).

It shows the whole provider side of the contract in documents/implementation_strategy/06_market_data_contract.md
and is explained in 07_history_provider_guide.md. It serves synthetic 1-second bars so that it runs without any
data; to build a real provider, replace the three functions in the "DATA SOURCE" section and keep the rest.

    python history_provider_example.py --endpoint tcp://127.0.0.1:5560 --from 2026-10-12 --to 2026-10-23
    ALERT_BACKTEST_ENDPOINT=tcp://127.0.0.1:5560 ./gradlew bootRun       (in project/system)

The provider alone decides which days exist and what is in them; the service only follows the tokens.
"""
import argparse
import json
import random
from datetime import date, datetime, time, timedelta, timezone

import zmq

KNOWN_SYMBOLS = {"ES": 6000.0, "NQ": 21000.0, "YM": 44000.0, "RTY": 2200.0}  # symbol -> start price
TICK = {"ES": 0.25, "NQ": 0.25, "YM": 1.0, "RTY": 0.1}
CHUNK_BARS = 3600  # bars per reply; a page with more bars is sent in several chunks


# ---------------------------------------------------------------------------------------------------------------
# DATA SOURCE: replace these three functions with your database, files or vendor API.
# ---------------------------------------------------------------------------------------------------------------

class Source:
    def __init__(self, first: date, last: date):
        self.first, self.last = first, last

    def has_data(self, symbol: str, day: date) -> bool:
        """Whether the provider has bars for this symbol on this trading day. Here: weekdays in the span."""
        return symbol in KNOWN_SYMBOLS and self.first <= day <= self.last and day.weekday() < 5

    def next_day(self, symbol: str, day: date):
        """The next trading day with data after `day`, or None when the data ends."""
        d = day + timedelta(days=1)
        while d <= self.last:
            if self.has_data(symbol, d):
                return d
            d += timedelta(days=1)
        return None

    def bars(self, symbol: str, day: date):
        """
        The 1-second bars of one trading day, in time order. A trading day runs from 18:00 New York the evening
        before to 18:00 New York on `day`. This example sends five minutes at 10:00 UTC (always inside that span,
        winter and summer), as {"startTime": UTC epoch nanoseconds, open, high, low, close, volume}.
        """
        rng = random.Random(f"{symbol}-{day}")  # the same day always gives the same bars
        price = KNOWN_SYMBOLS[symbol]
        start = datetime.combine(day, time(10, 0), tzinfo=timezone.utc)
        out = []
        for second in range(300):
            moves = [price]
            for _ in range(4):
                moves.append(moves[-1] + rng.gauss(0, 1) * TICK[symbol] * 2)
            lo, hi = min(moves), max(moves)
            tick = TICK[symbol]
            q = lambda p: round(round(p / tick) * tick, 4)
            out.append({
                "startTime": int((start + timedelta(seconds=second)).timestamp()) * 1_000_000_000,
                "open": q(moves[0]), "high": q(hi), "low": q(lo), "close": q(moves[-1]),
                "volume": rng.randint(1, 50),
            })
            price = moves[-1]
        return out


# ---------------------------------------------------------------------------------------------------------------
# PROTOCOL: keep as is.
# ---------------------------------------------------------------------------------------------------------------

def token(symbol: str, day: date) -> str:
    """An opaque page token. The service never reads it; here it is SYMBOL@DATE so that no state is needed."""
    return f"{symbol}@{day.isoformat()}"


def handle(source: Source, request: dict) -> dict:
    op = request.get("op")

    if op == "start":
        # The first page of every requested symbol that has data. A symbol without data is simply absent.
        pages = {}
        for symbol in request.get("symbols", []):
            day = source.first
            while day <= source.last and not source.has_data(symbol, day):
                day += timedelta(days=1)
            if day <= source.last:
                pages[symbol] = token(symbol, day)
        return {"pages": pages}

    if op == "page":
        symbol, _, day_text = request["page"].partition("@")
        day = date.fromisoformat(day_text)
        chunk = int(request.get("chunk", 0))
        bars = source.bars(symbol, day) if source.has_data(symbol, day) else []
        chunks = max(1, -(-len(bars) // CHUNK_BARS))
        nxt = source.next_day(symbol, day)
        return {
            "chunk": chunk,
            "chunks": chunks,
            "bars": bars[chunk * CHUNK_BARS:(chunk + 1) * CHUNK_BARS],
            "next": token(symbol, nxt) if nxt else None,  # null on the provider's last day
        }

    return {"error": f"Unknown op {op!r}, expected start or page"}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--endpoint", default="tcp://127.0.0.1:5560")
    parser.add_argument("--from", dest="first", type=date.fromisoformat, default=date(2026, 10, 12))
    parser.add_argument("--to", dest="last", type=date.fromisoformat, default=date(2026, 10, 23))
    args = parser.parse_args()

    source = Source(args.first, args.last)
    socket = zmq.Context().socket(zmq.REP)
    socket.bind(args.endpoint)
    print(f"History provider on {args.endpoint}: weekdays {args.first} to {args.last}", flush=True)
    while True:
        raw = socket.recv()  # REP: every request must be answered, or the socket stops accepting requests
        try:
            reply = handle(source, json.loads(raw))
        except Exception as error:  # an error reply fails that request in the service with this text
            reply = {"error": f"{type(error).__name__}: {error}"}
        socket.send(json.dumps(reply).encode("utf-8"))


if __name__ == "__main__":
    main()
