"""Offline tests for navigation and exact-reading helpers."""
from __future__ import annotations

import importlib.util
from pathlib import Path
import tempfile
import unittest


DIRECTORY = Path(__file__).resolve().parents[1]


def load_module(name):
    spec = importlib.util.spec_from_file_location(name, DIRECTORY / (name + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


index = load_module("build_reference_index")
reader = load_module("read_reference")


class JsonPointerTests(unittest.TestCase):
    def test_root_and_empty_key_are_distinct(self):
        value = {"": "empty key", "中文": [None, {"a/b": {"~": 42}}]}
        self.assertIs(reader.resolve_pointer(value, ""), value)
        self.assertEqual(reader.resolve_pointer(value, "/"), "empty key")
        self.assertEqual(reader.resolve_pointer(value, "/中文/1/a~1b/~0"), 42)

    def test_array_requires_canonical_nonnegative_index(self):
        for bad in ("/-1", "/01", "/+1", "/ 1", "/", "/1.0", "/-", "/１"):
            with self.subTest(pointer=bad), self.assertRaises(ValueError):
                reader.resolve_pointer([0, 1], bad)

    def test_valid_escaped_object_keys(self):
        value = {"~1": 1, "a/b": 2, "-1": 3, "01": 4}
        self.assertEqual(reader.resolve_pointer(value, "/~01"), 1)
        self.assertEqual(reader.resolve_pointer(value, "/a~1b"), 2)
        self.assertEqual(reader.resolve_pointer(value, "/-1"), 3)
        self.assertEqual(reader.resolve_pointer(value, "/01"), 4)

    def test_invalid_escape_is_not_silently_a_key(self):
        for bad in ("/x~", "/x~2", "/x~a"):
            with self.subTest(pointer=bad), self.assertRaises(ValueError):
                reader.resolve_pointer({bad[1:]: 1}, bad)

    def test_array_out_of_range_is_not_wrapped(self):
        with self.assertRaises(IndexError):
            reader.resolve_pointer(["only"], "/1")

    def test_parent_path_escape_is_rejected(self):
        with self.assertRaises(ValueError):
            reader.target_path("../../../../outside.txt")


class CatalogTests(unittest.TestCase):
    def test_headings_in_code_are_not_navigation(self):
        text = "# Top\n\n```md\n# Not a heading\n```\n## 真正标题\n~~~\n### Not either\n~~~\n"
        self.assertEqual(index.heading_index(text), [
            {"line": 1, "level": 1, "text": "Top"},
            {"line": 6, "level": 2, "text": "真正标题"}])

    def test_source_tokens_folder_is_still_source(self):
        self.assertEqual(index.category(Path("material3/source/androidx-main/tokens/Color.kt")), "source")
        self.assertEqual(index.category(Path("material3/design/content/tokens/COLOR.json.md")), "dataset")

    def test_supported_manifest_shapes(self):
        entries = [{"local_path": "one.md"}]
        self.assertEqual(index.manifest_entries({"entries": entries}), entries)
        self.assertEqual(index.manifest_entries({"files": entries}), entries)
        self.assertEqual(index.manifest_entries(entries), entries)

    def test_hash_failure_is_reported_without_modifying_source(self):
        with tempfile.TemporaryDirectory(prefix="nexbox-doc-index-test-") as name:
            root = Path(name)
            source = root / "source.md"
            source.write_bytes(b"Entire original body\n")
            report = index.verify(root, [(source, "0" * 64, 20, "test-manifest", "file")])
            self.assertFalse(report["all_recorded_files_match"])
            self.assertEqual(source.read_bytes(), b"Entire original body\n")
            self.assertTrue(any(e["error"] == "sha256_mismatch" for e in report["errors"]))

    def test_manifest_escape_is_rejected(self):
        with tempfile.TemporaryDirectory(prefix="nexbox-doc-index-test-") as name:
            root = Path(name)
            with self.assertRaises(ValueError):
                index.under_root(root / ".." / "outside.md", root)

    def test_missing_manifests_cannot_produce_a_success_report(self):
        with tempfile.TemporaryDirectory(prefix="nexbox-doc-index-test-") as name:
            root = Path(name)
            report = index.verify(root, [], ["liquid-glass/manifest.json"])
            self.assertFalse(report["all_recorded_files_match"])
            self.assertEqual(report["files_checked"], 0)
            self.assertEqual(report["errors"], [{"manifest": "liquid-glass/manifest.json", "error": "missing_manifest"}])


if __name__ == "__main__":
    unittest.main()
