import json
from pathlib import Path
import struct
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import verify_apks as verify


def uleb128(value):
    result = bytearray()
    while value >= 128:
        result.append((value & 127) | 128)
        value >>= 7
    result.append(value)
    return result


def dex_fixture(descriptors, defined_types=None):
    """Synthetic table fixture, not an executable DEX or APK."""
    defined_types = list(range(len(descriptors))) if defined_types is None else defined_types
    strings = 112
    types = strings + 4 * len(descriptors)
    classes = types + 4 * len(descriptors)
    data_start = classes + 32 * len(defined_types)
    data = bytearray(data_start)
    data[:8] = b"dex\n035\0"
    struct.pack_into("<II", data, 36, 112, 0x12345678)
    struct.pack_into("<II", data, 56, len(descriptors), strings if descriptors else 0)
    struct.pack_into("<II", data, 64, len(descriptors), types if descriptors else 0)
    struct.pack_into("<II", data, 96, len(defined_types), classes if defined_types else 0)
    for index, descriptor in enumerate(descriptors):
        struct.pack_into("<I", data, strings + 4 * index, len(data))
        struct.pack_into("<I", data, types + 4 * index, index)
        data.extend(uleb128(len(descriptor)))
        data.extend(descriptor.encode("ascii") + b"\0")
    for index, type_index in enumerate(defined_types):
        struct.pack_into("<IIIIIIII", data, classes + 32 * index,
                         type_index, 0, 0xFFFFFFFF, 0, 0xFFFFFFFF, 0, 0, 0)
    struct.pack_into("<I", data, 32, len(data))
    struct.pack_into("<II", data, 104, len(data) - data_start,
                     data_start if len(data) > data_start else 0)
    return data


class DexClassesTests(unittest.TestCase):
    def test_reads_definitions_not_merely_referenced_descriptors(self):
        defined = "Lcom/example/Defined;"
        referenced = "Lcom/example/ReferenceOnly;"
        self.assertEqual({defined}, verify.dex_classes(dex_fixture([defined, referenced], [0])))

    def test_reads_all_required_shared_media_definitions(self):
        self.assertEqual(verify.SHARED_MEDIA_COMPONENTS,
                         verify.dex_classes(dex_fixture(sorted(verify.SHARED_MEDIA_COMPONENTS))))

    def test_keeps_removed_names_visible_for_negative_check(self):
        descriptors = {"Lcom/nexbox/gallery/MainActivity;",
                       "Lcom/nexbox/app/view/gallery/NexBoxGuestGalleryInstaller;"}
        self.assertEqual(descriptors, verify.dex_classes(dex_fixture(sorted(descriptors))))

    def test_empty_class_table_does_not_turn_references_into_definitions(self):
        self.assertEqual(set(), verify.dex_classes(dex_fixture(["Lcom/example/OnlyReference;"], [])))
        self.assertEqual(set(), verify.dex_classes(dex_fixture([])))

    def test_supports_standalone_dex_versions(self):
        for version in (b"035", b"037", b"038", b"039", b"040"):
            with self.subTest(version=version):
                data = dex_fixture(["Lcom/example/Defined;"])
                data[4:7] = version
                self.assertEqual({"Lcom/example/Defined;"}, verify.dex_classes(data))

    def test_rejects_short_and_unsupported_headers(self):
        for data in (b"", bytes(111), b"cdex001\0" + bytes(104)):
            with self.subTest(length=len(data)), self.assertRaises(ValueError):
                verify.dex_classes(data)
        for offset, replacement in ((4, b"041"), (4, b"999"), (7, b"X")):
            with self.subTest(offset=offset, replacement=replacement):
                data = dex_fixture([])
                data[offset:offset + len(replacement)] = replacement
                with self.assertRaises(ValueError):
                    verify.dex_classes(data)

    def test_rejects_wrong_size_header_size_or_byte_order(self):
        for offset, value in ((32, 111), (32, 113), (36, 120), (40, 0x78563412)):
            with self.subTest(offset=offset, value=value):
                data = dex_fixture([])
                struct.pack_into("<I", data, offset, value)
                with self.assertRaises(ValueError):
                    verify.dex_classes(data)

    def test_rejects_out_of_bounds_tables(self):
        for offset in (56, 64, 96):
            with self.subTest(offset=offset):
                data = dex_fixture(["Lcom/example/Defined;"])
                struct.pack_into("<I", data, offset, 0xFFFFFFFF)
                with self.assertRaises(ValueError):
                    verify.dex_classes(data)

    def test_nonempty_class_table_cannot_point_into_header_or_be_unaligned(self):
        for offset in (12, 121):
            with self.subTest(offset=offset):
                data = dex_fixture(["Lcom/example/Defined;"])
                struct.pack_into("<I", data, 100, offset)
                with self.assertRaises(ValueError):
                    verify.dex_classes(data)

    def test_rejects_bad_type_and_string_indexes(self):
        for header_offset in (100, 68):
            with self.subTest(header_offset=header_offset):
                data = dex_fixture(["Lcom/example/Defined;"])
                table_offset = struct.unpack_from("<I", data, header_offset)[0]
                struct.pack_into("<I", data, table_offset, 1)
                with self.assertRaises(ValueError):
                    verify.dex_classes(data)

    def test_rejects_string_offset_beyond_file(self):
        data = dex_fixture(["Lcom/example/Defined;"])
        struct.pack_into("<I", data, 112, len(data))
        with self.assertRaises(ValueError):
            verify.dex_classes(data)

    def test_handles_multibyte_uleb_length(self):
        descriptor = "Lcom/example/" + "A" * 140 + ";"
        self.assertEqual({descriptor}, verify.dex_classes(dex_fixture([descriptor])))

    def test_rejects_unterminated_or_overflowing_uleb_length(self):
        for value in (b"\x80\x80\x80\x80\x80", b"\x80\x80\x80\x80\x10"):
            with self.subTest(value=value):
                data = dex_fixture(["Lcom/example/Defined;"])
                offset = struct.unpack_from("<I", data, 112)[0]
                data[offset:offset + 5] = value
                with self.assertRaises(ValueError):
                    verify.dex_classes(data)

    def test_rejects_unterminated_class_descriptor(self):
        data = dex_fixture(["Lcom/example/Defined;"])
        data[-1] = ord("X")
        with self.assertRaises(ValueError):
            verify.dex_classes(data)


class ReportPathTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        root_patch = patch.object(verify, "ROOT", self.root)
        root_patch.start()
        self.addCleanup(root_patch.stop)

    def test_accepts_json_under_reports_without_creating_it(self):
        target = self.root / "build/reports/nested/result.JSON"
        self.assertEqual(target, verify.report_path(target))
        self.assertFalse(target.exists())

    def test_rejects_non_json_outside_and_parent_traversal_paths(self):
        for relative in ("build/debug/host.apk", "build/reports/result.apk", "outside.json",
                         "build/reports/../outside.json", "build/reports-sibling/result.json"):
            with self.subTest(relative=relative), self.assertRaises(ValueError):
                verify.report_path(self.root / relative)

    def test_rejects_directory_even_with_json_suffix(self):
        target = self.root / "build/reports/directory.json"
        target.mkdir(parents=True)
        with self.assertRaises(ValueError):
            verify.report_path(target)

    def test_rejects_report_link_before_resolving(self):
        with patch.object(Path, "is_symlink", return_value=True), self.assertRaises(ValueError):
            verify.report_path(self.root / "build/reports/link.json")

    def test_writes_json_atomically_without_temporary_leftovers(self):
        target = verify.report_path(self.root / "build/reports/result.json")
        verify.write_report(target, {"message": "第一次"})
        verify.write_report(target, {"message": "第二次"})
        self.assertEqual({"message": "第二次"}, json.loads(target.read_text(encoding="utf-8")))
        self.assertEqual([target], list(target.parent.iterdir()))


class PackageIdentityTests(unittest.TestCase):
    def test_release_debug_key_is_reported_without_weakening_signature_check(self):
        certificate = "ab" * 32
        badging = "package: name='com.nexbox.app' versionCode='103' versionName='1.1'\n"
        signing = f"Signer #1 certificate DN: CN=Android Debug\nSigner #1 certificate SHA-256 digest: {certificate}\n"
        with patch.object(verify, "command", side_effect=[badging, signing]) as command:
            identity = verify.check_package(Path("unused"), "com.nexbox.app", "release",
                                            Path("aapt"), Path("java"), Path("signer"))
        self.assertEqual([certificate], identity["certificate_sha256"])
        self.assertTrue(identity["debug_certificate"])
        self.assertFalse(identity["debuggable"])
        self.assertEqual("verify", command.call_args_list[1].args[3])

    def test_manifest_debug_flag_cannot_disagree_with_variant(self):
        badging = "package: name='com.nexbox.app' versionCode='103' versionName='1.1'\napplication-debuggable\n"
        with patch.object(verify, "command", return_value=badging), self.assertRaises(ValueError):
            verify.check_package(Path("unused"), "com.nexbox.app", "release",
                                 Path("aapt"), Path("java"), Path("signer"))

    def test_signed_output_must_contain_a_verified_certificate(self):
        badging = "package: name='com.nexbox.app' versionCode='103' versionName='1.1'\n"
        with patch.object(verify, "command", side_effect=[badging, ""]), self.assertRaises(ValueError):
            verify.check_package(Path("unused"), "com.nexbox.app", "release",
                                 Path("aapt"), Path("java"), Path("signer"))


if __name__ == "__main__":
    unittest.main()
