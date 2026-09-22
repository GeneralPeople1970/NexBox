#!/usr/bin/env python3
"""Mirror bounded Android Material3 documentation and official source artifacts.

No summarization is performed. Downloaded responses, complete article Markdown,
verbatim code blocks, source archives and extracted source files are retained.

Requirements for --part docs: beautifulsoup4==4.14.3, markdownify==1.2.2.
lxml is optional (recommended for faster parsing of the very large API pages).
The sources-only and verification modes use the Python standard library.
"""

from __future__ import annotations

import argparse
import base64
import concurrent.futures as cf
import datetime as dt
import gzip
import hashlib
import html
import io
import json
import os
from pathlib import Path, PurePosixPath
import re
import sys
import tarfile
import threading
import time
import tomllib
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
import zipfile


ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / "docs/reference/material3/android"
SOURCE = ROOT / "docs/reference/material3/source"
HOST = "https://developer.android.com"
MAVEN = "https://dl.google.com/dl/android/maven2"
GIT = "https://android.googlesource.com/platform/frameworks/support"
API_PREFIX = "/reference/kotlin/androidx/compose/material3"
GUIDE_PREFIXES = (
    "/develop/ui/compose/designsystems",
    "/develop/ui/compose/components",
    "/develop/ui/compose/accessibility",
    "/develop/ui/compose/animation",
    "/develop/ui/compose/layouts/adaptive",
    "/develop/ui/compose/system/insets",
    "/develop/ui/compose/quick-guides",
    "/develop/adaptive-apps",
)
EXACT_GUIDES = (
    "/jetpack/androidx/releases/compose-material3",
    "/jetpack/androidx/releases/compose-material3-adaptive",
    "/jetpack/compose/bom/bom-mapping",
    "/develop/ui/compose/bom",
    "/develop/ui/compose/designsystems/material2-material3",
)
FAILED_CANDIDATE_PROBES = {
    HOST + "/develop/ui/compose/designsystems/compare-material-design-versions",
    HOST + "/develop/ui/compose/designsystems/material3-expressive",
}
SEEDS = [HOST + p for p in GUIDE_PREFIXES + EXACT_GUIDES] + [
    HOST + API_PREFIX + p + "/package-summary"
    for p in ("", "/adaptive", "/adaptive/layout", "/adaptive/navigation",
              "/adaptive/navigation3", "/adaptive/navigationsuite", "/windowsizeclass",
              "/ripple")
]
USER_AGENT = "NexBoxDocumentationMirror/1.0 (bounded personal offline documentation)"
PRINT_LOCK = threading.Lock()
SOURCE_CACHE_INDEX: dict[str, dict] = {}


def now() -> str:
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")


def log(message: str) -> None:
    with PRINT_LOCK:
        print(message, flush=True)


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def write_bytes(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


def write_json(path: Path, data) -> None:
    write_bytes(path, (json.dumps(data, ensure_ascii=False, indent=2) + "\n").encode("utf-8"))


def read_json(path: Path, default=None):
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    return default


def verified_cache_bytes(path: Path, expected: dict | None, size_key="bytes", hash_key="sha256") -> bytes:
    """Read a cache only when its prior manifest proves the complete bytes."""
    if not expected or expected.get(size_key) is None or not expected.get(hash_key):
        raise ValueError(f"No prior manifest hash/size for cached file: {path}")
    body = path.read_bytes()
    if len(body) != expected[size_key] or digest(body) != expected[hash_key]:
        raise ValueError(f"Cached file integrity mismatch: {path}")
    return body


def verified_raw_html(path: Path, expected: dict) -> bytes:
    compressed = verified_cache_bytes(path, expected, "raw_bytes", "raw_sha256")
    body = gzip.decompress(compressed)
    if (len(body) != expected.get("response_body_bytes") or
            digest(body) != expected.get("response_body_sha256")):
        raise ValueError(f"Cached response-body integrity mismatch: {path}")
    return body


def validate_document_caches(records: dict[str, dict]) -> int:
    """Offline preflight: fail before rewriting any Markdown from a corrupt cache."""
    checked = 0
    for record in records.values():
        if record.get("status") != "ok":
            continue
        if record.get("kind") in ("article", "embedded_document"):
            verified_raw_html(ANDROID / record["raw_path"], record)
            checked += 1
        elif record.get("kind") == "asset":
            verified_cache_bytes(ANDROID / record["local_path"], record)
            checked += 1
    return checked


def relative(path: Path, base: Path) -> str:
    return path.relative_to(base).as_posix()


def download(url: str, timeout: int = 60, retries: int = 3):
    last_error = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers={
                "User-Agent": USER_AGENT,
                "Accept-Encoding": "gzip",
                "Accept-Language": "en",
            })
            with urllib.request.urlopen(req, timeout=timeout) as response:
                data = response.read()
                if response.headers.get("Content-Encoding") == "gzip":
                    data = gzip.decompress(data)
                return data, {
                    "http_status": response.status,
                    "response_url": response.url,
                    "content_type": response.headers.get("Content-Type"),
                    "last_modified": response.headers.get("Last-Modified"),
                    "etag": response.headers.get("ETag"),
                    "fetched_at": now(),
                }
        except (urllib.error.URLError, TimeoutError, OSError) as error:
            last_error = error
            if isinstance(error, urllib.error.HTTPError) and error.code in (400, 401, 403, 404, 410):
                break
            if attempt + 1 < retries:
                time.sleep(1.5 * (attempt + 1))
    raise RuntimeError(f"{type(last_error).__name__}: {last_error}")


def canonical(url: str, base: str = HOST) -> str | None:
    url = urllib.parse.urljoin(base, url)
    parts = urllib.parse.urlsplit(url)
    if parts.scheme not in ("http", "https") or parts.hostname != "developer.android.com":
        return None
    path = re.sub(r"/{2,}", "/", parts.path).rstrip("/") or "/"
    if '"' in path:
        return None  # Keep malformed upstream hrefs in outlinks, not the crawl queue.
    # English is the canonical article; query-language duplicates are not fetched.
    return HOST + path


def in_scope(url: str) -> bool:
    parts = urllib.parse.urlsplit(url)
    if parts.netloc != "developer.android.com":
        return False
    path = parts.path.rstrip("/")
    return (path == API_PREFIX or path.startswith(API_PREFIX + "/") or path.startswith("/frame/") or
            path in EXACT_GUIDES or any(path == p or path.startswith(p + "/") for p in GUIDE_PREFIXES))


def path_for_page(url: str, raw=False) -> Path:
    path = urllib.parse.urlsplit(url).path.strip("/") or "index"
    if path.startswith("frame/"):
        name = re.sub(r"_[a-f0-9]{64}\.frame$", "", path.rsplit("/", 1)[-1])[:50]
        path = "embedded/" + hashlib.sha256(url.encode()).hexdigest()[:20] + "-" + name
    # URLs in the bounded branches are path-like; protect Windows path characters.
    parts = [re.sub(r'[<>:"\\|?*]', "_", urllib.parse.unquote(p)) for p in path.split("/")]
    result = Path(*parts)
    return ANDROID / ("raw" if raw else "pages") / (str(result) + (".html.gz" if raw else ".md"))


