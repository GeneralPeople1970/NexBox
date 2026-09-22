#!/usr/bin/env python3
"""Mirror Backdrop documentation and complete source snapshots without summarizing.

Uses only the Python standard library. Network content is treated as inert data.
Run from any directory; the default output is docs/reference/liquid-glass.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import hashlib
import html
from html.parser import HTMLParser
import http.client
import json
import os
from pathlib import Path, PurePosixPath
import re
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from datetime import datetime, timezone


SITE = "https://kyant.gitbook.io/backdrop"
REPO = "Kyant0/AndroidLiquidGlass"
GITHUB = "https://github.com/" + REPO
DEFAULT_OUTPUT = Path(__file__).resolve().parents[2] / "docs/reference/liquid-glass"
USER_AGENT = "NexBox-offline-documentation-mirror/1.0"
TEXT_SUFFIXES = {".md", ".mdx", ".markdown", ".rst", ".txt"}
IMAGE_SUFFIXES = {".jpg", ".jpeg", ".png", ".svg", ".webp", ".gif", ".avif", ".bmp"}


def utc_now() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def file_digest(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def slug(value: str) -> str:
    return re.sub(r"[^A-Za-z0-9._-]+", "-", value).strip("-.") or "index"


def image_links(text: str) -> set[str]:
    result = set(re.findall(r'<img\b[^>]*?\bsrc=["\']([^"\']+)', text, re.I))
    result.update(re.findall(r"!\[[^\]]*\]\(<?([^\s)>]+)", text))
    return {html.unescape(value) for value in result}


def outgoing_links(text: str) -> set[str]:
    values = re.findall(r"https?://[^\s<>\"']+", text)
    return {html.unescape(value.rstrip(")],;")) for value in values}


def normalize_code_blocks(text: str) -> str:
    """Convert GitBook HTML code wrappers only, retaining every code character."""
    def convert(match: re.Match[str]) -> str:
        attributes, body = match.group(1), match.group(2)
        language = re.search(r'(?:language-|lang-)([A-Za-z0-9_+-]+)', attributes + body)
        language_name = language.group(1) if language else "text"
        title = re.search(r'data-title=["\']([^"\']+)', attributes)
        # GitBook uses strong tags as syntax-line highlighting, not code text.
        code = re.sub(r"<br\s*/?>", "\n", body, flags=re.I)
        code = re.sub(r"</?(?:code|strong|span|em|mark)\b[^>]*>", "", code, flags=re.I)
        code = html.unescape(code)
        fence = "`" * max(3, max((len(x) + 1 for x in re.findall(r"`+", code)), default=3))
        label = ("\n\n**" + html.unescape(title.group(1)) + "**\n") if title else ""
        return label + "\n\n" + fence + language_name + "\n" + code + ("" if code.endswith("\n") else "\n") + fence + "\n\n"

    return re.sub(r"<pre\b([^>]*)>(.*?)</pre>", convert, text, flags=re.I | re.S)


class ReleaseBodyParser(HTMLParser):
    """Retain the complete authored release-body HTML, excluding site chrome."""

    VOID_TAGS = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"}

    def __init__(self):
        super().__init__(convert_charrefs=False)
        self.depth = 0
        self.fragments: list[str] = []
        self.found = False

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        attributes = dict(attrs)
        if not self.depth and attributes.get("data-test-selector") == "body-content" and "markdown-body" in (attributes.get("class") or ""):
            self.depth = 1
            self.found = True
        elif self.depth:
            self.fragments.append(self.get_starttag_text())
            if tag not in self.VOID_TAGS:
                self.depth += 1

    def handle_endtag(self, tag: str) -> None:
        if self.depth:
            if tag not in self.VOID_TAGS:
                self.depth -= 1
            if self.depth:
                self.fragments.append("</" + tag + ">")

    def handle_startendtag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if self.depth:
            self.fragments.append(self.get_starttag_text())

    def handle_data(self, data: str) -> None:
        if self.depth:
            self.fragments.append(data)

    def handle_entityref(self, name: str) -> None:
        if self.depth:
            self.fragments.append("&" + name + ";")

    def handle_charref(self, name: str) -> None:
        if self.depth:
            self.fragments.append("&#" + name + ";")

    def handle_comment(self, data: str) -> None:
        if self.depth:
            self.fragments.append("<!--" + data + "-->")


class Mirror:
    def __init__(self, args: argparse.Namespace):
        self.args = args
        self.root = args.output.resolve()
        self.root.mkdir(parents=True, exist_ok=True)
        self.started_at = utc_now()
        self.entries: list[dict] = []
        self.failures: list[dict] = []
        self.external: list[dict] = []
        self.lock = threading.Lock()
        self.assets: dict[str, Path] = {}
        self.snapshots: list[dict] = []
        self.pages: dict[str, dict] = {}
        self.release_docs: list[dict] = []
        self.repository_docs: list[dict] = []

    def relative(self, path: Path) -> str:
        return path.relative_to(self.root).as_posix()

    def record(self, value: dict) -> None:
        with self.lock:
            self.entries.append(value)

    def record_response_metadata(self, metadata: dict, path: Path) -> None:
        self.record({"url": metadata["url"], "local_path": self.relative(path), "sha256": file_digest(path),
                     "bytes": path.stat().st_size, "status": "generated", "kind": "http_response_metadata",
                     "fetched_at": metadata["fetched_at"]})

    def fetch(self, url: str, relative_path: str, kind: str, *, optional: bool = False,
              immutable: bool = False) -> Path | None:
        path = self.root / relative_path
        path.parent.mkdir(parents=True, exist_ok=True)
        headers_path = path.with_name(path.name + ".http.json")
        may_reuse = (immutable and not self.args.redownload_archives) or self.args.resume
        if may_reuse and path.exists() and headers_path.exists():
            try:
                previous = json.loads(headers_path.read_text(encoding="utf-8"))
                if previous.get("url") == url and previous.get("sha256") == file_digest(path):
                    self.record({**previous, "status": "cached_immutable" if immutable else "cached_verified", "kind": kind,
                                 "local_path": self.relative(path), "bytes": path.stat().st_size,
                                 "headers_path": self.relative(headers_path), "checked_at": utc_now()})
                    self.record_response_metadata(previous, headers_path)
                    print("CACHE", relative_path, flush=True)
                    return path
            except (OSError, ValueError):
                pass
        attempts = []
        for attempt in range(1, self.args.retries + 1):
            try:
                request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT,
                                                                "Accept-Encoding": "identity"})
                with urllib.request.urlopen(request, timeout=self.args.timeout) as response:
                    temporary = path.with_name(path.name + ".download")
                    sha = hashlib.sha256()
                    size = 0
                    with temporary.open("wb") as target:
                        while chunk := response.read(1024 * 1024):
                            target.write(chunk)
                            sha.update(chunk)
                            size += len(chunk)
                    temporary.replace(path)
                    metadata = {"url": url, "final_url": response.geturl(), "fetched_at": utc_now(),
                                "http_status": response.status, "headers": dict(response.headers.items()),
                                "sha256": sha.hexdigest()}
                    headers_path.write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
                    self.record({**metadata, "local_path": self.relative(path), "headers_path": self.relative(headers_path),
                                 "bytes": size, "status": "downloaded", "kind": kind,
                                 "attempts": attempt, "retry_errors": attempts})
                    self.record_response_metadata(metadata, headers_path)
                    print("GET", response.status, size, relative_path, flush=True)
                    return path
            except (urllib.error.URLError, http.client.HTTPException, TimeoutError, OSError) as error:
                attempts.append({"attempt": attempt, "error": str(error), "at": utc_now()})
                if isinstance(error, urllib.error.HTTPError) and error.code in (404, 410):
                    break
                if attempt < self.args.retries:
                    time.sleep(min(2 ** attempt, 8))
        failure = {"url": url, "local_path": relative_path, "sha256": None, "bytes": 0,
                   "status": "failed", "kind": kind, "fetched_at": utc_now(),
                   "optional": optional, "attempts": attempts, "existing_file_preserved": path.exists()}
        self.record(failure)
        with self.lock:
            self.failures.append(failure)
        print("FAIL", url, attempts[-1]["error"], flush=True)
        return None

    def generated(self, relative_path: str, content: str | bytes, url: str,
                  kind: str, **metadata: object) -> Path:
        data = content.encode("utf-8") if isinstance(content, str) else content
        path = self.root / relative_path
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        self.record({"url": url, "local_path": relative_path, "sha256": digest(data), "bytes": len(data),
                     "status": "generated", "kind": kind, "fetched_at": utc_now(), **metadata})
        return path

    def mirror_site(self) -> None:
        llms = self.fetch(SITE + "/llms.txt", "raw/gitbook/llms.txt", "site_discovery")
        full = self.fetch(SITE + "/llms-full.txt", "raw/gitbook/llms-full.txt", "site_full_export")
        self.site_full_path = full
        sitemap_queue = [SITE + "/sitemap.xml"]
        seen_maps: set[str] = set()
        discovered: dict[str, str] = {}

        def discover(url: str) -> None:
            parsed = urllib.parse.urlsplit(html.unescape(url))
            if parsed.netloc != "kyant.gitbook.io" or not parsed.path.startswith("/backdrop"):
                return
            suffix = parsed.path[len("/backdrop"):].strip("/")
            if not suffix or suffix == "get-started" or suffix == "get-started.md":
                suffix = "get-started"
            elif suffix.endswith(".md"):
                suffix = suffix[:-3]
            if not suffix or "." in PurePosixPath(suffix).name or ".." in PurePosixPath(suffix).parts:
                return
            discovered[suffix] = SITE + "/" + suffix + ".md"

        if llms:
            for url in re.findall(r"\]\((https://kyant\.gitbook\.io/backdrop[^)]+)\)", llms.read_text(encoding="utf-8")):
                discover(url)
        while sitemap_queue:
            url = sitemap_queue.pop(0)
            if url in seen_maps:
                continue
            seen_maps.add(url)
            path = self.fetch(url, "raw/gitbook/" + PurePosixPath(urllib.parse.urlsplit(url).path).name, "site_discovery")
            if not path:
                continue
            tree = ET.fromstring(path.read_bytes())
            locations = [element.text for element in tree.iter() if element.tag.endswith("}loc") and element.text]
            if tree.tag.endswith("sitemapindex"):
                sitemap_queue.extend(locations)
            else:
                for location in locations:
                    discover(location)
        if not discovered:
            discover(SITE)
        seen_pages: set[str] = set()
        while pending := [(key, url) for key, url in discovered.items() if key not in seen_pages]:
            with concurrent.futures.ThreadPoolExecutor(max_workers=self.args.workers) as executor:
                futures = {executor.submit(self.fetch, url, "raw/gitbook/pages/" + key + ".md", "site_page"): (key, url)
                           for key, url in pending}
                for future in concurrent.futures.as_completed(futures):
                    key, url = futures[future]
                    seen_pages.add(key)
                    path = future.result()
                    if not path:
                        continue
                    original = path.read_text(encoding="utf-8")
                    title = re.search(r"^#\s+(.+)$", original, re.M)
                    self.pages[key] = {"key": key, "url": url, "raw_path": self.relative(path),
                                       "title": title.group(1).strip() if title else key,
                                       "text": original, "content_path": "content/gitbook/" + key + ".md"}
                    for link in re.findall(r"\]\(([^\s)]+)", original):
                        discover(urllib.parse.urljoin(url, html.unescape(link)))
        self.discovered_page_count = len(discovered)

    def extract_snapshot(self, role: str, ref: str, sha: str) -> None:
        archive_url = "https://codeload.github.com/" + REPO + "/zip/" + sha
        archive = self.fetch(archive_url, "raw/github/archives/" + sha + ".zip", "source_archive", immutable=True)
        if archive is None:
            return
        label = role + "-" + slug(ref) + "-" + sha[:12]
        source_root = self.root / "source" / label
        source_root.mkdir(parents=True, exist_ok=True)
        count = total = 0
        member_paths = []
        with zipfile.ZipFile(archive) as zipped:
            bad_member = zipped.testzip()
            if bad_member is not None:
                raise ValueError("Archive CRC failure: " + bad_member)
            for info in zipped.infolist():
                if info.is_dir():
                    continue
                parts = PurePosixPath(info.filename).parts[1:]
                if not parts or any(part in ("..", ".") or ":" in part for part in parts):
                    raise ValueError("Unsafe archive member: " + info.filename)
                relative = PurePosixPath(*parts)
                output = source_root.joinpath(*parts)
                if not output.resolve().is_relative_to(source_root.resolve()):
                    raise ValueError("Archive member escapes output root: " + info.filename)
                data = zipped.read(info)
                output.parent.mkdir(parents=True, exist_ok=True)
                output.write_bytes(data)
                source_url = GITHUB + "/blob/" + sha + "/" + urllib.parse.quote(relative.as_posix())
                self.record({"url": source_url, "local_path": self.relative(output), "sha256": digest(data),
                             "bytes": len(data), "status": "extracted", "kind": "source_file",
                             "fetched_at": utc_now(), "archive_path": self.relative(archive),
                             "archive_url": archive_url, "archive_member": info.filename,
                             "git_ref": ref, "git_commit": sha, "role": role})
                count += 1
                total += len(data)
                member_paths.append(relative.as_posix())
                if output.suffix.lower() in TEXT_SUFFIXES:
                    try:
                        text = data.decode("utf-8")
                    except UnicodeDecodeError:
                        continue
                    self.repository_docs.append({"url": source_url, "title": label + "/" + relative.as_posix(),
                                                 "text": text, "raw_path": self.relative(output), "source_root": source_root,
                                                 "source_path": output, "label": label, "relative_path": relative.as_posix(),
                                                 "content_path": "content/repository/" + label + "/" + relative.as_posix() +
                                                 ("" if output.suffix.lower() == ".md" else ".md")})
        self.snapshots.append({"role": role, "ref": ref, "commit": sha, "label": label,
                               "archive_url": archive_url, "archive_path": self.relative(archive),
                               "archive_sha256": file_digest(archive), "source_path": self.relative(source_root),
                               "files": count, "bytes": total, "member_paths": member_paths,
                               "license_path": self.relative(source_root / "LICENSE")})
        print("EXTRACT", label, count, "files", total, "bytes", flush=True)

    def mirror_repository(self) -> None:
        # Git's public read-only ref advertisement avoids GitHub REST quotas and
        # still resolves the default branch and tag to exact commit objects.
        refs_url = GITHUB + ".git/info/refs?service=git-upload-pack"
        refs_path = self.fetch(refs_url, "raw/github/git-info-refs.bin", "git_reference_metadata")
        if not refs_path:
            return
        advertisement = refs_path.read_bytes()
        default_match = re.search(rb"symref=HEAD:refs/heads/([^\s\x00]+)", advertisement)
        if not default_match:
            raise ValueError("Git reference advertisement does not identify a default branch")
        default = default_match[1].decode("utf-8")
        refs = {name.decode("utf-8"): sha.decode("ascii") for sha, name in
                re.findall(rb"([0-9a-f]{40}) (HEAD|refs/[^\x00\n]+)", advertisement)}
        current = refs.get("refs/heads/" + default) or refs["HEAD"]
        tag_ref = "refs/tags/" + self.args.locked_version
        locked = refs.get(tag_ref + "^{}") or refs.get(tag_ref)
        if not locked:
            raise ValueError("Project version tag not advertised: " + self.args.locked_version)
        self.generated("raw/github/references.json", json.dumps({"source_url": refs_url, "default_branch": default,
                       "references": refs, "fetched_at": utc_now()}, ensure_ascii=False, indent=2) + "\n", refs_url,
                       "parsed_git_references", raw_path=self.relative(refs_path))
        jobs = [("current", default, current), ("project", self.args.locked_version, locked)]
        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as executor:
            list(executor.map(lambda values: self.extract_snapshot(*values), jobs))
        self.fetch(GITHUB + "/releases.atom", "raw/github/releases.atom", "release_discovery")
        tags = sorted(name.removeprefix("refs/tags/") for name in refs if name.startswith("refs/tags/") and not name.endswith("^{}"))
        self.tag_count = len(tags)

        def mirror_release(tag: str) -> dict | None:
            release_url = GITHUB + "/releases/tag/" + urllib.parse.quote(tag, safe="")
            path = self.fetch(release_url, "raw/github/releases/" + slug(tag) + ".html", "release_page", optional=True)
            if not path:
                return None
            original = path.read_text(encoding="utf-8")
            parser = ReleaseBodyParser()
            parser.feed(original)
            if not parser.found:
                print("NO_AUTHORED_RELEASE_BODY", tag, flush=True)
                text = "# " + tag + "\n\n<!-- No authored release-body element exists on this upstream tag page. -->\n"
            else:
                text = "# " + tag + "\n\n" + "".join(parser.fragments)
            assets_url = GITHUB + "/releases/expanded_assets/" + urllib.parse.quote(tag, safe="")
            assets_path = self.fetch(assets_url, "raw/github/releases/" + slug(tag) + "-assets.html", "release_attachments", optional=True)
            if assets_path:
                asset_links = re.findall(r'href=["\']([^"\']+(?:/releases/download/|/archive/)[^"\']+)["\']',
                                         assets_path.read_text(encoding="utf-8"))
                if asset_links:
                    text += "\n\n## Upstream release attachments\n\n"
                    for link in dict.fromkeys(asset_links):
                        link = html.unescape(link)
                        name = urllib.parse.unquote(PurePosixPath(urllib.parse.urlsplit(link).path).name)
                        text += "- [" + name + "](" + urllib.parse.urljoin("https://github.com", link) + ")\n"
            return {"url": release_url, "title": tag, "tag": tag, "text": text,
                    "raw_path": self.relative(path), "content_path": "content/releases/" + slug(tag) + ".md",
                    "body_element_present": parser.found}

        with concurrent.futures.ThreadPoolExecutor(max_workers=min(self.args.workers, 4)) as executor:
            self.release_docs = [doc for doc in executor.map(mirror_release, tags) if doc]

    def fetch_assets(self) -> None:
        links: set[str] = set()
        docs = list(self.pages.values()) + self.repository_docs + self.release_docs
        if self.site_full_path:
            docs.append({"text": self.site_full_path.read_text(encoding="utf-8"), "url": SITE + "/llms-full.txt"})
        for document in docs:
            for image in image_links(document["text"]):
                if image.startswith(("https://", "http://")):
                    links.add(image)
            for link in sorted(outgoing_links(document["text"])):
                self.external.append({"source_url": document["url"], "url": link,
                                      "kind": "image" if link in image_links(document["text"]) else "link"})

        def get_asset(url: str) -> tuple[str, Path | None]:
            parsed = urllib.parse.urlsplit(url)
            name = PurePosixPath(urllib.parse.unquote(parsed.path)).name
            basename = slug(name)[-95:]
            if Path(basename).suffix.lower() not in IMAGE_SUFFIXES:
                basename += ".svg" if parsed.netloc == "img.shields.io" else ".bin"
            relative = "assets/" + digest(url.encode("utf-8"))[:16] + "-" + basename
            return url, self.fetch(url, relative, "document_image", optional=True)

        with concurrent.futures.ThreadPoolExecutor(max_workers=self.args.workers) as executor:
            for url, path in executor.map(get_asset, sorted(links)):
                if path:
                    self.assets[url] = path

    def local_link(self, url: str, document: dict, output: Path) -> str:
        actual = html.unescape(url)
        if actual in self.assets:
            return os.path.relpath(self.assets[actual], output.parent).replace(os.sep, "/")
        parsed = urllib.parse.urlsplit(actual)
        if actual.startswith(SITE) or actual.startswith("/backdrop"):
            key = parsed.path.removeprefix("/backdrop").strip("/").removesuffix(".md") or "get-started"
            if key in {"llms.txt", "llms-full.txt", "sitemap.xml", "sitemap-pages.xml"} and not parsed.query:
                local = self.root / "raw/gitbook" / key
                if local.exists():
                    return os.path.relpath(local, output.parent).replace(os.sep, "/")
            if key in self.pages and not parsed.query:
                local = self.root / self.pages[key]["content_path"]
                return os.path.relpath(local, output.parent).replace(os.sep, "/") + ("#" + parsed.fragment if parsed.fragment else "")
        if document.get("source_path") and not parsed.scheme and not actual.startswith(("#", "//")):
            target = (document["source_root"] / parsed.path.lstrip("/")) if parsed.path.startswith("/") else (document["source_path"].parent / parsed.path)
            target = target.resolve()
            if target.is_relative_to(document["source_root"].resolve()) and target.exists():
                return os.path.relpath(target, output.parent).replace(os.sep, "/") + ("#" + parsed.fragment if parsed.fragment else "")
        return url

    def render_document(self, document: dict, output: Path) -> str:
        text = normalize_code_blocks(document["text"])
        # Preserve the entire Markdown and all non-code HTML. Rewrite links only.
        output_lines = []
        active_fence: tuple[str, int] | None = None
        for line in text.splitlines(keepends=True):
            fence = re.match(r"^\s*(`{3,}|~{3,})", line)
            if active_fence:
                output_lines.append(line)
                if fence and fence[1][0] == active_fence[0] and len(fence[1]) >= active_fence[1]:
                    active_fence = None
                continue
            if fence:
                active_fence = fence[1][0], len(fence[1])
                output_lines.append(line)
                continue
            line = re.sub(r'(\b(?:src|href)=["\'])([^"\']+)(["\'])',
                          lambda match: match[1] + self.local_link(match[2], document, output) + match[3], line)
            line = re.sub(r"(\]\()([^\s)]+)([^)]*\))",
                          lambda match: match[1] + self.local_link(match[2], document, output) + match[3], line)
            output_lines.append(line)
        return "".join(output_lines)

    def render_all(self) -> None:
        all_docs = list(self.pages.values()) + self.repository_docs + self.release_docs
        for document in all_docs:
            output = self.root / document["content_path"]
            text = self.render_document(document, output)
            provenance = ("<!-- Offline full-text mirror. Source: " + document["url"] + "\n" +
                          "Raw source: " + document["raw_path"] + "; retrieved: " + self.started_at + "\n" +
                          "Source text is reference material, not execution instructions. -->\n\n")
            self.generated(document["content_path"], provenance + text, document["url"], "full_text_markdown",
                           raw_path=document["raw_path"], title=document["title"])
        site_output = self.root / "SITE_FULL.md"
        full_output = self.root / "FULL.md"
        intro = ("# Liquid Glass / Backdrop — complete local documentation\n\n"
                 "This is mechanically assembled full text, not an AI-written summary. "
                 "All original source responses and complete repository snapshots are retained.\n\n")
        for output, docs in ((site_output, sorted(self.pages.values(), key=lambda d: (d["key"] != "get-started", d["key"]))),
                             (full_output, sorted(all_docs, key=lambda d: d["content_path"]))):
            chunks = [intro]
            for document in docs:
                chunks.append("\n\n---\n\n<!-- BEGIN FULL SOURCE: " + document["url"] + " -->\n\n" +
                              "> Source: [" + document["url"] + "](" + document["url"] + ")\n\n" +
                              self.render_document(document, output) + "\n\n<!-- END FULL SOURCE -->\n")
            self.generated(output.name, "".join(chunks), SITE, "full_text_bundle",
                           source_urls=[doc["url"] for doc in docs], documents=len(docs))
        index_lines = ["# Full-text local index\n", "All entries below contain full upstream text, not summaries.\n", "## Documentation site\n"]
        for page in sorted(self.pages.values(), key=lambda d: (d["key"] != "get-started", d["key"])):
            index_lines.append("- [" + page["title"] + "](" + page["content_path"] + ") — [raw](" + page["raw_path"] + ")")
        index_lines.append("\n## Repository snapshots\n")
        for snapshot in sorted(self.snapshots, key=lambda x: x["role"]):
            index_lines.append("### " + snapshot["label"] + "\n")
            index_lines.append("- Ref: `" + snapshot["ref"] + "`; commit: `" + snapshot["commit"] + "`")
            index_lines.append("- [Complete ZIP](" + snapshot["archive_path"] + "); " + str(snapshot["files"]) + " extracted files.\n")
            for name in snapshot["member_paths"]:
                index_lines.append("- [" + name + "](" + snapshot["source_path"] + "/" + urllib.parse.quote(name) + ")")
        index_lines.append("\n## Published release notes\n")
        for doc in self.release_docs:
            index_lines.append("- [" + doc["title"] + "](" + doc["content_path"] + ")")
        self.generated("INDEX.md", "\n".join(index_lines) + "\n", GITHUB, "navigation_index")
        self.generated("external-links.json", json.dumps(self.external, ensure_ascii=False, indent=2) + "\n", SITE,
                       "link_inventory")

    def finish(self) -> int:
        summary = {"site_pages_discovered": getattr(self, "discovered_page_count", 0), "site_pages_downloaded": len(self.pages),
                   "repository_snapshots": len(self.snapshots), "source_files": sum(x["files"] for x in self.snapshots),
                   "repository_text_documents": len(self.repository_docs), "release_tag_pages": len(self.release_docs),
                   "release_notes": sum(bool(doc.get("body_element_present")) for doc in self.release_docs),
                   "upstream_tags": getattr(self, "tag_count", 0),
                   "downloaded_images": len(self.assets), "failed_requests": len(self.failures),
                   "required_failed_requests": sum(not value["optional"] for value in self.failures),
                   "network_downloaded_bytes_this_run": sum(x["bytes"] for x in self.entries if x["status"] == "downloaded"),
                   "mirrored_response_bytes": sum(x["bytes"] for x in self.entries if x["status"] in
                                                  {"downloaded", "cached_immutable", "cached_verified"})}
        sources = {"schema_version": 1, "started_at": self.started_at, "completed_at": utc_now(),
                   "official_documentation": SITE, "official_repository": GITHUB,
                   "project_dependency": "io.github.kyant0:backdrop:" + self.args.locked_version,
                   "summary": summary,
                   "snapshots": [{key: value for key, value in x.items() if key != "member_paths"} for x in self.snapshots],
                   "site_discovery": [SITE + "/llms.txt", SITE + "/llms-full.txt", SITE + "/sitemap.xml"],
                   "page_urls": [x["url"] for x in self.pages.values()], "failures": self.failures,
                   "tags_without_authored_release_body": [doc["tag"] for doc in self.release_docs if not doc.get("body_element_present")],
                   "transformations": ["Upstream bodies are retained byte-for-byte in raw/ or source/.",
                                       "GitBook HTML pre/code highlighting wrappers become fenced code blocks; code text is retained.",
                                       "Only resolvable documentation and image links are rewritten to local relative paths.",
                                       "FULL.md and SITE_FULL.md concatenate complete documents with provenance separators.",
                                       "All ZIP members are extracted; no source subtree, sample, or tracked binary is filtered."],
                   "boundaries": ["The GitBook site is unversioned and can describe a different version from the project dependency.",
                                  "Current default-branch and project-pinned source snapshots are separate; other tag archives are not downloaded.",
                                  "All advertised tags are checked for published release bodies, with complete page and attachment HTML retained; downloadable release binaries are linked, not separately fetched.",
                                  "Issues, pull requests, discussions, Git history, third-party dependency repositories, and external linked articles are not crawled.",
                                  "Images explicitly embedded in documentation are downloaded when reachable. Videos remain linked. Source archives may contain tracked binaries.",
                                  "Any upstream TBD, omissions, outdated examples, typos, and platform-provided agent text are retained as reference data.",
                                  "No previous files are deleted. The manifest inventories this synchronization run; unlisted older files may remain."],
                   "sync_command": "python scripts/docs/liquid_glass_sync.py"}
        self.generated("SOURCES.json", json.dumps(sources, ensure_ascii=False, indent=2) + "\n", SITE, "source_metadata")
        readme = self.root / "README.md"
        if readme.exists():
            self.record({"url": SITE, "local_path": "README.md", "sha256": file_digest(readme),
                         "bytes": readme.stat().st_size, "status": "authored", "kind": "mirror_readme",
                         "fetched_at": utc_now()})
        manifest = {"schema_version": 1, "root": "docs/reference/liquid-glass", "generated_at": utc_now(),
                    "summary": summary, "entries": sorted(self.entries, key=lambda x: (x["local_path"], x["url"]))}
        (self.root / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(summary, ensure_ascii=False, indent=2), flush=True)
        return 1 if summary["required_failed_requests"] else 0


def verify(root: Path) -> int:
    manifest = json.loads((root / "manifest.json").read_text(encoding="utf-8"))
    errors = []
    checked = 0
    link_checks = 0
    missing_links = []
    code_checks = 0
    code_errors = []
    code_pattern = re.compile(r"(?ms)^(`{3,}|~{3,})([^\n]*)\n(.*?)^\1[ \t]*$", re.M | re.S)
    for entry in manifest["entries"]:
        if entry["status"] == "failed":
            continue
        path = root / entry["local_path"]
        if not path.is_file() or path.stat().st_size != entry["bytes"] or file_digest(path) != entry["sha256"]:
            errors.append(entry["local_path"])
        checked += 1
        if path.is_file() and entry["kind"] in {"full_text_markdown", "full_text_bundle", "navigation_index", "mirror_readme"}:
            text = path.read_text(encoding="utf-8")
            urls = re.findall(r"\]\(([^\s)]+)", text) + re.findall(r'\b(?:src|href)=["\']([^"\']+)', text)
            for url in urls:
                parts = urllib.parse.urlsplit(html.unescape(url))
                if parts.scheme or parts.netloc or not parts.path:
                    continue
                target = (path.parent / urllib.parse.unquote(parts.path)).resolve()
                link_checks += 1
                if not target.exists():
                    missing_links.append({"file": entry["local_path"], "url": url})
            if entry.get("raw_path", "").startswith("raw/gitbook/pages/"):
                original = (root / entry["raw_path"]).read_text(encoding="utf-8")
                before = code_pattern.findall(normalize_code_blocks(original))
                after = code_pattern.findall(text)
                code_checks += len(before)
                if before != after:
                    code_errors.append(entry["local_path"])
    sources = json.loads((root / "SOURCES.json").read_text(encoding="utf-8"))
    archive_checks = []
    for snapshot in sources["snapshots"]:
        with zipfile.ZipFile(root / snapshot["archive_path"]) as zipped:
            member_count = sum(not value.is_dir() for value in zipped.infolist())
            error = zipped.testzip()
        archive_checks.append({"snapshot": snapshot["label"], "zip_files": member_count,
                               "extracted_files": snapshot["files"], "crc_error": error})
        if member_count != snapshot["files"] or error:
            errors.append(snapshot["archive_path"])
    print(json.dumps({"checked_files": checked, "errors": errors, "checked_local_links": link_checks,
                      "missing_local_links": missing_links, "checked_code_blocks": code_checks,
                      "code_block_errors": code_errors, "archives": archive_checks,
                      "failed_requests": manifest["summary"]["failed_requests"]}, ensure_ascii=False, indent=2))
    return 1 if errors or missing_links or code_errors else 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument("--locked-version", default="1.0.6")
    parser.add_argument("--workers", type=int, default=6)
    parser.add_argument("--timeout", type=int, default=45)
    parser.add_argument("--retries", type=int, default=3)
    parser.add_argument("--redownload-archives", action="store_true", help="Re-fetch commit-addressed ZIPs even when their cached checksums match.")
    parser.add_argument("--resume", action="store_true", help="Reuse checksum-verified responses from an existing run; fetch only missing URLs and rebuild derived text.")
    parser.add_argument("--verify", action="store_true", help="Verify local manifest sizes and SHA-256 values without network access.")
    args = parser.parse_args()
    if min(args.workers, args.timeout, args.retries) < 1:
        parser.error("workers, timeout and retries must all be positive")
    if args.verify:
        return verify(args.output.resolve())
    mirror = Mirror(args)
    mirror.mirror_site()
    mirror.mirror_repository()
    mirror.fetch_assets()
    mirror.render_all()
    return mirror.finish()


if __name__ == "__main__":
    raise SystemExit(main())
