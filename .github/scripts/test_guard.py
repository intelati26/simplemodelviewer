#!/usr/bin/env python3
"""Tests are not changed once they are committed: when one fails, the code is fixed. This fails when a commit edits or deletes an existing test, or the data a
test reads, and no commit says why.

    python3 .github/scripts/test_guard.py BASE [HEAD]

looks at every commit after BASE. New test files, and tests added to an existing file, are fine. A change that has to be made is stated in the commit message,
one line per file, by the file's name:

    Test-change: MetarTest.kt: the service renamed the column, so the old sample no longer exists

Where that was forgotten and the commit is already pushed, a later commit (it may be empty) can carry the line; until then the check keeps failing.
What it cannot see: lines added inside an existing test that make it check less (only a test being switched off is noticed), and changes made in a merge commit.
"""
import re
import subprocess
import sys

GUARDED = re.compile(r"/src/\w*[tT]est/|^core/tests/|^fixtures/|^\.github/scripts/(test_guard|check_test_guard)\.py$")
SWITCHED_OFF = re.compile(r"@Ignore\b|@Disabled\b|\bassume(True|False|That|NotNull)\b|\bGTEST_SKIP\b")
REASON = re.compile(r"^Test-change:[ \t]*(\S+?):?[ \t]+(\S.*)$", re.M)


def git(*args):
    return subprocess.run(["git", "-c", "core.quotePath=false", *args], check=True, capture_output=True).stdout.decode("utf-8", "replace")


def what_changed(commit, status, old, new):
    """What was done to an existing guarded file, or None when nothing was taken away from it."""
    if status == "D":
        return "deleted"
    if status == "R" and not GUARDED.search(new):
        return "moved out of the tests"
    # (white space alone does not count, nor do Kotlin's imports)
    diff = git("diff-tree", "-r", "-M", "-w", "-U0", "-p", "--no-commit-id", commit, "--", old, new)
    if re.search(r"^Binary files ", diff, re.M):
        return "data replaced"
    lines = [l for l in re.split(r"^@@.*$", diff, maxsplit=1, flags=re.M)[-1].split("\n")] if "\n@@" in diff else []
    removed = [l[1:].strip() for l in lines if l.startswith("-")]
    removed = [l for l in removed if l and not l.startswith("import ")]
    if removed:
        return f"{len(removed)} line(s) changed or removed, the first: {removed[0][:100]}"
    if any(l.startswith("+") and SWITCHED_OFF.search(l) and not l[1:].strip().startswith("import ") for l in lines):
        return "a test may have been switched off"
    return None


def unexplained(base, head):
    """The changes to existing tests after [base] that neither their own commit nor a later one gives a reason for."""
    found, explained = [], set()
    for commit in git("rev-list", "--topo-order", f"{base}..{head}").split():       # newest first
        explained |= {name.rsplit("/", 1)[-1] for name, why in REASON.findall(git("log", "-1", "--format=%B", commit)) if len(why.split()) >= 3}
        if len(git("rev-list", "--parents", "-n", "1", commit).split()) != 2:
            continue                                                               # a merge, or the very first commit
        fields = git("diff-tree", "-r", "-M", "-z", "--name-status", "--no-commit-id", commit).split("\0")
        i = 0
        while i < len(fields) - 1:
            status = fields[i][0]
            old = new = fields[i + 1]
            i += 2
            if status in "RC":
                new = fields[i]
                i += 1
            if status in "AC" or not GUARDED.search(old):
                continue
            change = what_changed(commit, status, old, new)
            if change and old.rsplit("/", 1)[-1] not in explained:
                found.append((commit, old, change))
    return found


def main(argv):
    if len(argv) not in (2, 3):
        print(__doc__)
        return 2
    found = unexplained(argv[1], argv[2] if len(argv) == 3 else "HEAD")
    for commit, path, change in found:
        subject = git("log", "-1", "--format=%s", commit).strip()
        print(f"{path}\n    {change}\n    in {commit[:7]} {subject}")
    if found:
        print("\nExisting tests were changed and no reason is given. Fix the code instead, or add to a commit message:\n    Test-change: <file name>: <why>")
        return 1
    print("No existing test was changed without a reason.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