def asset_path(url: str) -> Path:
    name = Path(urllib.parse.urlsplit(url).path).name or "asset"
    name = re.sub(r'[^a-zA-Z0-9._-]', "_", name)[:100]
    return ANDROID / "assets" / (hashlib.sha256(url.encode()).hexdigest()[:16] + "-" + name)


def parse_html(data: bytes, allow_embedded_document=False):
    """Extract article plus links with a fast parser when available."""
    from bs4 import BeautifulSoup
    text = data.decode("utf-8-sig")
    try:
        import lxml.html
    except ImportError:
        soup = BeautifulSoup(text, "html.parser")
        article = soup.select_one(".devsite-article-body")
        if article is None and allow_embedded_document:
            article = soup.body
        if article is None:
            raise ValueError("No devsite-article-body found; refusing to save a navigation/error page as an article")
        heading = soup.select_one("h1")
        if heading:
            for action in heading.select("devsite-actions"):
                action.decompose()
        title = heading.get_text(" ", strip=True) if heading else soup.title.get_text(" ", strip=True)
        links = [a.get("href") for a in soup.find_all("a", href=True)]
        metas = soup.select(".devsite-article-meta")
        page_meta = "\n".join(x.get_text(" ", strip=True) for x in metas)
    else:
        tree = lxml.html.fromstring(text)
        bodies = tree.xpath('//div[contains(concat(" ",normalize-space(@class)," ")," devsite-article-body ")]')
        if not bodies and allow_embedded_document:
            bodies = tree.xpath("//body")
        if not bodies:
            raise ValueError("No devsite-article-body found; refusing to save a navigation/error page as an article")
        titles = tree.xpath("//h1") or tree.xpath("//title")
        if titles:
            for action in titles[0].xpath(".//devsite-actions"):
                action.getparent().remove(action)
        title = " ".join(titles[0].text_content().split()) if titles else "Untitled"
        links = tree.xpath("//a/@href")
        metas = tree.xpath('//*[contains(concat(" ",normalize-space(@class)," ")," devsite-article-meta ")]')
        page_meta = "\n".join(" ".join(x.text_content().split()) for x in metas)
        # Only parse the complete article with BeautifulSoup; the global API menu is several MB.
        article = BeautifulSoup(lxml.html.tostring(bodies[0], encoding="unicode"), "html.parser")
    return article, title, links, page_meta


