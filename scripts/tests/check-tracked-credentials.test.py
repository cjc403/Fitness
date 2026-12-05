"""Run the real guard in disposable Git repos; never read the real handover.

Usage: python scripts/tests/check-tracked-credentials.test.py [--json RESULTS]
By default both Windows PowerShell and pwsh are tested when installed.
"""

import argparse
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import tempfile


SOURCE = Path(__file__).resolve().parents[1] / "check-tracked-credentials.ps1"


def check_case(engine, case):
    # A regression to quoted/line-delimited Git output breaks the filename cases.
    with tempfile.TemporaryDirectory(prefix="fitchain guard synthetic ") as temp:
        root = Path(temp)
        repo = root / "repo 中文 space"
        scripts = repo / "scripts"
        scripts.mkdir(parents=True)
        guard = scripts / SOURCE.name
        shutil.copyfile(SOURCE, guard)
        private = root / "交接文档" / "FitChain_项目交接文档.md"
        private.parent.mkdir()
        fake = "SyntheticOnly!" + secrets.token_hex(20)
        private.write_text("| admin | 本机测试 | `" + fake + "` |\n", encoding="utf-8")
        # Isolate Git config so the default core.quotepath=true is really tested.
        env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull)

        def git(*args, check=True):
            return subprocess.run(["git", "-C", str(repo), *args], env=env,
                                  capture_output=True, check=check)

        git("init", "-q")
        assert git("config", "--get", "core.quotepath", check=False).returncode == 1
        if case == "explicit-quotepath-true":
            git("config", "core.quotepath", "true")
        if case == "quotepath-false":
            git("config", "core.quotepath", "false")
        names = ["交付说明.md", "space name.md", "中文 with space [1].md"]
        for name in names:
            (repo / name).write_text("clean\n", encoding="utf-8")
        git("add", "--", ".")
        if case != "quotepath-false":
            assert b"\\" in git("ls-files").stdout, "Fixture must reproduce quoted Git paths"
        expected = 0
        hit_path = None
        if case in ("tracked-chinese", "explicit-quotepath-true", "quotepath-false"):
            hit_path = names[0]
        elif case == "tracked-space":
            hit_path = names[1]
        elif case == "tracked-chinese-space-brackets":
            hit_path = names[2]
        elif case == "untracked-chinese-space":
            hit_path = "未跟踪 with space.md"
        elif case == "newline-filename":
            hit_path = "line\nbreak.md"
            try:
                (repo / hit_path).write_text("clean\n", encoding="utf-8")
            except OSError:
                if os.name == "nt":
                    return {"status": "skip", "reason": "Windows rejects newline filenames"}
                raise
            git("add", "--", hit_path)
        elif case == "ignored-file":
            (repo / ".gitignore").write_text("ignored.md\n", encoding="utf-8")
            (repo / "ignored.md").write_text(fake, encoding="utf-8")
        elif case == "deleted-tracked":
            (repo / names[0]).unlink()
        elif case == "missing-private":
            private.unlink()
            expected = 2
        elif case == "no-candidates":
            private.write_text("No administrator candidates.\n", encoding="utf-8")
            expected = 2
        if hit_path:
            (repo / hit_path).write_text("clean first line\n" + fake + "\n", encoding="utf-8")
            expected = 1
        command = ("[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false); "
                   "& '" + str(guard).replace("'", "''") + "'; exit $LASTEXITCODE")
        proc = subprocess.run([engine, "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", command],
                              env=env, capture_output=True, timeout=30)
        stdout = proc.stdout.decode("utf-8", errors="replace")
        stderr = proc.stderr.decode("utf-8", errors="replace")
        # Never persist captured output, including on failure.
        checks = {
            "exitCode": proc.returncode == expected,
            "noStderr": not stderr.strip(),
            "secretRedacted": fake not in stdout + stderr,
            "statusMarker": ("HIT:" if expected == 1 else "SKIP:" if expected == 2 else "PASS:") in stdout,
            "hitLocation": not hit_path or ("HIT: " + hit_path + ":2 (value redacted)") in stdout,
        }
        return {"status": "pass" if all(checks.values()) else "fail", "exitCode": proc.returncode,
                "expectedExitCode": expected, "checks": checks}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--json", type=Path)
    parser.add_argument("--engine", action="append", help="PowerShell executable; may be repeated")
    args = parser.parse_args()
    engines = args.engine or [path for name in ("powershell.exe", "pwsh")
                              if (path := shutil.which(name))]
    if not engines:
        parser.error("No PowerShell engine found")
    cases = ("clean-default-quotepath", "tracked-chinese", "tracked-space",
             "tracked-chinese-space-brackets", "untracked-chinese-space", "explicit-quotepath-true",
             "quotepath-false", "deleted-tracked", "ignored-file", "missing-private", "no-candidates",
             "newline-filename")
    results = []
    for engine in engines:
        for case in cases:
            result = {"engine": str(engine), "case": case, **check_case(engine, case)}
            results.append(result)
            print(f"{result['status'].upper()}: {Path(engine).name} / {case}")
    report = {"syntheticSecretsOnly": True, "results": results,
              "passed": sum(r["status"] == "pass" for r in results),
              "failed": sum(r["status"] == "fail" for r in results),
              "skipped": sum(r["status"] == "skip" for r in results)}
    if args.json:
        args.json.parent.mkdir(parents=True, exist_ok=True)
        args.json.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Credential guard: {report['passed']} passed, {report['failed']} failed, {report['skipped']} skipped")
    return bool(report["failed"])


if __name__ == "__main__":
    raise SystemExit(main())
