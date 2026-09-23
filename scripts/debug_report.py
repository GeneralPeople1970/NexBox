"""Readers for build/test evidence. No Android runtime or logging dependencies."""

from __future__ import annotations

import hashlib
import locale
import re
import xml.etree.ElementTree as ET
from pathlib import Path


MODULES = ("app", "Bcore", "xposed-runtime")
ABIS = ("armeabi-v7a", "arm64-v8a")


def decode_output(data: bytes, fallback: str | None = None) -> str:
    try:
        return data.decode("utf-8")
    except UnicodeDecodeError:
        # javac/native tools can still emit the Windows system code page.
        return data.decode(fallback or locale.getencoding(), errors="replace")


def parse_abis(value: str) -> list[str]:
    values = list(ABIS) if value == "all" else value.split(",")
    values = list(dict.fromkeys(item.strip() for item in values))
    if not values or any(item not in ABIS for item in values):
        raise ValueError("ABI must be arm64-v8a, armeabi-v7a, all, or their comma-separated list")
    return values


def sha256(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def snapshot_xml(root: Path) -> dict[str, tuple[int, int, str]]:
    """Fingerprint old results; never delete them or mistake them for this run."""
    return {
        str(path): (path.stat().st_mtime_ns, path.stat().st_size, sha256(path))
        for module in MODULES
        for path in (root / module / "build/test-results/testDebugUnitTest").glob("TEST-*.xml")
    }


def fresh_xml(root: Path, before: dict) -> list[Path]:
    return [Path(path) for path, value in snapshot_xml(root).items() if before.get(path) != value]


def read_junit(path: Path) -> dict:
    try:
        tree = ET.parse(path).getroot()
    except (ET.ParseError, OSError) as error:
        raise ValueError(f"Cannot read JUnit report {path}: {error}") from error
    if tree.tag not in {"testsuite", "testsuites"}:
        raise ValueError(f"Not a JUnit report: {path.name}")
    cases = []
    for case in tree.iter("testcase"):
        problem = case.find("failure")
        if problem is None:
            problem = case.find("error")
        status = "failed" if problem is not None else "skipped" if case.find("skipped") is not None else "passed"
        cases.append({
            "class": case.get("classname", tree.get("name", "unknown")),
            "method": case.get("name", "unknown"),
            "status": status,
            "message": problem.get("message", "") if problem is not None else "",
            "stack": (problem.text or "").strip() if problem is not None else "",
        })
    # A suite-level initialization failure must not turn into '0 tests passed'.
    reported_problems = sum(int(suite.get("failures", "0")) + int(suite.get("errors", "0"))
                            for suite in tree.iter("testsuite"))
    if reported_problems and not any(case["status"] == "failed" for case in cases):
        raise ValueError(f"JUnit reports {reported_problems} errors without failed test cases: {path.name}")
    return {"tests": len(cases), "failed": sum(c["status"] == "failed" for c in cases),
            "skipped": sum(c["status"] == "skipped" for c in cases), "cases": cases}


def parse_instrumentation(output: str, exit_code: int) -> dict:
    """adb may exit 0 even on assertions, process crashes, or an empty selection."""
    cases, bundle, last_key = [], {}, None
    active = None
    final_code = None
    expected = 0
    infrastructure = []
    for line in output.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, separator, value = line[len("INSTRUMENTATION_STATUS: "):].partition("=")
            if separator:
                bundle[key] = value
                last_key = key
                if key == "numtests" and value.isdigit():
                    expected = max(expected, int(value))
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            code = int(line.rsplit(": ", 1)[1])
            identity = {"class": bundle.get("class", "unknown"), "method": bundle.get("test", "unknown")}
            if code == 1:
                active = identity
            elif code in (0, -1, -2, -3, -4):
                if "test" not in bundle and active:
                    identity = active
                if identity["method"] == "unknown" or identity["class"] == "unknown":
                    infrastructure.append("Unattributed test completion; class/method is missing")
                status = "passed" if code == 0 else "skipped" if code in (-3, -4) else "failed"
                cases.append({**identity, "status": status, "stack": bundle.get("stack", ""),
                              "message": bundle.get("stack", bundle.get("stream", "")).strip()})
                active = None
            else:
                infrastructure.append(f"Unexpected instrumentation status code: {code}")
            bundle, last_key = {}, None
        elif line.startswith("INSTRUMENTATION_CODE: "):
            final_code = int(line.rsplit(": ", 1)[1])
            last_key = None
        elif line.startswith(("INSTRUMENTATION_FAILED:", "INSTRUMENTATION_ABORTED:")):
            infrastructure.append(line)
            last_key = None
        elif line.startswith("INSTRUMENTATION_RESULT: "):
            if "shortMsg=" in line:
                infrastructure.append(line)
            last_key = None
        elif last_key:
            bundle[last_key] += "\n" + line
    if exit_code:
        infrastructure.append(f"adb exited with {exit_code}")
    if final_code != -1:
        infrastructure.append(f"Missing successful runner completion (code={final_code})")
    if not cases:
        infrastructure.append("No completed test cases; an empty selection is not a pass")
    if active:
        infrastructure.append(f"Test did not finish: {active['class']}#{active['method']}")
    if expected and len(cases) != expected:
        infrastructure.append(f"Runner announced {expected} tests but completed {len(cases)}")
    failed = sum(case["status"] == "failed" for case in cases)
    skipped = sum(case["status"] == "skipped" for case in cases)
    return {"status": "failed" if failed or infrastructure else "skipped" if skipped == len(cases) else "passed_with_skips" if skipped else "passed",
            "tests": len(cases), "failed": failed, "skipped": skipped, "cases": cases,
            "active_test": active, "errors": infrastructure}


def gradle_errors(output: str) -> list[str]:
    patterns = (r"^Execution failed for task ", r"^> Task .* FAILED$", r"^e: ",
                r"^.+\.(?:java|kt|cpp|c|h):\d+(?::\d+)?: (?:fatal )?error:",
                r"^CMake Error", r"^Caused by: ", r"^\* What went wrong:")
    lines = output.splitlines()
    result = []
    for index, line in enumerate(lines):
        if any(re.search(pattern, line) for pattern in patterns):
            excerpt = "\n".join(lines[index:index + (4 if line == "* What went wrong:" else 1)])
            if excerpt not in result:
                result.append(excerpt)
    return result[:30]


def build_failure_hint(output: str) -> str | None:
    if "New files were found." in output or "used by another process" in output:
        return ("Build outputs are being modified or held open by another process. "
                "Rerun verify_debug.py with --isolated; do not delete shared caches or kill another session.")
    return None


def source_location(root: Path, stack: str, class_name: str = "") -> dict | None:
    frames = re.findall(r"at ([\w.$]+)\.\S+\(([^():]+\.(?:kt|java)):(\d+)\)", stack)
    # Prefer the failing assertion/test frame over framework internals.
    frames.sort(key=lambda frame: not frame[0].startswith(class_name) if class_name else False)
    for owner, filename, line in frames:
        package = owner.split("$")[0].rsplit(".", 1)[0].replace(".", "/")
        for module in MODULES:
            for source_set in ("testDebug", "test", "androidTest", "debug", "main"):
                for language in ("java", "kotlin"):
                    path = root / module / "src" / source_set / language / package / filename
                    if path.is_file():
                        return {"file": path.relative_to(root).as_posix(), "line": int(line)}
    return None


def readelf_identity(output: str) -> dict:
    match = re.search(r"Build ID:\s*([a-fA-F0-9]+)", output)
    return {"build_id": match.group(1).lower() if match else None,
            "has_debug_lines": bool(re.search(r"\s\.debug_line\s", output))}


def safe_artifact(base: Path, relative: str) -> Path:
    path = (base / relative).resolve()
    if not path.is_relative_to(base.resolve()) or not path.is_file():
        raise ValueError(f"Missing artifact or path outside its report directory: {relative}")
    return path