def convert_article(article, title: str, url: str, record: dict,
                    local_pages: dict[str, Path], local_assets: dict[str, Path]):
    from bs4 import Comment
    from markdownify import MarkdownConverter

    page_path = path_for_page(url)
    code_blocks: list[str] = []
    original_links = []
    rendered_links = []
    image_urls = []
    media_urls = []
    comments = [str(x) for x in article.find_all(string=lambda x: isinstance(x, Comment))]
    interactive_scripts = []
    interactive_data = {}
    for script in article.find_all("script"):
        script_text = script.get_text()
        # The official BOM mapping iframe is an inline data-driven Vue document.
        # Preserve its entire content script and parse only literal JSON values;
        # never evaluate downloaded JavaScript.
        if "const bomVersions" in script_text and "const versionsData" in script_text:
            interactive_scripts.append(script_text)
            for name in ("bomVersions", "versionsData", "librariesData"):
                match = re.search(r"\bconst\s+" + name + r"\s*=\s*", script_text)
                if match:
                    interactive_data[name] = json.JSONDecoder().raw_decode(script_text[match.end():])[0]
    counts = {
        "headings": len(article.find_all(re.compile(r"^h[1-6]$"))),
        "tables": len(article.find_all("table")),
        "table_rows": len(article.find_all("tr")),
        "code_blocks": len(article.find_all("pre")),
        "article_text_characters": len(article.get_text()),
    }
    # Source-file attribution widgets are explicitly marked nocode by DevSite.
    # Keep them directly after the fence instead of appending a filename to code.
    relocated = 0
    for pre in article.find_all("pre"):
        cursor = pre
        for widget in pre.select(".nocode"):
            cursor.insert_after(widget.extract())
            cursor = widget
            relocated += 1
    counts["code_widget_metadata_relocated"] = relocated
    for unwanted in article.select("script, style"):
        unwanted.decompose()

    def local_link(absolute: str, is_asset=False) -> str:
        parts = urllib.parse.urlsplit(absolute)
        key = canonical(absolute) if not is_asset else urllib.parse.urldefrag(absolute)[0]
        target = (local_assets if is_asset else local_pages).get(key)
        if target is None:
            return absolute
        result = Path(os.path.relpath(target, page_path.parent)).as_posix()
        if parts.fragment:
            result += "#" + parts.fragment
        return result

    for anchor in article.find_all("a", href=True):
        absolute = urllib.parse.urljoin(url, anchor["href"])
        original_links.append(absolute)
        anchor["href"] = local_link(absolute)
        rendered_links.append((anchor.get_text(" ", strip=True), anchor["href"]))
    for img in article.find_all("img"):
        src = img.get("src") or img.get("data-src")
        if src:
            absolute = urllib.parse.urljoin(url, src)
            image_urls.append(absolute)
            img["src"] = local_link(absolute, True)
        if img.get("srcset"):
            for srcset_entry in img["srcset"].split(","):
                item = srcset_entry.strip().split()
                if item:
                    image_urls.append(urllib.parse.urljoin(url, item[0]))
    for tag in article.find_all(["video", "audio", "source", "track", "iframe", "devsite-youtube", "devsite-video"]):
        for attr in ("src", "poster"):
            if tag.get(attr):
                absolute = urllib.parse.urljoin(url, tag[attr])
                tag[attr] = local_link(absolute, tag.name != "iframe")
                (image_urls if attr == "poster" else media_urls).append(absolute)
        if tag.get("video-id"):
            video_url = "https://www.youtube.com/watch?v=" + urllib.parse.quote(tag["video-id"])
            if str(tag.get("start", "")).isdigit():
                video_url += "&t=" + str(tag["start"]) + "s"
            media_urls.append(video_url)
            rendered_links.append((tag.get("title", "Embedded video"), video_url))
        if tag.get("srcset"):
            for srcset_entry in tag["srcset"].split(","):
                item = srcset_entry.strip().split()
                if item:
                    image_urls.append(urllib.parse.urljoin(url, item[0]))

    class FullTextConverter(MarkdownConverter):
        def process_tag(self, node, parent_tags=None):
            if node.name in ("devsite-video", "devsite-youtube") and node.get("video-id"):
                target = "https://www.youtube.com/watch?v=" + urllib.parse.quote(node["video-id"])
                if str(node.get("start", "")).isdigit():
                    target += "&t=" + str(node["start"]) + "s"
                children = super().process_tag(node, parent_tags)
                return "\n\n[Embedded video](" + target + ")\n\n" + children
            if node.name == "pre":
                # Use original text, not Markdownify's recursively converted text.
                code = node.get_text().replace("\r\n", "\n")
                code_blocks.append(code)
                fence = "`" * max(3, max((len(s) + 1 for s in re.findall(r"`+", code)), default=3))
                lang = node.get("syntax", "").lower()
                if not lang:
                    classes = node.get("class", [])
                    lang = next((x[9:] for x in classes if x.startswith("language-")), "")
                if not re.fullmatch(r"[\w+-]*", lang):
                    lang = ""
                result = "\n\n" + fence + lang + "\n" + code
                if not code.endswith("\n"):
                    result += "\n"
                return result + fence + "\n\n"
            result = super().process_tag(node, parent_tags)
            if node.get("id") and node.name not in ("code", "span"):
                anchor = '<a id="' + html.escape(node["id"], quote=True) + '"></a>'
                return "\n\n" + anchor + "\n\n" + result.lstrip("\n")
            return result

        def convert_aside(self, el, text, parent_tags):
            return "\n\n" + "\n".join("> " + line if line else ">" for line in text.strip().splitlines()) + "\n\n"

        def convert_a(self, el, text, parent_tags):
            # API type references frequently wrap <a> inside <code>. Markdownify
            # normally discards those destinations; preserve them explicitly.
            return super().convert_a(el, text, set(parent_tags) - {"_noformat"})

        def convert_code(self, el, text, parent_tags):
            if el.find("a"):
                return text
            return super().convert_code(el, text, parent_tags)

        def convert_img(self, el, text, parent_tags):
            return super().convert_img(el, text, set(parent_tags) - {"_inline"})

        def convert_iframe(self, el, text, parent_tags):
            src = el.get("src", "")
            return "\n\n[Embedded frame](" + src + ")\n\n" + text if src else text

        def convert_video(self, el, text, parent_tags):
            links = []
            for attr in ("src", "poster"):
                if el.get(attr):
                    links.append(f"[{attr}]({el[attr]})")
            return "\n\n" + " ".join(links) + "\n" + text + "\n\n"

        convert_audio = convert_video

        def convert_source(self, el, text, parent_tags):
            return f"\n\n[Media source]({el.get('src', '')})\n\n" if el.get("src") else text

        def convert_track(self, el, text, parent_tags):
            return f"\n\n[Media track]({el.get('src', '')})\n\n" if el.get("src") else text

        def convert_table(self, el, text, parent_tags):
            # Markdown tables cannot contain fenced code or nested tables. For those
            # cases preserve every row/cell in a deterministic structured sequence.
            if el.find("pre") or any(t.find_parent("table") == el for t in el.find_all("table")):
                parts = ["\n\n<!-- Table represented as ordered rows/cells to preserve block content. -->\n"]
                for i, row in enumerate(el.find_all("tr", recursive=True), 1):
                    if row.find_parent("table") != el:
                        continue
                    parts.append(f"\nTable row {i}\n\n")
                    for j, cell in enumerate(row.find_all(["td", "th"], recursive=False), 1):
                        parts.append(f"Cell {j}:\n\n")
                        parts.extend(self.process_element(child, parent_tags=set()) for child in cell.children)
                        parts.append("\n\n")
                return "".join(parts)
            # DevSite API headings often span a different number of columns
            # than their data rows. GFM drops overflow cells when a generated
            # header is too narrow, so use the maximum row width for all rows.
            rows = []
            for row in el.find_all("tr"):
                if row.find_parent("table") != el:
                    continue
                cells = []
                for cell in row.find_all(["td", "th"], recursive=False):
                    contents = "".join(self.process_element(child, parent_tags={"_inline", cell.name})
                                       for child in cell.children).strip()
                    contents = re.sub(r"\n{2,}", "<br><br>", contents).replace("\n", "<br>")
                    contents = contents.replace("|", "\\|")
                    span = int(cell.get("colspan", 1)) if str(cell.get("colspan", 1)).isdigit() else 1
                    rowspan = int(cell.get("rowspan", 1)) if str(cell.get("rowspan", 1)).isdigit() else 1
                    if rowspan > 1:
                        contents += f" <!-- original rowspan={rowspan} -->"
                    cells.append(contents)
                    cells.extend([""] * (span - 1))
                if cells:
                    rows.append(cells)
            if not rows:
                return text
            width = max(map(len, rows))
            output = []
            caption = el.find("caption", recursive=False)
            if caption:
                output.append(self.process_tag(caption, parent_tags=set()).strip())
                output.append("")
            for index, cells in enumerate(rows):
                cells.extend([""] * (width - len(cells)))
                output.append("| " + " | ".join(cells) + " |")
                if index == 0:
                    output.append("| " + " | ".join(["---"] * width) + " |")
            return "\n\n" + "\n".join(output) + "\n\n"

    converter = FullTextConverter(heading_style="ATX", bullets="-", code_language="",
                                  wrap=False, strip_pre=None, escape_asterisks=False,
                                  escape_underscores=False, table_infer_header=True)
    body = converter.convert_soup(article)
    # Code conversion may be called twice while representing complex table cells.
    unique_pre = [x.get_text().replace("\r\n", "\n") for x in article.find_all("pre")]
    missing = [i for i, code in enumerate(unique_pre, 1) if code and code not in body]
    if missing:
        # Do not silently lose block contents due to container-specific Markdown
        # formatting. Append the exact block with its original ordinal.
        body += "\n\n## Verbatim code blocks retained from complex HTML containers\n\n"
        for i in missing:
            code = unique_pre[i - 1]
            fence = "`" * max(3, max((len(s) + 1 for s in re.findall(r"`+", code)), default=3))
            body += f"### Original code block {i}\n\n{fence}\n{code}"
            if not code.endswith("\n"):
                body += "\n"
            body += fence + "\n\n"
    if comments:
        body += "\n\n<!-- Original article HTML comments (retained verbatim):\n"
        body += "\n".join(comments).replace("-->", "-- >") + "\n-->\n"
    if interactive_data:
        body += "\n\n## Complete embedded interactive-document data\n\n"
        body += "The following JSON values are mechanically extracted in full from this frame's original script; no JavaScript was executed.\n\n"
        for name, value in interactive_data.items():
            body += "### " + name + "\n\n```json\n" + json.dumps(value, ensure_ascii=False, indent=2) + "\n```\n\n"
    if interactive_scripts:
        body += "\n\n## Original embedded interactive-document script\n\n"
        for script_text in interactive_scripts:
            fence = "`" * max(3, max((len(s) + 1 for s in re.findall(r"`+", script_text)), default=3))
            body += fence + "javascript\n" + script_text + "\n" + fence + "\n\n"
    missing_link_targets = {}
    for label, target in rendered_links:
        if target and target not in body:
            missing_link_targets.setdefault(target, label)
    if missing_link_targets:
        body += "\n\n## Original link targets embedded in code or non-text HTML\n\n"
        for target, label in missing_link_targets.items():
            label = (label or target).replace("[", "\\[").replace("]", "\\]")
            body += f"- [{label}]({target})\n"
    if record.get("page_metadata"):
        body += "\n\n## Original page metadata\n\n" + record["page_metadata"] + "\n"
    front = {
        "title": title,
        "source": url,
        "response_url": record.get("response_url", url),
        "fetched_at": record["fetched_at"],
        "raw_html": Path(os.path.relpath(path_for_page(url, True), page_path.parent)).as_posix(),
        "conversion": "Full article HTML to Markdown; no summarization; verbatim code retained",
    }
    header = "---\n" + "\n".join(k + ": " + json.dumps(v, ensure_ascii=False) for k, v in front.items()) + "\n---\n\n"
    if not article.find("h1"):
        header += "# " + title + "\n\n"
    markdown = header + body.strip() + "\n"
    counts["code_blocks_preserved"] = sum(1 for code in unique_pre if not code or code in markdown)
    counts["code_blocks_fallback_appendix"] = len(missing)
    counts["html_comments_retained"] = len(comments)
    targets = {target for _, target in rendered_links if target}
    counts["link_targets"] = len(targets)
    counts["link_targets_preserved"] = sum(target in markdown for target in targets)
    counts["link_targets_fallback_appendix"] = len(missing_link_targets)
    counts["interactive_scripts_retained"] = len(interactive_scripts)
    counts["interactive_json_values_retained"] = len(interactive_data)
    return markdown.encode("utf-8"), counts, sorted(set(original_links)), sorted(set(image_urls)), sorted(set(media_urls))


