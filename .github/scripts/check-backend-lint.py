"""Report Ruff violations in backend and fail on violations added by the revision."""

import argparse
from collections import Counter
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
from zipfile import ZipFile


def git(repo, *args):
    return subprocess.check_output(["git", *args], cwd=repo)


def check_ruff(backend):
    process = subprocess.run(
        ["ruff", "check", ".", "--output-format=json", "--no-cache"],
        cwd=backend,
        capture_output=True,
        text=True,
        encoding="utf-8",
    )
    if process.returncode not in (0, 1):
        sys.exit(process.stderr or f"Ruff exited with status {process.returncode}")
    return json.loads(process.stdout)


def lint_keys(backend, diagnostics):
    for diagnostic in diagnostics:
        path = Path(diagnostic["filename"])
        relative = path.relative_to(backend)
        lines = path.read_text(encoding="utf-8").splitlines()
        first = diagnostic["location"]["row"]
        last = diagnostic["end_location"]["row"]
        source = tuple(lines[first - 1 : last])
        yield (relative.as_posix(), diagnostic["code"], diagnostic["message"], source)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True, help="Previous revision or PR base SHA")
    parser.add_argument("--default-branch", required=True, help="Base for a newly pushed branch")
    args = parser.parse_args()
    repo = Path(git(Path.cwd(), "rev-parse", "--show-toplevel").decode().strip()).resolve()
    base = args.base
    if base == "0" * 40:
        base = git(repo, "merge-base", "HEAD", f"origin/{args.default_branch}").decode().strip()

    current = repo / "backend"
    current_diagnostics = check_ruff(current)
    with tempfile.TemporaryDirectory(prefix="backend-lint-base-") as directory:
        archive = git(repo, "archive", "--format=zip", base, "backend")
        with ZipFile(io.BytesIO(archive)) as snapshot:
            snapshot.extractall(directory)
        baseline = Path(directory).resolve() / "backend"
        previous = Counter(lint_keys(baseline, check_ruff(baseline)))

    new_violations = 0
    for diagnostic, key in zip(current_diagnostics, lint_keys(current, current_diagnostics), strict=True):
        path, code, message, _ = key
        location = diagnostic["location"]
        is_new = previous[key] == 0
        if is_new:
            new_violations += 1
        else:
            previous[key] -= 1
        classification = "new" if is_new else "existing"
        print(f"{path}:{location['row']}:{location['column']}: {code} {message} ({classification})")

    print(f"Ruff reported {len(current_diagnostics)} violations, including {new_violations} new violations.")
    return int(bool(new_violations))


if __name__ == "__main__":
    sys.exit(main())
