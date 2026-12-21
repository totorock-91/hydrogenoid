"""Notes d'une release : la section « ## [version] » de CHANGELOG.md.

Usage : python3 notes.py CHANGELOG.md 0.5.0 > notes.md   (code 1 si la section manque)
"""
import re
import sys


def section(text: str, version: str) -> str | None:
    lines = text.splitlines()
    start = next((i for i, l in enumerate(lines) if re.match(rf"^## \[{re.escape(version)}\]", l)), None)
    if start is None:
        return None
    end = next((i for i in range(start + 1, len(lines)) if lines[i].startswith("## [")), len(lines))
    return "\n".join(lines[start + 1:end]).strip() + "\n"


def main():
    path, version = sys.argv[1], sys.argv[2]
    body = section(open(path, encoding="utf-8").read(), version)
    if body is None:
        print(f"Pas de section « ## [{version}] » dans {path}", file=sys.stderr)
        sys.exit(1)
    sys.stdout.write(body)


if __name__ == "__main__":
    main()
