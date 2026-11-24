#!/usr/bin/env python3
"""Runs the CI checks for a commit in a Daytona sandbox and reports a GitHub commit status.

  ci-daytona.py [rev]        rev defaults to HEAD (it must already be pushed, so the status has a commit to land on)

How it works:
  * One long-lived sandbox `gallium-ci-main` is created from the `gallium-ci` snapshot (see ci-daytona-snapshot.py).
    It is started for a run and stopped afterwards, so ~/.gradle (dependencies, Robolectric jars) stays warm on
    its disk and nothing is billed while it is stopped.
  * The source is `git archive` of the commit, uploaded as a tarball: no repository token reaches the sandbox.
    The only secret sent is the GitHub Packages read token (gpr.user / gpr.key from ~/.gradle/gradle.properties).
  * Status context `ci/daytona` is set on the commit: pending -> success / failure / error.
Needs ~/.gallium-ci/env (DAYTONA_API_KEY), the venv with `daytona[v0-sdk]`, and `gh` logged in.
"""
import os
import re
import subprocess
import sys
import time
import uuid

from daytona import Daytona
from daytona.v0 import CreateSandboxFromSnapshotParams, SessionExecuteRequest

SNAPSHOT = "gallium-ci"
SANDBOX = "gallium-ci-main"
CONTEXT = "ci/daytona"
WORK = "/home/daytona/work"
# The sandbox has 8 GB: a smaller Gradle heap, a capped Kotlin daemon and two workers keep it clear of the OOM killer.
GRADLE_ARGS = (
    "--console=plain --no-daemon --max-workers=2 "
    "'-Dorg.gradle.jvmargs=-Xmx3g -Dfile.encoding=UTF-8' -Pkotlin.daemon.jvmargs=-Xmx1536m"
)
STEPS = [
    ("Lint", f"./gradlew lintDebug {GRADLE_ARGS}"),
    (
        "Unit and screenshot tests",
        f"./gradlew testDebugUnitTest verifyRoborazziDebug {GRADLE_ARGS} --continue",
    ),
]


def load_env():
    path = os.path.expanduser("~/.gallium-ci/env")
    for line in open(path):
        k, _, v = line.strip().partition("=")
        if k and v:
            os.environ.setdefault(k, v)


def sh(*cmd, **kw):
    return subprocess.run(cmd, check=True, text=True, capture_output=True, **kw).stdout.strip()


def gpr_credentials():
    props = open(os.path.expanduser("~/.gradle/gradle.properties")).read()
    out = {}
    for key in ("gpr.user", "gpr.key"):
        m = re.search(rf"^{re.escape(key)}\s*=\s*(.+)$", props, re.M)
        if not m:
            sys.exit(f"{key} is missing in ~/.gradle/gradle.properties")
        out[key] = m.group(1).strip()
    return out["gpr.user"], out["gpr.key"]


def set_status(repo, sha, state, description):
    sh("gh", "api", f"repos/{repo}/statuses/{sha}", "-f", f"state={state}", "-f", f"context={CONTEXT}",
       "-f", f"description={description[:140]}")


def get_sandbox(daytona):
    try:
        sandbox = daytona.v0.get(SANDBOX)
    except Exception:
        print("Creating sandbox", SANDBOX)
        return daytona.v0.create(
            CreateSandboxFromSnapshotParams(
                snapshot=SNAPSHOT, name=SANDBOX, auto_stop_interval=0, auto_archive_interval=0,
            ),
            timeout=300,
        )
    if str(sandbox.state).lower().split(".")[-1] != "started":
        print("Starting sandbox")
        sandbox.start(timeout=300)
    return sandbox


def run_step(sandbox, name, command, env_prefix):
    """Runs one command as an async session command; streams the log until it ends. Returns the exit code."""
    session = f"ci-{uuid.uuid4().hex[:8]}"
    sandbox.process.create_session(session)
    resp = sandbox.process.execute_session_command(
        session, SessionExecuteRequest(command=f"cd {WORK}/src && {env_prefix}{command}", run_async=True))
    printed = 0
    while True:
        time.sleep(5)
        logs = sandbox.process.get_session_command_logs(session, resp.cmd_id)
        text = (logs.output or logs.stdout or "") if logs else ""
        if len(text) > printed:
            print(text[printed:], end="", flush=True)
            printed = len(text)
        info = sandbox.process.get_session_command(session, resp.cmd_id)
        if info.exit_code is not None:
            return info.exit_code


