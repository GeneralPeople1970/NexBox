#!/usr/bin/env python3
"""Refresh the three public documentation mirrors, then rebuild/verify indexes.

Runs only local, reviewed mirror scripts. It does not execute downloaded code,
change Gradle dependencies, commit files, or push to external services.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import subprocess
import sys

DIRECTORY = Path(__file__).resolve().parent


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--only", choices=("liquid-glass", "material3", "miuix"))
    parser.add_argument("--resume", action="store_true", help="Reuse verified cached responses instead of refreshing mutable URLs")
    parser.add_argument("--include-videos", action="store_true", help="Mirror Material design-site videos as well as images")
    parser.add_argument("--parallel", action="store_true", help="Run four independent sources in parallel")
    args = parser.parse_args()
    commands = []
    if args.only in (None, "liquid-glass"):
        commands.append(["liquid_glass_sync.py"] + (["--resume"] if args.resume else []))
    if args.only in (None, "miuix"):
        commands.append(["miuix_sync.py"] + (["--resume"] if args.resume else []))
    if args.only in (None, "material3"):
        commands.append(["material3_android_sync.py"] + ([] if args.resume else ["--refresh"]))
        commands.append(["material3_design_sync.py"] + ([] if args.resume else ["--refresh"]) +
                        (["--include-videos"] if args.include_videos else []))

    def run(command):
        print("Running " + " ".join(command), flush=True)
        return subprocess.run([sys.executable, str(DIRECTORY / command[0]), *command[1:]], check=False).returncode

    if args.parallel:
        with ThreadPoolExecutor(max_workers=4) as executor:
            results = list(executor.map(run, commands))
    else:
        results = [run(command) for command in commands]
    if args.only in (None, "material3"):
        results.append(run(["material3_design_verify.py"]))
        results.append(run(["material3_android_fidelity_audit.py"]))
    verification = run(["build_reference_index.py", "--verify"])
    if any(results) or verification:
        print("One or more steps reported a problem. Inspect per-source manifests and VERIFICATION.json.", file=sys.stderr)
        raise SystemExit(1)


if __name__ == "__main__":
    main()
