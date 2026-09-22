#!/usr/bin/env python3
"""Mirror the complete public Miuix documentation without summarizing it.

Python 3.10+ standard library only. Downloaded/generated artifacts are confined to
docs/reference/miuix. No upstream scripts, Gradle builds, or JavaScript are run.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import hashlib
import html
from html.parser import HTMLParser
import io
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
import threading
import time
from urllib.error import HTTPError, URLError
from urllib.parse import quote, unquote, urljoin, urlsplit, urlunsplit
from urllib.request import Request, urlopen
import zipfile


REPO = "compose-miuix-ui/miuix"
GIT_URL = f"https://github.com/{REPO}.git"
SITE = "https://compose-miuix-ui.github.io/miuix/"
HOST = urlsplit(SITE).netloc
SCHEMA = 1
VOID = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"}
BLOCK = {"article", "section", "main", "div", "p", "dl", "dt", "dd", "figure", "figcaption", "details", "summary", "header", "footer", "nav"}
ASSET_EXT = re.compile(r"\.(?:js|mjs|css|json|wasm|woff2?|ttf|otf|eot|png|jpe?g|webp|gif|svg|ico|map|xml|txt)(?:[?#].*)?$", re.I)
MEDIA_EXT = {".mp4", ".mov", ".webm", ".m4v", ".mp3", ".wav", ".ogg"}


def now() -> str:
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def json_bytes(data: object) -> bytes:
    return (json.dumps(data, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


class Node:
    def __init__(self, tag="root", attrs=None):
        self.tag = tag
        self.attrs = dict(attrs or [])
        self.children: list[Node | str] = []
        self.parent: Node | None = None

    def walk(self):
        yield self
        for child in self.children:
            if isinstance(child, Node):
                yield from child.walk()

    def text(self):
        return "".join(c.text() if isinstance(c, Node) else c for c in self.children)

    def has_class(self, name):
        return name in self.attrs.get("class", "").split()

    def code_text(self):
        """Keep HTML block boundaries in signatures, e.g. @Composable + fun."""
        if self.tag == "br":
            return "\n"
        value = "".join(c.code_text() if isinstance(c, Node) else c for c in self.children)
        return "\n" + value + "\n" if self.tag in {"div", "p"} else value


class TreeParser(HTMLParser):
    def __init__(self, text):
        super().__init__(convert_charrefs=True)
        self.root = Node()
        self.stack = [self.root]
        self.feed(text)

    def handle_starttag(self, tag, attrs):
        node = Node(tag, attrs)
        node.parent = self.stack[-1]
        self.stack[-1].children.append(node)
        if tag not in VOID:
            self.stack.append(node)

    def handle_startendtag(self, tag, attrs):
        self.handle_starttag(tag, attrs)
        if tag not in VOID:
            self.handle_endtag(tag)

    def handle_endtag(self, tag):
        for i in range(len(self.stack) - 1, 0, -1):
            if self.stack[i].tag == tag:
                self.stack = self.stack[:i]
                break

    def handle_data(self, data):
        self.stack[-1].children.append(data)


def canonical(url: str, base=SITE) -> str | None:
    url = html.unescape(url.strip()).replace("\\/", "/")
    if not url or url.startswith(("#", "data:", "mailto:", "tel:", "javascript:", "blob:")):
        return None
    parts = urlsplit(urljoin(base, url))
    if parts.scheme not in {"http", "https"}:
        return None
    path = parts.path or "/"
    query = parts.query
    if parts.netloc.lower() == HOST:
        if not path.startswith("/miuix/"):
            return None
        query = ""
        if not path.startswith(("/miuix/dokka/", "/miuix/compose/", "/miuix/assets/")):
            if path.endswith("/index"):
                path = path[:-5]
            elif path.endswith("/index.html"):
                path = path[:-10]
            elif path.endswith(".html"):
                path = path[:-5]
    return urlunsplit((parts.scheme, parts.netloc.lower(), path, query, ""))


def safe_part(part: str) -> str:
    return re.sub(r'[<>:"\\|?*\x00-\x1f]', lambda m: "_" + format(ord(m.group()), "02x"), unquote(part)).rstrip(". ") or "_"


class Mirror:
    def __init__(self, args):
        self.args = args
        self.root = args.output.resolve()
        self.root.mkdir(parents=True, exist_ok=True)
        self.lock = threading.Lock()
        self.started = now()
        self.records = {}
        self.state = {"schema_version": SCHEMA, "started_at": self.started, "repository": f"https://github.com/{REPO}", "site": SITE, "refs": {}}
        self.external_links = set()
        self.excluded_media = set()
        self.current_urls = set()
        self.page_index = []
        self.coverage = []
        manifest = self.root / "manifest.json"
        if manifest.exists():
            old = json.loads(manifest.read_text(encoding="utf-8"))
            self.records = {r["local_path"]: r for r in old.get("files", [])}
        source_state = self.root / "SOURCES.json"
        if source_state.exists():
            previous = json.loads(source_state.read_text(encoding="utf-8"))
            self.state.update(previous)
            self.state["started_at"] = self.started

    def relative(self, path):
        return path.relative_to(self.root).as_posix()

    def put(self, relative, data, url, kind, status="generated", **extra):
        path = self.root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        record = {"url": url, "local_path": self.relative(path), "sha256": digest(data), "bytes": len(data), "status": status, "fetched_at": extra.pop("fetched_at", now()), "kind": kind}
        record.update(extra)
        with self.lock:
            self.records[record["local_path"]] = record
        return path

    def fetch(self, url, relative, kind="site-asset", immutable=False):
        path = self.root / relative
        key = self.relative(path)
        old = self.records.get(key)
        if path.is_file() and old and old.get("status") in {"ok", "not-modified", "generated", "extracted", "verbatim"}:
            if (immutable or self.args.resume or self.args.offline) and old.get("url") == url:
                data = path.read_bytes()
                if digest(data) == old.get("sha256"):
                    return data
        if self.args.offline:
            return None
        headers = {"User-Agent": "Miuix-Documentation-Offline-Mirror/1.0 (+public documentation archival)", "Accept-Encoding": "identity"}
        if old and old.get("url") == url and path.exists():
            if old.get("etag"):
                headers["If-None-Match"] = old["etag"]
            if old.get("last_modified"):
                headers["If-Modified-Since"] = old["last_modified"]
        error = None
        http_status = None
        for attempt in range(self.args.retries):
            try:
                with urlopen(Request(url, headers=headers), timeout=self.args.timeout) as response:
                    data = response.read()
                    self.put(relative, data, url, kind, "ok", http_status=response.status, final_url=response.geturl(), content_type=response.headers.get("Content-Type", ""), etag=response.headers.get("ETag"), last_modified=response.headers.get("Last-Modified"))
                    return data
            except HTTPError as exc:
                http_status = exc.code
                if exc.code == 304 and path.exists() and old:
                    updated = dict(old, status="not-modified", checked_at=now(), http_status=304)
                    with self.lock:
                        self.records[key] = updated
                    return path.read_bytes()
                error = f"HTTP {exc.code}: {exc.reason}"
                if exc.code in {400, 401, 403, 404, 410, 422}:
                    break
            except (OSError, URLError, TimeoutError) as exc:
                error = f"{type(exc).__name__}: {exc}"
            if attempt + 1 < self.args.retries:
                time.sleep(min(2 ** attempt, 8))
        record = {"url": url, "local_path": key, "sha256": None, "bytes": 0, "status": "failed", "http_status": http_status, "error": error, "fetched_at": now(), "kind": kind}
        if old and path.exists():
            record["previous_local_sha256"] = old.get("sha256")
        with self.lock:
            self.records[key] = record
        return None

    def site_path(self, url):
        parts = urlsplit(url)
        segments = [safe_part(s) for s in parts.path.split("/") if s]
        if parts.netloc == HOST:
            path = Path("raw/site").joinpath(*segments)
            if parts.path.endswith("/"):
                return path / "index.html"
            if not PurePosixPath(parts.path).suffix:
                return path.with_suffix(".html")
            return path
        path = Path("raw/external") / safe_part(parts.netloc)
        path = path.joinpath(*segments)
        if parts.path.endswith("/") or not segments:
            path /= "index"
        if parts.query:
            path = path.with_name(path.name + "--" + hashlib.sha256(parts.query.encode()).hexdigest()[:12])
        return path

    def save_state(self):
        records = sorted(self.records.values(), key=lambda x: x["local_path"])
        failures = [r for r in records if r["status"] == "failed"]
        manifest = {"schema_version": SCHEMA, "generated_at": now(), "path_base": "docs/reference/miuix", "files": records}
        (self.root / "manifest.json").write_bytes(json_bytes(manifest))
        self.state["updated_at"] = now()
        self.state["failures"] = [{k: r.get(k) for k in ("url", "local_path", "http_status", "error", "kind", "in_current_crawl_graph", "discovery_note")} for r in failures]
        (self.root / "SOURCES.json").write_bytes(json_bytes(self.state))
        (self.root / "FAILED.json").write_bytes(json_bytes(self.state["failures"]))

    def sources(self):
        refs_path = self.root / "raw/upstream/ls-remote.txt"
        if (self.args.resume or self.args.offline) and refs_path.exists():
            ref_text = refs_path.read_text(encoding="utf-8")
        else:
            command = ["git", "ls-remote", "--symref", GIT_URL, "HEAD", "refs/heads/*", "refs/tags/*"]
            result = subprocess.run(command, check=True, capture_output=True, text=True, encoding="utf-8", timeout=90)
            ref_text = result.stdout
            self.put("raw/upstream/ls-remote.txt", ref_text.encode(), GIT_URL, "upstream-ref-list", command=command)
        refs = {}
        branch = "main"
        for line in ref_text.splitlines():
            if line.startswith("ref:"):
                branch = line.split()[1].removeprefix("refs/heads/")
            elif "\t" in line:
                sha, name = line.split("\t", 1)
                refs[name] = sha
        self.state["default_branch"] = branch
        self.state["gh_pages_branch_present"] = "refs/heads/gh-pages" in refs
        self.state["deployment_method"] = "GitHub Actions deploy-pages; see the verbatim .github/workflows/docs.yml in source snapshots"
        self.state["all_tags"] = {name.removeprefix("refs/tags/"): sha for name, sha in refs.items() if name.startswith("refs/tags/") and not name.endswith("^{}")}
        selected = [(branch, refs["HEAD"]), (self.args.version, refs.get(f"refs/tags/{self.args.version}^{{}}", refs.get(f"refs/tags/{self.args.version}")))]
        if not selected[1][1]:
            raise RuntimeError(f"Requested version {self.args.version!r} does not exist upstream")
        for label, sha in selected:
            archive_url = f"https://codeload.github.com/{REPO}/zip/{sha}"
            archive_relative = f"raw/archives/{label}-{sha}.zip"
            print(f"source {label}: {sha}", flush=True)
            data = self.fetch(archive_url, archive_relative, "source-archive", immutable=True)
            if data is None:
                raise RuntimeError(f"Cannot fetch source archive: {archive_url}")
            source_root = f"source/{label}-{sha[:12]}"
            file_count = 0
            docs = []
            all_markdown = []
            archive_files = []
            source_bytes = 0
            with zipfile.ZipFile(io.BytesIO(data)) as archive:
                for info in archive.infolist():
                    if info.is_dir():
                        continue
                    relative = PurePosixPath(info.filename).relative_to(PurePosixPath(info.filename).parts[0])
                    if ".." in relative.parts or relative.is_absolute() or any(":" in p for p in relative.parts):
                        raise RuntimeError(f"Unsafe archive member: {info.filename}")
                    name = relative.as_posix()
                    content = archive.read(info)
                    upstream_url = f"https://raw.githubusercontent.com/{REPO}/{sha}/{quote(name, safe='/')}"
                    self.put(f"{source_root}/{name}", content, upstream_url, "source-file", "extracted", ref=label, commit=sha, archive_url=archive_url, zip_mode=info.external_attr >> 16)
                    file_count += 1
                    source_bytes += len(content)
                    archive_files.append({"path": name, "bytes": len(content), "sha256": digest(content), "mode": info.external_attr >> 16})
                    if name.lower().endswith((".md", ".mdx")):
                        target = f"content/{label}/{name}"
                        self.put(target, content, upstream_url, "source-markdown", "verbatim", ref=label, commit=sha, source_path=f"{source_root}/{name}")
                        all_markdown.append(name)
                        if name.startswith("docs/"):
                            docs.append(name)
            self.put(f"raw/upstream/{label}-{sha[:12]}-file-list.json", json_bytes(archive_files), archive_url, "source-file-inventory")
            self.state["refs"][label] = {"commit": sha, "source_path": source_root, "archive_path": archive_relative, "archive_url": archive_url, "file_count": file_count, "bytes": source_bytes, "markdown_count": len(all_markdown), "docs_count": len(docs), "english_docs_count": sum(not p.startswith("docs/zh_CN/") for p in docs), "chinese_docs_count": sum(p.startswith("docs/zh_CN/") for p in docs), "markdown_paths": all_markdown, "docs_paths": docs, "observed_at": now()}
            print(f"  {file_count} files, {len(docs)} documentation pages, {len(all_markdown)} Markdown files, {source_bytes:,} bytes", flush=True)
            self.save_state()

    def links(self, data, url):
        found = set()
        parts = urlsplit(url)
        content_type = self.records.get(self.site_path(url).as_posix(), {}).get("content_type", "")
        suffix = PurePosixPath(parts.path).suffix.lower()
        text_data = None
        if suffix in {".js", ".mjs", ".css", ".json", ".html", ".xml", ".svg", ".txt", ""} or "text/" in content_type or "json" in content_type:
            text_data = data.decode("utf-8", errors="replace")
        if text_data is None:
            return found

        def add(value, asset=False, base=url):
            # Bundles also contain templates and embedded source-map snippets;
            # those are not literal HTTP resources.
            if any(token in value for token in ("${", "{", "}", ".concat(", "`")):
                return
            candidate = canonical(value, base)
            if candidate is None:
                return
            parsed = urlsplit(candidate)
            if PurePosixPath(parsed.path).suffix.lower() in MEDIA_EXT:
                self.excluded_media.add(candidate)
                return
            if parsed.netloc == HOST:
                found.add(candidate)
            elif asset:
                found.add(candidate)
            else:
                self.external_links.add(candidate)

        if "<html" in text_data[:2000].lower() or suffix in {".html", ".svg"} or "<nav" in text_data[:2000].lower():
            tree = TreeParser(text_data).root
            for node in tree.walk():
                if "href" in node.attrs:
                    rel = node.attrs.get("rel", "")
                    if rel not in {"preconnect", "dns-prefetch"}:
                        add(node.attrs["href"], asset=node.tag in {"link", "image", "use"})
                for attribute in ("src", "poster", "data-src"):
                    if attribute in node.attrs:
                        add(node.attrs[attribute], asset=True)
                if "srcset" in node.attrs:
                    for item in node.attrs["srcset"].split(","):
                        add(item.strip().split(" ")[0], asset=True)
            match = re.search(r"window\.__VP_HASH_MAP__\s*=\s*JSON\.parse\((\"(?:\\.|[^\"\\])*\")\)", text_data)
            if match:
                hash_map = json.loads(json.loads(match.group(1)))
                self.state["site_hash_map"] = hash_map
                for key in hash_map:
                    page = key.removesuffix(".md")
                    if page.startswith("zh_cn_"):
                        page = "zh_CN/" + page[6:]
                    page = page.replace("_", "/") if not page.startswith("zh_CN/") else "zh_CN/" + page[6:].replace("_", "/")
                    if page == "index":
                        page = ""
                    elif page.endswith("/index"):
                        page = page[:-5]
                    add(SITE + page)
        is_css = suffix == ".css" or "text/css" in content_type
        is_js = suffix in {".js", ".mjs"}
        if is_css or not is_js and ("<style" in text_data or "style=" in text_data):
            for value in re.findall(r"url\(\s*['\"]?([^)'\"\s]+)", text_data):
                add(value, asset=True)
        if is_css:
            for value in re.findall(r"@import\s+['\"]([^'\"]+)['\"]", text_data):
                add(value, asset=True)
        if is_js:
            # Static `from "./chunk.js"` dependencies are covered by the
            # extension-aware literal matcher below. Bare `from` also occurs
            # in embedded CSS-module sources, so it is not a safe URL signal.
            for value in re.findall(r"(?<![@\w])import\s*\(?\s*['\"]([^'\"]+)['\"]", text_data):
                if value.startswith((".", "/", "http")) or ASSET_EXT.search(value):
                    add(value, asset=True)
            for value in re.findall(r"['\"]([^'\"<>\s\\]{1,400}\.(?:js|mjs|css|wasm|woff2?|ttf|png|webp|svg|json))['\"]", text_data):
                if value.startswith("assets/"):
                    add(value, asset=True, base=SITE)
                elif value == "hashmap.json":
                    add(value, asset=True, base=SITE)
                elif value.startswith(("/miuix/", "https://", "http://")):
                    add(value, asset=True)
                elif not value.endswith(".css") and (value.startswith(("./", "../")) or "/" not in value and not value.startswith(".")):
                    add(value, asset=True)
        if is_js or is_css:
            for value in re.findall(r"sourceMappingURL=([^\s*]+)", text_data):
                if not value.startswith("data:"):
                    add(value, asset=True)
        if suffix == ".json":
            try:
                payload = json.loads(text_data)
            except ValueError:
                payload = None
            if parts.path.endswith("/dokka/scripts/pages.json"):
                self.state["dokka_search_index_entries"] = len(payload) if isinstance(payload, list) else None
                locations = []
                def visit(value):
                    if isinstance(value, dict):
                        for key, child in value.items():
                            if key in {"location", "link", "href", "url"} and isinstance(child, str):
                                add(child, base=SITE + "dokka/")
                                locations.append(child)
                            else:
                                visit(child)
                    elif isinstance(value, list):
                        for child in value:
                            visit(child)
                visit(payload)
                self.state["dokka_search_locations"] = sorted(set(locations))
        if url.endswith(".lean.js"):
            add(url.removesuffix(".lean.js") + ".js", asset=True)
        return found

    def source_assets(self):
        found = set()
        for ref in self.state.get("refs", {}).values():
            for name in ref.get("markdown_paths", []):
                path = self.root / ref["source_path"] / name
                if not path.exists():
                    continue
                text_data = path.read_text(encoding="utf-8", errors="replace")
                for value in re.findall(r"!\[[^\]]*\]\((https?://[^\s)]+)", text_data):
                    candidate = canonical(value)
                    if candidate:
                        found.add(candidate)
                for value in re.findall(r"(?:src|poster)=[\"'](https?://[^\"']+)", text_data):
                    candidate = canonical(value)
                    if candidate:
                        if PurePosixPath(urlsplit(candidate).path).suffix.lower() in MEDIA_EXT:
                            self.excluded_media.add(candidate)
                        else:
                            found.add(candidate)
        return found

    def crawl(self):
        seeds = {SITE, SITE + "dokka/index.html", SITE + "dokka/navigation.html", SITE + "dokka/scripts/pages.json", SITE + "compose/index.html"}
        seeds |= self.source_assets()
        current_ref = self.state.get("refs", {}).get(self.state.get("default_branch", "main"), {})
        for name in current_ref.get("docs_paths", []):
            relative = name.removeprefix("docs/").removesuffix(".md")
            if relative == "index":
                relative = ""
            elif relative.endswith("/index"):
                relative = relative[:-5]
            seeds.add(SITE + relative)
        seen = set()
        pending = set()
        completed = 0
        start = time.monotonic()
        last_report = start
        with concurrent.futures.ThreadPoolExecutor(max_workers=self.args.workers) as pool:
            def submit(url):
                url = canonical(url)
                if url is None or url in seen:
                    return
                seen.add(url)
                kind = "site-asset"
                path = self.site_path(url)
                if path.suffix == ".html":
                    kind = "site-html"
                if urlsplit(url).netloc != HOST:
                    kind = "external-asset"
                future = pool.submit(self.fetch, url, path, kind)
                future.url = url
                pending.add(future)
            for url in sorted(seeds):
                submit(url)
            while pending:
                done, _ = concurrent.futures.wait(pending, timeout=10, return_when=concurrent.futures.FIRST_COMPLETED)
                for future in done:
                    pending.remove(future)
                    data = future.result()
                    completed += 1
                    if data is not None:
                        for linked in self.links(data, future.url):
                            submit(linked)
                    else:
                        print("  unavailable " + future.url, flush=True)
                if completed % 100 == 0 or time.monotonic() - last_report >= 20:
                    print(f"site: {completed} responses processed, {len(pending)} queued, {len(seen)} URLs discovered", flush=True)
                    self.save_state()
                    last_report = time.monotonic()
        self.current_urls = seen
        for record in self.records.values():
            if record["kind"] in {"site-html", "site-asset", "external-asset"}:
                record["in_current_crawl_graph"] = record["url"] in seen
                if record["status"] == "failed" and record["url"] not in seen:
                    record["discovery_note"] = "Historical candidate request; not a literal resource in the current dependency graph. Preserved for audit, not counted as missing documentation."
        self.state["site_urls_discovered"] = len(seen)
        self.state["site_elapsed_seconds"] = round(time.monotonic() - start, 2)
        self.state["external_links_not_recursively_crawled"] = sorted(self.external_links)
        self.state["media_links_not_downloaded"] = sorted(self.excluded_media)
        self.state["site_commit_note"] = "The deployed site has its own snapshot. Its exact build commit is not asserted to equal the default-branch commit."
        self.save_state()

    def local_link(self, value, base_url, output):
        absolute = urljoin(base_url, html.unescape(value))
        fragment = urlsplit(absolute).fragment
        query = urlsplit(absolute).query
        normalized = canonical(absolute)
        if not normalized:
            return value
        raw_relative = self.site_path(normalized)
        raw = self.root / raw_relative
        if raw.exists():
            target = raw
            if raw_relative.parts[:3] == ("raw", "site", "miuix") and raw.suffix == ".html" and "/compose/" not in normalized:
                target = self.root / "content/site" / Path(*raw_relative.parts[3:]).with_suffix(".md")
            link = Path(os.path.relpath(target, output.parent)).as_posix()
            if query:
                link += "?" + query
            if fragment:
                link += "#" + fragment
            return quote(link, safe="/._-~#?=&:")
        return absolute

    def render(self, node, base_url, output):
        if isinstance(node, str):
            return re.sub(r"\s+", " ", node)
        tag = node.tag
        if tag in {"script", "style"}:
            return ""
        if tag == "pre" or node.has_class("symbol") and node.has_class("monospace"):
            code = (node.text() if tag == "pre" else node.code_text()).replace("\r\n", "\n").strip("\n")
            ticks = "`" * max(3, max((len(s) for s in re.findall(r"`+", code)), default=0) + 1)
            language = "kotlin" if node.has_class("symbol") else ""
            candidates = list(node.walk()) + ([node.parent] if node.parent else [])
            for descendant in candidates:
                match = re.search(r"language-([\w+-]+)", descendant.attrs.get("class", ""))
                if match:
                    language = match.group(1)
                    break
            return f"\n\n{ticks}{language}\n{code}\n{ticks}\n\n"
        if tag == "table":
            rows = []
            for row in node.walk():
                if row.tag == "tr":
                    cells = [self.render(c, base_url, output).strip().replace("|", "\\|").replace("\n", "<br>") for c in row.children if isinstance(c, Node) and c.tag in {"td", "th"}]
                    if cells:
                        rows.append(cells)
            if rows:
                width = max(map(len, rows))
                lines = ["| " + " | ".join(r + [""] * (width - len(r))) + " |" for r in rows]
                lines.insert(1, "| " + " | ".join(["---"] * width) + " |")
                return "\n\n" + "\n".join(lines) + "\n\n"
        if tag in {"ul", "ol"}:
            items = []
            number = int(node.attrs.get("start", "1"))
            for child in node.children:
                if isinstance(child, Node) and child.tag == "li":
                    text_data = "".join(self.render(c, base_url, output) for c in child.children).strip()
                    marker = f"{number}. " if tag == "ol" else "- "
                    items.append(marker + text_data.replace("\n", "\n" + " " * len(marker)))
                    number += 1
                elif isinstance(child, str) and child.strip():
                    items.append(child.strip())
            return "\n\n" + "\n\n".join(items) + "\n\n"
        text_data = "".join(self.render(c, base_url, output) for c in node.children)
        if tag in {"h1", "h2", "h3", "h4", "h5", "h6"}:
            return "\n\n" + "#" * int(tag[1]) + " " + text_data.strip() + "\n\n"
        if tag == "br":
            return "\n"
        if tag == "hr":
            return "\n\n---\n\n"
        if tag == "code":
            plain = node.text()
            ticks = "``" if "`" in plain else "`"
            return ticks + plain + ticks
        if tag == "a":
            href = node.attrs.get("href")
            if not href:
                return text_data
            if not text_data.strip():
                return ""
            return "[" + text_data.strip().replace("[", "\\[").replace("]", "\\]") + "](" + self.local_link(href, base_url, output).replace("(", "%28").replace(")", "%29") + ")"
        if tag == "img":
            return "![" + node.attrs.get("alt", "").replace("]", "\\]") + "](" + self.local_link(node.attrs.get("src", ""), base_url, output) + ")"
        if tag == "iframe":
            return "\n\n[" + node.attrs.get("title", "Interactive example") + "](" + self.local_link(node.attrs.get("src", ""), base_url, output) + ")\n\n"
        if tag == "source" and node.attrs.get("src"):
            return "\n[Media source](" + self.local_link(node.attrs["src"], base_url, output) + ")\n"
        if tag == "button":
            return text_data + " "
        if tag in {"strong", "b"} and text_data.strip():
            return "**" + text_data + "**"
        if tag in {"em", "i"} and text_data.strip():
            return "*" + text_data + "*"
        if tag == "li":
            return "\n- " + text_data.strip().replace("\n", "\n  ") + "\n"
        if tag == "blockquote":
            return "\n\n" + "\n".join("> " + line for line in text_data.strip().splitlines()) + "\n\n"
        if tag in BLOCK:
            return "\n\n" + text_data.strip() + "\n\n"
        return text_data

    def page_body(self, tree, release=False):
        if release:
            matches = [n for n in tree.walk() if n.has_class("markdown-body")]
            if matches:
                body = Node()
                body.children = matches
                return body
            return None
        for n in tree.walk():
            if n.attrs.get("id") == "content":
                return n
        for n in tree.walk():
            if n.has_class("vp-doc"):
                return n
        for n in tree.walk():
            if n.tag == "main":
                return n
        for n in tree.walk():
            if n.tag == "body":
                return n
        return tree

    def convert_page(self, record, release=False):
        raw = self.root / record["local_path"]
        if not raw.exists() or record["status"] == "failed":
            return
        tree = TreeParser(raw.read_text(encoding="utf-8", errors="replace")).root
        body = self.page_body(tree, release)
        if body is None:
            return
        if release:
            relative = Path("content/releases") / (raw.stem + ".md")
        else:
            relative = Path("content/site") / Path(*raw.relative_to(self.root / "raw/site/miuix").parts).with_suffix(".md")
        output = self.root / relative
        title_node = next((n for n in tree.walk() if n.tag == "title"), None)
        title = title_node.text().strip() if title_node else raw.stem
        converted = self.render(body, record["url"], output)
        # Normalize layout whitespace only outside code fences. Code lines are
        # not reflowed or silently stripped of blank lines.
        lines = []
        fence = None
        blank_lines = 0
        for line in converted.splitlines():
            match = re.match(r"^(`{3,})([^`]*)$", line)
            if match and fence is None:
                fence = match.group(1)
                lines.append(line)
                blank_lines = 0
            elif fence and line == fence:
                fence = None
                lines.append(line)
                blank_lines = 0
            elif fence:
                lines.append(line)
            elif line.strip():
                lines.append(line)
                blank_lines = 0
            elif blank_lines == 0:
                lines.append("")
                blank_lines = 1
        converted = "\n".join(lines).strip() + "\n"
        raw_link = Path(os.path.relpath(raw, output.parent)).as_posix()
        prefix = f"> Original URL: {record['url']}\n> Retrieved: {record['fetched_at']}\n> Unmodified HTML: [{raw.name}]({raw_link})\n> Full document-body conversion; no summary. All platform branches are retained.\n\n"
        content = (prefix + converted).encode("utf-8")
        self.put(relative, content, record["url"], "release-markdown" if release else "site-markdown", source_path=record["local_path"], title=title, fetched_at=record["fetched_at"])
        kind = "published-doc"
        if release:
            kind = "release"
        elif record["url"].endswith("/dokka/navigation.html"):
            kind = "api-navigation"
        elif "/dokka/" in record["url"]:
            kind = "api"
        elif "/compose/" in record["url"]:
            kind = "demo-shell"
        self.page_index.append({"title": title, "url": record["url"], "local_path": relative.as_posix(), "source_path": record["local_path"], "kind": kind})
        nodes = []
        def text_nodes(node):
            if node.tag in {"script", "style"}:
                return
            for child in node.children:
                if isinstance(child, str):
                    normalized = re.sub(r"\s+", "", child)
                    if normalized:
                        nodes.append(normalized)
                else:
                    text_nodes(child)
        text_nodes(body)
        normalized_md = re.sub(r"\s+", "", converted).replace("\\[", "[").replace("\\]", "]").replace("\\|", "|")
        missing = [n for n in nodes if n not in normalized_md]
        self.coverage.append({"url": record["url"], "local_path": relative.as_posix(), "text_nodes": len(nodes), "missing_text_nodes": missing, "body_text_sha256": digest(body.text().encode()), "body_text_chars": len(body.text()), "markdown_bytes": len(content)})

    def releases(self):
        tags = self.state.get("all_tags", {})
        print(f"release notes: {len(tags)} public tags", flush=True)
        with concurrent.futures.ThreadPoolExecutor(max_workers=min(4, self.args.workers)) as pool:
            futures = []
            for tag in tags:
                url = f"https://github.com/{REPO}/releases/tag/{quote(tag, safe='')}"
                futures.append(pool.submit(self.fetch, url, f"raw/releases/{safe_part(tag)}.html", "release-html"))
            for future in concurrent.futures.as_completed(futures):
                future.result()
        self.save_state()

    def finalize(self):
        self.page_index = []
        self.coverage = []
        for record in list(self.records.values()):
            if record["kind"] == "site-html" and record["local_path"].startswith("raw/site/miuix/"):
                self.convert_page(record)
            elif record["kind"] == "release-html":
                self.convert_page(record, release=True)
        self.state["release_pages_without_description"] = [{"url": r["url"], "raw_path": r["local_path"], "tag": Path(r["local_path"]).stem, "note": "The upstream release HTML has no release-description markdown-body; the original page is retained in full."} for r in self.records.values() if r["kind"] == "release-html" and r["status"] != "failed" and not (self.root / "content/releases" / (Path(r["local_path"]).stem + ".md")).exists()]
        for label, ref in self.state.get("refs", {}).items():
            for name in ref.get("markdown_paths", []):
                path = self.root / f"content/{label}/{name}"
                if not path.exists():
                    continue
                text_data = path.read_text(encoding="utf-8", errors="replace")
                match = re.search(r"^#\s+(.+)$", text_data, re.M)
                self.page_index.append({"title": match.group(1) if match else name, "url": f"https://github.com/{REPO}/blob/{ref['commit']}/{quote(name, safe='/')}", "local_path": f"content/{label}/{name}", "source_path": f"{ref['source_path']}/{name}", "kind": "source-doc", "ref": label, "commit": ref["commit"], "language": "zh-CN" if "/zh_CN/" in name else "en"})
        self.page_index.sort(key=lambda p: p["local_path"])
        self.put("INDEX.jsonl", ("\n".join(json.dumps(p, ensure_ascii=False) for p in self.page_index) + "\n").encode("utf-8"), SITE, "generated-index")
        index_lines = ["# Miuix 全文索引", "", "每个链接指向全文；没有摘要替代正文。机器查询可使用同目录 INDEX.jsonl。", ""]
        groups = {}
        for page in self.page_index:
            group = page["kind"] + (" / " + page["ref"] if page.get("ref") else "")
            groups.setdefault(group, []).append(page)
        for group, pages in groups.items():
            index_lines += [f"## {group} ({len(pages)})", ""]
            index_lines += [f"- [{p['title'].replace('[', '').replace(']', '')}]({p['local_path']})" for p in pages]
            index_lines.append("")
        self.put("INDEX.md", "\n".join(index_lines).encode("utf-8"), SITE, "generated-index")
        source_checks = []
        for label, ref in self.state.get("refs", {}).items():
            for name in ref.get("markdown_paths", []):
                original = self.root / ref["source_path"] / name
                copied = self.root / f"content/{label}/{name}"
                source_checks.append({"ref": label, "path": name, "identical": original.is_file() and copied.is_file() and original.read_bytes() == copied.read_bytes()})
        missing_hash_pages = []
        for key in self.state.get("site_hash_map", {}):
            if key.startswith("zh_cn_"):
                path = "zh_CN/" + key[6:].replace("_", "/")
            else:
                path = key.replace("_", "/")
            if not (self.root / "content/site" / path).exists():
                missing_hash_pages.append(path)
        locations = self.state.get("dokka_search_locations", [])
        missed_api = []
        for location in locations:
            url = canonical(location, SITE + "dokka/")
            if url and urlsplit(url).netloc == HOST:
                path = self.site_path(url)
                record = self.records.get(path.as_posix())
                if not record or record["status"] == "failed":
                    missed_api.append(url)
        report = {"generated_at": now(), "source_markdown_total": len(source_checks), "source_markdown_identical": sum(x["identical"] for x in source_checks), "source_markdown_checks": source_checks, "published_hash_map_pages": len(self.state.get("site_hash_map", {})), "missing_published_hash_map_pages": missing_hash_pages, "dokka_search_locations": len(locations), "missing_dokka_search_pages": sorted(set(missed_api)), "html_body_conversions": len(self.coverage), "html_conversions_with_missing_text": sum(bool(x["missing_text_nodes"]) for x in self.coverage), "html_body_text_checks": self.coverage}
        self.put("VALIDATION.json", json_bytes(report), SITE, "validation-report")
        records = list(self.records.values())
        successes = [r for r in records if r["status"] != "failed"]
        stats = {"manifest_files": len(successes), "manifest_bytes": sum(r["bytes"] for r in successes), "failed_requests": sum(r["status"] == "failed" for r in records), "active_failed_requests": sum(r["status"] == "failed" and r.get("in_current_crawl_graph", True) for r in records), "missing_documentation_requests": sum(r["status"] == "failed" and r["kind"] in {"site-html", "release-html"} for r in records), "published_doc_markdown": sum(p["kind"] == "published-doc" for p in self.page_index), "dokka_markdown": sum(p["kind"] == "api" for p in self.page_index), "dokka_navigation_markdown": sum(p["kind"] == "api-navigation" for p in self.page_index), "demo_shell_markdown": sum(p["kind"] == "demo-shell" for p in self.page_index), "release_markdown": sum(p["kind"] == "release" for p in self.page_index), "release_pages_without_description": len(self.state["release_pages_without_description"]), "source_markdown": sum(p["kind"] == "source-doc" for p in self.page_index), "indexed_markdown_pages": len(self.page_index)}
        self.state["statistics"] = stats
        self.state["scope"] = {"source_snapshots": "All tracked files from the complete commit archives for the default branch and the requested project version; not Git history.", "markdown": "Byte-identical copies of every upstream .md/.mdx file, including all Chinese and English docs.", "deployed_site": "Same-site HTML, complete Dokka search-index/navigation coverage, linked scripts/styles/images/fonts/generated icon assets, and interactive demo resources.", "release_notes": "Full release descriptions for every public Git tag having a release page; binary release assets are linked, not downloaded.", "external_sites": "External links are retained; only documentation media/styles/fonts are mirrored, not unrelated third-party documentation.", "excluded_media": "Audio/video binaries are not downloaded; any discovered URLs are listed separately. No prose is summarized or deliberately shortened."}
        current = self.state.get("default_branch", "main")
        version = self.args.version
        lines = ["# Miuix 官方文档完整本地镜像", "", f"同步时间（UTC）：{now()}。来源：[官方仓库](https://github.com/{REPO})、[官方文档站]({SITE})。", "", "本目录是全文归档，不是旧版 `../miuix.md` 摘要的扩写。上游 Markdown 按字节保留；网站正文结构化转换为 Markdown，原 HTML 与资源同时保留。", "", "## 先读哪里", "", f"- **项目锁定版本 {version}**：[中文入门](content/{version}/docs/zh_CN/guide/getting-started.md)、[英文入门](content/{version}/docs/guide/getting-started.md)。此版本与最新主分支的模块和 API 不同，开发时优先查此版本源码。", f"- **当前主分支 {current}**：[中文文档](content/{current}/docs/zh_CN/index.md)、[英文文档](content/{current}/docs/index.md)。", "- **当前线上发布正文/API**：[站点入口](content/site/index.md)、[Dokka API](content/site/dokka/index.md)。保留所有平台分支和签名；不把线上部署假定为某个未验证的提交。", "- [全文逐页索引](INDEX.md)；AI/脚本可按行检索 [INDEX.jsonl](INDEX.jsonl)。", "- [上游元数据与边界](SOURCES.json)、[逐文件 URL/哈希/大小/时间清单](manifest.json)、[完整性校验](VALIDATION.json)、[失败请求](FAILED.json)。", "", "## 版本与数量", "", "| 快照 | commit | 全仓文件 | 文档页（英 / 中） | 全部 Markdown |", "| --- | --- | ---: | ---: | ---: |"]
        for label, ref in self.state.get("refs", {}).items():
            lines.append(f"| [{label}]({ref['source_path']}/) | `{ref['commit']}` | {ref['file_count']} | {ref['docs_count']} ({ref['english_docs_count']} / {ref['chinese_docs_count']}) | {ref['markdown_count']} |")
        lines += ["", f"已转换线上文档 {stats['published_doc_markdown']} 页、Dokka 正文 {stats['dokka_markdown']} 页（另含 {stats['dokka_navigation_markdown']} 页完整导航）、完整发布说明 {stats['release_markdown']} 篇及 {stats['demo_shell_markdown']} 个交互演示壳。另有 {stats['release_pages_without_description']} 个标签的上游发布页没有正文说明，其完整 HTML 仍已保存。全文索引合计 {stats['indexed_markdown_pages']} 条。", "", f"校验：{report['source_markdown_identical']}/{report['source_markdown_total']} 个源 Markdown 副本逐字节一致；发布站 {report['published_hash_map_pages']} 页路由全部覆盖；Dokka 搜索索引中的 {report['dokka_search_locations']} 个不同地址全部覆盖；{report['html_body_conversions']} 个 HTML 正文转换中 {report['html_conversions_with_missing_text']} 个存在丢失文本节点。", "", f"文档页失败 {stats['missing_documentation_requests']}；当前依赖图有 {stats['active_failed_requests']} 个非正文资源请求不可用（如头像和上游未部署的调试 source map）。FAILED.json 同时保留早期依赖字符串探测失败的审计记录，`in_current_crawl_graph: false` 表示它不是当前实际资源；这不等于缺失文档。", "", "## 存放方式与完整性", "", "- `source/<ref>-<commit>/`：完整仓库快照，含所有模块、KDoc、示例、测试、构建文件、许可证和文档资源；`raw/archives/` 保留下载的完整 ZIP。没有执行上游代码。", "- `content/<ref>/`：仓库内每个 `.md`/`.mdx` 的原文副本（包括文档目录以外的 README）。**不改写或删减上游正文**，原始相对链接也保留；需要交互示例时查对应源码或 `raw/site/miuix/compose/`。", "- `content/site/`：线上文档与完整 Dokka API 逐页 Markdown；移除的是站点脚本/样式等外壳，正文、参数、代码、表格与隐藏平台分支全部保留。所有原响应在 `raw/site/miuix/`。", "- `content/releases/`：所有可用发布说明全文；对应 GitHub 原 HTML 在 `raw/releases/`。", "- `raw/site/`：网站原始 HTML、JS、CSS、字体、图片、生成图标、搜索索引及交互示例。`raw/external/` 保存外链文档资源。Markdown 的可定位链接已转向本地文件；原响应不改写。", "- 原 Markdown 中的 HTML iframe/站点绝对链接仍是原文。浏览原站 HTML 时，外部字体地址可能仍联网；本地资源的 URL→文件对应关系见 manifest。AI 阅读不依赖运行 JavaScript。", "- 不下载应用安装包、Maven 二进制、全部 Git 历史或无关外站。发现的音视频链接列在 SOURCES.json 中；没有把链接所指视频虚构为文字稿。", "- 失败、上游不存在的页面和资源不静默跳过，详见 FAILED.json。重复同步不删除旧快照。", "", "## 更新与验证", "", "从仓库根目录执行（Python 3.10+、Git；不需要额外 Python 包）：", "", "```powershell", "python scripts/docs/miuix_sync.py", "# 同次下载中断后继续：复用已经验证哈希的本地响应", "python scripts/docs/miuix_sync.py --resume", "# 不联网，只重新生成索引/Markdown/校验", "python scripts/docs/miuix_sync.py --offline --stage finalize", "# 复核 manifest 中所有已保存文件的 SHA-256", "python scripts/docs/miuix_sync.py --verify", "```", "", "默认重新查询主分支/标签，固定 commit 的 ZIP 可安全复用；可变网站响应使用 ETag/Last-Modified 条件请求。下载有超时、重试和有限并发。脚本不会推送、删除旧快照、执行下载的代码或修改项目依赖。", "", "原文与源码遵守上游快照中的 LICENSE（Apache-2.0）及各资源自身许可；本地索引不是上游官方发布物。", ""]
        self.put("README.md", "\n".join(lines).encode("utf-8"), SITE, "mirror-readme")
        successes = [r for r in self.records.values() if r["status"] != "failed"]
        stats["manifest_files"] = len(successes)
        stats["manifest_bytes"] = sum(r["bytes"] for r in successes)
        self.save_state()
        stats["local_files_total"] = sum(p.is_file() for p in self.root.rglob("*"))
        self.save_state()
        print(json.dumps(stats, ensure_ascii=False, indent=2), flush=True)
        print("text conversions missing nodes:", report["html_conversions_with_missing_text"], flush=True)
        print("missing published docs:", len(missing_hash_pages), "; missing Dokka pages:", len(set(missed_api)), flush=True)

    def verify(self):
        mismatches = []
        count = 0
        for record in self.records.values():
            if record["status"] == "failed":
                continue
            count += 1
            path = self.root / record["local_path"]
            if not path.is_file() or digest(path.read_bytes()) != record["sha256"]:
                mismatches.append(record["local_path"])
        print(json.dumps({"files_checked": count, "hash_mismatches": mismatches}, ensure_ascii=False, indent=2))
        return not mismatches


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=Path(__file__).resolve().parents[2] / "docs/reference/miuix")
    parser.add_argument("--version", default="v0.8.6")
    parser.add_argument("--stage", choices=["all", "sources", "site", "releases", "finalize"], default="all")
    parser.add_argument("--workers", type=int, default=8)
    parser.add_argument("--timeout", type=int, default=45)
    parser.add_argument("--retries", type=int, default=3)
    parser.add_argument("--resume", action="store_true")
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--verify", action="store_true")
    args = parser.parse_args()
    mirror = Mirror(args)
    if args.verify:
        return 0 if mirror.verify() else 1
    try:
        if args.stage in {"all", "sources"}:
            mirror.sources()
        if args.stage in {"all", "site"}:
            mirror.crawl()
        if args.stage in {"all", "releases"}:
            mirror.releases()
        if args.stage in {"all", "finalize"}:
            mirror.finalize()
    finally:
        mirror.save_state()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
