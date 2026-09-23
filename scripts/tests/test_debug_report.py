import argparse
import contextlib
import io
import os
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import debug_report as report
import verify_debug as verify


def instrumentation(status=0, terminal=True, extra="", expected=1):
    return f"""INSTRUMENTATION_STATUS: class=com.example.ContractTest
INSTRUMENTATION_STATUS: test=works
INSTRUMENTATION_STATUS: numtests={expected}
INSTRUMENTATION_STATUS_CODE: 1
INSTRUMENTATION_STATUS: class=com.example.ContractTest
INSTRUMENTATION_STATUS: test=works
{extra}INSTRUMENTATION_STATUS_CODE: {status}
""" + ("INSTRUMENTATION_CODE: -1\n" if terminal else "")


class ReportTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        self.addCleanup(self.temporary.cleanup)

    def xml(self, content, module="app"):
        path = self.root / module / "build/test-results/testDebugUnitTest/TEST-example.xml"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
        return path

    def test_abi_selection_is_strict_and_deduplicated(self):
        self.assertEqual(list(report.ABIS), report.parse_abis("all"))
        self.assertEqual(["arm64-v8a"], report.parse_abis("arm64-v8a,arm64-v8a"))
        for value in ("", "x86", "arm64-v8a,", "all,arm64-v8a", "arm64-v8a;echo unsafe"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                report.parse_abis(value)

    def test_junit_counts_failure_error_skip_and_success(self):
        path = self.xml('''<testsuites><testsuite name="Example" failures="1" errors="1">
          <testcase classname="pkg.Example" name="ok" />
          <testcase classname="pkg.Example" name="bad"><failure message="expected true">at pkg.Example.bad(Example.kt:42)</failure></testcase>
          <testcase classname="pkg.Example" name="error"><error message="initialization" /></testcase>
          <testcase classname="pkg.Example" name="skip"><skipped /></testcase>
        </testsuite></testsuites>''')
        parsed = report.read_junit(path)
        self.assertEqual((4, 2, 1), (parsed["tests"], parsed["failed"], parsed["skipped"]))
        self.assertEqual("initialization", parsed["cases"][2]["message"])

    def test_suite_error_without_cases_is_not_success(self):
        with self.assertRaisesRegex(ValueError, "without failed test cases"):
            report.read_junit(self.xml('<testsuite errors="1" />'))

    def test_invalid_junit_is_not_silently_ignored(self):
        with self.assertRaises(ValueError):
            report.read_junit(self.xml('<unrelated />'))

    def test_previous_junit_files_are_not_current_evidence(self):
        path = self.xml('<testsuite><testcase name="old" /></testsuite>')
        before = report.snapshot_xml(self.root)
        self.assertEqual([], report.fresh_xml(self.root, before))
        path.write_text('<testsuite><testcase name="fresh" /></testsuite>')
        self.assertEqual([path], report.fresh_xml(self.root, before))

    def test_rerun_with_same_content_but_new_timestamp_is_fresh(self):
        path = self.xml('<testsuite><testcase name="same" /></testsuite>')
        before = report.snapshot_xml(self.root)
        stamp = path.stat().st_mtime_ns + 2_000_000_000
        os.utime(path, ns=(stamp, stamp))
        self.assertEqual([path], report.fresh_xml(self.root, before))

    def test_instrumentation_success_requires_completed_cases(self):
        parsed = report.parse_instrumentation(instrumentation(), 0)
        self.assertEqual("passed", parsed["status"])
        self.assertEqual(1, parsed["tests"])

    def test_adb_exit_zero_does_not_hide_assertion_or_error(self):
        for status in (-1, -2):
            with self.subTest(status=status):
                parsed = report.parse_instrumentation(instrumentation(status, extra="INSTRUMENTATION_STATUS: stack=java.lang.AssertionError: boom\n  at com.example.ContractTest.works(ContractTest.kt:8)\n"), 0)
                self.assertEqual("failed", parsed["status"])
                self.assertIn("ContractTest.kt:8", parsed["cases"][0]["stack"])

    def test_skipped_and_assumption_cases_are_separate(self):
        for status in (-3, -4):
            parsed = report.parse_instrumentation(instrumentation(status), 0)
            self.assertEqual("skipped", parsed["status"])
            self.assertEqual(1, parsed["skipped"])

    def test_mixed_pass_and_skip_is_not_an_unqualified_pass(self):
        output = instrumentation(terminal=False) + instrumentation(-3)
        output = output.replace("numtests=1", "numtests=2")
        self.assertEqual("passed_with_skips", report.parse_instrumentation(output, 0)["status"])

    def test_anonymous_completion_is_not_a_pass(self):
        output = "INSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_CODE: -1\n"
        self.assertEqual("failed", report.parse_instrumentation(output, 0)["status"])

    def test_windows_tool_output_does_not_lose_chinese_errors(self):
        text = "错误：找不到符号\n"
        self.assertEqual(text, report.decode_output(text.encode("gbk"), fallback="cp936"))
        self.assertEqual(text, report.decode_output(text.encode("utf-8"), fallback="cp936"))

    def test_empty_selection_is_not_success(self):
        parsed = report.parse_instrumentation("INSTRUMENTATION_CODE: -1\n", 0)
        self.assertEqual("failed", parsed["status"])
        self.assertIn("No completed", " ".join(parsed["errors"]))

    def test_missing_runner_completion_is_failure(self):
        self.assertEqual("failed", report.parse_instrumentation(instrumentation(terminal=False), 0)["status"])

    def test_instrumentation_process_crash_identifies_active_test(self):
        output = """INSTRUMENTATION_STATUS: class=com.example.NativeTest
INSTRUMENTATION_STATUS: test=hook
INSTRUMENTATION_STATUS_CODE: 1
INSTRUMENTATION_RESULT: shortMsg=Process crashed.
INSTRUMENTATION_CODE: 0
"""
        parsed = report.parse_instrumentation(output, 0)
        self.assertEqual("failed", parsed["status"])
        self.assertEqual("hook", parsed["active_test"]["method"])
        self.assertIn("Process crashed", " ".join(parsed["errors"]))

    def test_aborted_or_nonzero_adb_is_failure_even_with_completed_tests(self):
        for text, exit_code in ((instrumentation() + "INSTRUMENTATION_FAILED: denied", 0), (instrumentation(), 1)):
            self.assertEqual("failed", report.parse_instrumentation(text, exit_code)["status"])

    def test_incomplete_test_count_is_not_success(self):
        self.assertEqual("failed", report.parse_instrumentation(instrumentation(expected=2), 0)["status"])

    def test_unknown_status_is_not_success(self):
        self.assertEqual("failed", report.parse_instrumentation(instrumentation(9), 0)["status"])

    def test_source_resolution_checks_package_not_just_file_name(self):
        actual = self.root / "app/src/test/java/com/example/ContractTest.kt"
        actual.parent.mkdir(parents=True)
        actual.write_text("// test")
        location = report.source_location(self.root, "at org.fake.ContractTest.works(ContractTest.kt:1)\nat com.example.ContractTest.works(ContractTest.kt:42)", "com.example.ContractTest")
        self.assertEqual({"file": actual.relative_to(self.root).as_posix(), "line": 42}, location)

    def test_gradle_digest_extracts_failed_task_compiler_and_cause(self):
        text = """> Task :app:compileDebugKotlin FAILED
e: file:///repo/app/Thing.kt:12:4 Unresolved reference
Execution failed for task ':app:compileDebugKotlin'.
Caused by: java.lang.IllegalStateException: error
"""
        self.assertEqual(4, len(report.gradle_errors(text)))

    def test_build_output_collision_has_non_destructive_advice(self):
        hint = report.build_failure_hint("Unable to delete directory: New files were found.")
        self.assertIn("--isolated", hint)
        self.assertIn("do not delete", hint)
        self.assertIsNone(report.build_failure_hint("Unresolved reference"))

    def test_native_identity_requires_real_line_section_and_build_id(self):
        self.assertEqual({"build_id": "aabbcc", "has_debug_lines": True}, report.readelf_identity("Build ID: AABBCC\n [12] .debug_line PROGBITS"))
        self.assertFalse(report.readelf_identity(".debug_line_str PROGBITS\nBuild ID: 1234")["has_debug_lines"])
        self.assertIsNone(report.readelf_identity("")["build_id"])

    def test_artifact_path_cannot_escape_report_directory(self):
        inside = self.root / "saved.apk"
        inside.write_bytes(b"apk")
        self.assertEqual(inside, report.safe_artifact(self.root, "saved.apk"))
        child = self.root / "child"
        child.mkdir()
        for name in ("../saved.apk", str(inside), "absent.apk"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                report.safe_artifact(child, name)


class ExecutionTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.root_patch = patch.object(verify, "ROOT", self.root)
        self.root_patch.start()
        self.addCleanup(self.root_patch.stop)
        self.source_patch = patch.object(verify, "source_state", return_value={"commit": "test", "dirty": False})
        self.source_patch.start()
        self.addCleanup(self.source_patch.stop)
        self.args = argparse.Namespace(java_home=None, abi="arm64-v8a", timeout=15, device_timeout=15,
                                       device=None, device_suite="contracts", reuse_build=None, isolated=False)

    def runner(self):
        runner = verify.Verification(self.args)
        runner.env.pop("GITHUB_STEP_SUMMARY", None)
        return runner

    def test_failed_preflight_still_writes_actionable_report(self):
        runner = self.runner()
        with patch.object(runner, "preflight", side_effect=RuntimeError("JDK 21 required")), contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(1, runner.run())
        self.assertEqual("not_run", runner.report["unit_tests"]["status"])
        self.assertIn("JDK 21 required", (runner.directory / "summary.md").read_text())

    def test_process_output_and_exit_code_are_preserved(self):
        runner = self.runner()
        with contextlib.redirect_stdout(io.StringIO()):
            phase = runner.execute("synthetic-failure", [sys.executable, "-c", "import sys; print('compiler evidence'); sys.exit(3)"])
        self.assertEqual("failed", phase["status"])
        self.assertEqual(3, phase["exit_code"])
        self.assertIn("compiler evidence", (runner.directory / phase["output"]).read_text())

    def test_timeout_is_a_failure_and_retains_partial_output(self):
        runner = self.runner()
        with contextlib.redirect_stdout(io.StringIO()):
            phase = runner.execute("synthetic-timeout", [sys.executable, "-u", "-c", "import time; print('entered test'); time.sleep(10)"], timeout=3)
        self.assertEqual("failed", phase["status"])
        self.assertIn("TimeoutError", phase["error"])
        self.assertIn("entered test", (runner.directory / phase["output"]).read_text())

    def test_missing_executable_is_recorded_not_an_unhandled_crash(self):
        runner = self.runner()
        with contextlib.redirect_stdout(io.StringIO()):
            phase = runner.execute("missing", [str(self.root / "nonexistent-command")])
        self.assertEqual("failed", phase["status"])
        self.assertIn("FileNotFoundError", phase["error"])

    def test_stale_junit_does_not_make_a_failed_compilation_look_passed(self):
        for module in report.MODULES:
            xml = self.root / module / "build/test-results/testDebugUnitTest/TEST-old.xml"
            xml.parent.mkdir(parents=True)
            xml.write_text('<testsuite><testcase name="old" /></testsuite>')
        before = report.snapshot_xml(self.root)
        runner = self.runner()
        with self.assertRaisesRegex(RuntimeError, "No fresh completed"):
            runner.collect_junit(before)
        self.assertEqual(list(report.MODULES), runner.report["unit_tests"]["missing_modules"])

    def test_device_tests_are_never_claimed_when_only_build_checks_run(self):
        runner = self.runner()
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, runner.finish())
        self.assertIn("Device tests: **not_run**", (runner.directory / "summary.md").read_text())

    def test_device_report_is_not_written_to_github_summary(self):
        runner = self.runner()
        runner.args.device = "explicit-test-device"
        target = self.root / "github-summary.md"
        runner.env["GITHUB_STEP_SUMMARY"] = str(target)
        with contextlib.redirect_stdout(io.StringIO()):
            runner.finish()
        self.assertFalse(target.exists())

    def test_source_snapshot_includes_dirty_source_but_not_signing_properties(self):
        runner = self.runner()
        runner.sdk = self.root / "SDK"
        (self.root / "build.gradle").write_text("// current source")
        (self.root / "new-test.java").write_text("// untracked test")
        (self.root / "local.properties").write_text("NEXBOX_KEY_PASSWORD=do-not-copy")
        (self.root / "secret.jks").write_bytes(b"do-not-copy")
        listing = "build.gradle\0new-test.java\0local.properties\0secret.jks\0deleted.java\0"
        with patch.object(verify, "capture", return_value=listing), contextlib.redirect_stdout(io.StringIO()):
            runner.snapshot_sources()
        self.assertEqual("// current source", (runner.workspace / "build.gradle").read_text())
        self.assertTrue((runner.workspace / "new-test.java").is_file())
        self.assertFalse((runner.workspace / "secret.jks").exists())
        self.assertNotIn("PASSWORD", (runner.workspace / "local.properties").read_text())
        self.assertEqual(2, runner.report["source_snapshot_files"])

    def symbol_fixture(self):
        runner = self.runner()
        libraries = ("libblackbox.so", "libnexbox_xposed.so", "liblsplant.so")
        apk = runner.directory / "host.apk"
        with zipfile.ZipFile(apk, "w") as archive:
            for library in libraries:
                archive.writestr("lib/arm64-v8a/" + library, b"packaged")
        runner.report["apks"] = [{"kind": "host", "file": "host.apk", "sha256": report.sha256(apk)}]
        for relative in ("Bcore/build/intermediates/cxx/Debug/hash/obj/local/arm64-v8a/libblackbox.so",
                         "xposed-runtime/build/intermediates/cxx/Debug/hash/obj/arm64-v8a/libnexbox_xposed.so",
                         "xposed-runtime/.cxx/Debug/hash/arm64-v8a/symbols/arm64-v8a/lsplant"):
            path = self.root / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"line-symbols")
        return runner

    def test_native_archive_contains_only_build_id_matched_line_symbols(self):
        runner = self.symbol_fixture()
        with patch.object(runner, "elf", return_value={"build_id": "aabbcc", "has_debug_lines": True}):
            runner.collect_symbols()
        self.assertEqual(3, len(runner.report["native_symbols"]))
        with zipfile.ZipFile(runner.directory / "native-symbols.zip") as archive:
            self.assertIn("manifest.json", archive.namelist())
            self.assertEqual(b"line-symbols", archive.read("arm64-v8a/libblackbox.so"))

    def test_native_archive_rejects_wrong_build_id(self):
        runner = self.symbol_fixture()

        def identity(path):
            return {"build_id": "aaa" if path.read_bytes() == b"packaged" else "bbb", "has_debug_lines": True}

        with patch.object(runner, "elf", side_effect=identity), self.assertRaisesRegex(RuntimeError, "No matching line symbols"):
            runner.collect_symbols()

    def test_native_archive_rejects_stripped_symbol_candidates(self):
        runner = self.symbol_fixture()
        with patch.object(runner, "elf", return_value={"build_id": "aaa", "has_debug_lines": False}), self.assertRaisesRegex(RuntimeError, "No matching line symbols"):
            runner.collect_symbols()

    def test_all_skipped_device_suite_is_incomplete_not_passed(self):
        runner = self.runner()
        runner.report["phases"] = [{"name": "device-contracts", "status": "skipped", "seconds": 0}]
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(2, runner.finish())
        self.assertEqual("incomplete", runner.report["status"])

    def test_cancellation_is_reported_with_interrupt_exit_code(self):
        runner = self.runner()
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            runner.action("cancel", lambda: (_ for _ in ()).throw(KeyboardInterrupt()))
            self.assertEqual(130, runner.finish())
        self.assertTrue(runner.report["cancelled"])

    def device_fixture(self):
        runner = self.runner()
        runner.args.device = "explicit-device"
        runner.sdk = self.root / "SDK"
        adb = runner.sdk / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
        adb.parent.mkdir(parents=True)
        adb.write_bytes(b"placeholder; never executed")
        for kind, package in (("host", "com.nexbox.app"), ("host-tests", "com.nexbox.app.test")):
            apk = runner.directory / f"{kind}.apk"
            apk.write_bytes(b"expected-apk")
            runner.report["apks"].append({"kind": kind, "package": package, "file": apk.name, "sha256": report.sha256(apk)})
        return runner

    def test_device_hash_mismatch_never_launches_tests_or_replaces_apps(self):
        runner = self.device_fixture()
        calls = []

        def adb(command, **kwargs):
            calls.append(command)
            if command[-1] == "get-state":
                return "device"
            if command[-1] == "ro.build.version.sdk":
                return "35"
            if command[-1] in ("ro.product.cpu.abi", "ro.product.cpu.abilist"):
                return "arm64-v8a"
            if "pm" in command:
                return "package:/data/app/existing/base.apk"
            if "pull" in command:
                Path(command[-1]).write_bytes(b"different-existing-apk")
                return "pulled"
            self.fail(f"Unexpected ADB action: {command}")

        with patch.object(verify, "capture", side_effect=adb), patch.object(runner, "execute") as execute:
            with self.assertRaisesRegex(RuntimeError, "does not match this report"):
                runner.device_tests(runner.directory)
        execute.assert_not_called()
        self.assertFalse(any(token in {"install", "uninstall", "clear", "force-stop"} for command in calls for token in command))

    def test_x86_arm_translation_is_rejected_for_native_hook_tests(self):
        runner = self.device_fixture()
        runner.args.device_suite = "native"
        values = {"get-state": "device", "ro.build.version.sdk": "35", "ro.product.cpu.abi": "x86_64",
                  "ro.product.cpu.abilist": "x86_64,arm64-v8a"}
        with patch.object(verify, "capture", side_effect=lambda command, **kwargs: values[command[-1]]):
            with self.assertRaisesRegex(RuntimeError, "native ARM ART"):
                runner.device_tests(runner.directory)


if __name__ == "__main__":
    unittest.main()
