#!/usr/bin/env python3
"""Build a local, lossless-navigation catalog and verify all mirror manifests.

Only generated navigation/verification files are written. Upstream documents,
source snapshots and their original response bytes are never modified here.
Python standard library only.
"""
from __future__ import annotations

import argparse
from collections import Counter, defaultdict
import datetime as dt
import gzip
import hashlib
import json
from pathlib import Path
import re
from urllib.parse import quote

WORKSPACE = Path(__file__).resolve().parents[2]
ROOT = WORKSPACE / "docs/reference"
MANIFESTS = ["liquid-glass/manifest.json", "miuix/manifest.json",
             "material3/android/manifest.json", "material3/source/manifest.json",
             "material3/design/manifest.json"]
TEXT_EXTENSIONS = {".md", ".mdx", ".kt", ".kts", ".java", ".swift", ".h", ".cpp", ".c",
                   ".txt", ".rst", ".toml", ".xml", ".pom", ".json", ".yaml", ".yml", ".gradle"}
GENERATED_GLOBAL = {"catalog.jsonl", "llms.txt", "SNAPSHOT.json", "VERIFICATION.json", "TOKEN_INDEX.jsonl"}


def now():
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def write_json(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")


def file_hash(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def manifest_entries(document):
    if isinstance(document, list):
        return document
    return document.get("files", document.get("entries", []))


def under_root(path, root=ROOT):
    resolved = path.resolve()
    if not resolved.is_relative_to(root.resolve()):
        raise ValueError(f"Out-of-scope manifest path: {path}")
    return resolved


def load_manifests(root):
    provenance = {}
    verifiable = []
    statuses = {}
    for name in MANIFESTS:
        path = root / name
        if not path.exists():
            statuses[name] = {"status": "missing"}
            continue
        document = read_json(path)
        entries = manifest_entries(document)
        statuses[name] = {"status": "present", "entries": len(entries),
                          "entry_status_counts": dict(Counter(x.get("status", "unknown") for x in entries)),
                          "generated_at": document.get("generated_at") if isinstance(document, dict) else None}
        for entry in entries:
            relative = entry.get("local_path")
            if relative:
                target = under_root(path.parent / relative, root)
                provenance[target] = {**entry, "manifest": name}
                if entry.get("sha256"):
                    verifiable.append((target, entry["sha256"], entry.get("bytes"), name, "file"))
            if entry.get("raw_path") and entry.get("raw_sha256"):
                target = under_root(path.parent / entry["raw_path"], root)
                verifiable.append((target, entry["raw_sha256"], entry.get("raw_bytes"), name, "raw"))
                provenance[target] = {"url": entry.get("url"), "manifest": name,
                                      "fetched_at": entry.get("fetched_at"), "kind": "raw_response"}
    return provenance, verifiable, statuses


def heading_index(text):
    headings = []
    fence = None
    for number, line in enumerate(text.splitlines(), 1):
        fence_match = re.match(r"^\s{0,3}(`{3,}|~{3,})", line)
        if fence_match:
            marker = fence_match.group(1)
            if fence is None:
                fence = marker
            elif marker[0] == fence[0] and len(marker) >= len(fence):
                fence = None
            continue
        if fence is None:
            match = re.match(r"^(#{1,6})\s+(.+?)\s*#*\s*$", line)
            if match:
                headings.append({"line": number, "level": len(match.group(1)), "text": match.group(2)})
    return headings


def category(path):
    parts = path.parts
    if "source" in parts or "sources" in parts:
        return "source"
    if "tokens" in parts:
        return "dataset"
    if path.name.upper() in {"README.MD", "INDEX.MD", "FULL.MD", "SITE_FULL.MD"}:
        return "navigation" if "FULL" not in path.name.upper() else "full_text_bundle"
    if path.suffix.lower() in {".md", ".mdx", ".rst"}:
        return "document"
    return "metadata" if path.suffix.lower() in {".json", ".yaml", ".yml"} else "source"


def build_catalog(root, provenance):
    catalog = []
    inventory = defaultdict(lambda: Counter())
    for path in sorted(root.rglob("*")):
        if not path.is_file():
            continue
        relative = path.relative_to(root)
        if relative.parts[0] not in {"liquid-glass", "miuix", "material3"}:
            continue
        family = relative.parts[0]
        size = path.stat().st_size
        inventory[family]["files"] += 1
        inventory[family]["bytes"] += size
        if "raw" in relative.parts or "assets" in relative.parts or "archives" in relative.parts:
            continue
        if path.name == "manifest.json" or path.name in GENERATED_GLOBAL:
            continue
        if path.suffix.lower() not in TEXT_EXTENSIONS:
            continue
        if path.name.upper() in {"INDEX.JSONL", "SOURCES.JSON", "FAILED.JSON", "VERIFICATION.JSON"}:
            continue
        kind = category(relative)
        entry = provenance.get(path.resolve(), {})
        record = {"path": relative.as_posix(), "family": family, "kind": kind,
                  "bytes": size, "sha256": file_hash(path),
                  "url": entry.get("url"), "fetched_at": entry.get("fetched_at"),
                  "manifest": entry.get("manifest"), "title": entry.get("title") or path.stem}
        if path.suffix.lower() in {".md", ".mdx", ".rst"}:
            text = path.read_text(encoding="utf-8-sig", errors="replace")
            headings = heading_index(text)
            record["headings"] = headings
            record["lines"] = len(text.splitlines())
            if not entry.get("title") and headings:
                record["title"] = headings[0]["text"]
            record["language"] = "zh-CN" if any(p in {"zh_CN", "zh-CN", "zh"} for p in relative.parts) else "upstream"
        catalog.append(record)
        inventory[family]["indexed_text_files"] += 1
        inventory[family][kind + "_files"] += 1
    with (root / "catalog.jsonl").open("w", encoding="utf-8", newline="\n") as output:
        for record in catalog:
            output.write(json.dumps(record, ensure_ascii=False, separators=(",", ":")) + "\n")
    lines = ["# NexBox third-party documentation — complete local sources", "",
             "> Public upstream text, code, tables and media are retained without editorial summaries.",
             "> Entries below are navigation, not replacements for document bodies. Read the linked full files.", "",
             "## Start here", "", "- [Mirror README](README.md): scope, versions, update commands and limitations.",
             "- [Liquid Glass / Backdrop](liquid-glass/README.md)", "- [Material 3](material3/README.md)",
             "- [Miuix](miuix/README.md)", "- [Machine catalog](catalog.jsonl): complete file and Markdown-heading index.",
             "- [Snapshot](SNAPSHOT.json): exact observed counts, bytes and manifest statuses.",
             "- [Verification](VERIFICATION.json): SHA-256 and file-size validation.", "",
             "## Complete Markdown page index", ""]
    for record in catalog:
        if Path(record["path"]).suffix.lower() not in {".md", ".mdx", ".rst"}:
            continue
        title = record["title"].replace("[", "(").replace("]", ")").replace("\n", " ")
        target = quote(record["path"], safe="/._-")
        lines.append(f"- [{title}](<{target}>) — {record['family']}; {record['kind']}")
    (root / "llms.txt").write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    return catalog, {key: dict(value) for key, value in inventory.items()}


def build_token_index(root):
    count = 0
    with (root / "TOKEN_INDEX.jsonl").open("w", encoding="utf-8", newline="\n") as output:
        directory = root / "material3/design/raw/resources"
        if not directory.exists():
            return 0
        for path in sorted(directory.glob("*.json")):
            data = read_json(path)
            system = data.get("system", {})
            for collection in ("tokens", "tokenSets", "values", "components", "contextTagGroups", "tags", "displayGroups"):
                for index, value in enumerate(system.get(collection, [])):
                    if not isinstance(value, dict):
                        continue
                    record = {"source_json": path.relative_to(root).as_posix(),
                              "json_pointer": f"/system/{collection}/{index}", "collection": collection}
                    for key in ("name", "tokenName", "displayName", "definition", "valueName", "state", "token"):
                        if key in value:
                            record[key] = value[key]
                    output.write(json.dumps(record, ensure_ascii=False, separators=(",", ":")) + "\n")
                    count += 1
    return count


def verify(root, targets, missing_manifests=()):
    errors = [{"manifest": name, "error": "missing_manifest"} for name in missing_manifests]
    seen = {}
    checked = 0
    total_bytes = 0
    for path, expected_hash, expected_size, source, kind in targets:
        key = (path, expected_hash)
        if key in seen:
            continue
        seen[key] = True
        relative = path.relative_to(root).as_posix()
        if not path.is_file():
            errors.append({"path": relative, "manifest": source, "error": "missing"})
            continue
        size = path.stat().st_size
        if expected_size is not None and size != expected_size:
            errors.append({"path": relative, "manifest": source, "error": "size_mismatch",
                           "expected": expected_size, "actual": size})
        actual_hash = file_hash(path)
        if actual_hash != expected_hash:
            errors.append({"path": relative, "manifest": source, "error": "sha256_mismatch",
                           "expected": expected_hash, "actual": actual_hash})
        checked += 1
        total_bytes += size
        if checked % 2000 == 0:
            print(f"Verified {checked} unique manifest files", flush=True)
    result = {"verified_at": now(), "files_checked": checked, "bytes_checked": total_bytes,
              "all_recorded_files_match": not errors, "errors": errors,
              "note": "This verifies stored bytes, not that upstream has no other documents. Coverage and fetch failures are recorded separately."}
    write_json(root / "VERIFICATION.json", result)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--verify", action="store_true", help="Also verify every hash/size in all five manifests")
    args = parser.parse_args()
    root = args.root.resolve()
    provenance, targets, statuses = load_manifests(root)
    catalog, inventory = build_catalog(root, provenance)
    print(f"Indexed {len(catalog)} text files", flush=True)
    token_count = build_token_index(root)
    print(f"Indexed {token_count} token/data JSON pointers", flush=True)
    missing_manifests = [name for name, status in statuses.items() if status["status"] != "present"]
    report = verify(root, targets, missing_manifests) if args.verify else None
    snapshot = {"generated_at": now(), "root": "docs/reference", "families": inventory,
                "indexed_text_files": len(catalog), "token_json_pointers": token_count,
                "manifests": statuses, "verification": report}
    write_json(root / "SNAPSHOT.json", snapshot)
    console = {**snapshot, "verification": None if not report else {
        key: value for key, value in report.items() if key != "errors"}}
    if report:
        console["verification"]["error_count"] = len(report["errors"])
        console["verification"]["details"] = "docs/reference/VERIFICATION.json"
    print(json.dumps(console, ensure_ascii=False, indent=2), flush=True)
    if report and not report["all_recorded_files_match"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