def fetch_page(url: str, old: dict | None, refresh: bool):
    raw_path = path_for_page(url, True)
    is_embedded = urllib.parse.urlsplit(url).path.startswith("/frame/")
    try:
        cache_error = None
        body = None
        if old and old.get("status") == "ok" and raw_path.exists() and not refresh:
            try:
                body = verified_raw_html(raw_path, old)
                record = dict(old)
                record["cache_verified_at"] = now()
            except (ValueError, OSError, EOFError) as error:
                cache_error = str(error)
                log(f"[cache refetch] {cache_error}")
        if body is None:
            body, metadata = download(url)
            compressed = gzip.compress(body, mtime=0)
            write_bytes(raw_path, compressed)
            record = {"url": url, "kind": "embedded_document" if is_embedded else "article", "status": "ok", **metadata,
                      "raw_path": relative(raw_path, ANDROID), "raw_bytes": len(compressed),
                      "raw_sha256": digest(compressed), "response_body_bytes": len(body),
                      "response_body_sha256": digest(body)}
            if cache_error:
                record["recovered_cache_mismatch"] = cache_error
        article, title, links, page_metadata = parse_html(body, is_embedded)
        record.update(title=title, page_metadata=page_metadata)
        related = sorted({c for u in links if (c := canonical(u, record.get("response_url", url))) and in_scope(c)})
        record["discovered_in_scope_urls"] = related
        md, counts, outlinks, images, media = convert_article(article, title, url, record, {}, {})
        related.extend(c for u in media if (c := canonical(u, record.get("response_url", url)))
                       and urllib.parse.urlsplit(c).path.startswith("/frame/"))
        record["discovered_in_scope_urls"] = sorted(set(related))
        target = path_for_page(url)
        write_bytes(target, md)
        record.update(local_path=relative(target, ANDROID), bytes=len(md), sha256=digest(md),
                      counts=counts, outlinks=outlinks, image_urls=images, media_urls=media)
        return record
    except Exception as error:
        result = {"url": url, "kind": "embedded_document" if is_embedded else "article", "status": "failed", "error": str(error),
                  "local_path": None, "bytes": 0, "sha256": None, "fetched_at": now()}
        if raw_path.exists():
            result["raw_path"] = relative(raw_path, ANDROID)
            result["raw_sha256"] = digest(raw_path.read_bytes())
        return result


def fetch_asset(url: str, old: dict | None, refresh: bool):
    target = asset_path(url)
    cache_error = None
    if old and old.get("status") == "ok" and target.exists() and not refresh:
        try:
            verified_cache_bytes(target, old)
            return {**old, "cache_verified_at": now()}
        except (ValueError, OSError) as error:
            cache_error = str(error)
            log(f"[cache refetch] {cache_error}")
    try:
        body, metadata = download(url)
        write_bytes(target, body)
        return {"url": url, "kind": "asset", "status": "ok", **metadata,
                "local_path": relative(target, ANDROID), "bytes": len(body), "sha256": digest(body),
                **({"recovered_cache_mismatch": cache_error} if cache_error else {})}
    except Exception as error:
        return {"url": url, "kind": "asset", "status": "failed", "error": str(error),
                "local_path": None, "bytes": 0, "sha256": None, "fetched_at": now()}


def document_manifest(records: dict[str, dict], deferred_media: list[str]):
    for record in records.values():
        if record.get("status") != "ok" and record["url"] in FAILED_CANDIDATE_PROBES:
            record["kind"] = "candidate_probe"
            record["explanation"] = "Additional candidate URL probe, not a known live or upstream-linked article"
        elif record.get("status") != "ok" and '"' in record["url"]:
            record["kind"] = "malformed_upstream_link"
            record["explanation"] = "Malformed quoted href present in original upstream HTML; not an actual document route"
    entries = sorted(records.values(), key=lambda x: (x["kind"], x["url"]))
    pages = [x for x in entries if x["kind"] == "article"]
    embedded = [x for x in entries if x["kind"] == "embedded_document"]
    assets = [x for x in entries if x["kind"] == "asset"]
    successful = [x for x in pages if x["status"] == "ok"]
    all_docs = [x for x in pages + embedded if x["status"] == "ok"]
    return {
        "schema_version": 1, "generated_at": now(), "root": relative(ANDROID, ROOT),
        "scope": {"api_prefix": HOST + API_PREFIX, "guide_prefixes": [HOST + p for p in GUIDE_PREFIXES],
                  "exact_guide_seeds": [HOST + p for p in EXACT_GUIDES],
                  "discovery": "All links in each downloaded page, bounded to the declared path prefixes; closure, no page-count cap",
                  "language": "English canonical; language/query duplicates not fetched",
                  "conversion": "Full .devsite-article-body plus title and original page metadata; global site menus omitted only from Markdown",
                  "raw": "Lossless gzip of original UTF-8 HTML response body, including global site template",
                  "embedded_documents": "Every first-party /frame/ iframe discovered in article bodies, including code snippets",
                  "asset_excluded_path_prefixes": ["/assets/", "/images/", "/partners/", "/shareables/"],
                  "asset_exclusion_reason": "Publisher robots.txt exclusions; original embedded URLs remain in Markdown and manifest",
                  "media": "Linked first-party images/video/audio and official Google image CDNs mirrored; external video services remain URLs"},
        "stats": {"pages_ok": len(successful), "pages_failed": len(pages) - len(successful),
                  "unique_response_urls": len({canonical(x.get("response_url", x["url"])) for x in successful}),
                  "assets_ok": sum(x["status"] == "ok" for x in assets),
                  "assets_failed": sum(x["status"] != "ok" for x in assets),
                  "embedded_documents_ok": sum(x["status"] == "ok" for x in embedded),
                  "embedded_documents_failed": sum(x["status"] != "ok" for x in embedded),
                  "failed_candidate_probes": sum(x["kind"] == "candidate_probe" for x in entries),
                  "malformed_upstream_links": sum(x["kind"] == "malformed_upstream_link" for x in entries),
                  "code_blocks": sum(x.get("counts", {}).get("code_blocks", 0) for x in all_docs),
                  "code_blocks_preserved": sum(x.get("counts", {}).get("code_blocks_preserved", 0) for x in all_docs),
                  "link_targets": sum(x.get("counts", {}).get("link_targets", 0) for x in all_docs),
                  "link_targets_preserved": sum(x.get("counts", {}).get("link_targets_preserved", 0) for x in all_docs),
                  "response_body_bytes": sum(x.get("response_body_bytes", 0) for x in all_docs),
                  "markdown_bytes": sum(x["bytes"] for x in all_docs)},
        "entries": entries, "external_or_unmirrored_embedded_media": sorted(set(deferred_media)),
        "failures": [x for x in entries if x["status"] != "ok"],
    }


