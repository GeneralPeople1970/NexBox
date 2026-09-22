#!/usr/bin/env python3
"""Offline AI-friendly lookup: catalog search, exact line ranges, JSON pointers.

No network access. Search results navigate to full stored documents; this tool
never generates an editorial summary or silently truncates document content.
"""
from __future__ import annotations

import argparse
import gzip
import json
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[2] / "docs/reference"


def target_path(value):
    target = (ROOT / value).resolve()
    if not target.is_relative_to(ROOT.resolve()):
        raise ValueError("Read paths must remain under docs/reference")
    return target


def resolve_pointer(value, pointer):
    if not pointer:
        return value
    if not pointer.startswith("/"):
        raise ValueError("JSON Pointer must be empty or start with /")
    for part in pointer[1:].split("/"):
        if re.search(r"~(?:[^01]|$)", part):
            raise ValueError("JSON Pointer escape must be ~0 or ~1")
        part = part.replace("~1", "/").replace("~0", "~")
        if isinstance(value, list):
            if not re.fullmatch(r"0|[1-9][0-9]*", part):
                raise ValueError("JSON Pointer array indexes must be non-negative canonical integers")
            value = value[int(part)]
        else:
            value = value[part]
    return value


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    search = commands.add_parser("search", help="Search complete catalog titles, paths and heading names")
    search.add_argument("query")
    search.add_argument("--family", choices=("liquid-glass", "material3", "miuix"))
    search.add_argument("--kind")
    search.add_argument("--all-headings", action="store_true", help="Include every heading rather than only matching heading locations")
    token = commands.add_parser("token", help="Locate all matching design-token JSON pointers")
    token.add_argument("query")
    read = commands.add_parser("read", help="Read an entire file or an explicitly requested line range")
    read.add_argument("path")
    read.add_argument("--start", type=int, default=1)
    read.add_argument("--end", type=int)
    read.add_argument("--numbers", action="store_true")
    structured = commands.add_parser("json", help="Read an entire JSON subtree at an RFC 6901 pointer")
    structured.add_argument("path")
    structured.add_argument("--pointer", default="")
    args = parser.parse_args()
    if args.command in {"search", "token"}:
        index = ROOT / ("catalog.jsonl" if args.command == "search" else "TOKEN_INDEX.jsonl")
        matched = 0
        with index.open(encoding="utf-8") as stream:
            for line in stream:
                if args.query.casefold() not in line.casefold():
                    continue
                record = json.loads(line)
                if getattr(args, "family", None) and record.get("family") != args.family:
                    continue
                if getattr(args, "kind", None) and record.get("kind") != args.kind:
                    continue
                if args.command == "search" and not args.all_headings:
                    headings = record.pop("headings", [])
                    record["matching_headings"] = [item for item in headings
                                                  if args.query.casefold() in item["text"].casefold()]
                print(json.dumps(record, ensure_ascii=False))
                matched += 1
        print(f"{matched} matching records; none omitted.", file=sys.stderr)
    else:
        path = target_path(args.path)
        data = gzip.decompress(path.read_bytes()) if path.suffix == ".gz" else path.read_bytes()
        text = data.decode("utf-8-sig")
        if args.command == "json":
            value = resolve_pointer(json.loads(text), args.pointer)
            print(json.dumps(value, ensure_ascii=False, indent=2))
        else:
            if args.start < 1 or (args.end is not None and args.end < args.start):
                parser.error("Line numbers must be one-based and end must be >= start")
            lines = text.splitlines(keepends=True)
            stop = args.end if args.end is not None else len(lines)
            for number in range(args.start - 1, min(stop, len(lines))):
                if args.numbers:
                    print(f"{number + 1}: ", end="")
                print(lines[number], end="")


if __name__ == "__main__":
    main()
