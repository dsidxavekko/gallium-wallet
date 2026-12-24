#!/usr/bin/env python3
"""Asks OSV (https://osv.dev) whether any module the release ships has a known vulnerability.

Dependabot does not see this project's Gradle dependencies, so the scheduled workflow runs this instead. The input is
the list written by `./gradlew :app:listReleaseRuntimeDependencies`, one group:name:version per line. Only those public
library coordinates are sent. Exit code: 0 nothing known, 1 a vulnerability, 2 the check could not be done.

Standard library only.
"""

import json
import sys
import time
import urllib.error
import urllib.request

API = "https://api.osv.dev/v1/querybatch"
BATCH = 500
ATTEMPTS = 3


def read_modules(path):
    modules = []
    with open(path, encoding="utf-8") as lines:
        for line in lines:
            line = line.strip()
            if not line:
                continue
            parts = line.split(":")
            if len(parts) != 3 or not all(parts):
                raise ValueError(f"not group:name:version: {line!r}")
            modules.append((f"{parts[0]}:{parts[1]}", parts[2]))
    if not modules:
        raise ValueError("the dependency list is empty")
    return modules


def post(body):
    request = urllib.request.Request(
        API,
        data=json.dumps(body).encode(),
        headers={"Content-Type": "application/json", "User-Agent": "dependency-check"},
    )
    for attempt in range(1, ATTEMPTS + 1):
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                return json.load(response)
        except (urllib.error.URLError, TimeoutError, ValueError):
            if attempt == ATTEMPTS:
                raise
            time.sleep(5 * attempt)


def find(modules, send=post):
    """{(name, version): [advisory ids]} for the modules that have any, following OSV's pagination."""
    found = {}
    pending = [(module, None) for module in modules]
    while pending:
        batch, pending = pending[:BATCH], pending[BATCH:]
        queries = []
        for (name, version), token in batch:
            query = {"package": {"ecosystem": "Maven", "name": name}, "version": version}
            if token:
                query["page_token"] = token
            queries.append(query)
        results = send({"queries": queries})["results"]
        if len(results) != len(batch):
            raise ValueError("OSV answered a different number of queries than were asked")
        for (module, _), result in zip(batch, results):
            ids = [vulnerability["id"] for vulnerability in result.get("vulns", [])]
            if ids:
                found.setdefault(module, []).extend(ids)
            if result.get("next_page_token"):
                pending.append((module, result["next_page_token"]))
    return found


def main(argv):
    if len(argv) != 2:
        print(f"usage: {argv[0]} <dependency list>", file=sys.stderr)
        return 2
    try:
        modules = read_modules(argv[1])
        found = find(modules)
    except (OSError, ValueError, KeyError) as error:
        print(f"the check could not be done: {error}", file=sys.stderr)
        return 2
    for (name, version), ids in sorted(found.items()):
        links = " ".join(f"https://osv.dev/vulnerability/{advisory}" for advisory in sorted(set(ids)))
        print(f"{name}:{version} {links}")
    print(f"{len(modules)} modules checked, {len(found)} with known vulnerabilities")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
