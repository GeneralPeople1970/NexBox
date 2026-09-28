#!/usr/bin/env python3
"""Read-only local verification of all six host APKs; never builds, signs or installs."""

import argparse
from datetime import datetime, timezone
import hashlib
import importlib.util
import json
from pathlib import Path
import re
import subprocess
import sys
import struct
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parents[1]
KINDS = ("debug", "release")
ABIS = ("arm64-v8a", "armeabi-v7a", "universal")
SHARED_MEDIA_COMPONENTS = {
    "Lcom/nexbox/app/view/gallery/NexBoxGalleryActivity;",
    "Lcom/nexbox/app/view/gallery/NexBoxGalleryImportActivity;",
    "Lcom/nexbox/app/view/gallery/NexBoxGalleryPreviewActivity;",
    "Lcom/nexbox/core/media/NexBoxMediaProvider;",
}
sys.dont_write_bytecode = True


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


def digest(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def command(*args: object) -> str:
    result = subprocess.run([str(arg) for arg in args], capture_output=True,
                            text=True, encoding="utf-8", errors="replace", check=False)
    require(result.returncode == 0, f"{args[0]} failed:\n{result.stdout}\n{result.stderr}")
    return result.stdout


def dex_classes(data: bytes | bytearray) -> set[str]:
    supported_magic = {f"dex\n{version}\0".encode() for version in ("035", "037", "038", "039", "040")}
    require(len(data) >= 112 and bytes(data[:8]) in supported_magic and
            struct.unpack_from("<II", data, 32) == (len(data), 112) and
            struct.unpack_from("<I", data, 40)[0] == 0x12345678,
            "Unsupported or malformed standalone DEX header")

    def table(header_offset: int, entry_size: int) -> tuple[int, int]:
        count, offset = struct.unpack_from("<II", data, header_offset)
        require((count == 0 and offset == 0) or
                (count > 0 and offset >= 112 and offset % 4 == 0 and
                 offset + count * entry_size <= len(data)), "Invalid DEX table bounds or alignment")
        return count, offset

    string_count, strings = table(56, 4)
    type_count, types = table(64, 4)
    class_count, classes = table(96, 32)
    names = set()
    for index in range(class_count):
        type_index = struct.unpack_from("<I", data, classes + index * 32)[0]
        require(type_index < type_count, "Invalid DEX class type index")
        string_index = struct.unpack_from("<I", data, types + type_index * 4)[0]
        require(string_index < string_count, "Invalid DEX descriptor string index")
        offset = struct.unpack_from("<I", data, strings + string_index * 4)[0]
        for byte_index in range(5):
            require(112 <= offset < len(data), "Invalid DEX string offset")
            size_byte = data[offset]
            offset += 1
            require(byte_index < 4 or size_byte < 16, "Invalid DEX string length")
            if size_byte < 128:
                break
        else:
            raise ValueError("Invalid DEX string length")
        end = data.find(b"\0", offset)
        require(end >= offset, "Unterminated DEX class descriptor")
        names.add(data[offset:end].decode("utf-8", errors="replace"))
    return names


def check_package(path: Path, package: str, kind: str, aapt: Path,
                  java: Path, signer: Path) -> dict:
    badging = command(aapt, "dump", "badging", path)
    identity = re.search(r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']*)'", badging)
    require(identity is not None and identity[1] == package, f"Unexpected package: {path}")
    debuggable = "application-debuggable" in badging
    require(debuggable == (kind == "debug"), f"Incorrect debuggable flag: {path}")
    signing = command(java, "-jar", signer, "verify", "--verbose", "--print-certs", path)
    certificates = sorted(set(value.lower() for value in re.findall(
        r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)", signing)))
    require(bool(certificates), f"No verified signer certificate: {path}")
    return {
        "package": identity[1], "version_code": int(identity[2]), "version_name": identity[3],
        "debuggable": debuggable, "certificate_sha256": certificates,
        "debug_certificate": "CN=Android Debug" in signing,
    }


def verify(args: argparse.Namespace) -> dict:
    tools = args.sdk / "build-tools" / args.build_tools
    suffix = ".exe" if sys.platform == "win32" else ""
    java = args.java_home / "bin" / f"java{suffix}"
    aapt = tools / f"aapt2{suffix}"
    signer = tools / "lib" / "apksigner.jar"
    for tool in (java, aapt, signer):
        require(tool.is_file(), f"Missing verification tool: {tool}")

    # Reuse the CI ABI contract without invoking its collection or publication entry points.
    spec = importlib.util.spec_from_file_location("nexbox_release_bundle", ROOT / ".github/scripts/release_bundle.py")
    release_bundle = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(release_bundle)
    not_before = datetime.fromisoformat(args.not_before).timestamp() if args.not_before else 0
    report = {"verified_at": datetime.now(timezone.utc).isoformat(), "apks": []}
    versions = set()
    signing_by_kind = {kind: set() for kind in KINDS}
    for kind in KINDS:
        directory = ROOT / "app/build/outputs/apk" / kind
        metadata = json.loads((directory / "output-metadata.json").read_text(encoding="utf-8"))
        require(metadata.get("applicationId") == "com.nexbox.app" and metadata.get("variantName") == kind,
                f"Unexpected {kind} output metadata")
        elements = metadata.get("elements", [])
        require(len(elements) == 3, f"Expected exactly three {kind} APKs")

        seen = set()
        expected_paths = set()
        for element in elements:
            filters = element.get("filters", [])
            require(len(filters) <= 1 and all(item.get("filterType") == "ABI" for item in filters),
                    "Unexpected APK filters")
            abi = filters[0]["value"] if filters else "universal"
            require(abi in ABIS and abi not in seen, f"Unexpected or duplicate {kind} ABI: {abi}")
            seen.add(abi)
            version = release_bundle.version_name(element["versionName"])
            filename = f"NexBox-{version}-{abi}-{kind}.apk"
            require(element["outputFile"] == filename, f"Unexpected APK filename: {element['outputFile']}")
            apk = directory / filename
            exported = ROOT / "build" / kind / filename
            expected_paths.add(apk)
            for path in (apk, exported):
                require(path.is_file() and not path.is_symlink() and path.stat().st_mtime >= not_before,
                        f"Missing, stale or symlinked APK: {path}")
            checksum = digest(apk)
            require(digest(exported) == checksum, f"Exported APK does not match canonical output: {exported}")
            release_bundle.validate_native_abis(apk, abi)
            with zipfile.ZipFile(apk) as archive:
                require(archive.testzip() is None, f"APK ZIP integrity failed: {apk}")
                names = archive.namelist()
                require(len(names) == len(set(names)), f"Duplicate APK ZIP entries: {apk}")
                nested_apks = [name for name in names if name.lower().endswith(".apk")]
                require(not nested_apks, f"Unexpected nested APK assets in {apk}: {nested_apks}")
                classes = set()
                for name in names:
                    if re.fullmatch(r"classes\d*\.dex", name):
                        classes.update(dex_classes(archive.read(name)))
                require(SHARED_MEDIA_COMPONENTS <= classes,
                        f"Missing shared media component definitions in {apk}: {SHARED_MEDIA_COMPONENTS - classes}")
                require(not any(name.startswith(("Lcom/nexbox/gallery/",
                                "Lcom/nexbox/app/view/gallery/NexBoxGuestGalleryInstaller")) for name in classes),
                        f"Removed guest gallery implementation is still in DEX: {apk}")
                for architecture in (ABIS[:2] if abi == "universal" else (abi,)):
                    for library in ("libnexbox.so", "liblsplant.so", "libnexbox_xposed.so"):
                        require(f"lib/{architecture}/{library}" in names, f"Missing {architecture}/{library}: {apk}")
                for name in names:
                    if not (name.startswith("lib/") and name.endswith(".so")):
                        continue
                    parts = name.split("/")
                    require(len(parts) == 3 and parts[1] in ABIS[:2], f"Unexpected native library path: {name}")
                    architecture = parts[1]
                    elf_class, machine = {"arm64-v8a": (2, 183), "armeabi-v7a": (1, 40)}[architecture]
                    with archive.open(name) as library:
                        header = library.read(20)
                    require(len(header) == 20 and header[:4] == b"\x7fELF" and
                            header[4] == elf_class and header[5] == 1 and
                            struct.unpack_from("<H", header, 18)[0] == machine,
                            f"Native ELF architecture disagrees with directory: {apk.name}/{name}")
                categories = {"dex": 0, "native": 0, "resources": 0, "other": 0}
                for entry in archive.infolist():
                    name = entry.filename
                    category = ("dex" if re.fullmatch(r"classes\d*\.dex", name) else
                                "native" if name.startswith("lib/") and name.endswith(".so") else
                                "resources" if name == "resources.arsc" or name.startswith("res/") else "other")
                    categories[category] += entry.compress_size
            identity = check_package(apk, "com.nexbox.app", kind, aapt, java, signer)
            require(identity["version_name"] == element["versionName"] and
                    identity["version_code"] == element["versionCode"], f"Manifest disagrees with metadata: {apk}")
            versions.add((identity["version_name"], identity["version_code"]))
            signing_by_kind[kind].add(tuple(identity["certificate_sha256"]))
            report["apks"].append({"kind": kind, "abi": abi, "path": str(exported),
                                   "canonical_path": str(apk), "bytes": apk.stat().st_size,
                                   "sha256": checksum, "compressed_bytes": categories, **identity})
        require(seen == set(ABIS) and set(directory.glob("*.apk")) == expected_paths,
                f"Unexpected extra or missing {kind} artifacts")
        require({path.name for path in (ROOT / "build" / kind).glob("*.apk")} ==
                {path.name for path in expected_paths}, f"Stale exported {kind} artifacts remain")
    require(len(versions) == 1, "The six host APKs disagree on version")
    for kind, certificates in signing_by_kind.items():
        require(len(certificates) == 1, f"The {kind} ABI variants have different signers")
    mapping = ROOT / "app/build/outputs/mapping/release/mapping.txt"
    require(mapping.is_file() and mapping.stat().st_size > 0 and mapping.stat().st_mtime >= not_before,
            f"Missing or stale release R8 mapping: {mapping}")
    with mapping.open(encoding="utf-8") as stream:
        require(not any(line.startswith(("com.nexbox.gallery.",
                        "com.nexbox.app.view.gallery.NexBoxGuestGalleryInstaller")) for line in stream),
                "Removed guest gallery implementation is still in the R8 mapping")
    report["checks"] = ["six current artifacts", "manifest and metadata", "ZIP CRC", "ARM native ELF headers",
                         "export hashes", "APK signatures and per-variant signer consistency",
                         "no nested APK assets or removed guest implementation",
                         "shared media component DEX definitions", "release R8 mapping"]
    return report


def report_path(path: Path) -> Path:
    require(not path.is_symlink() and not path.is_dir(), "Report must be a regular JSON file, not a link or directory")
    resolved = path.resolve()
    require(resolved.suffix.lower() == ".json" and resolved.is_relative_to(ROOT / "build/reports"),
            "Report must be a .json file inside the repository's build/reports directory")
    return resolved


def write_report(path: Path, report: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=path.parent,
                                         prefix=".apk-verification-", suffix=".json.tmp", delete=False) as stream:
            temporary = Path(stream.name)
            stream.write(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
        temporary.replace(path)
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--java-home", type=Path, required=True)
    parser.add_argument("--build-tools", default="36.0.0")
    parser.add_argument("--not-before", help="ISO timestamp of the build start, including timezone")
    parser.add_argument("--output", type=Path, help="Optional .json report inside build/reports; APKs remain read-only")
    args = parser.parse_args()
    if args.output:
        args.output = report_path(args.output)
    report = verify(args)
    if args.output:
        write_report(args.output, report)
    for apk in report["apks"]:
        print(f"OK {apk['kind']:7} {apk['abi']:11} {apk['bytes'] / 1024 / 1024:7.2f} MiB  {apk['sha256']}")
    if any(apk["debug_certificate"] for apk in report["apks"] if apk["kind"] == "release"):
        print("WARNING: release APKs use the existing DEBUG certificate; not production-signed.")
    print("All six APKs verified." + (f" Report: {args.output.resolve()}" if args.output else ""))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, struct.error, zipfile.BadZipFile) as error:
        print(f"Verification failed: {error}", file=sys.stderr)
        sys.exit(1)
