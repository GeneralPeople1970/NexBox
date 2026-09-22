#!/usr/bin/env python3
"""Independently verify the local Material 3 full-text mirror without networking.

Reads every raw/pages/*.json and its generated Markdown, never imports the
synchronizer, and writes only CONTENT_VERIFICATION.json (or --report).
Requires beautifulsoup4 from scripts/docs/requirements.txt.

    python -B scripts/docs/material3_design_verify.py

Checks literal code, merged-table text/attributes, iframe destinations, full
page-specific module configurations, and Carbon section/block/chunk anchors.
This is not a claim that every ordinary prose token or external site was tested.
"""

from __future__ import annotations

import argparse
from collections import Counter, defaultdict
from datetime import datetime, timezone
import hashlib
import html
import json
from pathlib import Path
import re
from urllib.parse import unquote, urljoin, urlsplit

from bs4 import BeautifulSoup, Comment, NavigableString, Tag


WORKSPACE = Path(__file__).resolve().parents[2]
DEFAULT_ROOT = WORKSPACE / "docs/reference/material3/design"
ORIGIN = "https://m3.material.io"
LINK_ATTRIBUTES = {"href", "src", "poster"}


def now():
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def canonical_json(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def normalized_text(value):
    return re.sub(r"\s+", " ", str(value)).strip()


def walk(value, pointer="$"):
    if isinstance(value, dict):
        for key, child in value.items():
            yield from walk(child, pointer + "." + key)
    elif isinstance(value, list):
        for index, child in enumerate(value):
            yield from walk(child, pointer + "[" + str(index) + "]")
    else:
        yield pointer, value


def find_key(value, wanted, pointer="$"):
    if isinstance(value, dict):
        for key, child in value.items():
            child_pointer = pointer + "." + key
            if key == wanted:
                yield child_pointer, child, value
            else:
                yield from find_key(child, wanted, child_pointer)
    elif isinstance(value, list):
        for index, child in enumerate(value):
            yield from find_key(child, wanted, pointer + "[" + str(index) + "]")


def is_code_pointer(pointer):
    return any(part in pointer for part in (".code_snippet", ".snippetCode", ".sourceCode"))


def fenced_blocks(markdown):
    """Parse Markdown fences while retaining every payload character and span."""
    result = []
    opening = None
    offset = 0
    for line in markdown.splitlines(keepends=True):
        if opening is None:
            match = re.match(r"^ {0,3}(`{3,}|~{3,})([^\r\n]*)", line)
            if match:
                opening = {
                    "start": offset,
                    "payload_start": offset + len(line),
                    "fence": match[1],
                    "info": match[2].strip(),
                }
        else:
            fence = opening["fence"]
            closing = r"^ {0,3}" + re.escape(fence[0]) + "{" + str(len(fence)) + r",}[ \t]*(?:\r?\n)?$"
            if re.match(closing, line):
                result.append({**opening, "payload": markdown[opening["payload_start"]:offset],
                               "end": offset + len(line), "closed": True})
                opening = None
        offset += len(line)
    if opening is not None:
        result.append({**opening, "payload": markdown[opening["payload_start"]:],
                       "end": len(markdown), "closed": False})
    return result


def without_fences(markdown, blocks):
    fragments = []
    cursor = 0
    for block in blocks:
        fragments.append(markdown[cursor:block["start"]])
        fragments.append("\n" * markdown[block["start"]:block["end"]].count("\n"))
        cursor = block["end"]
    fragments.append(markdown[cursor:])
    return "".join(fragments)


class Verifier:
    def __init__(self, root):
        self.root = root.resolve()
        self.started_at = now()
        self.counts = defaultdict(lambda: {"checked": 0, "passed": 0, "failed": 0})
        self.failures = []
        self.documents = []
        self.fingerprints = {}
        self.sources = self.read_json("SOURCES.json")
        self.coverage = self.read_json("coverage.json")
        self.assets = {item["url"]: item for item in self.read_json("assets.json")}
        self.asset_paths = {item["local_path"] for item in self.assets.values()}
        self.source_documents = {item["raw_path"]: item for item in self.sources["documents"]}
        self.route_paths = {}
        for document in self.source_documents.values():
            route = document.get("route", {})
            slug = document["slug"]
            target = document["content_path"]
            self.route_paths[slug] = target
            if route.get("carbonPath"):
                self.route_paths[route["carbonPath"].strip("/")] = target
            for alias in route.get("alternateSlugs", []):
                self.route_paths[alias] = target
            for tab in route.get("tabs", []):
                label = re.sub(r"[^a-z0-9]+", "-", tab["label"].lower()).strip("-")
                self.route_paths[slug + "/" + label] = target
                for alias in tab.get("alternateSlugs", []):
                    self.route_paths[slug + "/" + alias] = target
        for route in self.coverage.get("routes", []):
            if route.get("status") == "covered" and route.get("local_path"):
                self.route_paths[urlsplit(route["url"]).path.strip("/")] = route["local_path"]
        self.document_paths = set(self.route_paths.values())
        self.external_embeds = {html.unescape(item["url"]) for item in self.coverage.get("external_media", [])
                                if item.get("kind") == "external_embed"}

    def read_bytes(self, relative):
        path = self.root / relative
        data = path.read_bytes()
        self.fingerprints[relative] = {"sha256": sha256(data), "bytes": len(data),
                                       "mtime_ns": path.stat().st_mtime_ns}
        return data

    def read_json(self, relative):
        return json.loads(self.read_bytes(relative).decode("utf-8"))

    def check(self, category, success, document=None, pointer=None, **detail):
        self.counts[category]["checked"] += 1
        self.counts[category]["passed" if success else "failed"] += 1
        if not success:
            failure = {"category": category, **detail}
            if document:
                failure.update({"raw_path": document["raw_path"], "content_path": document["content_path"]})
            if pointer:
                failure["source_pointer"] = pointer
            self.failures.append(failure)

    def link_identity(self, url, document, *, rendered=False):
        """Compare original URLs with declared local mappings, not guessed slugs."""
        value = html.unescape(str(url)).strip()
        parsed = urlsplit(value)
        if rendered and not parsed.scheme and not parsed.netloc and parsed.path:
            local = (self.root / document["content_path"]).parent / unquote(parsed.path)
            local = local.resolve()
            if local.is_relative_to(self.root):
                relative = local.relative_to(self.root).as_posix()
                if relative in self.asset_paths:
                    return ("asset", relative, parsed.fragment)
                if relative in self.document_paths:
                    return ("document", relative, parsed.query, parsed.fragment)
        if not parsed.scheme and not parsed.netloc:
            value = urljoin(ORIGIN, value)
            parsed = urlsplit(value)
        if value in self.assets:
            return ("asset", self.assets[value]["local_path"], parsed.fragment)
        if parsed.hostname in {"m3.material.io", "material.io"}:
            target = self.route_paths.get(parsed.path.strip("/"))
            if target:
                return ("document", target, parsed.query, parsed.fragment)
        return ("external", value)

    def table_signature(self, table, document, *, rendered=False):
        def visit(node):
            if isinstance(node, Comment):
                return ("comment", str(node))
            if isinstance(node, NavigableString):
                text = normalized_text(node)
                return ("text", text) if text else None
            if not isinstance(node, Tag):
                return None
            # The converter inserts explicit source anchors; these do not alter
            # the surrounding table's authored structure, text, or attributes.
            if node.name == "a" and node.get("id") and not node.get("href") and not node.get_text():
                return None
            attributes = []
            for key, value in sorted(node.attrs.items()):
                if key in LINK_ATTRIBUTES:
                    value = self.link_identity(value, document, rendered=rendered)
                attributes.append((key, value))
            children = [child for child in (visit(child) for child in node.children) if child is not None]
            return (node.name, attributes, children)

        return canonical_json(visit(table))

    def verify_codes(self, source, markdown, blocks, document):
        available = list(blocks)
        literal_counts = Counter()
        expected = []
        for pointer, subtree, _ in find_key(source, "code_snippet"):
            for leaf_pointer, value in walk(subtree, pointer):
                if isinstance(value, str):
                    expected.append(("legacy_code_snippet", leaf_pointer, value, ""))
        for pointer, value, parent in find_key(source, "snippetCode"):
            if value is not None:
                expected.append(("modern_snippetCode", pointer, value, parent.get("snippetLanguage") or ""))
        for category, pointer, value, language in expected:
            if not isinstance(value, str):
                self.check(category, False, document, pointer, reason="Code field is not a string", value_type=type(value).__name__)
                continue
            already_fenced = bool(re.search(r"(?m)^ {0,3}(?:`{3,}|~{3,})", value))
            if category == "legacy_code_snippet" and already_fenced:
                literal_counts[value] += 1
                success = markdown.count(value) >= literal_counts[value]
                self.check(category, success, document, pointer,
                           reason="Original fenced snippet is absent or a duplicate occurrence was dropped",
                           expected_utf8_sha256=sha256(value.encode("utf-8")), expected_characters=len(value))
                # Avoid letting this existing block falsely satisfy a different
                # unfenced or modern code field with identical source text.
                for original in fenced_blocks(value):
                    for index, candidate in enumerate(available):
                        if candidate["info"] == original["info"] and candidate["payload"] == original["payload"]:
                            available.pop(index)
                            break
                continue
            matched = None
            for index, candidate in enumerate(available):
                if candidate["info"] == language and candidate["payload"] in {value, value + "\n"}:
                    matched = index
                    break
            self.check(category, matched is not None, document, pointer,
                       reason="Exact code payload and language were not retained in a fenced code block",
                       expected_utf8_sha256=sha256(value.encode("utf-8")), expected_characters=len(value),
                       expected_language=language)
            if matched is not None:
                available.pop(matched)

    def verify_configurations(self, source, blocks, document):
        available = Counter()
        for block in blocks:
            if block["info"].strip().lower() != "json":
                continue
            try:
                value = json.loads(block["payload"])
            except ValueError:
                continue
            available[canonical_json(value)] += 1
            for _, child, _ in find_key(value, "moduleConfigurationOverrides"):
                available[canonical_json(child)] += 1
        for pointer, value, _ in find_key(source, "moduleConfigurationOverrides"):
            if value is None:
                continue
            key = canonical_json(value)
            success = available[key] > 0
            self.check("moduleConfigurationOverrides", success, document, pointer,
                       reason="Complete page-specific configuration is absent from the Markdown JSON blocks",
                       expected_sha256=sha256(key.encode("utf-8")))
            if success:
                available[key] -= 1

    def verify_html(self, source, markdown_without_code, rendered_soup, document):
        tables = rendered_soup.find_all("table")
        table_counts = Counter(self.table_signature(table, document, rendered=True) for table in tables)
        table_texts = Counter(normalized_text(table.get_text(" ", strip=True)) for table in tables)
        links = []
        for element in rendered_soup.find_all(True):
            for attribute in LINK_ATTRIBUTES:
                if element.get(attribute):
                    links.append(element[attribute])
        for match in re.finditer(r"\]\(\s*(?:<([^>]+)>|([^\s)]+))", markdown_without_code):
            links.append(match[1] or match[2])
        links.extend(re.findall(r"<(https?://[^\s<>]+)>", markdown_without_code))
        link_counts = Counter(self.link_identity(url, document, rendered=True) for url in links)
        for pointer, value in walk(source):
            if not isinstance(value, str) or "<" not in value or is_code_pointer(pointer):
                continue
            if not re.search(r"<(?:table|iframe)\b", value, re.I):
                continue
            original_soup = BeautifulSoup(value, "html.parser")
            for table_index, table in enumerate(original_soup.find_all("table")):
                if not (table.find(attrs={"rowspan": True}) or table.find(attrs={"colspan": True}) or table.find("table")):
                    continue
                signature = self.table_signature(table, document)
                success = table_counts[signature] > 0
                text = normalized_text(table.get_text(" ", strip=True))
                self.check("merged_table", success, document, pointer,
                           reason="Merged/nested table structure, text, or original attributes changed",
                           table_index=table_index, matching_text_table_exists=table_texts[text] > 0,
                           text_excerpt=text[:220], source_structure_sha256=sha256(signature.encode("utf-8")))
                if success:
                    table_counts[signature] -= 1
            for frame_index, frame in enumerate(original_soup.find_all("iframe")):
                if not frame.get("src"):
                    continue
                source_url = urljoin(ORIGIN, html.unescape(frame["src"]))
                identity = self.link_identity(source_url, document)
                success = link_counts[identity] > 0
                self.check("iframe_source_link", success, document, pointer,
                           reason="Original iframe destination has no traceable Markdown or HTML link",
                           frame_index=frame_index, source_url=source_url)
                if success:
                    link_counts[identity] -= 1
                self.check("iframe_external_record", source_url in self.external_embeds, document, pointer,
                           reason="Original iframe destination is missing from coverage.external_media",
                           frame_index=frame_index, source_url=source_url)

    def verify_carbon_anchors(self, source, rendered_soup, document):
        if document.get("kind") != "carbon":
            return
        anchors = Counter(str(element["id"]) for element in rendered_soup.find_all(id=True))
        groups = {
            "carbon_section_id": ("pageSectionId", "pageSectionCanonId"),
            "carbon_block_id": ("pageContentBlockId", "pageContentBlockCanonId"),
            "carbon_chunk_id": ("pageContentChunkId", "pageContentChunkCanonId"),
        }
        for category, keys in groups.items():
            for key in keys:
                for pointer, value, _ in find_key(source, key):
                    if not value:
                        continue
                    value = str(value)
                    # References such as block.pageSectionId are not additional
                    # section definitions. Check only each node's own IDs.
                    owner = pointer.rsplit(".", 1)[0]
                    if category == "carbon_section_id" and not re.search(r"\.sections\[\d+\]$", owner):
                        continue
                    if category == "carbon_block_id" and not re.search(r"\.contentBlocks\[\d+\]$", owner):
                        continue
                    if category == "carbon_chunk_id" and not re.search(r"\.contentChunks\[\d+\]$", owner):
                        continue
                    success = anchors[value] > 0
                    self.check(category, success, document, pointer,
                               reason="Source node identifier is not retained as a non-code HTML anchor", anchor=value)
                    if success:
                        anchors[value] -= 1

    def verify_document(self, raw_path):
        relative = raw_path.relative_to(self.root).as_posix()
        document = self.source_documents.get(relative)
        self.check("source_document_mapping", document is not None,
                   raw_path=relative, reason="Raw page is not present in the active SOURCES document inventory")
        if document is None:
            return
        markdown_path = self.root / document["content_path"]
        self.check("markdown_document", markdown_path.is_file(), document,
                   reason="Generated Markdown file is missing")
        if not markdown_path.is_file():
            return
        initial_failures = len(self.failures)
        before = {key: value["checked"] for key, value in self.counts.items()}
        raw_bytes = self.read_bytes(relative)
        markdown_bytes = self.read_bytes(document["content_path"])
        source = json.loads(raw_bytes.decode("utf-8"))
        markdown = markdown_bytes.decode("utf-8")
        blocks = fenced_blocks(markdown)
        visible_markdown = without_fences(markdown, blocks)
        soup = BeautifulSoup(visible_markdown, "html.parser")
        self.verify_codes(source, markdown, blocks, document)
        self.verify_configurations(source, blocks, document)
        self.verify_html(source, visible_markdown, soup, document)
        self.verify_carbon_anchors(source, soup, document)
        self.documents.append({
            "raw_path": relative,
            "content_path": document["content_path"],
            "kind": document["kind"],
            "raw_sha256": sha256(raw_bytes),
            "content_sha256": sha256(markdown_bytes),
            "raw_bytes": len(raw_bytes),
            "content_bytes": len(markdown_bytes),
            "status": "passed" if len(self.failures) == initial_failures else "failed",
            "checks": {key: value["checked"] - before.get(key, 0) for key, value in self.counts.items()
                       if value["checked"] > before.get(key, 0)},
        })

    def run(self):
        raw_pages = sorted((self.root / "raw/pages").rglob("*.json"))
        raw_names = {path.relative_to(self.root).as_posix() for path in raw_pages}
        for relative in sorted(set(self.source_documents) - raw_names):
            self.check("raw_document", False, self.source_documents[relative],
                       reason="Active SOURCES entry has no raw page JSON")
        for path in raw_pages:
            try:
                self.verify_document(path)
            except Exception as error:
                self.check("verification_error", False, raw_path=path.relative_to(self.root).as_posix(),
                           error_type=type(error).__name__, detail=str(error))
        for relative, fingerprint in self.fingerprints.items():
            path = self.root / relative
            stable = path.is_file()
            if stable and path.stat().st_mtime_ns != fingerprint["mtime_ns"]:
                stable = sha256(path.read_bytes()) == fingerprint["sha256"]
            self.check("input_stability", stable, local_path=relative,
                       reason="Verification input changed during this run; rerun against a stable snapshot")
        return {
            "schema_version": 1,
            "verifier": "scripts/docs/material3_design_verify.py",
            "mode": "offline_read_only_inputs",
            "started_at": self.started_at,
            "completed_at": now(),
            "root": str(self.root),
            "site_version": self.sources.get("site_version"),
            "scope": {
                "raw_pages_found": len(raw_pages),
                "source_documents_expected": len(self.source_documents),
                "documents_verified": len(self.documents),
                "ordinary_prose_tokens_checked": False,
                "network_requests": 0,
                "source_files_modified": False,
            },
            "passed": not self.failures,
            "checks": dict(self.counts),
            "failure_count": len(self.failures),
            "failures": self.failures,
            "documents": self.documents,
            "metadata_inputs": {name: {key: value for key, value in fingerprint.items() if key != "mtime_ns"}
                                for name, fingerprint in self.fingerprints.items()
                                if name in {"SOURCES.json", "coverage.json", "assets.json"}},
            "limitations": [
                "This targeted verification does not compare every ordinary prose token or interactive third-party resource.",
                "Raw code must remain verbatim; adding a closing-fence newline is permitted for unfenced source payloads.",
                "Merged tables retain every authored element, text node, and attribute; whitespace normalization and declared local URL rewrites are permitted.",
                "Inserted empty source anchors are ignored only for table structure comparison; Carbon node anchors are checked separately.",
                "Iframe checks require a traceable link and the external-embed inventory entry, not a downloaded video.",
                "Source and generated file SHA-256 values bind this report to the actual local input bytes.",
            ],
        }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=DEFAULT_ROOT)
    parser.add_argument("--report", type=Path, help="Default: ROOT/CONTENT_VERIFICATION.json")
    parser.add_argument("--failures-limit", type=int, default=12)
    args = parser.parse_args()
    verifier = Verifier(args.root)
    report = verifier.run()
    destination = (args.report or (verifier.root / "CONTENT_VERIFICATION.json")).resolve()
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
    summary = {
        "documents_verified": report["scope"]["documents_verified"],
        "passed": report["passed"],
        "checks": {key: str(value["passed"]) + "/" + str(value["checked"])
                   for key, value in report["checks"].items()},
        "failures": report["failure_count"],
        "report": str(destination),
    }
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    for failure in report["failures"][:max(args.failures_limit, 0)]:
        print(json.dumps(failure, ensure_ascii=False))
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
