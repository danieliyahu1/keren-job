#!/usr/bin/env python3
"""Flatten a SpotBugs XML report into one line per finding.

The raw XML repeats every bug-pattern description, so it is mostly prose and
painful to read. This prints only what a reviewer needs: severity, category,
bug type, class, method, line, and the one-line message.

Usage: spotbugs-summary.py target/spotbugsXml.xml
"""

import sys
import xml.etree.ElementTree as ET

LEVEL = {"1": "High", "2": "Medium", "3": "Low"}


def text(node, tag, attr):
    child = node.find(tag)
    return child.get(attr, "") if child is not None else ""


def source_line(bug):
    for line in bug.iter("SourceLine"):
        if line.get("primary") == "true":
            return line.get("start", "?")
    return "?"


def main(path):
    try:
        root = ET.parse(path).getroot()
    except (OSError, ET.ParseError):
        print("SpotBugs produced no readable report.")
        return 1

    bugs = list(root.iter("BugInstance"))
    rows = [
        "\t".join(
            [
                LEVEL.get(bug.get("priority"), "?"),
                bug.get("category", ""),
                bug.get("type", ""),
                text(bug, "Class", "classname"),
                text(bug, "Method", "name"),
                source_line(bug),
                " ".join((bug.findtext("LongMessage") or "").split()),
            ]
        )
        for bug in bugs
    ]
    rows.sort()

    print(f"SpotBugs: {len(rows)} findings")
    for row in rows:
        print(row)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "target/spotbugsXml.xml"))
