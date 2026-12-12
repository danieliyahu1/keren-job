#!/usr/bin/env python3
"""Fail a pull request when its changed code breaks the quality gates.

The rules are the same ones the old review agent was told to enforce:

* every function this PR changed must stay under CRAP 10
* no duplicate block this PR changed may reach similarity 0.8

Only changed code is judged. A function must overlap a line the PR added or
changed before its CRAP score counts, so pre-existing debt in a touched file
does not block an unrelated edit. A duplicate pair counts when either side
overlaps changed lines.

Coverage is produced the same way crapper produces it (Maven + JaCoCo here).
A tool that cannot run completely is not a threshold violation: the script
exits 3 and writes the reason, so the caller can comment instead of failing.
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

from crapper.coverage import load_bundle
from crapper.crap import make_entry
from crapper.discover import is_test_file, language_of
from crapper.languages import functions_in_file
from crapper.runners import run_coverage
from dryer.discover import SKIP_DIRS
from dryer.discover import language_of as dryer_language_of
from dryer.scan import find_duplicates, scan_files

CRAP_THRESHOLD = 10.0
DUPLICATION_THRESHOLD = 0.8
DUPLICATION_MIN_LINES = 4
DUPLICATION_MIN_NODES = 20

# The gate has to know whether the tests and JaCoCo finished, so it runs the
# coverage command itself instead of letting crapper run it and score 0%.
# An argument vector, not a string, so no shell is involved.
COVERAGE_COMMAND = [
    "mvn",
    "-q",
    "org.jacoco:jacoco-maven-plugin:0.8.12:prepare-agent",
    "test",
    "org.jacoco:jacoco-maven-plugin:0.8.12:report",
]

_HUNK = re.compile(r"^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@")

# crapper needs a language's coverage tool. A file with no build marker in an
# ancestor (a repository script, for example) has no coverage to read, so it is
# outside the CRAP gate rather than silently scored as 0%.
_COVERAGE_MARKERS = {
    "java": ("pom.xml",),
    "clojure": ("deps.edn", "bb.edn"),
    "go": ("go.mod",),
    "typescript": ("package.json",),
    "python": ("pyproject.toml", "setup.cfg", "setup.py", "pytest.ini", "tox.ini"),
    "rust": ("Cargo.toml",),
    "swift": ("Package.swift",),
}


class GateError(Exception):
    """The gate could not be evaluated."""


def _git(root: Path, *args: str) -> str:
    completed = subprocess.run(
        ["git", "-C", str(root), *args],
        check=False,
        capture_output=True,
        text=True,
        encoding="utf-8",
    )
    if completed.returncode != 0:
        message = completed.stderr.strip() or f"git {args[0]} failed"
        raise GateError(message)
    return completed.stdout


def _changed_ranges(root: Path, base: str) -> dict[str, list[tuple[int, int]]]:
    """Line ranges the branch added or modified, keyed by repository path."""

    diff = _git(
        root,
        "diff",
        "--unified=0",
        "--no-color",
        "--no-ext-diff",
        f"{base}...HEAD",
    )
    ranges: dict[str, list[tuple[int, int]]] = {}
    current: str | None = None
    for line in diff.splitlines():
        if line.startswith("+++ "):
            path = line[4:].strip()
            if path == "/dev/null":
                current = None
            elif path.startswith("b/"):
                current = path[2:]
                ranges.setdefault(current, [])
            continue
        if current is None or not line.startswith("@@ "):
            continue
        match = _HUNK.match(line)
        if match is None:
            continue
        start = int(match.group(1))
        count = int(match.group(2)) if match.group(2) is not None else 1
        # A pure deletion cannot introduce a new finding; skip it so removing
        # code never blames the function that happens to follow it.
        if count == 0:
            continue
        ranges[current].append((start, start + count - 1))
    return {path: spans for path, spans in ranges.items() if spans}


def _source_path(file: Path, root: Path) -> str:
    return file.resolve().relative_to(root).as_posix()


def _touches(
    ranges: dict[str, list[tuple[int, int]]], path: str, start: int, end: int
) -> bool:
    return any(
        start <= changed_end and end >= changed_start
        for changed_start, changed_end in ranges.get(path, [])
    )


def _markers_for(language: str) -> tuple[str, ...]:
    return _COVERAGE_MARKERS.get(language, ())


def _has_coverage_setup(file: Path, root: Path, language: str) -> bool:
    markers = _markers_for(language)
    current = file.parent
    while True:
        if any((current / marker).is_file() for marker in markers):
            return True
        if current == root or current.parent == current:
            return False
        current = current.parent


def _has_coverage(bundle) -> bool:
    return bool(
        bundle.lcov
        or bundle.go_profile
        or bundle.jacoco
        or bundle.form_html
        or bundle.swift
    )


def _crap_findings(
    root: Path,
    changed: list[str],
    ranges: dict[str, list[tuple[int, int]]],
    use_existing_coverage: bool,
):
    files: list[Path] = []
    skipped: list[str] = []
    for path in changed:
        full = root / path
        if not full.is_file():
            continue
        relative = full.resolve().relative_to(root)
        language = language_of(relative)
        if language is None or is_test_file(relative):
            continue
        if not _has_coverage_setup(full, root, language):
            # crapper had no way to score this file. Passing would report a
            # gate that never ran, so it is an error, not a skip.
            skipped.append(f"{relative} ({language})")
            continue
        files.append(full.resolve())

    # A file crapper cannot score is reported, but it must not stop the files
    # it can score: a touched Python script would otherwise switch the gate
    # off for every Java change in the same PR.
    problems: list[str] = []
    if skipped:
        problems.append(
            "crapper cannot produce coverage for changed source files: "
            + ", ".join(sorted(skipped))
        )

    if not files:
        return [], 0, problems

    if not use_existing_coverage:
        status = run_coverage(root, files, COVERAGE_COMMAND)
        if status != 0:
            problems.append(
                f"the coverage command exited {status}; CRAP was not scored"
            )
            return [], 0, problems
    bundle = load_bundle(root)
    if not _has_coverage(bundle):
        problems.append(
            "coverage reports were not produced; the tests probably failed "
            "before JaCoCo could write them"
        )
        return [], 0, problems

    relatives = [_source_path(file, root) for file in files]
    bundle.bind_sources(relatives)

    findings = []
    checked = 0
    for file, relative in zip(files, relatives):
        source = file.read_text(encoding="utf-8", errors="replace")
        for function in functions_in_file(
            language_of(Path(relative)), source, relative, str(root)
        ):
            if not _touches(
                ranges, relative, function.start_line, function.end_line
            ):
                continue
            checked += 1
            coverage = bundle.percent_for(function)
            if coverage is None:
                coverage = 0.0
            entry = make_entry(function, coverage)
            if entry.crap is not None and entry.crap >= CRAP_THRESHOLD:
                findings.append((function, entry))
    return findings, checked, problems


def _tracked_source_files(root: Path) -> list[Path]:
    """Every tracked source file, so a new duplicate is compared with the whole repo."""

    listing = _git(root, "ls-files", "-z", "--", ".")
    files: list[Path] = []
    for raw in listing.split("\0"):
        if not raw:
            continue
        relative = Path(raw)
        if dryer_language_of(relative) is None:
            continue
        if any(part in SKIP_DIRS for part in relative.parts):
            continue
        full = (root / relative).resolve()
        if full.is_file():
            files.append(full)
    return files


def _duplication_findings(
    root: Path, ranges: dict[str, list[tuple[int, int]]]
):
    entries, warnings = scan_files(
        _tracked_source_files(root),
        root,
        DUPLICATION_MIN_LINES,
        DUPLICATION_MIN_NODES,
    )
    for warning in warnings:
        print(f"dryer: {warning}", file=sys.stderr)

    # A file dryer could not parse was not scanned. The findings it did
    # produce still count; the gap is reported alongside them.
    problems = []
    if warnings:
        problems.append("dryer could not scan the repository: " + "; ".join(warnings))

    findings = []
    for duplicate in find_duplicates(entries, DUPLICATION_THRESHOLD):
        if _touches(
            ranges,
            duplicate.left.file,
            duplicate.left.start_line,
            duplicate.left.end_line,
        ) or _touches(
            ranges,
            duplicate.right.file,
            duplicate.right.start_line,
            duplicate.right.end_line,
        ):
            findings.append(duplicate)
    return findings, problems


def _print_report(crap_findings, crap_checked, duplication_findings) -> None:
    print(f"CRAP gate: every changed function must stay under {CRAP_THRESHOLD:g}.")
    if crap_findings:
        for function, entry in sorted(
            crap_findings, key=lambda item: item[1].crap, reverse=True
        ):
            print(
                f"  FAIL {entry.path}:{function.start_line}-{function.end_line} "
                f"{entry.name} ({entry.namespace}): "
                f"CC {entry.complexity}, coverage {entry.coverage:.1f}%, "
                f"CRAP {entry.crap:.1f}"
            )
    else:
        print(
            f"  PASS no changed function reaches the threshold "
            f"({crap_checked} checked)."
        )

    print(
        f"Duplication gate: changed code must stay under "
        f"similarity {DUPLICATION_THRESHOLD:g}."
    )
    if duplication_findings:
        for duplicate in duplication_findings:
            print(
                f"  FAIL score {duplicate.score:.2f}: "
                f"{duplicate.left.file}:{duplicate.left.start_line}-"
                f"{duplicate.left.end_line} <-> "
                f"{duplicate.right.file}:{duplicate.right.start_line}-"
                f"{duplicate.right.end_line}"
            )
    else:
        print("  PASS no changed duplicate pair reaches the threshold.")


def _note(path: str | None, reason: str) -> None:
    """Write the PR comment body explaining why the gate did not run."""

    if not path:
        return
    Path(path).write_text(
        "## Quality gate did not run\n\n"
        f"{reason}\n\n"
        "The CRAP and duplication thresholds were **not fully** checked for "
        "this pull request. Fix what the message above names, then push again.\n",
        encoding="utf-8",
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--base",
        default="origin/master",
        help="Git ref to compare against (default: origin/master)",
    )
    parser.add_argument(
        "--root",
        default=".",
        help="Repository root (default: the current directory)",
    )
    parser.add_argument(
        "--use-existing-coverage",
        action="store_true",
        help="Read coverage already on disk instead of rerunning the tests",
    )
    parser.add_argument(
        "--note-file",
        default=None,
        help="Write the reason the gate could not run to this file",
    )
    args = parser.parse_args()

    root = Path(args.root).resolve()
    try:
        ranges = _changed_ranges(root, args.base)
        if not ranges:
            print("No added or modified lines; quality gate skipped.")
            return 0

        crap_findings, crap_checked, problems = _crap_findings(
            root, list(ranges), ranges, args.use_existing_coverage
        )
        duplication_findings, dryer_problems = _duplication_findings(root, ranges)
        problems += dryer_problems
    except GateError as error:
        # Git itself failed: nothing was measured at all.
        _note(args.note_file, str(error))
        print(f"quality gate could not run: {error}", file=sys.stderr)
        return 3
    except Exception as error:  # noqa: BLE001 - a crash is still "could not run"
        reason = f"the tools crashed ({type(error).__name__}: {error})"
        _note(args.note_file, reason)
        print(f"quality gate could not run: {reason}", file=sys.stderr)
        return 3

    _print_report(crap_findings, crap_checked, duplication_findings)

    # A broken threshold fails the check, even if some files could not be
    # measured: what was measured is enough to reject the PR.
    if crap_findings or duplication_findings:
        return 1

    if problems:
        _note(args.note_file, "\n\n".join(f"- {problem}" for problem in problems))
        print(
            "quality gate could not run completely:\n  "
            + "\n  ".join(problems),
            file=sys.stderr,
        )
        return 3

    return 0


if __name__ == "__main__":
    sys.exit(main())
