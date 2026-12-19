"""Check Room's real build output against the frozen Kagami 0.7.0 contract."""
from pathlib import Path
import difflib
import json
import sys

ROOT = Path(__file__).resolve().parents[1]
REFERENCE = ROOT / "contracts" / "room-v1.json"
ROOM_FILE = "dev.kagami.telemetry.data.db.KagamiDatabase/1.json"


def canonical(path):
    data = json.loads(path.read_text(encoding="utf-8"))
    return json.dumps(data, sort_keys=True, indent=2, ensure_ascii=False).splitlines()


def check(folder):
    files = sorted(path.relative_to(folder).as_posix() for path in folder.rglob("*.json"))
    if files != [ROOM_FILE]:
        raise SystemExit(f"Expected only {ROOM_FILE} in {folder}, got {files}")
    before = canonical(REFERENCE)
    after = canonical(folder / ROOM_FILE)
    if before != after:
        print("\n".join(difflib.unified_diff(before, after, "Kagami 0.7.0", "build")))
        raise SystemExit("Room schema changed. Restore the existing v1 schema.")
    print("Room v1 matches the frozen Kagami 0.7.0 schema.")


if __name__ == "__main__":
    check(Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "app" / "schemas")
