#!/usr/bin/env python3
"""Network-free regression tests for cache integrity and full-text conversion."""

import gzip
from pathlib import Path
import runpy
import tempfile
import unittest
from unittest.mock import Mock, patch


class MirrorTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="nexbox-material3-cache-tests-")
        namespace = runpy.run_path(str(Path(__file__).with_name("material3_android_sync.py")))
        self.g = namespace["stored_fetch"].__globals__
        self.scope = patch.dict(self.g, {"SOURCE": Path(self.temp.name) / "source",
                                        "ANDROID": Path(self.temp.name) / "android",
                                        "SOURCE_CACHE_INDEX": {}})
        self.scope.start()

    def tearDown(self):
        self.scope.stop()
        self.temp.cleanup()

    def network(self, payload, url="https://example.invalid/official-snapshot"):
        mock = Mock(return_value=(payload, {"fetched_at": "2026-09-19T00:00:00+00:00",
                                           "response_url": url, "http_status": 200}))
        return mock, patch.dict(self.g, {"download": mock})

    def make_source_cache(self, body=b"official source archive", recorded=True):
        path = self.g["SOURCE"] / "archive.jar"
        self.g["write_bytes"](path, body)
        expected = {"sha256": self.g["digest"](body), "bytes": len(body), "status": "ok",
                    "fetched_at": "2026-09-18T00:00:00+00:00"}
        if recorded:
            self.g["SOURCE_CACHE_INDEX"]["archive.jar"] = expected
        return path, expected

    def make_page_cache(self):
        url = "https://developer.android.com/develop/ui/compose/components/cache-test"
        html = b'<html><h1>Original title</h1><div class="devsite-article-body"><p>Original complete paragraph.</p><pre>val count = 1\n</pre></div></html>'
        compressed = gzip.compress(html, mtime=0)
        path = self.g["path_for_page"](url, True)
        self.g["write_bytes"](path, compressed)
        record = {"url": url, "kind": "article", "status": "ok",
                  "fetched_at": "2026-09-18T00:00:00+00:00",
                  "raw_path": self.g["relative"](path, self.g["ANDROID"]),
                  "raw_bytes": len(compressed), "raw_sha256": self.g["digest"](compressed),
                  "response_body_bytes": len(html), "response_body_sha256": self.g["digest"](html)}
        return url, path, html, record

    def test_source_verified_hit_does_not_download(self):
        path, expected = self.make_source_cache()
        mock, context = self.network(b"new bytes must not be used")
        entries = []
        with context:
            body = self.g["stored_fetch"]("https://example.invalid/archive.jar", path, entries, "sources_jar", False)
        mock.assert_not_called()
        self.assertEqual(body, b"official source archive")
        self.assertEqual(entries[0]["fetched_at"], expected["fetched_at"])
        self.assertIn("cache_verified_at", entries[0])

    def test_source_tampered_cache_is_refetched_not_reblessed(self):
        path, expected = self.make_source_cache()
        path.write_bytes(b"tampered cache")
        mock, context = self.network(b"official source archive")
        entries = []
        with context:
            body = self.g["stored_fetch"]("https://example.invalid/archive.jar", path, entries, "sources_jar", False)
        mock.assert_called_once()
        self.assertEqual(body, b"official source archive")
        self.assertEqual(entries[0]["sha256"], expected["sha256"])
        self.assertIn("recovered_cache_mismatch", entries[0])

    def test_source_untracked_cache_requires_network_evidence(self):
        path, _ = self.make_source_cache(b"untracked bytes", recorded=False)
        mock, context = self.network(b"official download")
        entries = []
        with context:
            self.g["stored_fetch"]("https://example.invalid/archive.jar", path, entries, "sources_jar", False)
        mock.assert_called_once()
        self.assertEqual(path.read_bytes(), b"official download")

    def test_page_verified_hit_does_not_download(self):
        url, _, _, record = self.make_page_cache()
        mock, context = self.network(b"must not be downloaded")
        with context:
            result = self.g["fetch_page"](url, record, False)
        mock.assert_not_called()
        self.assertEqual(result["status"], "ok")
        self.assertEqual(result["counts"]["code_blocks_preserved"], 1)

    def test_page_tampered_gzip_is_refetched(self):
        url, path, html, record = self.make_page_cache()
        path.write_bytes(b"not a trusted gzip")
        mock, context = self.network(html, url)
        with context:
            result = self.g["fetch_page"](url, record, False)
        mock.assert_called_once()
        self.assertEqual(result["status"], "ok")
        self.assertEqual(gzip.decompress(path.read_bytes()), html)
        self.assertIn("recovered_cache_mismatch", result)

    def test_offline_preflight_rejects_tampered_raw_without_writing(self):
        url, path, _, record = self.make_page_cache()
        path.write_bytes(b"tampered")
        mock, context = self.network(b"offline must not call network")
        with context, self.assertRaisesRegex(ValueError, "integrity mismatch"):
            self.g["validate_document_caches"]({url: record})
        mock.assert_not_called()
        self.assertEqual(path.read_bytes(), b"tampered")
        self.assertFalse(self.g["path_for_page"](url).exists())

    def test_asset_tampered_cache_is_refetched(self):
        url = "https://developer.android.com/static/test.png"
        target = self.g["asset_path"](url)
        original = b"original asset bytes"
        record = {"url": url, "kind": "asset", "status": "ok", "bytes": len(original),
                  "sha256": self.g["digest"](original), "fetched_at": "2026-09-18T00:00:00+00:00"}
        self.g["write_bytes"](target, b"tampered asset")
        mock, context = self.network(original, url)
        with context:
            result = self.g["fetch_asset"](url, record, False)
        mock.assert_called_once()
        self.assertEqual(result["sha256"], record["sha256"])
        self.assertEqual(target.read_bytes(), original)

    def test_full_conversion_preserves_table_columns_links_and_code(self):
        from bs4 import BeautifulSoup
        soup = BeautifulSoup('<div><code><a href="/reference/Type">Type</a></code>'
                             '<pre syntax="Kotlin">// original comment\nval value = 1\n'
                             '<div class="nocode"><a href="https://example.invalid/Sample.kt">Sample.kt</a></div></pre>'
                             '<table><tr><th>Header</th></tr><tr><td>one</td><td>two</td><td>three</td></tr></table>'
                             '<table><tr><td><pre>line one\n  line two\n</pre></td></tr></table>'
                             '<devsite-video video-id="abc123" start="2"></devsite-video></div>', 'html.parser')
        body, counts, *_ = self.g["convert_article"](
            soup, "Test", "https://developer.android.com/develop/ui/compose/components/test",
            {"fetched_at": "2026-09-19T00:00:00+00:00"}, {}, {})
        text = body.decode()
        self.assertIn("// original comment\nval value = 1\n", text)
        self.assertIn("line one\n  line two\n", text)
        self.assertIn("| Header |  |  |", text)
        self.assertIn("| one | two | three |", text)
        self.assertIn("[Type](https://developer.android.com/reference/Type)", text)
        self.assertIn("[Sample.kt](https://example.invalid/Sample.kt)", text)
        self.assertIn("[Embedded video](https://www.youtube.com/watch?v=abc123&t=2s)", text)
        self.assertEqual(counts["code_blocks"], counts["code_blocks_preserved"])
        self.assertEqual(counts["link_targets"], counts["link_targets_preserved"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
