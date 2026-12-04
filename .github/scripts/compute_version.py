#!/usr/bin/env python3
"""
Computes the next Semantic Version (MAJOR.MINOR.PATCH) and monotonic Android
versionCode for automated YAS releases.

Determines the highest existing SemVer from Git tags and GitHub Releases,
analyzes commit messages since the previous tag using Conventional Commits,
and increments the version while guaranteeing no existing tag or release is reused.
"""

from __future__ import annotations

import json
import os
import re
import subprocess
import sys
from datetime import datetime, timezone
from typing import Iterable, Optional, Tuple

SEMVER_RE = re.compile(r"^v?(\d+)\.(\d+)\.(\d+)$")
CONVENTIONAL_HEADER_RE = re.compile(
    r"^(?P<type>[a-zA-Z]+)(?:\([^)]+\))?(?P<breaking>!)?:\s+.+"
)


def parse_semver(raw: str) -> Optional[Tuple[int, int, int]]:
    match = SEMVER_RE.match(raw.strip())
    if not match:
        return None
    return int(match.group(1)), int(match.group(2)), int(match.group(3))


def format_semver(ver: Tuple[int, int, int]) -> str:
    return f"{ver[0]}.{ver[1]}.{ver[2]}"


def compute_version_code(ver: Tuple[int, int, int], run_number: int = 1) -> int:
    # Encodes MAJOR.MINOR.PATCH into a strictly increasing Play-compatible integer:
    # e.g. 1.0.0 -> 1000000, 1.0.1 -> 1000001, 1.2.0 -> 1002000, 2.0.0 -> 2000000
    major, minor, patch = ver
    semver_code = major * 1_000_000 + minor * 1_000 + patch
    return max(semver_code, run_number, 1)


def detect_bump_level(commit_messages: Iterable[str]) -> str:
    bump = "patch"
    for msg in commit_messages:
        lines = [line.strip() for line in msg.splitlines() if line.strip()]
        if not lines:
            continue
        header = lines[0]
        body = "\n".join(lines[1:])

        if "BREAKING CHANGE:" in body or "BREAKING-CHANGE:" in body:
            return "major"

        match = CONVENTIONAL_HEADER_RE.match(header)
        if match:
            if match.group("breaking") == "!":
                return "major"
            commit_type = match.group("type").lower()
            if commit_type == "feat":
                bump = "minor"
        elif header.lower().startswith("breaking:"):
            return "major"
    return bump


def apply_bump(base: Tuple[int, int, int], level: str) -> Tuple[int, int, int]:
    major, minor, patch = base
    if level == "major":
        return (major + 1, 0, 0)
    if level == "minor":
        return (major, minor + 1, 0)
    return (major, minor, patch + 1)


def compute_next_version(
    existing_tags: Iterable[str],
    existing_releases: Iterable[str],
    commit_messages: Iterable[str],
    forced_ref_tag: Optional[str] = None,
) -> dict:
    used_versions = set()
    highest: Optional[Tuple[int, int, int]] = None
    highest_tag: Optional[str] = None

    for raw in list(existing_tags) + list(existing_releases):
        parsed = parse_semver(raw)
        if parsed is not None:
            used_versions.add(parsed)
            if highest is None or parsed > highest:
                highest = parsed
                highest_tag = f"v{format_semver(parsed)}"

    release_versions = {
        parsed for raw in existing_releases if (parsed := parse_semver(raw)) is not None
    }

    if forced_ref_tag:
        parsed_forced = parse_semver(forced_ref_tag)
        if parsed_forced is None:
            raise ValueError(
                f"Tag '{forced_ref_tag}' is not valid Semantic Versioning (expected vMAJOR.MINOR.PATCH)."
            )
        if parsed_forced in release_versions:
            raise ValueError(f"Release for tag '{forced_ref_tag}' already exists.")
        ver_str = format_semver(parsed_forced)
        return {
            "version": ver_str,
            "tag": f"v{ver_str}",
            "tuple": parsed_forced,
            "previous_tag": highest_tag or "",
            "bump_level": "tag",
        }

    if highest is None:
        candidate = (1, 0, 0)
        bump_level = "initial"
    else:
        bump_level = detect_bump_level(commit_messages)
        candidate = apply_bump(highest, bump_level)

    while candidate in used_versions:
        candidate = (candidate[0], candidate[1], candidate[2] + 1)

    ver_str = format_semver(candidate)
    return {
        "version": ver_str,
        "tag": f"v{ver_str}",
        "tuple": candidate,
        "previous_tag": highest_tag or "",
        "bump_level": bump_level,
    }


def _run(cmd: list[str]) -> str:
    result = subprocess.run(cmd, check=False, capture_output=True, text=True)
    if result.returncode != 0:
        return ""
    return result.stdout.strip()


def gather_git_tags() -> list[str]:
    output = _run(["git", "tag", "--list"])
    return [line.strip() for line in output.splitlines() if line.strip()]


def gather_github_releases() -> list[str]:
    if not os.environ.get("GH_TOKEN"):
        return []
    output = _run(["gh", "release", "list", "--limit", "500", "--json", "tagName"])
    if not output:
        return []
    try:
        items = json.loads(output)
        return [item["tagName"] for item in items if isinstance(item, dict) and item.get("tagName")]
    except json.JSONDecodeError:
        return []


def gather_commit_messages(previous_tag: Optional[str]) -> list[str]:
    rev_range = "HEAD"
    if previous_tag and _run(["git", "rev-parse", "--verify", "--quiet", f"{previous_tag}^{{commit}}"]):
        rev_range = f"{previous_tag}..HEAD"
    raw = _run(["git", "log", rev_range, "--format=%B%x1e"])
    if not raw:
        return []
    return [chunk.strip() for chunk in raw.split("\x1e") if chunk.strip()]


def main() -> int:
    ref = os.environ.get("GITHUB_REF", "")
    ref_name = os.environ.get("GITHUB_REF_NAME", "")
    run_number = int(os.environ.get("GITHUB_RUN_NUMBER", "1") or "1")
    forced_tag = ref_name if ref.startswith("refs/tags/") else None

    existing_tags = gather_git_tags()
    existing_releases = gather_github_releases()

    highest_tag = None
    highest_tuple = None
    for raw in existing_tags + existing_releases:
        parsed = parse_semver(raw)
        if parsed is not None and (highest_tuple is None or parsed > highest_tuple):
            highest_tuple = parsed
            highest_tag = f"v{format_semver(parsed)}"

    commits = gather_commit_messages(highest_tag)
    info = compute_next_version(
        existing_tags=existing_tags,
        existing_releases=existing_releases,
        commit_messages=commits,
        forced_ref_tag=forced_tag,
    )
    version_code = compute_version_code(info["tuple"], run_number=run_number)
    release_date = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC")

    outputs = {
        "version": info["version"],
        "tag": info["tag"],
        "version_code": str(version_code),
        "bump_level": info["bump_level"],
        "previous_tag": info["previous_tag"],
        "release_date": release_date,
    }

    github_output = os.environ.get("GITHUB_OUTPUT")
    if github_output:
        with open(github_output, "a", encoding="utf-8") as fh:
            for key, val in outputs.items():
                fh.write(f"{key}={val}\n")

    print(json.dumps(outputs, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
