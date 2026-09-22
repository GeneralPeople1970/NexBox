#!/usr/bin/env python3
"""Mirror the public Material 3 design site's complete published content.

The site is an Angular SPA. Its public route manifest identifies versioned
Carbon JSON documents, legacy article JSON and separate design-token data.
This program fetches those original payloads, not an empty HTML shell or a
search-engine excerpt. No document is summarized, translated, or truncated.

Install scripts/docs/requirements.txt in an isolated Python environment.
"""
from __future__ import annotations

import argparse
import ast
import concurrent.futures
import datetime as dt
import gzip
import hashlib
import html
import json
import os
from pathlib import Path
import re
import threading
import time
from urllib.error import HTTPError
from urllib.parse import quote, unquote, urljoin, urlsplit
from urllib.request import Request, urlopen
import xml.etree.ElementTree as ET

from bs4 import BeautifulSoup
from markdownify import markdownify

ORIGIN = "https://m3.material.io"
WORKSPACE = Path(__file__).resolve().parents[2]
USER_AGENT = "NexBox-Offline-Documentation/1.0 (public documentation archive)"


def timestamp():
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def write_text(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8", newline="\n")


def write_json(path, value):
    write_text(path, json.dumps(value, ensure_ascii=False, indent=2) + "\n")


def safe_slug(value):
    return "/".join(re.sub(r'[^\w.\-]', "-", x).strip("-.") or "index"
                    for x in value.strip("/").split("/"))


def markdown_path(slug):
    return Path("content") / ((safe_slug(slug) if slug else "index") + ".md")


def fenced(value, language="json"):
    runs = [len(x) for x in re.findall(r"`+", value)]
    fence = "`" * max(3, max(runs, default=0) + 1)
    return f"\n\n{fence}{language}\n{value}\n{fence}\n\n"


def recursive_items(value, path=""):
    if isinstance(value, dict):
        for key, child in value.items():
            yield from recursive_items(child, f"{path}.{key}" if path else key)
    elif isinstance(value, list):
        for index, child in enumerate(value):
            yield from recursive_items(child, f"{path}[{index}]")
    else:
        yield path, value


class Mirror:
    def __init__(self, args):
        self.args = args
        self.root = args.output.resolve()
        self.root.mkdir(parents=True, exist_ok=True)
        self.lock = threading.Lock()
        self.records = {}
        manifest_path = self.root / "manifest.json"
        if manifest_path.exists():
            prior = json.loads(manifest_path.read_text(encoding="utf-8"))
            self.records = {x["local_path"]: x for x in prior.get("files", [])}
        self.errors = []
        self.documents = []
        self.resources = {}
        self.assets = {}
        self.external_media = []
        self.started = timestamp()

    def log(self, message):
        print(message, flush=True)

    def record(self, path, url, data, **extra):
        relative = path.relative_to(self.root).as_posix()
        record = {"url": url, "local_path": relative, "sha256": sha256(data),
                  "bytes": len(data), "status": "ok", "fetched_at": timestamp(), **extra}
        with self.lock:
            self.records[relative] = record
        return record

    def save_manifest(self):
        write_json(self.root / "manifest.json", {
            "schema_version": 1, "generated_at": timestamp(), "origin": ORIGIN,
            "files": sorted(self.records.values(), key=lambda x: x["local_path"]),
            "failures": self.errors})

    def download(self, url, relative, kind="raw", refresh=False):
        path = self.root / relative
        key = path.relative_to(self.root).as_posix()
        old = self.records.get(key)
        if path.exists() and old and old.get("url") == url and not refresh:
            data = path.read_bytes()
            if sha256(data) == old.get("sha256"):
                return gzip.decompress(data) if key.endswith(".gz") else data
        last_error = None
        for attempt in range(3):
            try:
                request_url = quote(url, safe=":/?&=;%+#@!(),~*'")
                request = Request(request_url, headers={"User-Agent": USER_AGENT, "Accept-Encoding": "identity"})
                with urlopen(request, timeout=self.args.timeout) as response:
                    data = response.read()
                    content_type = response.headers.get("Content-Type", "")
                    final_url = response.geturl()
                    status_code = response.status
                if not data:
                    raise ValueError("Empty response")
                stored = gzip.compress(data, mtime=0) if key.endswith(".gz") else data
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(stored)
                self.record(path, url, stored, kind=kind, content_type=content_type,
                            http_status=status_code, final_url=final_url,
                            payload_sha256=sha256(data), payload_bytes=len(data),
                            compression="gzip" if key.endswith(".gz") else None)
                return data
            except Exception as exc:
                last_error = f"{type(exc).__name__}: {exc}"
                if isinstance(exc, HTTPError) and exc.code in (400, 401, 403, 404, 410):
                    break
                time.sleep(min(attempt + 1, 3))
        with self.lock:
            self.errors.append({"url": url, "local_path": key,
                                "status": "failed", "error": last_error,
                                "attempted_at": timestamp()})
        self.log(f"FAILED {url}: {last_error}")
        return None

    def generated(self, relative, content, source_url, **extra):
        path = self.root / relative
        write_text(path, content)
        self.record(path, source_url, path.read_bytes(), kind="generated", **extra)

    def bootstrap(self):
        robots = self.download(ORIGIN + "/robots.txt", "raw/robots.txt", refresh=self.args.refresh)
        home = self.download(ORIGIN + "/", "raw/home.html.gz", refresh=self.args.refresh)
        sitemap = self.download(ORIGIN + "/sitemap.xml", "raw/sitemap.xml", refresh=self.args.refresh)
        if not home or not sitemap:
            raise RuntimeError("Cannot bootstrap official homepage and sitemap")
        self.sitemap = ET.fromstring(sitemap)
        ns = {"s": "http://www.sitemaps.org/schemas/sitemap/0.9"}
        self.sitemap_urls = [x.text for x in self.sitemap.findall("s:url/s:loc", ns)]
        scripts = re.findall(r'<script[^>]*src="([^"]+)"', home.decode("utf-8"))
        main_url = next(urljoin(ORIGIN, x) for x in scripts if "/main." in x)
        main_bytes = self.download(main_url, "raw/" + main_url.rsplit("/", 1)[1])
        if not main_bytes:
            raise RuntimeError("Cannot read the public Angular route manifest")
        main = main_bytes.decode("utf-8")
        self.carbon_version = re.search(r'carbonVersion:"([^"]+)"', main).group(1)
        self.bundle_url = main_url
        route_config = None
        for match in re.finditer(r"JSON\.parse\('((?:\\.|[^'\\])*)'\)", main):
            literal = match.group(1)
            if "exportedCarbonFileId" in literal and '"slug"' in literal:
                value = json.loads(ast.literal_eval("'" + literal + "'"))
                if isinstance(value, dict) and "v" in value:
                    route_config = value
                    break
        if route_config is None:
            raise RuntimeError("Public route configuration changed; refusing to guess page identifiers")
        self.route_config = route_config
        self.generated("raw/routes.json", json.dumps(route_config, ensure_ascii=False, indent=2) + "\n",
                       main_url, description="Exact parsed route object from the public JavaScript bundle")
        self.log(f"Design site: Carbon {self.carbon_version}; {len(self.sitemap_urls)} sitemap URLs")

    def get_documents(self):
        jobs = []
        for route in self.route_config.get("v", []):
            if route.get("exportedCarbonFileId"):
                jobs.append((route, route["slug"], "carbon"))
            elif route["slug"] == "get-started":
                jobs.append((route, "get-started", "guide"))
        for route in self.route_config.get("Z", []):
            if route.get("exportedCarbonFileId"):
                jobs.append((route, route["slug"], "carbon"))
            elif route.get("document_id"):
                jobs.append((route, "blog/" + route["slug"], "legacy"))

        def task(job):
            route, slug, kind = job
            if kind == "carbon":
                source = f"{ORIGIN}/_dsm/content/m3/{self.carbon_version}/{route['exportedCarbonFileId']}"
            elif kind == "legacy":
                source = f"{ORIGIN}/page-data/Posts/{route['document_id']}.json"
            else:
                source = ORIGIN + "/guide-page-content"
            raw_path = Path("raw/pages") / ((safe_slug(slug) if slug else "index") + ".json")
            data = self.download(source, raw_path, refresh=self.args.refresh and kind != "carbon")
            if data:
                try:
                    document = json.loads(data)
                except (ValueError, UnicodeError) as exc:
                    with self.lock:
                        self.errors.append({"url": source, "status": "invalid_json", "error": str(exc)})
                    return
                return {"route": route, "slug": slug, "kind": kind, "source_url": source,
                        "url": ORIGIN + "/" + slug, "raw_path": raw_path.as_posix(),
                        "content_path": markdown_path(slug).as_posix(), "data": document}
        with concurrent.futures.ThreadPoolExecutor(max_workers=self.args.workers) as executor:
            for index, result in enumerate(executor.map(task, jobs), 1):
                if result:
                    self.documents.append(result)
                if index % 20 == 0:
                    self.log(f"Design documents: {index}/{len(jobs)}")
                    self.save_manifest()
        self.documents.sort(key=lambda x: x["slug"])
        self.log(f"Design documents available: {len(self.documents)}/{len(jobs)}")

    def get_resources(self):
        jobs = {}
        for doc in self.documents:
            for section in doc["data"].get("sections", []):
                for block in section.get("contentBlocks", []):
                    for chunk in block.get("contentChunks", []):
                        module = chunk.get("libraryModuleType")
                        resource = chunk.get("resourceName")
                        if not module or not resource:
                            continue
                        if module == "STATUS_TABLE":
                            name = resource.replace("/", "_")
                        else:
                            identifier = resource.split("components/")[-1] if module == "TOKEN_TABLE" else resource.split("/")[1]
                            name = f"{module}.{identifier}"
                        jobs[name] = f"{ORIGIN}/_dsm/data/dsdb-m3/{self.carbon_version}/{name}.json"

        def task(item):
            name, url = item
            raw_path = f"raw/resources/{name}.json"
            data = self.download(url, raw_path)
            return name, url, raw_path, json.loads(data) if data else None
        with concurrent.futures.ThreadPoolExecutor(max_workers=self.args.workers) as executor:
            for name, url, path, data in executor.map(task, jobs.items()):
                if data is not None:
                    self.resources[name] = {"url": url, "raw_path": path,
                                            "content_path": f"content/tokens/{name}.md", "data": data}
        self.log(f"Design-token datasets available: {len(self.resources)}/{len(jobs)}")

    def discover_media(self):
        urls = set()
        embedded_urls = set()
        media_hostnames = {"firebasestorage.googleapis.com", "lh3.googleusercontent.com",
                           "storage.googleapis.com", "m3.material.io"}
        media_keys = {"imageUrl", "imageUrlFife", "headerImageUrl", "headerVideoUrl", "videoUrl",
                      "hero_image", "hero_video", "poster", "image", "video", "src", "url"}
        for item in self.sitemap.iter():
            if item.tag.endswith("}loc") or item.tag.endswith("}content_loc"):
                if item.text and urlsplit(item.text).hostname in media_hostnames - {"m3.material.io"}:
                    urls.add(item.text)
        for doc in self.documents:
            for key, value in recursive_items(doc["data"]):
                if not isinstance(value, str):
                    continue
                end_key = key.rsplit(".", 1)[-1]
                if value.startswith(("http://", "https://")) and end_key in media_keys:
                    if urlsplit(value).hostname in media_hostnames:
                        urls.add(value)
                if "<" in value:
                    soup = BeautifulSoup(value, "html.parser")
                    for frame in soup.find_all("iframe"):
                        if frame.get("src"):
                            embedded_urls.add(urljoin(ORIGIN, frame["src"]))
                    for el in soup.find_all(["img", "video", "source"]):
                        if el.get("src"):
                            candidate = urljoin(ORIGIN, el["src"])
                            if urlsplit(candidate).hostname in media_hostnames:
                                urls.add(candidate)
        for url in sorted(urls):
            url = html.unescape(url)
            parsed = urlsplit(url)
            filename = unquote(parsed.path).rsplit("/", 1)[-1]
            extension = Path(filename).suffix.lower()
            if extension not in {".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg", ".avif", ".mp4", ".webm", ".mov", ".m4v"}:
                extension = ".img"
            video = extension in {".mp4", ".webm", ".mov", ".m4v"}
            relative = f"assets/{sha256(url.encode())[:24]}{extension}"
            self.assets[url] = {"url": url, "local_path": relative, "video": video}
        self.external_media.extend({"url": url, "kind": "external_embed",
                                    "reason": "External interactive/video embed retained as a link; not recursively downloaded"}
                                   for url in sorted(embedded_urls))
        self.log(f"Design media discovered: {len(self.assets)} ({sum(x['video'] for x in self.assets.values())} videos)")

    def get_media(self):
        if self.args.skip_media:
            self.external_media.extend({**asset, "reason": "--skip-media"} for asset in self.assets.values())
            return
        jobs = []
        for asset in self.assets.values():
            if asset["video"] and not self.args.include_videos:
                self.external_media.append({**asset, "reason": "Video retained as original URL; use --include-videos to download"})
            else:
                jobs.append(asset)

        def task(asset):
            data = self.download(asset["url"], asset["local_path"], kind="video" if asset["video"] else "image")
            return bool(data)
        success = 0
        with concurrent.futures.ThreadPoolExecutor(max_workers=self.args.media_workers) as executor:
            for index, ok in enumerate(executor.map(task, jobs), 1):
                success += ok
                if index % 100 == 0:
                    self.log(f"Design media: {index}/{len(jobs)} ({success} successful)")
                    self.save_manifest()
        self.log(f"Design media downloaded: {success}/{len(jobs)}")

    def relative_link(self, target, current):
        return quote(os.path.relpath(self.root / target, (self.root / current).parent).replace(os.sep, "/"), safe="/._-#")

    def resolve_link(self, url, current):
        if not url or url.startswith(("mailto:", "tel:", "data:", "#")):
            return url
        absolute = urljoin(ORIGIN, html.unescape(url))
        if absolute in self.assets:
            asset = self.assets[absolute]
            if (self.root / asset["local_path"]).is_file():
                return self.relative_link(asset["local_path"], current)
        parsed = urlsplit(absolute)
        if parsed.hostname in {"m3.material.io", "material.io"}:
            slug = parsed.path.strip("/")
            lookup = self.route_lookup.get(slug)
            if lookup:
                return self.relative_link(lookup, current) + ("#" + parsed.fragment if parsed.fragment else "")
        return absolute

    def html_markdown(self, value, current):
        if not value:
            return ""
        soup = BeautifulSoup(str(value), "html.parser")
        preserved = {}
        for element in soup.find_all(True):
            for attribute in ("href", "src", "poster"):
                if element.get(attribute):
                    element[attribute] = self.resolve_link(element[attribute], current)
            # Preserve source anchors because cross-page links can target them.
            if element.get("id"):
                anchor = soup.new_tag("a", id=element["id"])
                element.insert_before(anchor)
        for frame in soup.find_all("iframe"):
            if frame.get("src"):
                replacement = soup.new_tag("a", href=frame["src"])
                replacement.string = frame.get("title") or "Embedded content (original source)"
                frame.replace_with(replacement)
        # Markdown pipe tables cannot faithfully express merged cells. Keep
        # those tables as complete HTML rather than silently shifting columns.
        for table in list(soup.find_all("table")):
            if table.parent is None:
                continue
            if table.find(attrs={"rowspan": True}) or table.find(attrs={"colspan": True}) or table.find("table"):
                placeholder = "NEXBOXPRESERVEDHTML" + str(len(preserved)) + "END"
                preserved[placeholder] = str(table)
                table.replace_with(placeholder)
        for anchor in list(soup.find_all("a", id=True)):
            if not anchor.get_text() and not anchor.get("href"):
                placeholder = "NEXBOXPRESERVEDHTML" + str(len(preserved)) + "END"
                preserved[placeholder] = str(anchor)
                anchor.replace_with(placeholder)
        result = markdownify(str(soup), heading_style="ATX", bullets="-", wrap=False,
                             escape_underscores=False, escape_asterisks=False,
                             keep_inline_images_in=["td", "th"])
        for placeholder, original in preserved.items():
            result = result.replace(placeholder, "\n\n" + original + "\n\n")
        return result.strip()

    def media_markdown(self, url, alt, current, video=False):
        if not url:
            return ""
        linked = self.resolve_link(url, current)
        label = (alt or ("Video" if video else "Image")).replace("[", "\\[").replace("]", "\\]")
        if video:
            return f"[Video — {label}](<{linked}>)"
        return f"![{label}](<{linked}>)"

    def resource_markdown(self, chunk, current):
        module, resource = chunk.get("libraryModuleType"), chunk.get("resourceName")
        if module == "STATUS_TABLE":
            name = resource.replace("/", "_")
        elif module == "TOKEN_TABLE":
            name = f"{module}.{resource.split('components/')[-1]}"
        elif module and resource:
            name = f"{module}.{resource.split('/')[1]}"
        else:
            name = None
        if name in self.resources:
            value = self.resources[name]
            link = self.relative_link(value["content_path"], current)
            result = f"[{module}: complete published dataset](<{link}>)\n\nResource: `{resource}`"
            if chunk.get("moduleConfigurationOverrides") is not None:
                result += "\n\nPage-specific module configuration:" + fenced(json.dumps(chunk["moduleConfigurationOverrides"], ensure_ascii=False, indent=2))
            return result
        return "Published resource configuration (all fields retained):" + fenced(json.dumps(chunk, ensure_ascii=False, indent=2))

    def carbon_markdown(self, doc):
        data, current = doc["data"], doc["content_path"]
        out = []
        if data.get("description"):
            out.append(self.html_markdown(data["description"], current))
        for field in ("headerImageUrl", "headerVideoUrl"):
            if data.get(field):
                out.append(self.media_markdown(data[field], data.get("headerTitle", ""), current, "Video" in field))
        for section in data.get("sections", []):
            for field in ("pageSectionId", "pageSectionCanonId"):
                if section.get(field):
                    out.append('<a id="' + html.escape(str(section[field]), quote=True) + '"></a>')
            name = section.get("name", "")
            if name:
                out.append("## " + name)
            if section.get("isVisible") is False:
                out.append("> Source section has isVisible=false; its content is retained here.")
            for block in section.get("contentBlocks", []):
                for field in ("pageContentBlockId", "pageContentBlockCanonId"):
                    if block.get(field):
                        out.append('<a id="' + html.escape(str(block[field]), quote=True) + '"></a>')
                if block.get("title"):
                    out.append("### " + self.html_markdown(block["title"], current))
                if block.get("isHidden"):
                    out.append("> Source block has isHidden=true; its content is retained here.")
                for chunk in block.get("contentChunks", []):
                    for field in ("pageContentChunkId", "pageContentChunkCanonId"):
                        if chunk.get(field):
                            out.append('<a id="' + html.escape(str(chunk[field]), quote=True) + '"></a>')
                    if chunk.get("htmlValue"):
                        out.append(self.html_markdown(chunk["htmlValue"], current))
                    for field in ("imageUrl", "imageUrlFife", "videoUrl"):
                        value = chunk.get(field)
                        if value:
                            out.append(self.media_markdown(value, chunk.get("altText", ""), current, field == "videoUrl"))
                    if chunk.get("snippetCode") is not None:
                        out.append(fenced(chunk["snippetCode"], chunk.get("snippetLanguage") or ""))
                    if chunk.get("contentChunkType") == "RESOURCE":
                        out.append(self.resource_markdown(chunk, current))
                    for field in ("codeUrl", "prototypeUrl", "linkUrl"):
                        if chunk.get(field):
                            out.append(f"[{field}](<{self.resolve_link(chunk[field], current)}>)")
                    if chunk.get("captionModifier"):
                        out.append("**" + str(chunk.get("captionModifierCustomName") or chunk["captionModifier"]) + "**")
                    if chunk.get("footer"):
                        out.append(self.html_markdown(chunk["footer"], current))
                    known_chunk_fields = {
                        "pageContentChunkId", "pageContentChunkCanonId", "htmlValue", "footer", "imageUrl", "imageUrlFife",
                        "imageHeight", "imageWidth", "altText", "videoUrl", "videoHeight", "videoWidth", "codeUrl",
                        "prototypeUrl", "resourceName", "libraryModuleType", "moduleConfigurationOverrides", "contentChunkType",
                        "crbHeight", "linkUrl", "openLinkUrlInNewWindow", "showBorderAroundMedia", "useSolidBackgroundOnMedia",
                        "isControl", "captionModifier", "captionModifierCustomName", "flex", "autoplayVideo", "snippetCode",
                        "snippetLanguage", "snippetLineNumbers", "updatedTimestamp"}
                    additional_chunk_fields = {k: v for k, v in chunk.items()
                                               if k not in known_chunk_fields and v is not None}
                    if additional_chunk_fields:
                        out.append("Additional upstream content fields:" + fenced(json.dumps(additional_chunk_fields, ensure_ascii=False, indent=2)))
        # Keep other upstream fields readable without silently discarding new schema fields.
        known = {"pageId", "pageCanonId", "title", "slug", "headerTitle", "description", "headerAlignment",
                 "isDescriptionVisible", "updatedTimestamp", "headerImageUrl", "headerVideoUrl", "sections"}
        additional = {k: v for k, v in data.items() if k not in known}
        if additional:
            out.append("## Additional upstream fields" + fenced(json.dumps(additional, ensure_ascii=False, indent=2)))
        return "\n\n".join(out)

    def generic_markdown(self, value, current, level=2, context=""):
        """Lossless readable traversal for legacy article/guide schemas.

        All keys and scalar values are included, including associated captions,
        code arrays and metadata. This is a conversion, not an editorial digest.
        """
        if isinstance(value, dict):
            out = []
            for key, child in value.items():
                out.append(("#" * min(level, 6)) + " " + key)
                child_context = context if "code_snippet" in context else key
                out.append(self.generic_markdown(child, current, level + 1, child_context))
            return "\n\n".join(out)
        if isinstance(value, list):
            if not value:
                return "`[]`"
            return "\n\n".join(f"<!-- array item {i} -->\n" + self.generic_markdown(x, current, level, context)
                                for i, x in enumerate(value))
        if value is None:
            return "`null`"
        if isinstance(value, bool):
            return "`" + str(value).lower() + "`"
        if isinstance(value, str):
            # Preserve already fenced source Markdown and every explicit code
            # snippet before testing for HTML. XML/HTML samples are code, too.
            if re.search(r"(?m)^\s{0,3}(?:`{3,}|~{3,})", value):
                return value
            if "code_snippet" in context or context in {"snippetCode", "sourceCode"}:
                return fenced(value, "")
            if value.startswith(("https://", "http://")):
                asset = self.assets.get(value)
                if asset:
                    return self.media_markdown(value, "", current, asset["video"])
                return f"<{self.resolve_link(value, current)}>"
            if re.search(r"</?[a-zA-Z][^>]*>", value):
                return self.html_markdown(value, current)
            if "\n" in value and any(x in value for x in ("{", "function ", "class ", "import ")):
                return fenced(value, "")
            return value
        return str(value)

    def render(self):
        self.route_lookup = {}
        for doc in self.documents:
            route = doc["route"]
            self.route_lookup[doc["slug"]] = doc["content_path"]
            if doc["kind"] == "carbon" and route in self.route_config.get("Z", []):
                # The upstream site still contains pre-redirect /blog/ links.
                self.route_lookup["blog/" + doc["slug"]] = doc["content_path"]
            for alternate in route.get("alternateSlugs", []):
                self.route_lookup[alternate] = doc["content_path"]
            for tab in route.get("tabs", []):
                label = re.sub(r"[^a-z0-9]+", "-", tab["label"].lower()).strip("-")
                self.route_lookup[doc["slug"] + "/" + label] = doc["content_path"]
                for alt in tab.get("alternateSlugs", []):
                    self.route_lookup[doc["slug"] + "/" + alt] = doc["content_path"]
        for doc in self.documents:
            data = doc["data"]
            title = data.get("headerTitle") or data.get("title") or doc["slug"] or "Material Design"
            if not isinstance(title, str):
                title = str(title)
            title = BeautifulSoup(title, "html.parser").get_text()
            current = doc["content_path"]
            raw_link = self.relative_link(doc["raw_path"], current)
            prefix = (f"# {title}\n\n"
                      f"> Source: {doc['url']}\n> Published payload: {doc['source_url']}\n"
                      f"> Site snapshot: `{self.carbon_version}`\n"
                      f"> Original response: [complete JSON](<{raw_link}>)\n"
                      "> Full-content format conversion; no summarization or translation. All tabs/hidden source blocks are retained.\n\n")
            body = self.carbon_markdown(doc) if doc["kind"] == "carbon" else self.generic_markdown(data, current)
            self.generated(current, prefix + body + "\n", doc["url"], title=title,
                           raw_path=doc["raw_path"], source_payload=doc["source_url"],
                           document_kind=doc["kind"], site_version=self.carbon_version)
            doc["title"] = title
        for name, resource in self.resources.items():
            raw_link = self.relative_link(resource["raw_path"], resource["content_path"])
            # Complete, indented JSON is the most faithful machine-readable representation
            # of token aliases, per-context values and structured prototype parameters.
            content = (f"# Material 3 {name}\n\n> Source: {resource['url']}\n"
                       f"> Raw: [original JSON](<{raw_link}>)\n\n"
                       "The following is the entire published design-token dataset, including aliases,\n"
                       "context tags, resolutions, names and version metadata. No fields are removed.\n" +
                       fenced(json.dumps(resource["data"], ensure_ascii=False, indent=2)))
            self.generated(resource["content_path"], content, resource["url"], title=name,
                           raw_path=resource["raw_path"], document_kind="token_dataset")
        self.coverage_report()

    def coverage_report(self):
        sitemap_coverage = []
        for url in self.sitemap_urls:
            slug = urlsplit(url).path.strip("/")
            local = self.route_lookup.get(slug)
            sitemap_coverage.append({"url": url, "local_path": local,
                                     "status": "covered" if local else "unmapped"})
        coverage = {"site_version": self.carbon_version, "sitemap_urls": len(self.sitemap_urls),
                    "covered_urls": sum(x["status"] == "covered" for x in sitemap_coverage),
                    "documents": len(self.documents), "token_datasets": len(self.resources),
                    "media_discovered": len(self.assets),
                    "media_downloaded": sum((self.root / x["local_path"]).exists() for x in self.assets.values()),
                    "external_media": self.external_media, "routes": sitemap_coverage}
        write_json(self.root / "coverage.json", coverage)
        write_json(self.root / "assets.json", list(self.assets.values()))
        write_json(self.root / "SOURCES.json", {
            "origin": ORIGIN, "started_at": self.started, "completed_at": timestamp(),
            "site_version": self.carbon_version, "route_manifest_bundle": self.bundle_url,
            "discovery": [ORIGIN + "/robots.txt", ORIGIN + "/sitemap.xml", self.bundle_url],
            "documents": [{k: v for k, v in doc.items() if k != "data"} for doc in self.documents],
            "token_resources": [{"name": k, **{p: q for p, q in v.items() if p != "data"}} for k, v in self.resources.items()],
            "failures": self.errors})
        lines = ["# Material 3 设计规范 · 官方全文镜像", "",
                 f"抓取时间：{timestamp()}；上游发布快照：`{self.carbon_version}`。", "",
                 f"官网 sitemap {len(self.sitemap_urls)} 个 URL；覆盖 {coverage['covered_urls']} 个。"
                 f"多个标签页合在同一官方 JSON，因此转换为 {len(self.documents)} 篇完整文档，"
                 f"另有 {len(self.resources)} 份完整设计 token 数据。", "",
                 "## 阅读说明", "",
                 "- `content/`：完整原文 Markdown；保留各标签页、隐藏源块、代码、表格、图片说明与链接，不做摘要或翻译。",
                 "- `content/tokens/`：完整公开 token JSON 的 Markdown 包装，保留所有数值、别名与上下文关系。",
                 "- `raw/`：网站原始 JSON、sitemap、robots、发现路由所用的 JS 和首页 HTML（gzip 无损压缩）。",
                 "- `assets/`：下载成功的图片/视频；外部链接和未下载资源仍保留在原文与 `assets.json`。",
                 "- `manifest.json`：逐文件 URL、时间、大小、SHA-256；`coverage.json`：逐路由覆盖及外链媒体；`SOURCES.json`：版本与失败详情。", "",
                 "这是文档内容镜像，不是离线可运行的 Angular 网站。外部 Figma、YouTube、CodePen 等交互内容不递归抓取。",
                 "历史博客采用保留全部字段的 Markdown 展开；页面引用的代码/交互链接原样保留。", "",
                 f"媒体 {coverage['media_downloaded']}/{len(self.assets)} 项已本地化；"
                 f"此次失败请求 {len(self.errors)} 项。具体原因不隐藏，见记录文件。", "",
                 "## 更新", "",
                 "在项目根目录、安装 `scripts/docs/requirements.txt` 的 Python 环境执行：", "",
                 "```powershell", "python scripts/docs/material3_design_sync.py --refresh --include-videos", "```", "",
                 "不带 `--refresh` 可复用已校验缓存；`--skip-media` 仅生成原文；`--include-videos` 连同视频下载。", "",
                 "## 全文索引", ""]
        for doc in self.documents:
            lines.append(f"- [{doc['title'].replace('[', '(').replace(']', ')')}](<{doc['content_path']}>) — `{doc['slug'] or '/'}`")
        lines += ["", "## 完整 token 数据", ""]
        for name, resource in sorted(self.resources.items()):
            lines.append(f"- [{name}](<{resource['content_path']}>)")
        write_text(self.root / "README.md", "\n".join(lines) + "\n")
        self.log(json.dumps({k: v for k, v in coverage.items() if k not in {"routes", "external_media"}}, ensure_ascii=False))

    def run(self):
        try:
            self.bootstrap()
            self.get_documents()
            self.get_resources()
            self.discover_media()
            # Make the text archive immediately useful while media downloads continue.
            self.render()
            self.save_manifest()
            self.get_media()
            self.render()
        finally:
            self.save_manifest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=WORKSPACE / "docs/reference/material3/design")
    parser.add_argument("--refresh", action="store_true", help="Refresh mutable bootstrap/article responses")
    parser.add_argument("--include-videos", action="store_true", help="Also retain original video files locally")
    parser.add_argument("--skip-media", action="store_true", help="Keep all media URLs but do not download media")
    parser.add_argument("--workers", type=int, default=6)
    parser.add_argument("--media-workers", type=int, default=10)
    parser.add_argument("--timeout", type=int, default=40)
    args = parser.parse_args()
    Mirror(args).run()


if __name__ == "__main__":
    main()
