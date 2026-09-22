"""Offline regression tests for lossless Material 3 document conversion.

Install scripts/docs/requirements.txt, then run from the repository root:

    python -B -m unittest discover -s scripts/docs/tests -p test_material3_design.py -v

All fixtures and generated files live in per-test temporary directories. No
upstream downloads or existing documentation snapshots are needed or changed.
"""

from __future__ import annotations

import argparse
import importlib.util
import json
from pathlib import Path
import re
import tempfile
import unittest
from unittest import mock
import xml.etree.ElementTree as ET


SCRIPT_PATH = Path(__file__).resolve().parents[1] / "material3_design_sync.py"
SPEC = importlib.util.spec_from_file_location("nexbox_material3_design_under_test", SCRIPT_PATH)
assert SPEC is not None and SPEC.loader is not None
SYNC = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(SYNC)


class Material3DesignRegressionTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="nexbox-material3-tests-")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name).resolve()
        args = argparse.Namespace(
            output=self.root,
            refresh=False,
            include_videos=False,
            skip_media=True,
            workers=1,
            media_workers=1,
            timeout=1,
        )
        self.mirror = SYNC.Mirror(args)
        self.assertEqual(self.root, self.mirror.root)
        self.mirror.log = mock.Mock()
        self.mirror.route_lookup = {}
        self.mirror.route_config = {"v": [], "Z": []}
        self.mirror.carbon_version = "offline-regression-fixture"
        self.mirror.bundle_url = SYNC.ORIGIN + "/main.offline-fixture.js"
        self.mirror.sitemap_urls = []
        self.mirror.sitemap = ET.fromstring(
            '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" />'
        )
        # Guard both the synchronizer entry point and lower-level network APIs.
        # assert_not_called also catches attempts swallowed by retry handlers.
        self.network_guards = []
        for patcher in (
            mock.patch.object(self.mirror, "download"),
            mock.patch.object(SYNC, "urlopen"),
            mock.patch("urllib.request.urlopen"),
            mock.patch("socket.create_connection"),
            mock.patch("socket.getaddrinfo"),
            mock.patch("socket.socket.connect"),
        ):
            guarded = patcher.start()
            guarded.side_effect = AssertionError("These regression tests must never access the network")
            self.addCleanup(patcher.stop)
            self.addCleanup(guarded.assert_not_called)
            self.network_guards.append(guarded)

    def write_fixture(self, relative, content):
        path = self.root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        if isinstance(content, bytes):
            path.write_bytes(content)
        else:
            path.write_text(content, encoding="utf-8", newline="\n")
        return path

    def make_document(self, slug, *, kind="carbon", route=None, data=None):
        if route is None:
            route = {"slug": slug, "exportedCarbonFileId": "offline-" + slug.replace("/", "-")}
        if data is None:
            data = {"title": slug or "Home", "sections": []}
        raw_path = "raw/pages/" + (slug or "index") + ".json"
        self.write_fixture(raw_path, json.dumps(data, ensure_ascii=False))
        return {
            "route": route,
            "slug": slug,
            "kind": kind,
            "source_url": SYNC.ORIGIN + "/offline-fixtures/" + (slug or "index") + ".json",
            "url": SYNC.ORIGIN + "/" + slug,
            "raw_path": raw_path,
            "content_path": SYNC.markdown_path(slug).as_posix(),
            "data": data,
        }

    def json_fences(self, markdown):
        pattern = r"(?ms)^(`{3,}|~{3,})json[ \t]*\n(.*?)^\1[ \t]*(?:\n|$)"
        return [json.loads(match[1]) for match in re.findall(pattern, markdown)]

    def test_already_fenced_xml_is_preserved_byte_for_byte(self):
        xml = (
            '<style name="Theme.MyApp" parent="Theme.MaterialComponents.DayNight">\n'
            '    <!-- Keep XML markup, comments, &amp; entities, and 中文 -->\n'
            '    <item name="colorPrimary">@color/slate_500</item>\n'
            '</style>'
        )
        for fence in ("```", "~~~~", "````"):
            with self.subTest(fence=fence):
                original = fence + "xml\n" + xml + "\n" + fence + "\n"
                actual = self.mirror.generic_markdown(original, "content/blog/tutorial.md")
                self.assertEqual(original, actual)

    def test_nested_unfenced_code_snippet_is_never_parsed_as_html(self):
        first = (
            '<Button android:text="Send" />\n'
            '<!-- Preserve this exact example, not a rendered HTML element. -->'
        )
        second = '<a href="/components/buttons">This is source code</a>\n'
        source = {"body_content": [{"code_snippet": [first, {"value": second}]}]}
        actual = self.mirror.generic_markdown(source, "content/blog/tutorial.md")
        self.assertIn(first, actual)
        self.assertIn(second, actual)
        self.assertLess(actual.index(first), actual.index(second))
        self.assertGreaterEqual(actual.count("```"), 4)
        self.assertNotIn("https://m3.material.io/components/buttons", actual)

    def test_explicit_source_code_keys_preserve_angle_brackets(self):
        original = '<item name="foreground">?attr/colorOnPrimary</item>'
        for key in ("snippetCode", "sourceCode"):
            with self.subTest(key=key):
                actual = self.mirror.generic_markdown({key: original}, "content/blog/code.md")
                self.assertIn("```\n" + original + "\n```", actual)

    def test_normal_prose_html_still_becomes_readable_markdown(self):
        original = '<p>Read <strong>every</strong> field and preserve <code>Color</code>.</p>'
        actual = self.mirror.generic_markdown(original, "content/blog/article.md")
        self.assertIn("Read **every** field", actual)
        self.assertIn("`Color`", actual)
        self.assertNotIn("<p>", actual)

    def test_rowspan_table_retains_column_relationships(self):
        original = (
            '<table><thead><tr><th>Category</th><th>Configuration</th>'
            '<th>M3</th><th>M3 Expressive</th></tr></thead><tbody>'
            '<tr><td rowspan="2">Text alignment</td><td>Leading edge</td>'
            '<td>Available</td><td>Available</td></tr>'
            '<tr><td>Centered</td><td>--</td><td>Available</td></tr>'
            '</tbody></table>'
        )
        actual = self.mirror.html_markdown(original, "content/components/app-bars.md")
        table = SYNC.BeautifulSoup(actual, "html.parser").find("table")
        self.assertIsNotNone(table, "Merged-cell tables must not become shifted pipe-table rows")
        rows = table.tbody.find_all("tr", recursive=False)
        self.assertEqual("2", rows[0].find("td")["rowspan"])
        self.assertEqual(
            ["Centered", "--", "Available"],
            [cell.get_text() for cell in rows[1].find_all(["td", "th"], recursive=False)],
        )
        self.assertNotIn("| Centered | -- | Available |", actual)

    def test_colspan_and_nested_table_structure_is_retained(self):
        original = (
            '<table><tr><th colspan="2">Merged heading</th></tr>'
            '<tr><td>Outer label</td><td><table><tr>'
            '<td>Nested label</td><td>Nested value</td>'
            '</tr></table></td></tr></table>'
        )
        actual = self.mirror.html_markdown(original, "content/components/table.md")
        soup = SYNC.BeautifulSoup(actual, "html.parser")
        self.assertEqual(2, len(soup.find_all("table")))
        self.assertEqual("2", soup.find("th")["colspan"])
        self.assertEqual("Merged heading", soup.find("th").get_text())
        self.assertIn("Nested value", soup.find_all("table")[1].get_text())
        self.assertNotIn("NEXBOXPRESERVEDHTML", actual)

    def test_preserved_table_still_localizes_document_and_image_links(self):
        image_url = "https://storage.googleapis.com/offline-fixture/example.svg"
        self.write_fixture("assets/example.svg", b"<svg />")
        self.write_fixture("content/components/buttons.md", "# Buttons\n")
        self.mirror.assets[image_url] = {
            "url": image_url, "local_path": "assets/example.svg", "video": False,
        }
        self.mirror.route_lookup["components/buttons"] = "content/components/buttons.md"
        original = (
            '<table><tr><td colspan="2"><a href="/components/buttons">Buttons</a>'
            '<img src="' + image_url + '" alt="Button anatomy"></td></tr></table>'
        )
        actual = self.mirror.html_markdown(original, "content/components/app-bars.md")
        table = SYNC.BeautifulSoup(actual, "html.parser").find("table")
        self.assertIsNotNone(table)
        self.assertEqual("buttons.md", table.find("a")["href"])
        self.assertEqual("../../assets/example.svg", table.find("img")["src"])
        self.assertEqual("Button anatomy", table.find("img")["alt"])

    def test_iframe_becomes_a_traceable_link_without_losing_surrounding_text(self):
        url = "https://www.youtube-nocookie.com/embed/offline-example?list=one&start=5"
        original = (
            '<p>Before the video.</p><iframe title="Original tutorial" src="'
            + url.replace("&", "&amp;")
            + '"></iframe><p>After the video.</p>'
        )
        actual = self.mirror.html_markdown(original, "content/blog/tutorial.md")
        self.assertIn("[Original tutorial](" + url + ")", actual)
        self.assertIn("Before the video.", actual)
        self.assertIn("After the video.", actual)
        self.assertNotIn("<iframe", actual)

    def test_iframe_discovery_records_external_urls_without_downloading_them(self):
        video = "https://www.youtube.com/embed/offline-example"
        tool = SYNC.ORIGIN + "/inline-tools/color/"
        self.mirror.documents = [
            {"data": {"content": '<iframe src="' + video + '"></iframe>'}},
            {"data": {"content": '<iframe src="' + video + '"></iframe><iframe src="/inline-tools/color/"></iframe>'}},
        ]
        self.mirror.discover_media()
        external = [item for item in self.mirror.external_media if item["kind"] == "external_embed"]
        self.assertEqual({video, tool}, {item["url"] for item in external})
        self.assertEqual(2, len(external), "Repeated embeds should not inflate the inventory")
        self.assertTrue(all(item.get("reason") for item in external))
        self.assertNotIn(video, self.mirror.assets)
        self.assertNotIn(tool, self.mirror.assets)

    def test_resource_link_includes_complete_page_specific_configuration(self):
        overrides = {
            "tokenSets": ["App bar - Common", "App bar - Size - Small"],
            "contextTags": ["Static", "3P", "Android"],
            "tokenSetOrder": ["App bar - Common", "[Deprecated] App bar"],
            "hideSearchField": False,
            "hideVersionName": True,
            "futureField": {"zero": 0, "null": None, "fence": "```"},
        }
        self.mirror.resources["TOKEN_TABLE.component-test"] = {
            "content_path": "content/tokens/TOKEN_TABLE.component-test.md",
        }
        chunk = {
            "contentChunkType": "RESOURCE",
            "libraryModuleType": "TOKEN_TABLE",
            "resourceName": "designSystems/system-test/components/component-test",
            "moduleConfigurationOverrides": overrides,
        }
        actual = self.mirror.resource_markdown(chunk, "content/components/app-bars.md")
        self.assertIn("../tokens/TOKEN_TABLE.component-test.md", actual)
        self.assertEqual([overrides], self.json_fences(actual))

    def test_empty_overrides_and_missing_dataset_are_not_silently_discarded(self):
        name = "TOKEN_TABLE.component-test"
        self.mirror.resources[name] = {"content_path": "content/tokens/" + name + ".md"}
        chunk = {
            "contentChunkType": "RESOURCE",
            "libraryModuleType": "TOKEN_TABLE",
            "resourceName": "designSystems/system-test/components/component-test",
            "moduleConfigurationOverrides": {},
            "futureField": "Retain this if the dataset is unavailable",
        }
        actual = self.mirror.resource_markdown(chunk, "content/components/app-bars.md")
        self.assertEqual([{}], self.json_fences(actual))
        self.mirror.resources.clear()
        fallback = self.mirror.resource_markdown(chunk, "content/components/app-bars.md")
        self.assertEqual([chunk], self.json_fences(fallback))

    def test_carbon_sections_blocks_and_chunks_emit_source_id_anchors(self):
        ids = {
            "pageSectionId": "section-versioned",
            "pageSectionCanonId": "section-canonical",
            "pageContentBlockId": 'block-versioned-"<&',
            "pageContentBlockCanonId": "48bf653e-46f9-48f5-87e0-eaf8ea3fe716",
            "pageContentChunkId": "chunk-versioned",
            "pageContentChunkCanonId": "chunk-canonical",
        }
        doc = self.make_document("styles/motion/easing-and-duration", data={
            "sections": [{
                "pageSectionId": ids["pageSectionId"],
                "pageSectionCanonId": ids["pageSectionCanonId"],
                "name": "Tokens",
                "isVisible": False,
                "contentBlocks": [{
                    "pageContentBlockId": ids["pageContentBlockId"],
                    "pageContentBlockCanonId": ids["pageContentBlockCanonId"],
                    "isHidden": True,
                    "contentChunks": [{
                        "pageContentChunkId": ids["pageContentChunkId"],
                        "pageContentChunkCanonId": ids["pageContentChunkCanonId"],
                        "contentChunkType": "TEXT",
                        "htmlValue": '<h3 id="authored-heading">Original hidden content</h3>',
                    }],
                }],
            }],
        })
        actual = self.mirror.carbon_markdown(doc)
        anchors = SYNC.BeautifulSoup(actual, "html.parser").find_all("a", id=True)
        anchor_ids = [anchor["id"] for anchor in anchors]
        for value in ids.values():
            with self.subTest(anchor=value):
                self.assertEqual(1, anchor_ids.count(value))
        self.assertIn("authored-heading", anchor_ids)
        self.assertIn("Original hidden content", actual)
        self.assertIn("isVisible=false", actual)
        self.assertIn("isHidden=true", actual)
        self.mirror.route_lookup[doc["slug"]] = doc["content_path"]
        link = self.mirror.resolve_link(
            SYNC.ORIGIN + "/" + doc["slug"] + "#" + ids["pageContentBlockCanonId"],
            "content/foundations/xr/design.md",
        )
        self.assertEqual(
            "../../styles/motion/easing-and-duration.md#" + ids["pageContentBlockCanonId"], link,
        )

    def test_existing_html_heading_ids_survive_markdown_conversion(self):
        actual = self.mirror.html_markdown(
            '<h2 id="original-section">Original title</h2><p>Body text.</p>',
            "content/blog/article.md",
        )
        anchor = SYNC.BeautifulSoup(actual, "html.parser").find("a", id="original-section")
        self.assertIsNotNone(anchor)
        self.assertIn("## Original title", actual)
        self.assertIn("Body text.", actual)
        self.assertNotIn("NEXBOXPRESERVEDHTML", actual)

    def test_coverage_requires_explicit_route_aliases_not_blog_prefix_matches(self):
        blog = self.make_document("blog")
        guide = self.make_document("get-started", kind="guide", route={"slug": "get-started"})
        article_route = {"slug": "known-post", "exportedCarbonFileId": "known-carbon-post"}
        article = self.make_document("known-post", route=article_route)
        buttons_route = {
            "slug": "components/buttons",
            "exportedCarbonFileId": "buttons-carbon-page",
            "alternateSlugs": ["components/common-buttons"],
            "tabs": [{"label": "Guidelines", "alternateSlugs": ["usage"]}],
        }
        buttons = self.make_document("components/buttons", route=buttons_route)
        self.mirror.documents = [blog, guide, article, buttons]
        self.mirror.route_config = {
            "v": [blog["route"], guide["route"], buttons_route],
            "Z": [article_route],
        }
        covered = {
            "blog": "content/blog.md",
            "get-started": "content/get-started.md",
            "known-post": "content/known-post.md",
            "blog/known-post": "content/known-post.md",
            "components/buttons": "content/components/buttons.md",
            "components/common-buttons": "content/components/buttons.md",
            "components/buttons/guidelines": "content/components/buttons.md",
            "components/buttons/usage": "content/components/buttons.md",
        }
        unmapped = [
            "blog/get-started",
            "blog/search.html",
            "blog/known-post/not-a-real-tab",
            "blog/article-without-payload",
            "components/buttons/arbitrary-subpage",
        ]
        self.mirror.sitemap_urls = [SYNC.ORIGIN + "/" + slug for slug in [*covered, *unmapped]]
        self.mirror.render()
        report = json.loads((self.root / "coverage.json").read_text(encoding="utf-8"))
        by_url = {row["url"]: row for row in report["routes"]}
        self.assertEqual(len(covered), report["covered_urls"])
        self.assertEqual(len(covered) + len(unmapped), report["sitemap_urls"])
        for slug, expected_path in covered.items():
            with self.subTest(covered=slug):
                row = by_url[SYNC.ORIGIN + "/" + slug]
                self.assertEqual("covered", row["status"])
                self.assertEqual(expected_path, row["local_path"])
                self.assertTrue((self.root / row["local_path"]).is_file())
        for slug in unmapped:
            with self.subTest(unmapped=slug):
                row = by_url[SYNC.ORIGIN + "/" + slug]
                self.assertEqual("unmapped", row["status"])
                self.assertIsNone(row["local_path"])


if __name__ == "__main__":
    unittest.main()
