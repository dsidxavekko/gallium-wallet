#!/usr/bin/env python3
"""Builds the Daytona snapshot `gallium-ci`: Ubuntu + JDK 21 + a minimal Android SDK.

Run once, and again whenever the SDK versions change (re-running replaces the snapshot).
Needs DAYTONA_API_KEY (read from ~/.gallium-ci/env) and the SDK:
  ~/.gallium-ci/venv/bin/pip install "daytona[v0-sdk]"
The Gradle cache is NOT baked in: it lives on a Daytona volume (see ci-daytona.py).
"""
import os
import sys

from daytona import Daytona
from daytona.v0 import CreateSnapshotParams, Image, Resources

SNAPSHOT = "gallium-ci"
CMDLINE_TOOLS = "commandlinetools-linux-11076708_latest.zip"
# SHA-256 of the zip above (computed from the download); the build fails on mismatch.
CMDLINE_TOOLS_SHA256 = "2d2d50857e4eb553af5a6dc3ad507a17adf43d115264b1afc116f95c92e5e258"
# Digest of the multi-arch index for ubuntu:24.04 (Docker Hub, 2026-12-03). Update on purpose.
BASE_IMAGE = "ubuntu:24.04@sha256:168a88cc61bdd95c8f871e3903d4e0a525e340c2b28a70dadd6d1503ecc7c391"
SDK_ROOT = "/opt/android-sdk"


def load_env():
    path = os.path.expanduser("~/.gallium-ci/env")
    if os.path.exists(path):
        for line in open(path):
            k, _, v = line.strip().partition("=")
            if k and v:
                os.environ.setdefault(k, v)


def main():
    load_env()
    daytona = Daytona()
    image = (
        Image.base(BASE_IMAGE)
        .env({
            "DEBIAN_FRONTEND": "noninteractive",
            "JAVA_HOME": "/usr/lib/jvm/java-21-openjdk-amd64",
            "ANDROID_HOME": SDK_ROOT,
            "ANDROID_SDK_ROOT": SDK_ROOT,
        })
        .run_commands(
            "apt-get update && apt-get install -y --no-install-recommends "
            "openjdk-21-jdk-headless git curl unzip ca-certificates fontconfig libfreetype6 "
            "&& rm -rf /var/lib/apt/lists/*",
            f"mkdir -p {SDK_ROOT}/cmdline-tools && cd /tmp "
            f"&& curl -fsSLo tools.zip https://dl.google.com/android/repository/{CMDLINE_TOOLS} "
            f"&& echo '{CMDLINE_TOOLS_SHA256}  tools.zip' | sha256sum -c - "
            f"&& unzip -q tools.zip && mv cmdline-tools {SDK_ROOT}/cmdline-tools/latest && rm tools.zip",
            f"yes | {SDK_ROOT}/cmdline-tools/latest/bin/sdkmanager --licenses > /dev/null || true",
            f"{SDK_ROOT}/cmdline-tools/latest/bin/sdkmanager "
            "'platforms;android-37.0' 'build-tools;36.1.0' 'platform-tools'",
        )
    )
    try:
        old = daytona.v0.snapshot.get(SNAPSHOT)
        print(f"Replacing existing snapshot {SNAPSHOT}")
        daytona.v0.snapshot.delete(old)
    except Exception:
        pass
    snap = daytona.v0.snapshot.create(
        CreateSnapshotParams(name=SNAPSHOT, image=image, resources=Resources(cpu=4, memory=8, disk=10)),
        on_logs=lambda s: print(s, end=""),
    )
    print(f"\nDone: {snap.name} ({snap.state})")


if __name__ == "__main__":
    sys.exit(main())
