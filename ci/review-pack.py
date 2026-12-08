#!/usr/bin/env python3
"""Render the review pack for a pull request and give it a stable identity.

The pack is what a reviewer is asked to read, and a verdict quotes its SHA-256.
The identity exists so that an approval cannot later be read against a different
diff than the one it was written for.

Everything here comes from the GitHub API for one pull request: the pull request
object, the comparison between the current base tip and the head, and the diff
text of that same comparison. Nothing is checked out, nothing from the pull
request is built or executed, and no value from it ever reaches a shell.

The rendering is canonical, so the same pull request renders to the same bytes
and therefore to the same hash:

  * lines end in a single \\n, whatever the API returned;
  * files are sorted by path, and the diff is the one GitHub returned for the
    comparison, which is already ordered by path;
  * no timestamp, run id, token, or other environment value is included;
  * additions and deletions come from the same comparison as the diff, so the
    numbers cannot disagree with the text underneath them.

A pack that cannot be rendered in full is an error, never a partial pack. The
comparison endpoint stops listing files at 300, so a pull request that reaches
that count is refused rather than hashed over a truncated list.

Run locally with GITHUB_REPOSITORY and GITHUB_TOKEN set, or through
ci/review-pack-selftest.py, which exercises it against a fake API.
"""
import argparse
import hashlib
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

API = os.environ.get("GITHUB_API_URL", "https://api.github.com")
TOKEN = os.environ.get("GITHUB_TOKEN", "")
REPO = os.environ.get("GITHUB_REPOSITORY", "")

HEADER = "REVIEW PACK v1"
FILE_LIST_LIMIT = 300
DIFF_ACCEPT = "application/vnd.github.v3.diff"


class PackError(Exception):
    """The pack could not be rendered in full. Never carries a partial pack."""


def _request(path, accept=None):
    url = path if path.startswith("http") else API + path
    req = urllib.request.Request(url)
    req.add_header("Accept", accept or "application/vnd.github+json")
    req.add_header("X-GitHub-Api-Version", "2022-11-28")
    req.add_header("User-Agent", "koshari-review-pack")
    if TOKEN:
        req.add_header("Authorization", "Bearer " + TOKEN)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            raw = r.read()
    except urllib.error.HTTPError as e:
        raise PackError("GET %s failed: %s" % (url, e.code))
    except (urllib.error.URLError, OSError) as e:
        raise PackError("GET %s failed: %s" % (url, e))
    return raw


def get_json(path):
    raw = _request(path)
    try:
        return json.loads(raw.decode("utf-8"))
    except (ValueError, UnicodeDecodeError) as e:
        raise PackError("GET %s returned unusable JSON: %s" % (path, e))


def get_text(path, accept):
    raw = _request(path, accept)
    try:
        return raw.decode("utf-8")
    except UnicodeDecodeError:
        raise PackError("GET %s returned text that is not UTF-8" % path)


def normalize(text):
    """One line ending, no trailing blank line, so the bytes are stable."""
    if not isinstance(text, str):
        raise PackError("diff is not text")
    text = text.replace("\r\n", "\n").replace("\r", "\n")
    return text


def file_lines(files):
    """One deterministic line per changed file, sorted by path."""
    if not isinstance(files, list):
        raise PackError("comparison has no file list")
    if len(files) >= FILE_LIST_LIMIT:
        raise PackError(
            "comparison lists %d files, at the %d-file limit: the list may be "
            "truncated, so no pack is rendered" % (len(files), FILE_LIST_LIMIT)
        )
    rows = []
    for f in files:
        path = f.get("filename")
        if not path:
            raise PackError("comparison file entry has no filename")
        status = f.get("status") or "modified"
        adds = f.get("additions")
        dels = f.get("deletions")
        if not isinstance(adds, int) or not isinstance(dels, int):
            raise PackError("comparison file entry for %s has no counts" % path)
        rows.append((path, status, adds, dels))
    rows.sort(key=lambda r: r[0])
    return ["%s\t+%d\t-%d\t%s" % (r[1], r[2], r[3], r[0]) for r in rows]


