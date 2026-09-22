#!/usr/bin/env python3
"""Offline prose-fidelity audit for the Material3 Android documentation mirror.

Checks that every non-code, non-script, non-style original text node of at least
30 characters is present verbatim after normalizing only whitespace, Markdown
escapes, HTML line breaks and blockquote prefixes. Separate sync verification checks every code
block, hyperlink target, file byte count and SHA-256.
"""

import gzip
import json
from pathlib import Path
import re
import runpy

from bs4 import Comment


def normalize(text):
    text = re.sub(r"(?m)^\s*>\s?", "", text)
    text = re.sub(r"<br\s*/?>", " ", text)
    text = re.sub(r"\\([\\`*_{}\[\]()#+.!|>-])", r"\1", text)
    return re.sub(r"\s+", " ", text).strip()


def main():
    sync = runpy.run_path(str(Path(__file__).with_name("material3_android_sync.py")))
    root = sync["ANDROID"]
    manifest = json.loads((root / "manifest.json").read_text(encoding="utf-8"))
    records = [r for r in manifest["entries"]
               if r["status"] == "ok" and r["kind"] in ("article", "embedded_document")]
    results = []
    total = 0
    unmatched = 0
    for index, record in enumerate(records, 1):
        raw = gzip.decompress((root / record["raw_path"]).read_bytes())
        article, *_ = sync["parse_html"](raw, record["kind"] == "embedded_document")
        markdown = normalize((root / record["local_path"]).read_text(encoding="utf-8"))
        checked = 0
        misses = []
        for node in article.find_all(string=True):
            if isinstance(node, Comment) or node.find_parent(["pre", "script", "style"]):
                continue
            value = normalize(str(node))
            if len(value) >= 30:
                checked += 1
                if value not in markdown:
                    misses.append(value)
        total += checked
        unmatched += len(misses)
        results.append({"url": record["url"], "local_path": record["local_path"],
                        "prose_fragments_checked": checked, "unmatched_fragments": misses})
        if index % 100 == 0:
            print(f"[prose audit] {index}/{len(records)} documents, {total} fragments, {unmatched} unmatched", flush=True)
    report = {"audited_at": sync["now"](), "documents": len(records),
              "prose_fragments_checked": total, "unmatched_fragments": unmatched,
              "status": "ok" if unmatched == 0 else "needs_inspection",
              "method": __doc__.strip(), "entries": results}
    sync["write_json"](root / "fidelity-audit.json", report)
    print(json.dumps({k: v for k, v in report.items() if k not in ("entries", "method")}), flush=True)
    return 0 if unmatched == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