def mirror_docs(args) -> None:
    previous = read_json(ANDROID / "manifest.json", {})
    records = {x["url"]: x for x in previous.get("entries", [])}
    if args.rebuild:
        if not records:
            raise RuntimeError("Offline rebuild requires an existing manifest and verified raw caches")
        log(f"[offline preflight] {validate_document_caches(records)} input caches verified")
    old_records = dict(records)
    scheduled = set(SEEDS)
    scheduled.update(x["url"] for x in records.values() if x.get("kind") in ("article", "embedded_document")
                     and x["url"] not in FAILED_CANDIDATE_PROBES and '"' not in x["url"])
    done = set()
    pending = [] if args.rebuild else sorted(scheduled)
    with cf.ThreadPoolExecutor(max_workers=args.workers) as executor:
        futures = {}
        while pending or futures:
            while pending and len(futures) < args.workers:
                url = pending.pop(0)
                futures[executor.submit(fetch_page, url, old_records.get(url), args.refresh)] = url
            completed, _ = cf.wait(futures, return_when=cf.FIRST_COMPLETED)
            for future in completed:
                url = futures.pop(future)
                record = future.result()
                records[url] = record
                done.add(url)
                for found in record.get("discovered_in_scope_urls", []):
                    if found not in scheduled:
                        scheduled.add(found)
                        pending.append(found)
                if len(done) % 15 == 0 or record["status"] != "ok":
                    log(f"[android docs] {len(done)}/{len(scheduled)} processed; {record['status']} {url}")
                    write_json(ANDROID / "manifest.json", document_manifest(records, []))
    asset_urls = set()
    deferred = set()
    for record in records.values():
        if record.get("kind") not in ("article", "embedded_document") or record.get("status") != "ok":
            continue
        for url in record.get("image_urls", []) + record.get("media_urls", []):
            url = urllib.parse.urldefrag(url)[0]
            p = urllib.parse.urlsplit(url)
            if p.netloc == "developer.android.com" and p.path.startswith("/frame/"):
                continue
            if (p.netloc in ("developer.android.com", "www.gstatic.com", "firebasestorage.googleapis.com")
                and not any(p.path.startswith(x) for x in ("/assets/", "/images/", "/partners/", "/shareables/"))):
                asset_urls.add(url)
            else:
                deferred.add(url)
    if not args.no_assets and not args.rebuild:
        with cf.ThreadPoolExecutor(max_workers=args.workers) as executor:
            futures = {executor.submit(fetch_asset, u, old_records.get(u), args.refresh): u for u in sorted(asset_urls)}
            for i, future in enumerate(cf.as_completed(futures), 1):
                record = future.result()
                records[record["url"]] = record
                if i % 25 == 0 or record["status"] != "ok":
                    log(f"[android assets] {i}/{len(asset_urls)} processed; {record['status']}")
    elif args.no_assets:
        deferred.update(asset_urls)
    # Relink only successfully mirrored targets; keep failed/external links online.
    local_pages = {x["url"]: ANDROID / x["local_path"] for x in records.values()
                   if x.get("kind") in ("article", "embedded_document") and x.get("status") == "ok"}
    local_assets = {x["url"]: ANDROID / x["local_path"] for x in records.values()
                    if x.get("kind") == "asset" and x.get("status") == "ok"}
    pages = [x for x in records.values() if x.get("kind") in ("article", "embedded_document") and x.get("status") == "ok"]
    for i, record in enumerate(pages, 1):
        body = verified_raw_html(ANDROID / record["raw_path"], record)
        article, title, _, _ = parse_html(body, record["kind"] == "embedded_document")
        md, counts, _, _, _ = convert_article(article, title, record["url"], record, local_pages, local_assets)
        write_bytes(ANDROID / record["local_path"], md)
        record.update(bytes=len(md), sha256=digest(md), counts=counts)
        if i % 100 == 0:
            log(f"[android relink] {i}/{len(pages)}")
    manifest = document_manifest(records, list(deferred))
    write_json(ANDROID / "manifest.json", manifest)
    write_json(ANDROID / "url-map.json", {x["url"]: x["local_path"] for x in pages})
    write_docs_readme(manifest)
    log("[android complete] " + json.dumps(manifest["stats"]))


