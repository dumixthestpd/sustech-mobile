"""Copy the validated Survival emergency bundle into Android assets, or check byte parity."""
from __future__ import annotations

import argparse
import hashlib
import sys
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, required=True, help="Canonical Survival checkout")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    sys.path.insert(0, str(args.source.resolve() / "src"))
    from sustech_survival import emergency

    data = emergency.catalog()
    target = Path(__file__).resolve().parents[1] / "app/src/main/assets/emergency"
    names = (*emergency.ASSETS, "NOTICE.md")
    source = args.source.resolve() / "src/sustech_survival/resources/emergency"
    for name in names:
        content = (source / name).read_bytes()
        if args.check:
            if not (target / name).exists() or (target / name).read_bytes() != content:
                raise SystemExit(f"Emergency asset differs from Survival: {name}")
        else:
            target.mkdir(parents=True, exist_ok=True)
            (target / name).write_bytes(content)
    for resource in data["resources"]:
        if "asset" in resource:
            assert hashlib.sha256((target / resource["asset"]).read_bytes()).hexdigest() == resource["sha256"]
    print(f"Emergency bundle {'matches' if args.check else 'copied'}: {len(data['categories'])} categories, {len(data['situations'])} guides")


if __name__ == "__main__":
    main()
