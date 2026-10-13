#!/usr/bin/env python3
"""Collect three certificate-pinned Release APKs and prepare notes without publishing anything."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
from urllib.parse import quote
import zipfile


ARM_ABIS = {"armeabi-v7a", "arm64-v8a"}
ARCHITECTURES = ARM_ABIS | {"universal"}
BUILD_TYPES = ("release",)
FEATURE_NOTES_FILE = "release-notes.json"
SIGNING_MODE = "shared-persistent-key"
SIGNING_CERTIFICATE_PATH = Path(__file__).resolve().parents[2] / "gradle/signing-certificate.sha256"


def environment(name: str) -> str:
    value = os.environ.get(name, "")
    if not value or "\n" in value or "\r" in value:
        raise ValueError(f"Missing or invalid CI environment variable: {name}")
    return value


def version_name(value: str) -> str:
    if not isinstance(value, str) or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._+-]*", value):
        raise ValueError("versionName is not safe for filenames and Git tags")
    return value


def run_identity() -> tuple[str, int]:
    run_id = environment("GITHUB_RUN_ID")
    attempt = environment("GITHUB_RUN_ATTEMPT")
    if not re.fullmatch(r"[1-9][0-9]*", run_id) or not re.fullmatch(r"[1-9][0-9]*", attempt):
        raise ValueError("Invalid GitHub run identity")
    return run_id, int(attempt)


def output(**values: str) -> None:
    with Path(environment("GITHUB_OUTPUT")).open("a", encoding="utf-8") as stream:
        for name, value in values.items():
            if "\n" in value or "\r" in value:
                raise ValueError(f"Invalid workflow output: {name}")
            stream.write(f"{name}={value}\n")


def command(*args: str) -> str:
    return subprocess.run(args, check=True, stdout=subprocess.PIPE, text=True, encoding="utf-8").stdout.strip()


def sha256(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def certificate_digest(value: object) -> str:
    if not isinstance(value, str) or not re.fullmatch(r"[0-9a-f]{64}", value):
        raise ValueError("Invalid APK signing certificate SHA-256 digest")
    return value


def pinned_signing_certificate() -> str:
    if not SIGNING_CERTIFICATE_PATH.is_file() or SIGNING_CERTIFICATE_PATH.is_symlink():
        raise ValueError("Missing regular signing certificate pin file")
    contents = SIGNING_CERTIFICATE_PATH.read_bytes().decode("ascii")
    return certificate_digest(contents.removesuffix("\n"))


def validate_signing_certificate(value: object) -> str:
    certificate = certificate_digest(value)
    if certificate != pinned_signing_certificate():
        raise ValueError("APK signing certificate does not match gradle/signing-certificate.sha256")
    return certificate


def apk_names(version: str) -> set[str]:
    return {f"NexBox-{version}-{abi}-{kind}.apk" for kind in BUILD_TYPES for abi in ARCHITECTURES}


def validate_native_abis(apk: Path, abi: str) -> None:
    expected = ARM_ABIS if abi == "universal" else {abi}
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
    # CI collection must enforce the same host-only boundary as local APK verification.
    # A retired guest gallery must never be reintroduced as an embedded install payload.
    nested_apks = [name for name in names if name.lower().endswith(".apk")]
    if nested_apks:
        raise ValueError(f"Unexpected nested APK payloads in {apk.name}: {nested_apks}")
    native_abis = {name.split("/")[1] for name in names
                   if name.startswith("lib/") and name.endswith(".so") and len(name.split("/")) == 3}
    if native_abis != expected or any(f"lib/{item}/libnexbox.so" not in names for item in expected):
        raise ValueError(f"Native libraries do not match the APK architecture: {apk.name}")


def collect(apk_root: Path, output_dir: Path, mapping: Path) -> None:
    entries = dispatch_feature_notes()
    apks = []
    versions = set()
    codes = set()
    for kind in BUILD_TYPES:
        directory = apk_root / kind
        metadata = json.loads((directory / "output-metadata.json").read_text(encoding="utf-8"))
        if metadata.get("applicationId") != "com.nexbox.app" or metadata.get("variantName") != kind:
            raise ValueError(f"Unexpected {kind} host APK metadata")
        elements = metadata.get("elements", [])
        if len(elements) != 3:
            raise ValueError(f"Expected three APKs for {kind}")
        seen = set()
        for element in elements:
            version = version_name(element["versionName"])
            versions.add(version)
            code = element["versionCode"]
            if type(code) is not int or code < 1:
                raise ValueError("Invalid versionCode")
            codes.add(code)
            filters = element.get("filters", [])
            if len(filters) > 1 or any(item.get("filterType") != "ABI" for item in filters):
                raise ValueError("Unexpected APK filters")
            abi = filters[0]["value"] if filters else "universal"
            filename = f"NexBox-{version}-{abi}-{kind}.apk"
            if abi not in ARCHITECTURES or abi in seen or element["outputFile"] != filename:
                raise ValueError("Unexpected, duplicate or misnamed APK output")
            seen.add(abi)
            apk = directory / filename
            if not apk.is_file() or apk.is_symlink() or apk.stat().st_size == 0:
                raise ValueError(f"Missing, empty or symlinked APK: {filename}")
            validate_native_abis(apk, abi)
            apks.append(apk)
        if seen != ARCHITECTURES or set(directory.glob("*.apk")) != {apk for apk in apks if apk.parent == directory}:
            raise ValueError(f"Unexpected extra or missing {kind} APKs")
    if len(versions) != 1 or len(codes) != 1:
        raise ValueError("Release APKs disagree on versionName/versionCode")
    version = versions.pop()
    if not mapping.is_file() or mapping.is_symlink() or mapping.stat().st_size == 0:
        raise ValueError("Release obfuscation mapping is missing or empty")
    with mapping.open(encoding="utf-8") as stream:
        if any(line.startswith(("com.nexbox.gallery.",
                                "com.nexbox.app.view.gallery.NexBoxGuestGalleryInstaller")) for line in stream):
            raise ValueError("Removed guest gallery implementation is still in the release mapping")
    certificate = validate_signing_certificate(environment("SIGNING_CERT_SHA256"))
    run_id, attempt = run_identity()
    commit = environment("GITHUB_SHA")
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise ValueError("Invalid source commit")
    mapping_name = f"NexBox-{version}-mapping-release.txt"
    info = {
        "schema_version": 1, "version": version, "version_code": codes.pop(),
        "commit": commit, "ref": environment("GITHUB_REF"),
        "repository": environment("GITHUB_REPOSITORY"), "run_id": run_id, "build_attempt": attempt,
        "run_url": f"{environment('GITHUB_SERVER_URL')}/{environment('GITHUB_REPOSITORY')}/actions/runs/{run_id}",
        "build_types": list(BUILD_TYPES), "architectures": sorted(ARCHITECTURES),
        "signing": SIGNING_MODE, "certificate_sha256": certificate,
        "tests": "not-run", "device_tests": "not-run",
        "apks": sorted(apk_names(version)), "mapping": mapping_name,
    }
    if output_dir.exists() and any(output_dir.iterdir()):
        raise ValueError("Output directory must be empty; refusing to mix stale build artifacts")
    output_dir.mkdir(parents=True, exist_ok=True)
    for apk in apks:
        shutil.copy2(apk, output_dir / apk.name)
    shutil.copy2(mapping, output_dir / mapping_name)
    (output_dir / FEATURE_NOTES_FILE).write_text(
        json.dumps(entries, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    (output_dir / "BUILD-INFO.json").write_text(json.dumps(info, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    text = [f"Version: {version}", f"Version code: {info['version_code']}", f"Commit: {commit}",
            f"Ref: {info['ref']}", "Build types: release", "Architectures: arm64-v8a,armeabi-v7a,universal",
            "Signing: pinned persistent NexBox key shared by local/CI Debug and Release builds",
            "Compatibility: installations signed with retired keys cannot be updated in place",
            "Debug and Release retain their own debugging features and optimization settings",
            f"Certificate SHA-256: {certificate}", "Release: optimization and obfuscation enabled",
            f"Tests: {info['tests']}", "Device tests: not-run",
            f"Run ID: {run_id}", f"Build attempt: {attempt}", f"Run: {info['run_url']}"]
    (output_dir / "BUILD-INFO.txt").write_text("\n".join(text) + "\n", encoding="utf-8")
    checksums = [f"{sha256(path)}  {path.name}\n" for path in sorted(output_dir.iterdir())]
    (output_dir / "SHA256SUMS").write_text("".join(checksums), encoding="utf-8")
    output(version=version, artifact_name=f"NexBox-{version}-release-{run_id}-{attempt}", build_attempt=str(attempt))


def validate_bundle(bundle_dir: Path, version: str, commit: str, run_id: str, build_attempt: int) -> dict:
    mapping_name = f"NexBox-{version}-mapping-release.txt"
    expected = apk_names(version) | {mapping_name, "BUILD-INFO.json", "BUILD-INFO.txt", FEATURE_NOTES_FILE}
    if {path.name for path in bundle_dir.iterdir()} != expected | {"SHA256SUMS"}:
        raise ValueError("The complete three-APK Release bundle and all metadata must be present")
    if any(not path.is_file() or path.is_symlink() for path in bundle_dir.iterdir()):
        raise ValueError("Release attachments must be regular files")
    checked = set()
    for line in (bundle_dir / "SHA256SUMS").read_text(encoding="utf-8").splitlines():
        digest, separator, name = line.partition("  ")
        if not separator or not re.fullmatch(r"[0-9a-f]{64}", digest) or name not in expected or name in checked:
            raise ValueError("Invalid, duplicate or unsafe checksum entry")
        if sha256(bundle_dir / name) != digest:
            raise ValueError(f"Attachment checksum mismatch: {name}")
        checked.add(name)
    if checked != expected:
        raise ValueError("Checksums do not cover every release attachment")
    feature_notes(json.loads((bundle_dir / FEATURE_NOTES_FILE).read_text(encoding="utf-8")))
    info = json.loads((bundle_dir / "BUILD-INFO.json").read_text(encoding="utf-8"))
    if not isinstance(info, dict):
        raise ValueError("Build provenance must be a JSON object")
    validate_signing_certificate(info.get("certificate_sha256"))
    required = {"schema_version": 1, "version": version, "commit": commit, "run_id": run_id,
                "build_attempt": build_attempt, "repository": environment("GITHUB_REPOSITORY"),
                "ref": "refs/heads/main", "build_types": list(BUILD_TYPES),
                "architectures": sorted(ARCHITECTURES), "signing": SIGNING_MODE,
                "tests": "not-run", "device_tests": "not-run",
                "apks": sorted(apk_names(version)), "mapping": mapping_name}
    if any(info.get(key) != value for key, value in required.items()):
        raise ValueError("Downloaded provenance does not match the expected build")
    return info


def previous_release(repository: str, commit: str) -> str | None:
    published = command("gh", "api", "--paginate", f"repos/{repository}/releases?per_page=100",
                        "--jq", ".[] | select(.draft == false) | .tag_name").splitlines()
    reachable = set(command("git", "for-each-ref", f"--merged={commit}",
                            "--format=%(refname:strip=2)", "refs/tags/").splitlines())
    nearest = None
    distance = None
    for tag in published:
        if tag not in reachable or not re.fullmatch(r"v[0-9][A-Za-z0-9._+-]*", tag):
            continue
        count = int(command("git", "rev-list", "--count", f"refs/tags/{tag}..{commit}"))
        if distance is None or count < distance:
            nearest, distance = tag, count
        if count == 0:
            break
    return nearest


def markdown_text(value: str) -> str:
    value = " ".join(value.split())[:240]
    for character in "\\`*_[]<>":
        value = value.replace(character, "\\" + character)
    return value.replace("@", "@\u200b")


def feature_notes(entries: object) -> dict[str, tuple[str, str]]:
    if not isinstance(entries, list):
        raise ValueError("Feature notes must be a list of bilingual entries")
    result = {}
    for entry in entries:
        if not isinstance(entry, dict) or set(entry) != {"id", "zh", "en"}:
            raise ValueError("Each feature note must contain exactly id, zh and en")
        identifier = entry["id"]
        if not isinstance(identifier, str) or not re.fullmatch(r"[a-z0-9][a-z0-9._-]{0,99}", identifier):
            raise ValueError("Invalid feature note id")
        if identifier in result:
            raise ValueError(f"Duplicate feature note id: {identifier}")
        for language in ("zh", "en"):
            text = entry[language]
            if not isinstance(text, str) or not text.strip() or len(text) > 240 or "\n" in text or "\r" in text:
                raise ValueError(f"Feature note {identifier} needs a short, single-line {language} description")
        result[identifier] = (entry["zh"], entry["en"])
    return result


def dispatch_feature_notes() -> list[dict[str, str]]:
    raw = os.environ.get("NEXBOX_RELEASE_NOTES", "").strip()
    entries = json.loads(raw) if raw else []
    feature_notes(entries)
    return entries


def notes(bundle_dir: Path) -> None:
    if environment("GITHUB_REF") != "refs/heads/main" or environment("GITHUB_EVENT_NAME") != "workflow_dispatch":
        raise ValueError("Test releases require a manual run from main")
    version = version_name(environment("NEXBOX_VERSION"))
    commit = environment("GITHUB_SHA")
    if command("git", "rev-parse", "HEAD") != commit:
        raise ValueError("Checked-out source does not match the build commit")
    run_id, attempt = run_identity()
    build_attempt = int(environment("NEXBOX_BUILD_ATTEMPT"))
    if not 1 <= build_attempt <= attempt:
        raise ValueError("Invalid source build attempt")
    validate_bundle(bundle_dir, version, commit, run_id, build_attempt)
    tag = f"v{version}-test.{run_id}.{attempt}"
    command("git", "check-ref-format", f"refs/tags/{tag}")
    tag_status = subprocess.run(["git", "show-ref", "--verify", "--quiet", f"refs/tags/{tag}"], check=False).returncode
    if tag_status != 1:
        raise ValueError("Test tag already exists or could not be checked; refusing to overwrite it")
    repository = environment("GITHUB_REPOSITORY")
    repository_url = f"{environment('GITHUB_SERVER_URL')}/{repository}"
    previous = previous_release(repository, commit)
    revision_range = f"refs/tags/{previous}..{commit}" if previous else commit
    total = int(command("git", "rev-list", "--count", revision_range))
    # Use the checksummed notes from this build, including publication-only retries.
    changes = list(feature_notes(json.loads(
        (bundle_dir / FEATURE_NOTES_FILE).read_text(encoding="utf-8"))).values())
    if not changes:
        if total == 0:
            changes = [("与上一版本相同，本次仅重新打包或发布。",
                        "Same source as the previous release; this is a rebuild or republication.")]
        else:
            changes = [("本次更新未提供新的功能说明。", "No new feature notes were provided for this update.")]
    lines = [f"# NexBox {version}", "", "## 更新内容", "",
             *[f"- {markdown_text(zh)}" for zh, _ in changes], "", "## What's new", "",
             *[f"- {markdown_text(en)}" for _, en in changes], "", "## 下载 / Downloads", ""]
    download_url = f"{repository_url}/releases/download/{quote(tag, safe='')}"
    for abi, label in (("arm64-v8a", "64 位 / 64-bit"), ("armeabi-v7a", "32 位 / 32-bit"),
                       ("universal", "通用 / Universal")):
        filename = quote(f"NexBox-{version}-{abi}-release.apk", safe="")
        lines.append(f"- [{label}]({download_url}/{filename})")
    lines += ["", "不确定时选择通用版。 / Choose Universal if you're unsure.", "",
              "> 测试版，尚未进行真机验证。本机与 GitHub 的 Debug / Release 共用固定签名，但保留各自的调试与优化设置。",
              "> 已更换签名，旧签名安装不能直接覆盖升级；同签名也不绕过 Android 的版本与安装限制。请勿为安装新包而直接卸载含重要数据的旧版本。",
              "> This pre-release has not been tested on a device. Local and GitHub Debug/Release builds share a persistent signing certificate while retaining their own debugging and optimization settings.",
              "> The new certificate cannot update installations signed with retired keys in place. A matching certificate does not bypass Android version or installation restrictions. Do not uninstall an existing copy containing important data just to install this build."]
    if previous:
        lines += ["", f"[完整变更 / Full changes]({repository_url}/compare/{quote(previous, safe='')}...{commit})"]
    lines.append("")
    (Path(environment("RUNNER_TEMP")) / "nexbox-release-notes.md").write_text("\n".join(lines), encoding="utf-8")
    output(tag=tag)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest="mode", required=True)
    modes.add_parser("validate-notes", help="Validate manual update notes without building or publishing")
    collect_args = modes.add_parser("collect")
    collect_args.add_argument("--apk-root", type=Path, required=True)
    collect_args.add_argument("--output-dir", type=Path, required=True)
    collect_args.add_argument("--mapping", type=Path, required=True)
    notes_args = modes.add_parser("notes")
    notes_args.add_argument("--bundle-dir", type=Path, required=True)
    args = parser.parse_args()
    try:
        if args.mode == "collect":
            collect(args.apk_root, args.output_dir, args.mapping)
        elif args.mode == "notes":
            notes(args.bundle_dir)
        else:
            dispatch_feature_notes()
    except (OSError, ValueError, KeyError, TypeError, zipfile.BadZipFile, subprocess.CalledProcessError) as error:
        print(f"Release bundle error: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