def write_docs_readme(manifest: dict) -> None:
    stats = manifest["stats"]
    lines = ["# Android Developers / Compose Material 3 — full-text offline mirror", "",
             f"Generated: {manifest['generated_at']}", "",
             "This directory contains mechanically converted **complete article text**, not summaries or rewritten explanations. "
             "All source HTML is retained losslessly as `raw/**/*.html.gz`. Each Markdown file records its original URL, "
             "retrieval time and raw file. Source code blocks are kept verbatim, including comments. "
             "API overloads, parameter tables, deprecation notes, examples, release histories and all language tabs in the "
             "article HTML are retained. Only the global website navigation/chrome and executable script/style tags are "
             "omitted from the readable Markdown; they remain in raw HTML.", "",
             "## Coverage and limitations", "",
             f"- Successfully mirrored article URLs: {stats['pages_ok']} ({stats['unique_response_urls']} distinct final response URLs).",
             f"- Failed article URLs: {stats['pages_failed']}; failed assets: {stats['assets_failed']} (listed below and in manifest).",
             f"- Embedded first-party HTML documents: {stats['embedded_documents_ok']} successful, {stats['embedded_documents_failed']} failed.",
             f"- Local images/video/audio assets: {stats['assets_ok']}.",
             f"- Original fenced code blocks: {stats['code_blocks']}; verified preserved: {stats['code_blocks_preserved']}.",
             f"- Unique-per-document hyperlink targets: {stats['link_targets']}; verified preserved: {stats['link_targets_preserved']}.",
             f"- Separate diagnostic records: {stats['failed_candidate_probes']} non-live candidate probes and {stats['malformed_upstream_links']} malformed upstream hrefs; these are not counted as missing article pages.",
             "- English canonical pages are used; translated query variants are not separate copies.",
             "- The crawler follows every link from downloaded pages within the declared branches until no new in-scope URL remains; "
             "there is no page-count or text-length cap. This is complete for that discovered bounded graph, not a claim to mirror all Android documentation.",
             "- First-party `/frame/` HTML is fetched recursively, including source-code samples placed inside iframes. "
             "The parent article links to the complete local embedded document. A dynamic frame's original scripts/data remain in its raw HTML.",
             "- First-party and official Google image-CDN image/video/audio responses are local. External video-service URLs and "
             "resources outside the declared asset scope remain listed in `external_or_unmirrored_embedded_media` in manifest.json. "
             "No video transcription is invented.",
             "- Publisher robots.txt exclusions (including `/images/`) are respected for automatic asset retrieval. "
             "Those component illustrations remain original online links and are explicitly listed as unmirrored, not counted as downloaded images.",
             "- Current live API pages can include APIs newer than this project's dependencies. Use the separate versioned "
             "[official source artifacts](../source/README.md) to check signatures against the chosen release.", "",
             "## Bounded branches", ""]
    lines.extend("- " + x for x in [HOST + API_PREFIX] + [HOST + p for p in GUIDE_PREFIXES] + [HOST + p for p in EXACT_GUIDES])
    lines.extend(["", "## Read/search", "", "- [URL-to-local-path map](url-map.json)",
                  "- [Manifest, hashes, code-preservation counts and failures](manifest.json)",
                  "- [Whole-corpus original prose-fragment audit](fidelity-audit.json)",
                  "- Search `pages/` for documentation and `../source/` for unmodified Kotlin/KDoc/samples.", "",
                  "## Reproduce", "", "From the repository root:", "", "```powershell",
                  "python scripts/docs/material3_android_sync.py --part docs",
                  "python scripts/docs/material3_android_sync.py --part docs --refresh",
                  "python scripts/docs/material3_android_sync.py --part docs --rebuild",
                  "python scripts/docs/material3_android_sync.py --verify", "```", "",
                  "Install beautifulsoup4==4.14.3 and markdownify==1.2.2 in a virtual environment (lxml recommended). "
                  "Without --refresh, verified existing raw downloads are reused and the readable/index artifacts are rebuilt. "
                  "Cached raw HTML, media and source archives are reused only if both size and SHA-256 match the prior manifest. "
                  "An untracked or mismatched cache is downloaded again; --rebuild fails its offline preflight instead of trusting or rehashing changed cache bytes. "
                  "--refresh fetches every discovered article and asset anew. --rebuild regenerates local Markdown without network access. "
                  "No upstream code is executed. Source-file link widgets explicitly marked `nocode` by DevSite are moved after their "
                  "fenced snippet so filenames are not incorrectly included as executable code.", "",
                  "## Failed fetches", ""])
    failures = manifest["failures"]
    lines.extend([f"- [{x['kind']}] {x['url']} — {x.get('error', x['status'])}" for x in failures] or ["None."])
    lines.extend(["", "## Article index", ""])
    for item in manifest["entries"]:
        if item["kind"] in ("article", "embedded_document") and item["status"] == "ok":
            label = item.get("title", item["url"]).replace("[", "\\[").replace("]", "\\]")
            lines.append(f"- [{label}]({item['local_path']}) — {item['url']}")
    write_bytes(ANDROID / "README.md", ("\n".join(lines) + "\n").encode("utf-8"))


def stored_fetch(url: str, target: Path, entries: list, kind: str, refresh: bool, extra=None):
    try:
        body = None
        cache_error = None
        if target.exists() and not refresh:
            expected = SOURCE_CACHE_INDEX.get(relative(target, SOURCE))
            try:
                body = verified_cache_bytes(target, expected)
                metadata = {k: expected[k] for k in ("fetched_at", "response_url", "http_status", "content_type", "last_modified", "etag") if k in expected}
                metadata.update(cache_reused=True, cache_verified_at=now())
            except (ValueError, OSError) as error:
                cache_error = str(error)
                log(f"[cache refetch] {cache_error}")
        if body is None:
            body, metadata = download(url)
            write_bytes(target, body)
            if cache_error:
                metadata["recovered_cache_mismatch"] = cache_error
        entries.append({"url": url, "local_path": relative(target, SOURCE), "status": "ok",
                        "kind": kind, "bytes": len(body), "sha256": digest(body), **metadata, **(extra or {})})
        return body
    except Exception as error:
        entries.append({"url": url, "local_path": None, "status": "failed", "kind": kind,
                        "bytes": 0, "sha256": None, "fetched_at": now(), "error": str(error), **(extra or {})})
        log(f"[source failed] {url}: {error}")
        return None


def safe_member_target(root: Path, member: str) -> Path:
    parts = PurePosixPath(member)
    if parts.is_absolute() or ".." in parts.parts or "\\" in member or ":" in member:
        raise ValueError(f"Unsafe archive member: {member}")
    target = root.joinpath(*parts.parts)
    if not target.resolve().is_relative_to(root.resolve()):
        raise ValueError(f"Archive member escapes target root: {member}")
    # Windows tools commonly retain the legacy 260-character path limit even
    # when Python can use extended paths. Keep original member names in the
    # manifest and complete archives, and give only overlong local paths a
    # deterministic alias without altering the extracted bytes.
    if len(str(target.resolve())) >= 260:
        key = hashlib.sha256(str(target.relative_to(SOURCE)).encode("utf-8")).hexdigest()[:20]
        target = SOURCE / "_long-paths" / key / target.name
    return target


def extract_zip(data: bytes, root: Path, url: str, entries: list, extra: dict):
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        for member in archive.infolist():
            if member.is_dir():
                continue
            target = safe_member_target(root, member.filename)
            body = archive.read(member)
            write_bytes(target, body)
            entries.append({"url": url, "archive_member": member.filename,
                            "local_path": relative(target, SOURCE), "kind": "source_file", "status": "ok",
                            "bytes": len(body), "sha256": digest(body), "fetched_at": now(), **extra})


def version_key(version: str):
    numbers = re.match(r"(\d+)\.(\d+)\.(\d+)(.*)", version)
    if not numbers:
        return (0, 0, 0, 0, 0)
    a, b, c, suffix = numbers.groups()
    phase = 4 if not suffix else 3 if suffix.startswith("-rc") else 2 if suffix.startswith("-beta") else 1
    tail = re.search(r"(\d+)$", suffix)
    return (int(a), int(b), int(c), phase, int(tail.group(1)) if tail else 0)


