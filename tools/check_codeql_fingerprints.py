#!/usr/bin/env python3
"""Fails when a workflow change would raise a new CodeQL `actions/unpinned-tag` alert.

The owner's shared workflows are used at `@latest` on purpose, and their CodeQL alerts are
dismissed as "won't fix". GitHub matches a new analysis to a dismissed alert by the alert's
`primaryLocationLineHash`: a hash of the first 100 non-blank characters from the start of the
`uses:` line (github/codeql-action, src/fingerprints.ts). Editing the `uses:` line or the few
lines right after it changes the hash, and the dismissed alert comes back as a new open one, with
a new "Security: review CodeQL alert" issue from the CodeQL fix PRs workflow.

This script recomputes that hash for every `uses: ...@latest` line in .github/workflows and checks
it against .github/codeql-dismissed-fingerprints.txt. If a change is intended, move it away from
the `uses:` line, or accept that the owner has to dismiss one more alert and add the new line the
script prints to the list.
"""

from __future__ import annotations

import sys
from pathlib import Path

BLOCK_SIZE = 100
MOD = 37
MASK = (1 << 64) - 1
FIRST_MOD = pow(MOD, BLOCK_SIZE, 1 << 64)
EOF_CHAR = 65535


def line_hashes(text: str) -> dict[int, str]:
    """CodeQL's primaryLocationLineHash for every line of [text] (1-based line -> 'hash:count')."""
    window = [0] * BLOCK_SIZE
    line_numbers = [-1] * BLOCK_SIZE
    state = {"hash": 0, "index": 0, "line": 0, "line_start": True, "prev_cr": False}
    counts: dict[str, int] = {}
    out: dict[int, str] = {}

    def output() -> None:
        value = format(state["hash"] & MASK, "x")
        counts[value] = counts.get(value, 0) + 1
        out[line_numbers[state["index"]]] = f"{value}:{counts[value]}"
        line_numbers[state["index"]] = -1

    def update(current: int) -> None:
        i = state["index"]
        begin = window[i]
        window[i] = current
        state["hash"] = (MOD * state["hash"] + current - FIRST_MOD * begin) & MASK
        state["index"] = (i + 1) % BLOCK_SIZE

    def process(current: int) -> None:
        if current in (0x20, 0x09) or (state["prev_cr"] and current == 0x0A):
            state["prev_cr"] = False
            return
        if current == 0x0D:
            current = 0x0A
            state["prev_cr"] = True
        else:
            state["prev_cr"] = False
        if line_numbers[state["index"]] != -1:
            output()
        if state["line_start"]:
            state["line_start"] = False
            state["line"] += 1
            line_numbers[state["index"]] = state["line"]
        if current == 0x0A:
            state["line_start"] = True
        update(current)

    # JavaScript strings are UTF-16: hash code units, as charCodeAt does.
    data = text.encode("utf-16-le")
    for i in range(0, len(data), 2):
        process(int.from_bytes(data[i : i + 2], "little"))
    process(EOF_CHAR)
    for _ in range(BLOCK_SIZE):
        if line_numbers[state["index"]] != -1:
            output()
        update(0)
    return out


def unpinned_uses(text: str) -> list[int]:
    """1-based numbers of the lines that use an action or workflow at @latest."""
    found = []
    for number, line in enumerate(text.splitlines(), start=1):
        stripped = line.strip()
        if stripped.startswith(("uses:", "- uses:")) and stripped.split("#", 1)[0].rstrip().endswith("@latest"):
            found.append(number)
    return found


def main() -> int:
    root = Path(__file__).resolve().parent.parent
    accepted_file = root / ".github" / "codeql-dismissed-fingerprints.txt"
    accepted = {
        line.strip()
        for line in accepted_file.read_text(encoding="utf-8").splitlines()
        if line.strip() and not line.startswith("#")
    }
    new = []
    for workflow in sorted((root / ".github" / "workflows").glob("*.yml")):
        text = workflow.read_text(encoding="utf-8")
        hashes = line_hashes(text)
        rel = workflow.relative_to(root).as_posix()
        for number in unpinned_uses(text):
            entry = f"{rel} {hashes[number]}"
            if entry not in accepted:
                new.append((rel, number, entry))
    for rel, number, entry in new:
        print(f"::error file={rel},line={number}::This @latest reference would get a new CodeQL fingerprint, so its "
              "dismissed unpinned-tag alert would come back as a new alert. Keep the uses: line and the lines right "
              "after it unchanged, or add this line to .github/codeql-dismissed-fingerprints.txt once the owner has "
              f"agreed to dismiss the new alert: {entry}")
    if not new:
        print(f"All @latest references match dismissed CodeQL alerts ({len(accepted)} known).")
    return 1 if new else 0


if __name__ == "__main__":
    sys.exit(main())
