import importlib.util
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest import mock
import zipfile


SPEC = importlib.util.spec_from_file_location("release_bundle", Path(__file__).resolve().parents[1] / "scripts/release_bundle.py")
bundle = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(bundle)


class ReleaseBundleTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="nexbox-release-test-")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.apk_root = self.root / "apk"
        self.output_dir = self.root / "bundle"
        self.mapping = self.root / "mapping.txt"
        self.mapping.write_text("original.Name -> a:\n", encoding="utf-8")
        self.commit = "a" * 40
        self.feature_entries = [{"id": "display-fix", "zh": "修复 [显示] @mention 问题。",
                                 "en": "Fixed [display] @mention issues."}]
        self.environment = {
            "GITHUB_RUN_ID": "123", "GITHUB_RUN_ATTEMPT": "1", "GITHUB_SHA": self.commit,
            "GITHUB_REF": "refs/heads/main", "GITHUB_EVENT_NAME": "workflow_dispatch",
            "GITHUB_REPOSITORY": "example/NexBox", "GITHUB_SERVER_URL": "https://github.com",
            "GITHUB_OUTPUT": str(self.root / "outputs"), "RUNNER_TEMP": str(self.root),
            "RUN_TESTS": "false", "SIGNING_CERT_SHA256": "b" * 64,
            "NEXBOX_VERSION": "1.0", "NEXBOX_BUILD_ATTEMPT": "1",
        }
        self.env_patch = mock.patch.dict(os.environ, self.environment)
        self.env_patch.start()
        self.addCleanup(self.env_patch.stop)
        for kind in ("release",):
            directory = self.apk_root / kind
            directory.mkdir(parents=True)
            elements = []
            for abi in sorted(bundle.ARCHITECTURES):
                filename = f"NexBox-1.0-{abi}-{kind}.apk"
                with zipfile.ZipFile(directory / filename, "w") as archive:
                    for native_abi in bundle.ARM_ABIS if abi == "universal" else {abi}:
                        archive.writestr(f"lib/{native_abi}/libnexbox.so", b"native fixture")
                elements.append({"versionName": "1.0", "versionCode": 102, "outputFile": filename,
                                 "filters": [] if abi == "universal" else [{"filterType": "ABI", "value": abi}]})
            metadata = {"applicationId": "com.nexbox.app", "variantName": kind, "elements": elements}
            (directory / "output-metadata.json").write_text(json.dumps(metadata), encoding="utf-8")

    def metadata(self, kind, edit):
        path = self.apk_root / kind / "output-metadata.json"
        data = json.loads(path.read_text(encoding="utf-8"))
        edit(data)
        path.write_text(json.dumps(data), encoding="utf-8")

    def collect(self):
        bundle.collect(self.apk_root, self.output_dir, self.mapping)

    def validate(self, **changes):
        values = {"version": "1.0", "commit": self.commit, "run_id": "123", "build_attempt": 1}
        values.update(changes)
        return bundle.validate_bundle(self.output_dir, **values)

    def refresh_checksums(self):
        lines = [f"{bundle.sha256(path)}  {path.name}\n" for path in sorted(self.output_dir.iterdir()) if path.name != "SHA256SUMS"]
        (self.output_dir / "SHA256SUMS").write_text("".join(lines), encoding="utf-8")

    def test_complete_bundle_has_three_release_apks_mapping_and_provenance(self):
        self.collect()
        self.assertEqual({"NexBox-1.0-arm64-v8a-release.apk", "NexBox-1.0-armeabi-v7a-release.apk",
                          "NexBox-1.0-universal-release.apk"}, {path.name for path in self.output_dir.glob("*.apk")})
        self.assertEqual(7, len(list(self.output_dir.iterdir())))
        info = self.validate()
        self.assertEqual(["release"], info["build_types"])
        self.assertEqual("temporary-debug-key", info["signing"])
        self.assertEqual("not-run", info["tests"])
        self.assertEqual("not-run", info["device_tests"])
        self.assertIn("artifact_name=NexBox-1.0-release-123-1", (self.root / "outputs").read_text())
        self.assertIn("Build types: release\n", (self.output_dir / "BUILD-INFO.txt").read_text())

    def test_stale_debug_apks_are_not_collected(self):
        debug_dir = self.apk_root / "debug"
        debug_dir.mkdir()
        (debug_dir / "NexBox-1.0-universal-debug.apk").write_bytes(b"stale debug APK")
        self.collect()
        self.validate()
        self.assertEqual(3, len(list(self.output_dir.glob("*.apk"))))
        self.assertFalse(list(self.output_dir.glob("*-debug.apk")))

    def test_requested_tests_are_recorded(self):
        with mock.patch.dict(os.environ, {"RUN_TESTS": "true"}):
            self.collect()
        self.assertEqual("passed", self.validate()["tests"])

    def test_missing_release_split_is_rejected(self):
        self.metadata("release", lambda data: data["elements"].pop())
        with self.assertRaisesRegex(ValueError, "three APKs"):
            self.collect()

    def test_extra_stale_apk_is_rejected(self):
        (self.apk_root / "release" / "old.apk").write_bytes(b"old")
        with self.assertRaisesRegex(ValueError, "extra or missing"):
            self.collect()

    def test_missing_apk_is_rejected(self):
        (self.apk_root / "release" / "NexBox-1.0-universal-release.apk").unlink()
        with self.assertRaisesRegex(ValueError, "Missing, empty"):
            self.collect()

    def test_misnamed_apk_is_rejected(self):
        self.metadata("release", lambda data: data["elements"][0].update(outputFile="unexpected.apk"))
        with self.assertRaisesRegex(ValueError, "misnamed"):
            self.collect()

    def test_path_traversal_in_apk_metadata_is_rejected(self):
        self.metadata("release", lambda data: data["elements"][0].update(outputFile="../../secret.apk"))
        with self.assertRaises(ValueError):
            self.collect()

    def test_duplicate_architecture_is_rejected(self):
        self.metadata("release", lambda data: data["elements"].__setitem__(1, data["elements"][0].copy()))
        with self.assertRaisesRegex(ValueError, "duplicate"):
            self.collect()

    def test_wrong_application_id_is_rejected(self):
        self.metadata("release", lambda data: data.update(applicationId="com.nexbox.app.logtest"))
        with self.assertRaisesRegex(ValueError, "host APK metadata"):
            self.collect()

    def test_wrong_variant_is_rejected(self):
        self.metadata("release", lambda data: data.update(variantName="debug"))
        with self.assertRaisesRegex(ValueError, "host APK metadata"):
            self.collect()

    def test_unexpected_density_filter_is_rejected(self):
        self.metadata("release", lambda data: data["elements"][0].update(filters=[{"filterType": "DENSITY", "value": "xhdpi"}]))
        with self.assertRaisesRegex(ValueError, "filters"):
            self.collect()

    def test_mismatched_version_codes_are_rejected(self):
        self.metadata("release", lambda data: data["elements"][0].update(versionCode=103))
        with self.assertRaisesRegex(ValueError, "disagree"):
            self.collect()

    def test_boolean_version_code_is_rejected(self):
        self.metadata("release", lambda data: data["elements"][0].update(versionCode=True))
        with self.assertRaisesRegex(ValueError, "versionCode"):
            self.collect()

    def test_unsafe_version_name_is_rejected(self):
        self.metadata("release", lambda data: data["elements"][0].update(versionName="../1.0"))
        with self.assertRaisesRegex(ValueError, "versionName"):
            self.collect()

    def test_universal_apk_must_contain_both_arm_abis(self):
        apk = self.apk_root / "release" / "NexBox-1.0-universal-release.apk"
        with zipfile.ZipFile(apk, "w") as archive:
            archive.writestr("lib/arm64-v8a/libnexbox.so", b"fixture")
        with self.assertRaisesRegex(ValueError, "Native libraries"):
            self.collect()

    def test_x86_libraries_cannot_leak_into_universal_apk(self):
        apk = self.apk_root / "release" / "NexBox-1.0-universal-release.apk"
        with zipfile.ZipFile(apk, "a") as archive:
            archive.writestr("lib/x86/libunexpected.so", b"fixture")
        with self.assertRaisesRegex(ValueError, "Native libraries"):
            self.collect()

    def test_missing_core_native_library_is_rejected(self):
        apk = self.apk_root / "release" / "NexBox-1.0-arm64-v8a-release.apk"
        with zipfile.ZipFile(apk, "w") as archive:
            archive.writestr("lib/arm64-v8a/libother.so", b"fixture")
        with self.assertRaisesRegex(ValueError, "Native libraries"):
            self.collect()

    def test_embedded_guest_apk_is_rejected_before_collecting_any_outputs(self):
        apk = self.apk_root / "release" / "NexBox-1.0-universal-release.apk"
        with zipfile.ZipFile(apk, "a") as archive:
            archive.writestr("assets/retired-gallery.APK", b"retired guest fixture")
        with self.assertRaisesRegex(ValueError, "nested APK"):
            self.collect()
        self.assertFalse(self.output_dir.exists())

    def test_removed_guest_classes_in_mapping_are_rejected_before_collection(self):
        for class_name in ("com.nexbox.gallery.MainActivity",
                           "com.nexbox.app.view.gallery.NexBoxGuestGalleryInstaller"):
            with self.subTest(class_name=class_name):
                self.mapping.write_text(f"{class_name} -> a:\n", encoding="utf-8")
                with self.assertRaisesRegex(ValueError, "guest gallery implementation"):
                    self.collect()
                self.assertFalse(self.output_dir.exists())

    def test_empty_mapping_is_rejected(self):
        self.mapping.write_bytes(b"")
        with self.assertRaisesRegex(ValueError, "mapping"):
            self.collect()

    def test_nonempty_output_directory_is_not_overwritten(self):
        self.output_dir.mkdir()
        sentinel = self.output_dir / "keep.txt"
        sentinel.write_text("keep", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "empty"):
            self.collect()
        self.assertEqual("keep", sentinel.read_text())

    def test_invalid_ci_identity_is_rejected(self):
        for name, value in [("GITHUB_RUN_ATTEMPT", "0"), ("GITHUB_RUN_ID", "bad"),
                            ("GITHUB_SHA", "main"), ("SIGNING_CERT_SHA256", "invalid"),
                            ("RUN_TESTS", "maybe"), ("GITHUB_REF", "main\nother")]:
            with self.subTest(variable=name), mock.patch.dict(os.environ, {name: value}), self.assertRaises(ValueError):
                self.collect()

    def test_transferred_bundle_corruption_is_rejected(self):
        self.collect()
        next(self.output_dir.glob("*.apk")).write_bytes(b"corrupt")
        with self.assertRaisesRegex(ValueError, "checksum mismatch"):
            self.validate()

    def test_transferred_bundle_must_be_complete(self):
        self.collect()
        next(self.output_dir.glob("*.apk")).unlink()
        with self.assertRaisesRegex(ValueError, "complete"):
            self.validate()

    def test_unexpected_release_attachment_is_rejected(self):
        self.collect()
        (self.output_dir / "unexpected.txt").write_text("extra", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "complete"):
            self.validate()

    def test_debug_release_attachment_is_rejected(self):
        self.collect()
        (self.output_dir / "NexBox-1.0-universal-debug.apk").write_bytes(b"unexpected debug APK")
        self.refresh_checksums()
        with self.assertRaisesRegex(ValueError, "complete"):
            self.validate()

    def test_checksum_coverage_is_required(self):
        self.collect()
        path = self.output_dir / "SHA256SUMS"
        path.write_text("\n".join(path.read_text().splitlines()[1:]) + "\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "cover every"):
            self.validate()

    def test_duplicate_checksum_is_rejected(self):
        self.collect()
        path = self.output_dir / "SHA256SUMS"
        content = path.read_text()
        path.write_text(content + content.splitlines()[0] + "\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "duplicate"):
            self.validate()

    def test_unsafe_checksum_path_is_rejected(self):
        self.collect()
        (self.output_dir / "SHA256SUMS").write_text("0" * 64 + "  ../outside.apk\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "unsafe"):
            self.validate()

    def test_wrong_source_build_is_rejected(self):
        self.collect()
        for changes in [{"commit": "b" * 40}, {"run_id": "124"}, {"build_attempt": 2}]:
            with self.subTest(changes=changes), self.assertRaisesRegex(ValueError, "provenance"):
                self.validate(**changes)

    def test_false_production_signing_provenance_is_rejected(self):
        self.collect()
        path = self.output_dir / "BUILD-INFO.json"
        info = json.loads(path.read_text())
        info["signing"] = "production"
        path.write_text(json.dumps(info), encoding="utf-8")
        self.refresh_checksums()
        with self.assertRaisesRegex(ValueError, "provenance"):
            self.validate()

    def test_debug_build_type_provenance_is_rejected(self):
        self.collect()
        path = self.output_dir / "BUILD-INFO.json"
        info = json.loads(path.read_text())
        info["build_types"] = ["debug", "release"]
        path.write_text(json.dumps(info), encoding="utf-8")
        self.refresh_checksums()
        with self.assertRaisesRegex(ValueError, "provenance"):
            self.validate()

    def test_notes_reject_non_main_and_automatic_contexts(self):
        for changes in [{"GITHUB_REF": "refs/heads/other"}, {"GITHUB_EVENT_NAME": "push"},
                        {"GITHUB_EVENT_NAME": "pull_request"}, {"GITHUB_EVENT_NAME": "schedule"}]:
            with self.subTest(changes=changes), mock.patch.dict(os.environ, changes), self.assertRaisesRegex(ValueError, "main"):
                bundle.notes(self.output_dir)

    def mock_command(self, *args):
        if args[:2] == ("git", "rev-parse"):
            return self.commit
        if args[:2] == ("git", "check-ref-format"):
            return ""
        if args[:2] == ("git", "rev-list"):
            return "1"
        if args[:2] == ("git", "ls-tree"):
            return bundle.FEATURE_NOTES_PATH if args[3] == self.commit else ""
        if args[:2] == ("git", "show"):
            self.assertEqual(f"{self.commit}:{bundle.FEATURE_NOTES_PATH}", args[2])
            return json.dumps(self.feature_entries)
        self.fail(f"Unexpected external command: {args}")

    def test_notes_include_bilingual_features_without_build_details_on_publication_retry(self):
        self.collect()
        with mock.patch.dict(os.environ, {"GITHUB_RUN_ATTEMPT": "2"}), \
                mock.patch.object(bundle, "command", side_effect=self.mock_command), \
                mock.patch.object(bundle, "previous_release", return_value="v1.0"), \
                mock.patch.object(bundle.subprocess, "run", return_value=subprocess.CompletedProcess([], 1)):
            bundle.notes(self.output_dir)
        content = (self.root / "nexbox-release-notes.md").read_text(encoding="utf-8")
        for filename in bundle.apk_names("1.0"):
            self.assertIn(filename, content)
        self.assertNotIn("-debug.apk", content)
        self.assertNotIn("Debug + Release", content)
        self.assertIn("# NexBox 1.0", content)
        self.assertIn("## 更新内容", content)
        self.assertIn("## What's new", content)
        self.assertIn("compare/v1.0..." + self.commit, content)
        self.assertIn("修复 \\[显示\\] @\u200bmention 问题。", content)
        self.assertIn("Fixed \\[display\\] @\u200bmention issues.", content)
        self.assertIn("/releases/download/v1.0-test.123.2/", content)
        self.assertIn("尚未进行真机验证", content)
        self.assertIn("has not been tested on a device", content)
        self.assertNotIn("## 构建信息", content)
        self.assertNotIn("Certificate SHA-256:", content)
        self.assertNotIn("/commit/", content)
        self.assertIn("tag=v1.0-test.123.2", (self.root / "outputs").read_text())

    def test_feature_notes_are_read_from_the_exact_revision(self):
        with mock.patch.object(bundle, "command", side_effect=self.mock_command) as command:
            self.assertEqual({"display-fix": ("修复 [显示] @mention 问题。", "Fixed [display] @mention issues.")},
                             bundle.feature_notes(self.commit))
        self.assertEqual([
            mock.call("git", "ls-tree", "--name-only", self.commit, "--", bundle.FEATURE_NOTES_PATH),
            mock.call("git", "show", f"{self.commit}:{bundle.FEATURE_NOTES_PATH}"),
        ], command.call_args_list)

    def test_feature_notes_allow_a_baseline_without_a_catalog(self):
        with mock.patch.object(bundle, "command", return_value="") as command:
            self.assertEqual({}, bundle.feature_notes("refs/tags/v1.0"))
        command.assert_called_once_with("git", "ls-tree", "--name-only", "refs/tags/v1.0", "--",
                                        bundle.FEATURE_NOTES_PATH)

    def test_feature_notes_reject_incomplete_or_invalid_entries(self):
        valid = self.feature_entries[0]
        invalid = [{}, [None], [{"id": "missing-language", "zh": "修复显示问题。"}],
                   [dict(valid, extra="unexpected")], [dict(valid, id="bad id")],
                   [dict(valid, id=None)], [dict(valid, zh="  ")], [dict(valid, en="")],
                   [dict(valid, en=None)], [dict(valid, en="one\ntwo")],
                   [dict(valid, zh="一\r二")], [dict(valid, en="x" * 241)]]
        for entries in invalid:
            with self.subTest(entries=entries), \
                    mock.patch.object(bundle, "command", side_effect=[bundle.FEATURE_NOTES_PATH, json.dumps(entries)]), \
                    self.assertRaises(ValueError):
                bundle.feature_notes(self.commit)

    def test_feature_notes_reject_duplicate_ids(self):
        entries = [self.feature_entries[0], dict(self.feature_entries[0], en="Another fix.")]
        with mock.patch.object(bundle, "command", side_effect=[bundle.FEATURE_NOTES_PATH, json.dumps(entries)]), \
                self.assertRaisesRegex(ValueError, "Duplicate"):
            bundle.feature_notes(self.commit)

    def test_feature_changes_omit_published_ids_even_when_wording_changes(self):
        current = {"old": ("更正旧说明。", "Corrected old wording."), "new": ("新增功能。", "New feature.")}
        published = {"old": ("旧说明。", "Old wording.")}
        with mock.patch.object(bundle, "feature_notes", side_effect=[current, published]) as read:
            self.assertEqual([("新增功能。", "New feature.")], bundle.feature_changes(self.commit, "v1.0"))
        self.assertEqual([mock.call(self.commit), mock.call("refs/tags/v1.0")], read.call_args_list)

    def test_feature_changes_include_all_notes_without_a_previous_release(self):
        current = {"first": ("新增功能。", "New feature."), "second": ("修复问题。", "Fixed an issue.")}
        with mock.patch.object(bundle, "feature_notes", return_value=current) as read:
            self.assertEqual(list(current.values()), bundle.feature_changes(self.commit, None))
        read.assert_called_once_with(self.commit)

    def test_notes_do_not_invent_improvements_when_no_feature_notes_were_added(self):
        self.collect()
        with mock.patch.object(bundle, "command", side_effect=self.mock_command), \
                mock.patch.object(bundle, "previous_release", return_value="v1.0"), \
                mock.patch.object(bundle, "feature_changes", return_value=[]), \
                mock.patch.object(bundle.subprocess, "run", return_value=subprocess.CompletedProcess([], 1)):
            bundle.notes(self.output_dir)
        content = (self.root / "nexbox-release-notes.md").read_text(encoding="utf-8")
        self.assertIn("本次更新未提供新的功能说明。", content)
        self.assertIn("No new feature notes were provided", content)
        self.assertNotIn("/commit/", content)

    def test_notes_describe_same_source_as_a_rebuild_without_repeating_features(self):
        self.collect()

        def command(*args):
            return "0" if args[:2] == ("git", "rev-list") else self.mock_command(*args)

        with mock.patch.object(bundle, "command", side_effect=command), \
                mock.patch.object(bundle, "previous_release", return_value="v1.0"), \
                mock.patch.object(bundle, "feature_changes") as changes, \
                mock.patch.object(bundle.subprocess, "run", return_value=subprocess.CompletedProcess([], 1)):
            bundle.notes(self.output_dir)
        changes.assert_not_called()
        content = (self.root / "nexbox-release-notes.md").read_text(encoding="utf-8")
        self.assertIn("本次仅重新打包或发布", content)
        self.assertIn("Same source as the previous release", content)
        self.assertNotIn("Fixed", content)

    def test_notes_refuse_existing_tag(self):
        self.collect()
        with mock.patch.object(bundle, "command", side_effect=self.mock_command), \
                mock.patch.object(bundle.subprocess, "run", return_value=subprocess.CompletedProcess([], 0)), \
                self.assertRaisesRegex(ValueError, "already exists"):
            bundle.notes(self.output_dir)

    def test_notes_refuse_future_build_attempt(self):
        self.collect()
        with mock.patch.dict(os.environ, {"NEXBOX_BUILD_ATTEMPT": "2"}), \
                mock.patch.object(bundle, "command", side_effect=self.mock_command), \
                self.assertRaisesRegex(ValueError, "build attempt"):
            bundle.notes(self.output_dir)

    def test_notes_refuse_wrong_checkout(self):
        with mock.patch.object(bundle, "command", return_value="b" * 40), self.assertRaisesRegex(ValueError, "Checked-out"):
            bundle.notes(self.output_dir)

    def test_previous_release_chooses_nearest_published_reachable_tag(self):
        def run(*args):
            if args[0] == "gh":
                self.assertIn(".[] | select(.draft == false) | .tag_name", args)
                return "v2.0\nv1.0\nv1.0-test.10.1\nnot-a-version"
            if args[1] == "for-each-ref":
                return "v1.0\nv1.0-test.10.1\nnot-a-version"
            return "2" if "test.10.1" in args[-1] else "12"
        with mock.patch.object(bundle, "command", side_effect=run):
            self.assertEqual("v1.0-test.10.1", bundle.previous_release("example/NexBox", self.commit))

    def test_previous_release_handles_no_published_history(self):
        with mock.patch.object(bundle, "command", return_value=""):
            self.assertIsNone(bundle.previous_release("example/NexBox", self.commit))


if __name__ == "__main__":
    unittest.main()