def mirror_sources(args) -> None:
    global SOURCE_CACHE_INDEX
    previous = read_json(SOURCE / "manifest.json", {})
    SOURCE_CACHE_INDEX = {x["local_path"]: x for x in previous.get("entries", [])
                          if x.get("status") == "ok" and x.get("local_path")}
    entries = []
    catalog_path = ROOT / "gradle/libs.versions.toml"
    catalog = tomllib.loads(catalog_path.read_text(encoding="utf-8"))
    bom_version = catalog["versions"]["composeBom"]
    adaptive_declared = catalog["versions"]["composeAdaptive"]
    write_bytes(SOURCE / "project-libs.versions.toml", catalog_path.read_bytes())
    entries.append({"url": "file:gradle/libs.versions.toml", "kind": "project_version_evidence", "status": "ok",
                    "local_path": "project-libs.versions.toml", "fetched_at": now(),
                    "bytes": catalog_path.stat().st_size, "sha256": digest(catalog_path.read_bytes())})
    bom_url = f"{MAVEN}/androidx/compose/compose-bom/{bom_version}/compose-bom-{bom_version}.pom"
    bom = stored_fetch(bom_url, SOURCE / "maven" / "compose-bom" / bom_version / f"compose-bom-{bom_version}.pom",
                       entries, "bom_pom", args.refresh)
    constraints = {}
    if bom:
        ns = {"m": "http://maven.apache.org/POM/4.0.0"}
        xml = ET.fromstring(bom)
        for dep in xml.findall(".//m:dependency", ns):
            group = dep.findtext("m:groupId", namespaces=ns)
            if "material3" in group:
                constraints[group + ":" + dep.findtext("m:artifactId", namespaces=ns)] = dep.findtext("m:version", namespaces=ns)
    versions = {"project_bom": bom_version, "project_adaptive_declared": adaptive_declared,
                "bom_constraints": constraints, "maven_selected": {}, "generated_at": now(),
                "resolution_note": "BOM constraints are not a resolved Gradle graph. A regular platform may select a newer "
                "BOM adaptive version over the explicit catalog version. Both catalog-declared and BOM versions are mirrored."}
    jobs = []
    for group in ("androidx.compose.material3", "androidx.compose.material3.adaptive"):
        group_path = group.replace(".", "/")
        index_url = f"{MAVEN}/{group_path}/group-index.xml"
        raw_index = stored_fetch(index_url, SOURCE / "maven" / group / "group-index.xml", entries, "maven_group_index", args.refresh)
        if not raw_index:
            continue
        for artifact in ET.fromstring(raw_index):
            # Common and Android artifacts preserve both expect/common and actual/platform KDoc.
            # Desktop and compiler stub variants repeat those APIs and are not Android targets.
            if any(x in artifact.tag for x in ("-desktop", "-jvmstubs", "-linux", "-samples")):
                continue
            if artifact.tag in ("material3-adaptive", "material3-adaptive-android", "material3-common", "material3-common-android"):
                continue  # Historical renamed artifacts; current module graph is mirrored below.
            available = artifact.attrib["versions"].split(",")
            available.sort(key=version_key)
            stable = [v for v in available if re.fullmatch(r"\d+\.\d+\.\d+", v)]
            selected = {available[-1]: ["latest_published"]}
            if stable:
                selected.setdefault(stable[-1], []).append("latest_stable")
            coordinate = group + ":" + artifact.tag
            if coordinate in constraints and constraints[coordinate] in available:
                selected.setdefault(constraints[coordinate], []).append("project_bom_constraint")
            if group.endswith(".adaptive") and adaptive_declared in available:
                selected.setdefault(adaptive_declared, []).append("project_catalog_declared")
            versions["maven_selected"][coordinate] = selected
            for version, reasons in selected.items():
                jobs.append((group, artifact.tag, version, reasons))

    def artifact_job(job):
        group, artifact, version, reasons = job
        local_entries = []
        rel = Path("maven") / group / artifact / version
        base = f"{MAVEN}/{group.replace('.', '/')}/{artifact}/{version}/{artifact}-{version}"
        extra = {"coordinate": f"{group}:{artifact}:{version}", "selection_reasons": reasons}
        stored_fetch(base + ".pom", SOURCE / rel / f"{artifact}-{version}.pom", local_entries, "maven_pom", args.refresh, extra)
        jar_url = base + "-sources.jar"
        jar = stored_fetch(jar_url, SOURCE / rel / f"{artifact}-{version}-sources.jar", local_entries, "sources_jar", args.refresh, extra)
        if jar:
            extract_zip(jar, SOURCE / "extracted" / group / artifact / version, jar_url, local_entries, extra)
        return local_entries

    with cf.ThreadPoolExecutor(max_workers=min(args.workers, 8)) as executor:
        for i, result in enumerate(executor.map(artifact_job, jobs), 1):
            entries.extend(result)
            log(f"[maven sources] {i}/{len(jobs)} artifacts")
    commit_data = stored_fetch(GIT + "/+/androidx-main?format=JSON", SOURCE / "androidx-main-commit.json.txt",
                               entries, "git_commit_metadata", args.refresh)
    if commit_data:
        commit_obj = json.loads(commit_data.decode("utf-8").split("\n", 1)[1])
        commit = commit_obj["commit"]
        versions["androidx_main_commit"] = commit
        versions["androidx_main_commit_time"] = commit_obj["committer"]["time"]
        tar_url = f"{GIT}/+archive/{commit}/compose/material3.tar.gz"
        data = stored_fetch(tar_url, SOURCE / "archives" / f"androidx-material3-{commit}.tar.gz",
                            entries, "git_subtree_archive", args.refresh, {"commit": commit, "subtree": "compose/material3"})
        if data:
            tree_root = SOURCE / "androidx-main" / "compose" / "material3"
            with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as archive:
                for member in archive.getmembers():
                    if not member.isfile():
                        continue
                    target = safe_member_target(tree_root, member.name)
                    body = archive.extractfile(member).read()
                    write_bytes(target, body)
                    entries.append({"url": f"{GIT}/+/{commit}/compose/material3/{member.name}",
                                    "archive_url": tar_url, "archive_member": member.name,
                                    "local_path": relative(target, SOURCE), "kind": "git_source_file", "status": "ok",
                                    "bytes": len(body), "sha256": digest(body), "fetched_at": now(), "commit": commit})
            # Repository-level license is outside the subtree but governs its code.
            root_tree = stored_fetch(f"{GIT}/+/{commit}/?format=JSON", SOURCE / "androidx-root-tree.json.txt",
                                     entries, "git_root_tree_metadata", args.refresh)
            names = set()
            if root_tree:
                names = {e["name"] for e in json.loads(root_tree.decode().split("\n", 1)[1])["entries"]}
            for filename in (n for n in ("LICENSE", "LICENSE.txt", "NOTICE", "NOTICE.txt") if n in names):
                url = f"{GIT}/+/{commit}/{filename}?format=TEXT"
                encoded = stored_fetch(url, SOURCE / "licenses" / (filename + ".base64"), entries, "upstream_license_base64", args.refresh)
                if encoded:
                    body = base64.b64decode(encoded)
                    target = SOURCE / "licenses" / filename
                    write_bytes(target, body)
                    entries.append({"url": url, "local_path": relative(target, SOURCE), "kind": "upstream_license",
                                    "status": "ok", "bytes": len(body), "sha256": digest(body), "fetched_at": now()})
    write_json(SOURCE / "versions.json", versions)
    manifest = {"schema_version": 1, "generated_at": now(), "root": relative(SOURCE, ROOT),
                "scope": "Official Google Maven Material3/adaptive common and Android sources at project-declared, BOM, "
                         "latest stable and latest published versions; entire pinned AndroidX compose/material3 source subtree",
                "stats": {"entries_ok": sum(x["status"] == "ok" for x in entries),
                          "entries_failed": sum(x["status"] != "ok" for x in entries),
                          "sources_jars": sum(x["kind"] == "sources_jar" and x["status"] == "ok" for x in entries),
                          "extracted_source_files": sum(x["kind"] == "source_file" for x in entries),
                          "androidx_subtree_files": sum(x["kind"] == "git_source_file" for x in entries),
                          "bytes": sum(x["bytes"] for x in entries)},
                "entries": entries, "failures": [x for x in entries if x["status"] != "ok"]}
    write_json(SOURCE / "manifest.json", manifest)
    write_json(SOURCE / "archive-path-map.json", [
        {"archive_url": e.get("archive_url", e["url"]), "archive_member": e["archive_member"],
         "local_path": e["local_path"]}
        for e in entries if e.get("archive_member")
    ])
    write_source_readme(manifest, versions)
    log("[sources complete] " + json.dumps(manifest["stats"]))