def main():
    load_env()
    rev = sys.argv[1] if len(sys.argv) > 1 else "HEAD"
    sha = sh("git", "rev-parse", rev)
    repo = sh("gh", "repo", "view", "--json", "nameWithOwner", "--jq", ".nameWithOwner")
    if subprocess.run(["git", "branch", "-r", "--contains", sha], capture_output=True, text=True).stdout.strip() == "":
        sys.exit(f"{sha[:7]} is not on the remote yet: push first")
    short = sha[:7]
    started = time.time()
    set_status(repo, sha, "pending", "Running in a Daytona sandbox")
    daytona = Daytona()
    sandbox = None
    try:
        sandbox = get_sandbox(daytona)
        archive = f"/tmp/gallium-ci-{short}.tar"
        sh("git", "archive", "--format=tar", "-o", archive, sha)
        sandbox.fs.upload_file(open(archive, "rb").read(), f"{WORK}/src.tar")
        os.remove(archive)
        # A clean tree every run; only ~/.gradle persists between runs.
        sandbox.process.exec(f"cd {WORK} && rm -rf src && mkdir src && tar -xf src.tar -C src && rm src.tar", timeout=300)
        # services.gradle.org is not reachable from Daytona's restricted network: fetch the same Gradle from GitHub,
        # verify the wrapper's own SHA-256, and point this copy of the wrapper at the local file.
        bootstrap = (
            f"cd {WORK}/src && V=$(sed -n 's/.*gradle-\\(.*\\)-bin.zip.*/\\1/p' gradle/wrapper/gradle-wrapper.properties) "
            f"&& SUM=$(sed -n 's/^distributionSha256Sum=//p' gradle/wrapper/gradle-wrapper.properties) "
            f"&& Z=$HOME/gradle-dist/gradle-$V-bin.zip && mkdir -p $HOME/gradle-dist "
            f"&& {{ [ -f $Z ] || curl -fsSL -o $Z https://github.com/gradle/gradle-distributions/releases/download/v$V/gradle-$V-bin.zip; }} "
            f"&& echo \"$SUM  $Z\" | sha256sum -c - "
            f"&& sed -i \"s#^distributionUrl=.*#distributionUrl=file\\\\:$Z#\" gradle/wrapper/gradle-wrapper.properties"
        )
        res = sandbox.process.exec(bootstrap, timeout=600)
        if res.exit_code != 0:
            raise RuntimeError("Gradle bootstrap failed: " + (res.result or "")[-300:])
        user, key = gpr_credentials()
        env_prefix = f"export GPR_USER='{user}' GPR_KEY='{key}'; "
        print(sandbox.process.exec("free -m | sed -n 2p; df -h / | tail -1; nproc").result)
        failed = None
        for name, command in STEPS:
            print(f"\n=== {name} ===", flush=True)
            code = run_step(sandbox, name, command, env_prefix)
            if code != 0:
                failed = name
                break
        minutes = (time.time() - started) / 60
        if failed:
            set_status(repo, sha, "failure", f"{failed} failed ({minutes:.0f} min)")
            print(f"\nFAILED: {failed}")
            return 1
        set_status(repo, sha, "success", f"Lint and tests passed ({minutes:.0f} min)")
        print(f"\nOK in {minutes:.1f} min")
        return 0
    except BaseException as e:  # noqa: BLE001 - always leave a final status on the commit
        set_status(repo, sha, "error", f"CI infrastructure error: {type(e).__name__}")
        raise
    finally:
        if sandbox is not None:
            try:
                sandbox.stop(timeout=120)
            except Exception as e:  # noqa: BLE001
                print("Could not stop the sandbox:", e)


if __name__ == "__main__":
    sys.exit(main())
