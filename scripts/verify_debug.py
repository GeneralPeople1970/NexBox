#!/usr/bin/env python3
"""Reproducible Debug checks, with local-only diagnostics and opt-in device tests.

Requires Python 3.11+ and JDK 21. Never installs/uninstalls an APK, clears device
data, changes application logging, or uploads device evidence.
"""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import queue
import re
import shlex
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
import uuid
import zipfile

from debug_report import (MODULES, build_failure_hint, decode_output, fresh_xml, gradle_errors, parse_abis,
                          parse_instrumentation, read_junit, readelf_identity,
                          safe_artifact, sha256, snapshot_xml, source_location)


ROOT = Path(__file__).resolve().parents[1]
CONTRACT_TESTS = ",".join((
    "com.nexbox.app.testing.DebugPackageContractTest",
    "com.nexbox.app.data.InstallReceiptParcelTest",
    "com.nexbox.app.data.UserServiceRecoveryTest",
    "top.niunaijun.blackbox.app.LauncherIntentTest",
))
NATIVE_TESTS = "top.niunaijun.blackbox.xposed.NativeHookIntegrationTest"
RUNNER = "androidx.test.runner.AndroidJUnitRunner"


def command_text(command: list[str]) -> str:
    return subprocess.list2cmdline(command) if os.name == "nt" else shlex.join(command)


def capture(command: list[str], *, env: dict | None = None, timeout: int = 30, cwd: Path | None = None) -> str:
    result = subprocess.run(command, cwd=cwd or ROOT, env=env, capture_output=True,
                            text=True, encoding="utf-8", errors="replace", timeout=timeout,
                            creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0)
    output = result.stdout + result.stderr
    if result.returncode:
        raise RuntimeError(f"{command_text(command)} exited {result.returncode}:\n{output[-6000:]}")
    return output.strip()


def source_state() -> dict:
    try:
        commit = capture(["git", "rev-parse", "HEAD"])
        changed = capture(["git", "status", "--porcelain", "--untracked-files=normal"])
        # Hash, do not publish the user's uncommitted source or environment.
        patch = capture(["git", "diff", "--no-ext-diff", "--no-textconv", "HEAD"])
        fingerprint = hashlib.sha256(patch.encode())
        names = capture(["git", "ls-files", "--others", "--exclude-standard", "-z"])
        for name in sorted(filter(None, names.split("\0"))):
            path = ROOT / name
            if path.is_file() and not path.is_symlink():
                fingerprint.update(name.encode())
                fingerprint.update(sha256(path).encode())
        return {"commit": commit, "dirty": bool(changed), "worktree_digest": fingerprint.hexdigest()}
    except (OSError, RuntimeError, subprocess.TimeoutExpired) as error:
        return {"commit": "unknown", "dirty": None, "error": str(error)}


def sdk_directory(env: dict) -> Path:
    local = ROOT / "local.properties"
    if local.is_file():
        match = re.search(r"(?m)^\s*sdk\.dir\s*=\s*(.+)$", local.read_text(encoding="utf-8"))
        if match:
            return Path(re.sub(r"\\([\\:= ])", r"\1", match.group(1).strip())).resolve()
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if env.get(key):
            return Path(env[key]).resolve()
    raise RuntimeError("Android SDK not configured. Set sdk.dir in local.properties or ANDROID_HOME.")


def stop_owned_process(process: subprocess.Popen) -> None:
    """Only stop this invocation's process tree, never shared Gradle/ADB services."""
    if process.poll() is not None:
        return
    if os.name == "nt":
        subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"],
                       capture_output=True, timeout=15, creationflags=subprocess.CREATE_NO_WINDOW)
        if process.poll() is None:
            process.kill()
        process.wait(timeout=10)
    else:
        os.killpg(process.pid, signal.SIGTERM)
        try:
            process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            os.killpg(process.pid, signal.SIGKILL)
            process.wait(timeout=10)