def write_source_readme(manifest: dict, versions: dict) -> None:
    lines = ["# Material 3 / Adaptive — official versioned sources and KDoc", "",
             f"Retrieved: {manifest['generated_at']}", "",
             "All archive and extracted file bytes are retained unchanged. The Kotlin/Java files are directly AI-readable "
             "and include full KDoc, annotations, implementation and code comments; nothing is summarized or shortened.", "",
             "## Version evidence", "",
             f"- Project Compose BOM: `{versions['project_bom']}`; original POM retained under `maven/compose-bom/`.",
             f"- Catalog-declared adaptive version: `{versions['project_adaptive_declared']}`; original catalog snapshot: [project-libs.versions.toml](project-libs.versions.toml).",
             f"- BOM Material3 constraint: `{versions['bom_constraints'].get('androidx.compose.material3:material3', 'unknown')}`.",
             f"- BOM Adaptive constraint: `{versions['bom_constraints'].get('androidx.compose.material3.adaptive:adaptive', 'unknown')}`.",
             "- **The catalog declaration is not proof of Gradle resolution.** A regular platform can select the higher BOM constraint. "
             "Both declared and BOM versions are downloaded; this mirror does not change dependencies or claim a build-resolution result.",
             f"- AndroidX source snapshot: `{versions.get('androidx_main_commit', 'unavailable')}` "
             f"({versions.get('androidx_main_commit_time', '')}). This is an explicitly separate development snapshot, not the source of every published JAR.",
             "- Exact coordinates, selection reasons and version evidence: [versions.json](versions.json).", "",
             "## Contents", "",
             "- `maven/`: original Google Maven POMs, source JARs and full group-index XML.",
             "- `extracted/`: every source JAR member, retaining source layout and version separation.",
             "- `archives/`: complete official `compose/material3` Gitiles archive at the recorded commit.",
             "- `androidx-main/compose/material3/`: entire archive, including Material3, Adaptive, navigation suite, "
             "window-size-class, ripple, samples, integration tests, API signature text, build files and resources.",
             "- `licenses/`: original repository license/notice when available.",
             "- `_long-paths/`: deterministic local aliases only for paths exceeding Windows' 260-character limit. "
             "Original archive names and all unmodified bytes are retained; [archive-path-map.json](archive-path-map.json) maps every member to its local file.",
             "- [manifest.json](manifest.json): URL, path, bytes, SHA-256, fetch status/time for all downloads and extracted members.", "",
             "## Coverage", ""]
    lines.extend(f"- {k}: {v}" for k, v in manifest["stats"].items())
    lines.extend(["", "Historical renamed artifacts, desktop/stub variants and every historical release are outside this "
                  "Android-specific bounded snapshot. All files of each selected source archive are kept. Source code is not executed.", "",
                  "## Selected artifacts", "", "| Coordinate | Versions and reasons |", "| --- | --- |"])
    for coordinate, selected in sorted(versions["maven_selected"].items()):
        description = "; ".join(f"{v} ({', '.join(reasons)})" for v, reasons in sorted(selected.items(), key=lambda x: version_key(x[0])))
        lines.append(f"| `{coordinate}` | {description} |")
    lines.extend(["", "## Reproduce", "", "```powershell",
                  "python scripts/docs/material3_android_sync.py --part sources",
                  "python scripts/docs/material3_android_sync.py --part sources --refresh",
                  "python scripts/docs/material3_android_sync_tests.py",
                  "python scripts/docs/material3_android_sync.py --verify", "```", "", "## Fetch failures", ""])
    lines.extend([f"- {x['url']} — {x.get('error', x['status'])}" for x in manifest["failures"]] or ["None."])
    write_bytes(SOURCE / "README.md", ("\n".join(lines) + "\n").encode("utf-8"))


def verify() -> int:
    errors = []
    checked = 0
    for root in (ANDROID, SOURCE):
        manifest = read_json(root / "manifest.json", {})
        for record in manifest.get("entries", []):
            if record.get("status") != "ok":
                continue
            path = root / record["local_path"]
            if not path.exists():
                errors.append(f"Missing: {path}")
                continue
            body = path.read_bytes()
            if len(body) != record["bytes"] or digest(body) != record["sha256"]:
                errors.append(f"Hash/size mismatch: {path}")
            checked += 1
            if record.get("raw_path"):
                raw = (root / record["raw_path"]).read_bytes()
                if digest(raw) != record["raw_sha256"]:
                    errors.append(f"Raw hash mismatch: {record['raw_path']}")
                if digest(gzip.decompress(raw)) != record["response_body_sha256"]:
                    errors.append(f"Response-body hash mismatch: {record['raw_path']}")
                counts = record.get("counts", {})
                if counts.get("code_blocks") != counts.get("code_blocks_preserved"):
                    errors.append(f"Code preservation mismatch: {path}")
                if counts.get("link_targets") != counts.get("link_targets_preserved"):
                    errors.append(f"Link preservation mismatch: {path}")
    report = {"verified_at": now(), "entries_checked": checked, "errors": errors, "status": "ok" if not errors else "failed"}
    if ANDROID.exists():
        write_json(ANDROID / "verification.json", report)
    log(json.dumps(report, ensure_ascii=False))
    return 1 if errors else 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--part", choices=("all", "docs", "sources"), default="all")
    parser.add_argument("--workers", type=int, default=8)
    parser.add_argument("--refresh", action="store_true", help="Re-fetch existing successful downloads from upstream")
    parser.add_argument("--resume", action="store_true", help="Reuse only cache bytes matching the prior manifest (the default)")
    parser.add_argument("--rebuild", action="store_true", help="Rebuild cached documentation offline; use with --part docs")
    parser.add_argument("--no-assets", action="store_true", help="Explicitly defer images; recorded as unmirrored media")
    parser.add_argument("--verify", action="store_true", help="Verify byte sizes, SHA-256 and code preservation without network")
    args = parser.parse_args()
    if args.refresh and args.resume:
        parser.error("--refresh and --resume are mutually exclusive")
    if args.rebuild and args.part != "docs":
        parser.error("--rebuild is offline and must be used with --part docs")
    if args.verify:
        return verify()
    if args.part in ("all", "sources"):
        mirror_sources(args)
    if args.part in ("all", "docs"):
        mirror_docs(args)
    return verify()


if __name__ == "__main__":
    raise SystemExit(main())
