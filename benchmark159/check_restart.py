"""Verify the exported pre-stop and first post-load state of all six groups."""
import csv
import hashlib
import json
from pathlib import Path

root = Path(__file__).parent
summary = json.loads((root / "restart.json").read_text(encoding="utf8"))
old = json.loads((root / "evidence.json").read_text(encoding="utf8"))["regions"]
path = root / "restart.csv"
data = path.read_text(encoding="ascii")
if summary["samples"] != hashlib.sha256(data.encode()).hexdigest():
    raise ValueError("changed samples")
if summary["parent"] != old["closed"] or summary["before"] != old["clock"] or summary["after"] <= old["clock"]:
    raise ValueError("wrong parent or stale save")
if summary['liveDuplicate'] != 1 or summary['output100'] != 460416:
    raise ValueError('wrong production or duplicate delivery')
if summary['shadow'] != dict(merges=1, splits=1, replayed=6, early=1, duplicate=0, pending=0):
    raise ValueError('invalid topology probe')
if (summary["ships"], summary["bots"], summary["actions"]) != (2, 40, 24):
    raise ValueError("missing ship, bot or action")
records = list(csv.reader(data.splitlines()))[1:]
if len(records) != 4224:
    raise ValueError("incomplete restart")
for i, record in enumerate(records):
    row = tuple(map(int, record))
    if len(row) != 8 or row[:2] != divmod(i, 704) or row[2:5] != row[5:]:
        raise ValueError(f"mill mismatch at {i}")
print(f"Reopened {len(records)} mills at time {summary['before']}, unchanged inputs, outputs and timers.")