def render(pr_number, repo, base_ref, base_sha, head_sha, merge_base, files, diff_text):
    """The canonical pack text. Same inputs, same bytes, always."""
    if not isinstance(pr_number, int) or isinstance(pr_number, bool) or pr_number <= 0:
        raise PackError("pr_number is not a positive integer")
    for name, value in (
        ("repo", repo),
        ("base_ref", base_ref),
        ("base_sha", base_sha),
        ("head_sha", head_sha),
        ("merge_base", merge_base),
    ):
        if not value or not isinstance(value, str):
            raise PackError("%s is missing" % name)
    for name, value in (("base_sha", base_sha), ("head_sha", head_sha), ("merge_base", merge_base)):
        if len(value) != 40 or any(c not in "0123456789abcdef" for c in value):
            raise PackError("%s is not a full 40-character commit SHA" % name)
    diff = normalize(diff_text)
    if diff and not diff.endswith("\n"):
        diff += "\n"
    rows = file_lines(files)
    if rows and not diff.strip():
        raise PackError("comparison lists changed files but returned no diff")
    out = [
        HEADER,
        "repo: %s" % repo,
        "pr: %d" % pr_number,
        "base: %s %s" % (base_ref, base_sha),
        "head: %s" % head_sha,
        "merge-base: %s" % merge_base,
        "files: %d" % len(rows),
        "",
        "--- changed files ---",
    ]
    out.extend(rows)
    out.append("")
    out.append("--- complete diff ---")
    body = "\n".join(out) + "\n"
    return body + diff


def pack_id(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def build(repo, number, get=get_json, get_raw=get_text):
    """Fetch and render the pack for one pull request. Raises PackError."""
    if not repo or "/" not in repo:
        raise PackError("repository is not owner/name")
    pr = get("/repos/%s/pulls/%d" % (repo, number))
    if not isinstance(pr, dict):
        raise PackError("pull request %d did not come back as an object" % number)
    base = pr.get("base") or {}
    head = pr.get("head") or {}
    base_sha = base.get("sha")
    head_sha = head.get("sha")
    base_ref = base.get("ref")
    if not base_sha or not head_sha or not base_ref:
        raise PackError("pull request %d is missing its base or head" % number)
    cmp_path = "/repos/%s/compare/%s...%s" % (repo, base_sha, head_sha)
    cmp = get(cmp_path)
    if not isinstance(cmp, dict):
        raise PackError("comparison did not come back as an object")
    merge_base = ((cmp.get("merge_base_commit") or {}).get("sha")) or None
    if not merge_base:
        raise PackError("comparison did not report a merge base")
    if (cmp.get("base_commit") or {}).get("sha") not in (None, base_sha):
        raise PackError("comparison base does not match the pull request base")
    if (cmp.get("head_commit") or {}).get("sha") not in (None, head_sha):
        raise PackError("comparison head does not match the pull request head")
    diff_text = get_raw(cmp_path, DIFF_ACCEPT)
    text = render(number, repo, base_ref, base_sha, head_sha, merge_base, cmp.get("files"), diff_text)
    return {
        "pack": text,
        "sha256": pack_id(text),
        "pr": number,
        "repo": repo,
        "base_ref": base_ref,
        "base_sha": base_sha,
        "head_sha": head_sha,
        "merge_base": merge_base,
        "files": len(file_lines(cmp.get("files") or [])),
        "bytes": len(text.encode("utf-8")),
    }


def manifest(result):
    return {
        "pr": result["pr"],
        "repo": result["repo"],
        "base_ref": result["base_ref"],
        "base_sha": result["base_sha"],
        "head_sha": result["head_sha"],
        "merge_base": result["merge_base"],
        "files": result["files"],
        "bytes": result["bytes"],
        "sha256": result["sha256"],
    }


def main(argv=None):
    p = argparse.ArgumentParser(description="Render a pull request's review pack.")
    p.add_argument("--number", type=int, required=True)
    p.add_argument("--repo", default=REPO)
    p.add_argument("--print", dest="show", action="store_true", help="print the pack text")
    p.add_argument("--out", help="write the pack text to this path")
    args = p.parse_args(argv)
    try:
        result = build(args.repo, args.number)
    except PackError as e:
        print("review-pack: %s" % e, file=sys.stderr)
        return 1
    if args.out:
        with open(args.out, "w", encoding="utf-8", newline="\n") as f:
            f.write(result["pack"])
    if args.show:
        sys.stdout.write(result["pack"])
    else:
        print(json.dumps(manifest(result), indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
