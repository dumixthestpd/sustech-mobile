"""Validate Mobile's offline emergency cards and campus places (stdlib only)."""

from pathlib import Path
import hashlib
import json
import re

ROOT = Path(__file__).resolve().parents[1] / "app/src/main/assets/emergency"


def validate(data, places):
    assert data["owner"] == "sustech-mobile" and data["flow_schema"] == 2
    contacts = {r["id"]: r for r in data["contacts"]}
    guides = {g["id"]: g for g in data["situations"]}
    nodes = {f"{g['id']}#{p['id']}": p for g in guides.values() for p in g["flow"]}
    assert len(nodes) == sum(len(g["flow"]) for g in guides.values()), "Duplicate card"
    for gid, g in guides.items():
        for p in g["flow"]:
            key = gid + "#" + p["id"]
            assert len(p["body"]["zh"]) <= 64, (key, "too much text")
            assert len(p["body"]["zh"].splitlines()) <= 2, (key, "too many paragraphs")
            assert not any(
                word in p["body"]["zh"] for word in ("不保证", "仅供参考", "不能保证")
            ), (key, "disclaimer in action")
            choices = p.get("choices", [])
            calls = p.get("calls", [])
            call = p.get("call") or g.get("urgent")
            if call:
                assert call in contacts, (key, "unknown recipient")
            available = {call, *[c["contact"] for c in calls]}
            numbers = {contacts[c]["phone"] for c in available if c}
            for lang in ("zh", "en"):
                required = set(
                    re.findall(r"(?<!\d)(110|119|120)(?!\d)", p["body"][lang] + p["title"][lang])
                )
                assert required <= numbers, (key, "instructed number missing", required - numbers)
            for target in [p.get("next"), *[c.get("target") for c in choices + calls]]:
                if target:
                    assert target in nodes, (key, "bad transition", target)
            actions = (
                len(choices)
                + len(calls)
                + len(p.get("resources", []))
                + bool(p.get("driver_message"))
                + bool(p.get("next"))
                + 1
                + (2 if call else 0)
            )
            assert actions <= 8, (key, "too many actions", actions)
    reached = set()

    def walk(key):
        if key in reached:
            return
        reached.add(key)
        p = nodes[key]
        for target in [
            p.get("next"),
            *[r.get("target") for r in p.get("choices", []) + p.get("calls", [])],
        ]:
            if target:
                walk(target)

    for g in guides.values():
        walk(g["id"] + "#" + g["flow"][0]["id"])
    assert reached == set(nodes), ("unreachable cards", set(nodes) - reached)
    assert set(contacts) <= data["call_guides"].keys()
    for guide in data["call_guides"].values():
        assert re.match(r"https://(?:[^/]+\.)?(?:gov\.cn|sustech\.edu\.cn)/", guide["url"]), guide[
            "url"
        ]
    ids = [r["id"] for r in places["places"]]
    assert len(ids) == len(set(ids))
    for p in places["places"]:
        assert p["name"] and 22.58 < p["lat"] < 22.63 and 113.97 < p["lng"] < 114.02, p
    return len(guides), len(nodes), len(ids)


def main():
    data = json.loads((ROOT / "catalog.json").read_text("utf-8"))
    places = json.loads((ROOT / "places.json").read_text("utf-8"))
    counts = validate(data, places)
    for r in data["resources"]:
        if r.get("asset"):
            assert hashlib.sha256((ROOT / r["asset"]).read_bytes()).hexdigest() == r["sha256"]
            w, h = r["image_size"]
            for x1, y1, x2, y2 in r["hidden_regions"]:
                assert 0 <= x1 < x2 <= w and 0 <= y1 < y2 <= h
    print(
        "PASS: %d situations, %d short cards, %d campus places; phone/edge/8-action/source/map checks"
        % counts
    )


if __name__ == "__main__":
    main()