class Verification:
    def __init__(self, args: argparse.Namespace):
        self.args = args
        self.workspace = ROOT
        self.env = os.environ.copy()
        if args.java_home:
            self.env["JAVA_HOME"] = str(Path(args.java_home).resolve())
        if self.env.get("JAVA_HOME"):
            self.env["PATH"] = str(Path(self.env["JAVA_HOME"]) / "bin") + os.pathsep + self.env.get("PATH", "")
        run_id = dt.datetime.now(dt.timezone.utc).strftime("%Y%m%dT%H%M%SZ-") + uuid.uuid4().hex[:8]
        self.directory = ROOT / "build/debug-verification" / run_id
        self.directory.mkdir(parents=True, exist_ok=False)
        self.report = {
            "schema": 1, "run_id": run_id, "status": "running", "build_type": "debug",
            "workspace": str(self.workspace),
            "abis": parse_abis(args.abi), "source": source_state(), "phases": [],
            "unit_tests": {"status": "not_run"}, "device_tests": {"status": "not_run"},
            "apks": [], "native_symbols": [], "warnings": [],
        }
        self.sdk: Path | None = None
        self.readelf: Path | None = None
        self.gradle = ["cmd.exe", "/d", "/c", "gradlew.bat"] if os.name == "nt" else ["bash", "./gradlew"]
        self.gradle += ["--no-daemon", "--stacktrace", "--console=plain", "--continue", "--max-workers=2",
                        "-PnexboxAbis=" + ",".join(self.report["abis"])]
        self.checkpoint()

    def checkpoint(self) -> None:
        path = self.directory / "report.json"
        temporary = path.with_suffix(".json.tmp")
        temporary.write_text(json.dumps(self.report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        temporary.replace(path)

    def action(self, name: str, operation) -> bool:
        phase = {"name": name, "status": "running"}
        self.report["phases"].append(phase)
        self.checkpoint()
        started = time.monotonic()
        print(f"\n[{name}]", flush=True)
        try:
            operation()
            phase["status"] = "passed"
        except (Exception, KeyboardInterrupt) as error:
            phase.update(status="failed", error=f"{type(error).__name__}: {error}")
            if isinstance(error, KeyboardInterrupt):
                self.report["cancelled"] = True
            print(phase["error"], file=sys.stderr, flush=True)
        finally:
            phase["seconds"] = round(time.monotonic() - started, 2)
            self.checkpoint()
        return phase["status"] == "passed"

    def execute(self, name: str, command: list[str], timeout: int | None = None) -> dict:
        output_path = self.directory / f"{name}.txt"
        phase = {"name": name, "status": "running", "command": command,
                 "output": output_path.name, "raw_output": f"{name}.raw", "cwd": str(self.workspace)}
        self.report["phases"].append(phase)
        self.checkpoint()
        started = time.monotonic()
        process = None
        print(f"\n[{name}] {command_text(command)}", flush=True)
        try:
            process = subprocess.Popen(
                command, cwd=self.workspace, env=self.env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                text=False,
                start_new_session=os.name != "nt",
                creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0,
            )
            lines: queue.Queue = queue.Queue()

            def read_output():
                try:
                    for line in process.stdout:
                        lines.put(line)
                finally:
                    lines.put(None)

            reader = threading.Thread(target=read_output, daemon=True)
            reader.start()
            with output_path.open("w", encoding="utf-8") as output, (self.directory / phase["raw_output"]).open("wb") as raw:
                while True:
                    if time.monotonic() - started > (timeout or self.args.timeout):
                        raise TimeoutError(f"{name} exceeded {timeout or self.args.timeout}s; see {output_path.name}")
                    try:
                        line = lines.get(timeout=0.2)
                    except queue.Empty:
                        continue
                    if line is None:
                        break
                    raw.write(line)
                    raw.flush()
                    text = decode_output(line)
                    output.write(text)
                    output.flush()
                    print(text, end="", flush=True)
            phase["exit_code"] = process.wait(timeout=15)
            phase["status"] = "passed" if phase["exit_code"] == 0 else "failed"
        except (Exception, KeyboardInterrupt) as error:
            phase.update(status="failed", error=f"{type(error).__name__}: {error}", exit_code=-1)
            if not output_path.exists():
                output_path.write_text(phase["error"] + "\n", encoding="utf-8")
            if isinstance(error, KeyboardInterrupt):
                self.report["cancelled"] = True
            if process is not None:
                try:
                    stop_owned_process(process)
                except (OSError, subprocess.TimeoutExpired) as cleanup_error:
                    phase["error"] += f"; process cleanup: {cleanup_error}"
        finally:
            if process is not None and process.stdout is not None:
                process.stdout.close()
            phase["seconds"] = round(time.monotonic() - started, 2)
            output = output_path.read_text(encoding="utf-8") if output_path.exists() else ""
            phase["diagnostics"] = gradle_errors(output)
            phase["hint"] = build_failure_hint(output)
            self.checkpoint()
        return phase

    def snapshot_sources(self) -> None:
        # Separate ALL outputs, including hard-coded gallery paths and CMake staging.
        # Copying only tracked/non-ignored source avoids caches, APKs and signing keys.
        names = capture(["git", "ls-files", "--cached", "--others", "--exclude-standard", "-z"])
        destination = Path(tempfile.mkdtemp(prefix=".tmp_debug_", dir=ROOT))
        fingerprint = hashlib.sha256()
        count = 0
        for name in sorted(set(filter(None, names.split("\0")))):
            source = ROOT / name
            if source.name == "local.properties" or source.suffix in (".jks", ".keystore"):
                continue
            if not source.exists():  # Preserve tracked deletions in the current worktree.
                continue
            if source.is_symlink() or not source.resolve().is_relative_to(ROOT.resolve()):
                raise RuntimeError(f"Cannot safely snapshot source link: {name}")
            if not source.is_file():
                continue
            target = destination / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, target)
            fingerprint.update(name.encode())
            fingerprint.update(sha256(target).encode())
            count += 1
        # Never copy the user's signing credentials into diagnostic artifacts.
        sdk_value = str(self.sdk).replace("\\", "\\\\").replace(":", "\\:")
        (destination / "local.properties").write_text(f"sdk.dir={sdk_value}\n", encoding="utf-8")
        self.workspace = destination
        self.report.update(workspace=str(destination), source_snapshot_sha256=fingerprint.hexdigest(),
                           source_snapshot_files=count)
        print(f"Isolated source snapshot: {destination} ({count} files)", flush=True)

    def preflight(self) -> None:
        self.sdk = sdk_directory(self.env)
        self.report["toolchain"] = {"sdk": str(self.sdk), "python": sys.version.split()[0]}
        if self.args.reuse_build:
            return  # Reusing an APK needs ADB, not Java/NDK or a new compilation.
        java = shutil.which("java", path=self.env.get("PATH"))
        if not java:
            raise RuntimeError("JDK 21 not found. Pass --java-home <JDK-21-directory> or set JAVA_HOME.")
        version = capture([java, "-version"], env=self.env)
        match = re.search(r'version "(\d+)', version)
        if not match or int(match.group(1)) != 21:
            raise RuntimeError(f"This project requires JDK 21, but found:\n{version}")
        self.report["toolchain"]["java"] = version
        ndks = []
        for module in ("Bcore", "xposed-runtime"):
            config = (ROOT / module / "build.gradle").read_text(encoding="utf-8")
            ndks.extend(re.findall(r"ndkVersion\s+['\"]([^'\"]+)", config))
        compile_sdk = re.search(r"compileSdkVersion\s*=\s*(\d+)", (ROOT / "build.gradle").read_text()).group(1)
        if not any((self.sdk / "platforms" / name / "android.jar").is_file()
                   for name in (f"android-{compile_sdk}", f"android-{compile_sdk}.0")):
            raise RuntimeError(f"Missing Android SDK platform {compile_sdk}: install platforms;android-{compile_sdk}.0")
        for ndk in ndks:
            if not (self.sdk / "ndk" / ndk / "source.properties").is_file():
                raise RuntimeError(f"Missing NDK {ndk}: install ndk;{ndk}")
        cmake_config = (ROOT / "xposed-runtime/build.gradle").read_text()
        cmake = re.search(r"version\s+['\"]([\d.]+)['\"]", cmake_config).group(1)
        executable = ".exe" if os.name == "nt" else ""
        if not (self.sdk / "cmake" / cmake / "bin" / f"cmake{executable}").is_file():
            raise RuntimeError(f"Missing CMake {cmake}: install cmake;{cmake}")
        host = "windows-x86_64" if os.name == "nt" else "darwin-x86_64" if sys.platform == "darwin" else "linux-x86_64"
        self.readelf = self.sdk / "ndk" / ndks[-1] / "toolchains/llvm/prebuilt" / host / "bin" / f"llvm-readelf{executable}"
        if not self.readelf.is_file():
            raise RuntimeError(f"Missing native symbol inspection tool: {self.readelf}")
        self.report["toolchain"].update(ndks=ndks, cmake=cmake, compile_sdk=compile_sdk)

    def collect_junit(self, before: dict) -> None:
        modules = {}
        for module in MODULES:
            modules[module] = {"tests": 0, "failed": 0, "skipped": 0, "cases": [], "reports": []}
        for source in fresh_xml(self.workspace, before):
            module = source.relative_to(self.workspace).parts[0]
            target = self.directory / "junit" / module / source.name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, target)
            parsed = read_junit(target)
            for field in ("tests", "failed", "skipped"):
                modules[module][field] += parsed[field]
            for case in parsed["cases"]:
                case["source"] = source_location(self.workspace, case["stack"], case["class"])
                case["rerun"] = command_text(self.gradle + [f":{module}:testDebugUnitTest", "--rerun", "--tests",
                                                          case["class"] + "." + case["method"]])
            modules[module]["cases"].extend(parsed["cases"])
            modules[module]["reports"].append(target.relative_to(self.directory).as_posix())
        missing = [module for module, result in modules.items() if not result["tests"]]
        failed = sum(result["failed"] for result in modules.values())
        skipped = sum(result["skipped"] for result in modules.values())
        self.report["unit_tests"] = {"status": "failed" if failed or missing else "passed_with_skips" if skipped else "passed",
                                     "modules": modules, "missing_modules": missing}
        if missing:
            raise RuntimeError("No fresh completed JUnit cases for " + ", ".join(missing) + "; old XML is not evidence")
        if failed:
            raise RuntimeError(f"{failed} unit tests failed; see summary.md for class, method, stack and rerun command")
        unexecuted = [module for module, result in modules.items() if result["tests"] == result["skipped"]]
        if unexecuted:
            raise RuntimeError("Every test was skipped in " + ", ".join(unexecuted) + "; no executed coverage")

    def collect_apks(self) -> None:
        outputs = (("host", "app/build/outputs/apk/debug"),
                   ("host-tests", "app/build/outputs/apk/androidTest/debug"),
                   ("native-tests", "xposed-runtime/build/outputs/apk/androidTest/debug"))
        for kind, folder in outputs:
            source = self.workspace / folder
            metadata = json.loads((source / "output-metadata.json").read_text(encoding="utf-8"))
            if not metadata.get("elements") or "debug" not in metadata.get("variantName", "").lower():
                raise RuntimeError(f"Missing Debug APK metadata: {folder}")
            for element in metadata["elements"]:
                apk = safe_artifact(source, element["outputFile"])
                destination = self.directory / "apks" / kind / apk.name
                destination.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(apk, destination)
                self.report["apks"].append({"kind": kind, "package": metadata["applicationId"],
                                            "file": destination.relative_to(self.directory).as_posix(),
                                            "sha256": sha256(destination), "filters": element.get("filters", [])})

    def elf(self, path: Path) -> dict:
        return readelf_identity(capture([str(self.readelf), "--notes", "--sections", "--wide", str(path)], env=self.env))

    def collect_symbols(self) -> None:
        libraries = ("libblackbox.so", "libnexbox_xposed.so", "liblsplant.so")
        expected = {}
        with tempfile.TemporaryDirectory(prefix="native-check-", dir=self.directory) as temporary:
            for artifact in self.report["apks"]:
                if artifact["kind"] != "host":
                    continue
                with zipfile.ZipFile(self.directory / artifact["file"]) as apk:
                    for abi in self.report["abis"]:
                        for library in libraries:
                            entry = f"lib/{abi}/{library}"
                            if entry not in apk.namelist():
                                continue  # ABI-specific APKs do not contain the other ABI.
                            path = Path(temporary) / abi / library
                            path.parent.mkdir(parents=True, exist_ok=True)
                            path.write_bytes(apk.read(entry))
                            build_id = self.elf(path)["build_id"]
                            if not build_id:
                                raise RuntimeError(f"APK has no ELF build ID: {entry}")
                            if (abi, library) in expected and expected[abi, library] != build_id:
                                raise RuntimeError(f"Inconsistent APKs for {entry}; concurrent/stale build outputs")
                            expected[abi, library] = build_id
        for abi in self.report["abis"]:
            for library in libraries:
                if (abi, library) not in expected:
                    raise RuntimeError(f"Built APKs are missing {abi}/{library}")
        cache = {}
        with zipfile.ZipFile(self.directory / "native-symbols.zip", "w", zipfile.ZIP_DEFLATED) as archive:
            for (abi, library), build_id in expected.items():
                if library == "libblackbox.so":
                    candidates = (self.workspace / "Bcore/build/intermediates/cxx/Debug").rglob(library)
                elif library == "liblsplant.so":
                    candidates = (self.workspace / "xposed-runtime/.cxx/Debug").rglob("lsplant")
                else:
                    candidates = (self.workspace / "xposed-runtime/build/intermediates/cxx/Debug").rglob(library)
                match = None
                for candidate in candidates:
                    if abi not in candidate.parts or not candidate.is_file():
                        continue
                    if candidate not in cache:
                        cache[candidate] = self.elf(candidate)
                    identity = cache[candidate]
                    if identity["build_id"] == build_id and identity["has_debug_lines"]:
                        match = candidate
                        break
                if match is None:
                    raise RuntimeError(f"No matching line symbols for {abi}/{library} (build ID {build_id})")
                entry = f"{abi}/{library}"
                archive.write(match, entry)
                self.report["native_symbols"].append({"abi": abi, "library": library, "build_id": build_id,
                                                      "archive_entry": entry, "sha256": sha256(match)})
            archive.writestr("manifest.json", json.dumps({"run_id": self.report["run_id"],
                                                          "apks": self.report["apks"],
                                                          "symbols": self.report["native_symbols"]}, indent=2))

    def device_tests(self, base: Path) -> None:
        adb = self.sdk / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
        if not adb.is_file():
            raise RuntimeError("ADB not found: install Android SDK platform-tools")
        prefix = [str(adb), "-s", self.args.device]
        if capture(prefix + ["get-state"]) != "device":
            raise RuntimeError("The explicitly selected device is not connected and authorized")
        api = capture(prefix + ["shell", "getprop", "ro.build.version.sdk"])
        abi = capture(prefix + ["shell", "getprop", "ro.product.cpu.abi"])
        supported = capture(prefix + ["shell", "getprop", "ro.product.cpu.abilist"]).split(",")
        self.report["device_tests"] = {"status": "running", "serial": self.args.device, "sdk": api,
                                       "abi": abi, "suites": {}}
        if not api.isdigit() or int(api) < 31:
            raise RuntimeError(f"Android 12/API 31+ is required; device reports {api}")
        if not any(item in supported for item in self.report["abis"]):
            raise RuntimeError("Device ABI does not match the selected APKs")
        suites = ["contracts", "native"] if self.args.device_suite == "both" else [self.args.device_suite]
        if "native" in suites and abi not in ("armeabi-v7a", "arm64-v8a"):
            raise RuntimeError("Native Hook tests require native ARM ART, not x86 ARM translation")
        kinds = {"host", "host-tests"} if "contracts" in suites else set()
        if "native" in suites:
            kinds.add("native-tests")
        # Read-only provenance check: never replace a user's existing installation.
        for kind in sorted(kinds):
            artifacts = [item for item in self.report["apks"] if item["kind"] == kind]
            if not artifacts:
                raise RuntimeError(f"Report has no {kind} APK")
            for artifact in artifacts:
                if sha256(safe_artifact(base, artifact["file"])) != artifact["sha256"]:
                    raise RuntimeError(f"Saved APK changed since verification: {artifact['file']}")
            package = artifacts[0]["package"]
            if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_.]+", package):
                raise RuntimeError("Invalid package ID in APK metadata")
            installed = capture(prefix + ["shell", "pm", "path", package])
            paths = re.findall(r"^package:(/[^\r\n]+\.apk)$", installed, re.MULTILINE)
            if len(paths) != 1:
                raise RuntimeError(f"Install the matching {package} APK yourself first (split installs are unsupported); no installation was changed")
            with tempfile.TemporaryDirectory(prefix="installed-check-", dir=self.directory) as temporary:
                target = Path(temporary) / "installed.apk"
                capture(prefix + ["pull", paths[0], str(target)], timeout=120)
                if sha256(target) not in {item["sha256"] for item in artifacts}:
                    raise RuntimeError(f"Installed {package} does not match this report. Check APK/signature before replacing it; never uninstall to bypass a mismatch")
        for suite in suites:
            kind = "host-tests" if suite == "contracts" else "native-tests"
            package = next(item["package"] for item in self.report["apks"] if item["kind"] == kind)
            classes = CONTRACT_TESTS if suite == "contracts" else NATIVE_TESTS
            command = prefix + ["shell", "am", "instrument", "-w", "-r", "-e", "class", classes, f"{package}/{RUNNER}"]
            phase = self.execute(f"device-{suite}", command, timeout=self.args.device_timeout)
            parsed = parse_instrumentation((self.directory / phase["output"]).read_text(encoding="utf-8"), phase["exit_code"])
            for case in parsed["cases"]:
                case["source"] = source_location(ROOT, case["stack"], case["class"])
                case["rerun"] = command_text(prefix + ["shell", "am", "instrument", "-w", "-r", "-e", "class",
                                                      case["class"] + "#" + case["method"], f"{package}/{RUNNER}"])
            phase["status"] = parsed["status"]
            self.report["device_tests"]["suites"][suite] = parsed
            self.checkpoint()
            if self.report.get("cancelled"):
                break
        results = self.report["device_tests"]["suites"].values()
        status = "failed" if any(item["status"] == "failed" for item in results) else "skipped" if all(item["status"] == "skipped" for item in results) else "passed_with_skips" if any(item["skipped"] for item in results) else "passed"
        self.report["device_tests"]["status"] = status
        if status == "failed":
            raise RuntimeError("Device tests failed or did not complete; see per-suite output and summary.md")

    def reuse(self) -> Path:
        path = Path(self.args.reuse_build).resolve()
        old = json.loads(path.read_text(encoding="utf-8"))
        if old.get("schema") != 1 or old.get("build_type") != "debug" or not old.get("apks"):
            raise RuntimeError("--reuse-build must reference a Debug verification report with saved APKs")
        if not any(item["name"] == "snapshot-apks" and item["status"] == "passed" for item in old["phases"]):
            raise RuntimeError("Referenced run did not complete its APK snapshot")
        self.report.update(abis=old["abis"], apks=old["apks"], build_source=old["source"],
                           reused_build=str(path), artifact_base=str(path.parent),
                           native_symbols=old.get("native_symbols", []))
        return path.parent

    def finish(self) -> int:
        after = source_state()
        self.report["source_after"] = after
        if after != self.report["source"]:
            self.report["warnings"].append("Working tree changed during verification; results identify the saved APKs, not an atomic final-source snapshot")
        self.report["status"] = "failed" if any(item["status"] == "failed" for item in self.report["phases"]) else "passed"
        if self.report["status"] == "passed":
            if any(item["status"] == "skipped" for item in self.report["phases"]):
                self.report["status"] = "incomplete"
            elif self.report["unit_tests"]["status"] == "passed_with_skips" or self.report["device_tests"]["status"] == "passed_with_skips":
                self.report["status"] = "passed_with_skips"
        if self.report["device_tests"]["status"] == "running":
            self.report["device_tests"]["status"] = "failed"
        lines = [f"# Debug verification: {self.report['status']}", "",
                 f"Run: `{self.report['run_id']}`", f"Commit: `{self.report['source']['commit']}`",
                 f"Reproduce in workspace: `{self.report['workspace']}`",
                 f"Dirty worktree: `{self.report['source']['dirty']}`; ABI: `{','.join(self.report['abis'])}`", "",
                 f"Device tests: **{self.report['device_tests']['status']}**. Building test APKs is not device execution.", "",
                 "| Phase | Result | Seconds | Evidence |", "| --- | --- | ---: | --- |"]
        for phase in self.report["phases"]:
            evidence = f"[{phase['output']}]({phase['output']})" if phase.get("output") else "report.json"
            lines.append(f"| {phase['name']} | {phase['status']} | {phase.get('seconds', 0)} | {evidence} |")
        for phase in self.report["phases"]:
            if phase["status"] != "failed":
                continue
            lines += ["", f"## Failed phase: {phase['name']}", "", "```text",
                      phase.get("error", "\n".join(phase.get("diagnostics", [])) or "See complete command output"), "```"]
            if phase.get("command"):
                lines += ["", f"Reproduce in `{phase['cwd']}`:", "", "```text", command_text(phase["command"]), "```"]
            if phase.get("hint"):
                lines += ["", phase["hint"]]
        groups = {**self.report["unit_tests"].get("modules", {}),
                  **self.report["device_tests"].get("suites", {})}
        for name, result in groups.items():
            lines += ["", f"## {name}: {result['tests']} tests, {result['failed']} failed, {result['skipped']} skipped", ""]
            for case in result["cases"]:
                if case["status"] != "failed":
                    continue
                lines += [f"### {case['class']}#{case['method']}", ""]
                if case.get("source"):
                    location = case["source"]
                    lines += [f"Source: `{location['file']}:{location['line']}`", ""]
                lines += ["```text", (case["stack"] or case["message"])[:16000], "```", "", "Rerun:", "",
                          "```text", case.get("rerun", "See runner output"), "```", ""]
            for error in result.get("errors", []):
                lines += [f"Runner error: {error}", ""]
        if self.report["native_symbols"]:
            archive = str(Path(self.report["artifact_base"]) / "native-symbols.zip") if self.report.get("artifact_base") else "native-symbols.zip"
            lines += ["", "## Native symbols", "", f"`{archive}` contains line symbols matched to APK ELF build IDs.",
                      "Prebuilt Dobby/libc++ and system libraries are not claimed to have source symbols.", ""]
            lines += [f"- `{item['abi']}/{item['library']}`: `{item['build_id']}`" for item in self.report["native_symbols"]]
        for warning in self.report["warnings"]:
            lines += ["", f"Warning: {warning}"]
        lines += ["", "Device evidence stays local. No APK was installed/uninstalled, no app data was cleared, and application logging settings were not changed.", ""]
        summary = "\n".join(lines)
        (self.directory / "summary.md").write_text(summary, encoding="utf-8")
        self.checkpoint()
        # Only build-time evidence enters CI; explicit device runs never auto-publish.
        if self.env.get("GITHUB_STEP_SUMMARY") and not self.args.device:
            with Path(self.env["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as stream:
                stream.write(summary[:200000])
        print(f"\nDebug verification {self.report['status']}; device tests {self.report['device_tests']['status']}")
        print(f"Report: {self.directory / 'summary.md'}", flush=True)
        return 130 if self.report.get("cancelled") else 1 if self.report["status"] == "failed" else 2 if self.report["status"] == "incomplete" else 0

    def run(self) -> int:
        if not self.action("preflight", self.preflight):
            return self.finish()
        if self.args.reuse_build:
            base = []
            if self.action("reuse-build", lambda: base.append(self.reuse())):
                self.action("device-checks", lambda: self.device_tests(base[0]))
            return self.finish()
        if self.args.isolated and not self.action("source-snapshot", self.snapshot_sources):
            return self.finish()
        before = snapshot_xml(self.workspace)
        tasks = [item for module in MODULES for item in (f":{module}:testDebugUnitTest", "--rerun")]
        self.execute("unit-tests", self.gradle + tasks)
        if self.report.get("cancelled"):
            return self.finish()
        self.action("junit-results", lambda: self.collect_junit(before))
        if self.report.get("cancelled"):
            return self.finish()
        build = self.execute("build-test-apks", self.gradle + [":app:assembleDebug", ":app:assembleDebugAndroidTest",
                                                               ":xposed-runtime:assembleDebugAndroidTest"])
        if self.report.get("cancelled"):
            return self.finish()
        if build["status"] == "passed" and self.action("snapshot-apks", self.collect_apks):
            self.action("native-symbols", self.collect_symbols)
            if self.report.get("cancelled"):
                return self.finish()
            if self.args.device:
                self.action("device-checks", lambda: self.device_tests(self.directory))
        return self.finish()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    if sys.version_info < (3, 11):
        parser.error("Python 3.11+ is required for this verification tool")
    parser.add_argument("--abi", default="arm64-v8a", help="arm64-v8a (default), armeabi-v7a, all, or comma-separated ABIs")
    parser.add_argument("--java-home", help="JDK 21 directory; only affects subprocesses of this run")
    parser.add_argument("--isolated", action="store_true", help="Build a retained source snapshot in .tmp_debug_*; avoid other sessions' outputs")
    parser.add_argument("--timeout", type=int, default=1800, help="Timeout in seconds per Gradle invocation")
    parser.add_argument("--device", help="Explicit ADB serial; opt-in tests of already installed, hash-matching APKs")
    parser.add_argument("--device-suite", choices=("contracts", "native", "both"), default="contracts")
    parser.add_argument("--device-timeout", type=int, default=300)
    parser.add_argument("--reuse-build", help="Existing report.json; use with --device to avoid rebuilding installed APKs")
    args = parser.parse_args()
    try:
        parse_abis(args.abi)
    except ValueError as error:
        parser.error(str(error))
    if args.reuse_build and not args.device:
        parser.error("--reuse-build requires an explicit --device serial")
    if args.reuse_build and args.isolated:
        parser.error("--isolated builds a new snapshot and cannot be combined with --reuse-build")
    if args.timeout < 1 or args.device_timeout < 1:
        parser.error("Timeouts must be positive")
    return Verification(args).run()


if __name__ == "__main__":
    sys.exit(main())
