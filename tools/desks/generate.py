#!/usr/bin/env python3
"""Generate the recorded desks and the shared Desk v1 fixtures from spec/desks/curated-v1.json.

  python3 tools/desks/generate.py           rewrite every generated file
  python3 tools/desks/generate.py --check   generate twice into clean folders and require both
                                            to match the files in the repo byte for byte

The output depends only on the curated file: fixed key order, UTF-8 and LF line endings.
Nothing here runs in the app, which only reads the files written here.
"""

import argparse
import copy
import json
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CURATED = ROOT / "spec/desks/curated-v1.json"
ASSETS = Path("app/src/main/assets/desks")
FIXTURES = Path("spec/desks/fixtures")
MAX_BYTES = 4096


def compact(value):
    return (json.dumps(value, ensure_ascii=False, separators=(",", ":")) + "\n").encode("utf-8")


def pretty(value):
    return (json.dumps(value, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def padded(body, size):
    """The same JSON followed by spaces, exactly size bytes long."""
    text = body.rstrip(b"\n")
    return text + b" " * (size - len(text) - 1) + b"\n"


def desk_of(card):
    intents = [
        {"side": intent["side"], "lots": intent["lots"], "offsetTicks": intent["offsetTicks"]}
        for intent in card["intents"]
    ]
    return {"v": 1, "cardId": card["id"], "intents": intents}


def edited(desk, change):
    copied = copy.deepcopy(desk)
    change(copied)
    return compact(copied)


def good(name, card_id, body, desk):
    file = f"good/{name}.json"
    return file, body, {"file": file, "cardId": card_id, "valid": True, "desk": desk}


def bad(name, card_id, rule, body):
    file = f"bad/{name}.json"
    return file, body, {"file": file, "cardId": card_id, "valid": False, "rule": rule}


def good_cases(cards):
    base = desk_of(cards[0])
    card = base["cardId"]
    reordered = {
        "intents": [
            {"offsetTicks": intent["offsetTicks"], "lots": intent["lots"], "side": intent["side"]}
            for intent in base["intents"]
        ],
        "cardId": card,
        "v": 1,
    }
    edges = {
        "v": 1,
        "cardId": cards[-1]["id"],
        "intents": [
            {"side": "buy", "lots": 1, "offsetTicks": -2},
            {"side": "buy", "lots": 3, "offsetTicks": 2},
            {"side": "sell", "lots": 1, "offsetTicks": -2},
            {"side": "sell", "lots": 3, "offsetTicks": 2},
        ],
    }
    recorded = [good(c["id"], c["id"], compact(desk_of(c)), desk_of(c)) for c in cards]
    return recorded + [
        good("pretty-printed", card, pretty(base), base),
        good("reordered-fields", card, compact(reordered), base),
        good("escaped-text", card, compact(base).replace(b'"buy"', b'"b\\u0075y"'), base),
        good("at-size-limit", card, padded(compact(base), MAX_BYTES), base),
        good("edge-values", edges["cardId"], compact(edges), edges),
    ]


def bad_cases(cards):
    """Each bad fixture breaks exactly one rule of an otherwise valid desk."""
    base = desk_of(cards[0])
    card = base["cardId"]
    text = compact(base)

    def raw(old, new):
        assert old in text, old
        return text.replace(old, new, 1)

    def intent(**fields):
        return edited(base, lambda desk: desk["intents"][0].update(fields))

    return [
        bad("oversized", card, "size", padded(text, MAX_BYTES + 1)),
        bad("byte-order-mark", card, "encoding", b"\xef\xbb\xbf" + text),
        bad("invalid-utf8", card, "encoding", raw(b'"buy"', b'"b\xffy"')),
        bad("empty", card, "syntax", b""),
        bad("truncated", card, "syntax", text[: len(text) // 2]),
        bad("trailing-comma", card, "syntax", raw(b"}]}", b"},]}")),
        bad("single-quotes", card, "syntax", text.replace(b'"', b"'")),
        bad("comment", card, "syntax", raw(b'"v":1,', b'"v":1,/* reviewed */')),
        bad("trailing-content", card, "syntax", text + b"{}\n"),
        bad("nan", card, "syntax", raw(b'"lots":3', b'"lots":NaN')),
        bad("deep-nesting", card, "syntax", raw(b'"v":1,', b'"extra":' + b"[" * 1000 + b"]" * 1000 + b',"v":1,')),
        bad("not-an-object", card, "fields", b"[" + text.rstrip(b"\n") + b"]\n"),
        bad("null-document", card, "fields", b"null\n"),
        bad("unknown-field", card, "fields", edited(base, lambda desk: desk.update(note="steady buyers"))),
        bad("unknown-intent-field", card, "fields", intent(price=10050)),
        bad("missing-version", card, "fields", edited(base, lambda desk: desk.pop("v"))),
        bad("missing-card", card, "fields", edited(base, lambda desk: desk.pop("cardId"))),
        bad("missing-intents", card, "fields", edited(base, lambda desk: desk.pop("intents"))),
        bad("missing-lots", card, "fields", edited(base, lambda desk: desk["intents"][0].pop("lots"))),
        bad("repeated-field", card, "fields", raw(b'"lots":3', b'"lots":3,"lots":1')),
        bad("version-2", card, "version", edited(base, lambda desk: desk.update(v=2))),
        bad("version-text", card, "version", edited(base, lambda desk: desk.update(v="1"))),
        bad("other-card", card, "card", compact(desk_of(cards[1]))),
        bad("uncurated-card", "nimbus-merger", "card", edited(base, lambda desk: desk.update(cardId="nimbus-merger"))),
        bad("card-in-capitals", card, "card", edited(base, lambda desk: desk.update(cardId=card.upper()))),
        bad("card-number", card, "card", edited(base, lambda desk: desk.update(cardId=7))),
        bad("no-intents", card, "intents", edited(base, lambda desk: desk.update(intents=[]))),
        bad("five-intents", card, "intents", edited(base, lambda desk: desk.update(intents=(desk["intents"] * 2)[:5]))),
        bad("intents-object", card, "intents", edited(base, lambda desk: desk.update(intents=desk["intents"][0]))),
        bad("intent-list", card, "intents", edited(base, lambda desk: desk.update(intents=[["buy", 3, 1]]))),
        bad("side-capitals", card, "side", intent(side="BUY")),
        bad("side-hold", card, "side", intent(side="hold")),
        bad("lots-zero", card, "lots", intent(lots=0)),
        bad("lots-four", card, "lots", intent(lots=4)),
        bad("lots-text", card, "lots", intent(lots="3")),
        bad("lots-fraction", card, "lots", intent(lots=2.5)),
        bad("lots-decimal-point", card, "lots", raw(b'"lots":3', b'"lots":3.0')),
        bad("lots-exponent", card, "lots", raw(b'"lots":3', b'"lots":3e0')),
        bad("lots-null", card, "lots", intent(lots=None)),
        bad("lots-huge", card, "lots", raw(b'"lots":3', b'"lots":99999999999999999999')),
        bad("offset-three", card, "offsetTicks", intent(offsetTicks=3)),
        bad("offset-minus-three", card, "offsetTicks", intent(offsetTicks=-3)),
        bad("offset-boolean", card, "offsetTicks", intent(offsetTicks=True)),
    ]


def generate(curated):
    """Every generated file, by path from the repo root, in a fixed order."""
    cards = curated["cards"]
    card_list = {
        "v": 1,
        "cards": [{"id": c["id"], "headline": c["headline"], "context": c["context"]} for c in cards],
    }
    files = {ASSETS / "cards.json": pretty(card_list)}
    files.update({ASSETS / f"{c['id']}.json": compact(desk_of(c)) for c in cards})
    cases = good_cases(cards) + bad_cases(cards)
    files.update({FIXTURES / file: body for file, body, _ in cases})
    manifest = {"v": 1, "maxBytes": MAX_BYTES, "cases": [entry for _, _, entry in cases]}
    files[FIXTURES / "cases.json"] = pretty(manifest)
    return files


def owned_files(root):
    """The generated files present under root: the desk assets and the whole fixture tree."""
    paths = list((root / ASSETS).glob("*.json"))
    paths += [path for path in (root / FIXTURES).rglob("*") if path.is_file()]
    return {path.relative_to(root): path.read_bytes() for path in paths}


def write(files, root):
    for path, body in files.items():
        target = root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(body)


def load_curated():
    return json.loads(CURATED.read_bytes())


def regenerate():
    files = generate(load_curated())
    for stale in owned_files(ROOT).keys() - files.keys():
        (ROOT / stale).unlink()
    write(files, ROOT)
    print(f"Wrote {len(files)} files.")
    return 0


def check():
    in_repo = owned_files(ROOT)
    for run in (1, 2):
        with tempfile.TemporaryDirectory() as folder:
            clean = Path(folder)
            write(generate(load_curated()), clean)
            produced = owned_files(clean)
        if produced != in_repo:
            changed = sorted(str(p) for p in produced.keys() | in_repo.keys() if produced.get(p) != in_repo.get(p))
            print(f"Generation {run} differs from the repo in: {', '.join(changed)}", file=sys.stderr)
            return 1
    print(f"Two clean generations match all {len(in_repo)} generated files byte for byte.")
    return 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Generate the recorded desks and the Desk v1 fixtures.")
    parser.add_argument("--check", action="store_true", help="compare two clean generations with the repo")
    sys.exit(check() if parser.parse_args().check else regenerate())
