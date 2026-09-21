"""
Static analysis: run several tools over a materialised repository and normalise
whatever they say into one shape.

Lives here rather than in the Java backend because every one of these is a CLI
with its own runtime (Architecture.md ADR-4). The backend holds the file
contents; this service holds the tools, so the contents come over HTTP and are
written to a scratch directory for the duration of the scan.

Two rules shape everything below:

  * **A tool that fails must not fail the analysis.** Seven tools run; one of
    them hitting a parse error, a missing manifest or a timeout should cost its
    own findings and nothing else. Every failure is reported by name in
    ``tools_failed`` so a thin report is visibly thin rather than quietly wrong.

  * **Normalise, do not pass through.** Each tool has its own severity
    vocabulary and its own idea of a category. Leaving them as-is pushes the
    translation into the UI, where it would be done differently in each place
    that touches it.
"""
from __future__ import annotations

import json
import logging
import os
import shutil
import subprocess
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field, asdict
from pathlib import Path
from typing import Any, Iterable

log = logging.getLogger("toolbox.analysis")

RULES_DIR = Path(__file__).parent / "rules"

# Normalised vocabularies. The backend and the UI both rely on these exact
# strings, so they are defined once, here.
SEVERITIES = ("critical", "high", "medium", "low", "info")
CATEGORIES = ("security", "performance", "maintainability", "correctness", "style")

# A single tool that has not finished by now is not about to. The whole analysis
# is bounded separately; this stops one pathological file holding the rest up.
DEFAULT_TOOL_TIMEOUT = 180

# Findings past this point are not read by anyone. Truncating is reported.
MAX_FINDINGS_PER_TOOL = 400


@dataclass
class Finding:
    tool: str
    path: str
    line: int
    severity: str
    category: str
    title: str
    description: str = ""
    suggestion: str = ""


@dataclass
class AnalysisResult:
    findings: list[Finding] = field(default_factory=list)
    # path -> highest cyclomatic complexity found in that file. Feeds both the
    # maintainability score and hot-file selection on the backend.
    complexity: dict[str, int] = field(default_factory=dict)
    tools_run: list[str] = field(default_factory=list)
    tools_failed: dict[str, str] = field(default_factory=dict)
    duration_ms: int = 0
    truncated: bool = False

    def to_dict(self) -> dict[str, Any]:
        return {
            "findings": [asdict(f) for f in self.findings],
            "complexity": self.complexity,
            "toolsRun": self.tools_run,
            "toolsFailed": self.tools_failed,
            "durationMs": self.duration_ms,
            "truncated": self.truncated,
        }


# ---------------------------------------------------------------------------
# Running processes
# ---------------------------------------------------------------------------

def _run(command: list[str], cwd: Path, timeout: int) -> subprocess.CompletedProcess:
    """
    Run a tool and hand back whatever it produced.

    A non-zero exit is not treated as an error: most of these tools exit
    non-zero precisely *because* they found something, which is the successful
    case. Callers judge by whether the output parses.
    """
    return subprocess.run(
        command,
        cwd=str(cwd),
        capture_output=True,
        text=True,
        timeout=timeout,
        check=False,
        env={**os.environ, "LC_ALL": "C.UTF-8"},
    )


def _normalise(path: str) -> str:
    """Strip the ``./`` prefixes tools add, without touching a leading dotfile name."""
    cleaned = path.replace("\\", "/")
    while cleaned.startswith("./"):
        cleaned = cleaned[2:]
    return cleaned.lstrip("/")


def _relative(path: str, root: Path) -> str:
    """
    Normalise whatever a tool reported into a repository-relative path.

    The tools disagree: semgrep and ruff report ``src/Main.java``, lizard and
    gitleaks report ``./src/Main.java``, and an absolute scratch path turns up
    too. The backend joins these against ``source_files.path`` to decide which
    file a finding opens, so a single leading ``./`` is the difference between a
    finding that opens at the right line and one that silently matches nothing.

    Resolution is against ``root``, not the process working directory - the
    tools run with ``cwd=root`` but this code does not, so ``Path.resolve()``
    alone would anchor a relative path to ``/app`` and then fail to relativise.
    """
    if not path:
        return ""
    candidate = Path(path)
    resolved = (candidate if candidate.is_absolute() else root / candidate).resolve()
    try:
        return str(resolved.relative_to(root.resolve())).replace("\\", "/")
    except (ValueError, OSError):
        return _normalise(path)


# ---------------------------------------------------------------------------
# semgrep
# ---------------------------------------------------------------------------

_SEMGREP_SEVERITY = {"ERROR": "high", "WARNING": "medium", "INFO": "low"}


def run_semgrep(root: Path, timeout: int) -> tuple[list[Finding], dict[str, int]]:
    result = _run(
        [
            "semgrep", "scan",
            "--config", str(RULES_DIR),
            "--json",
            "--quiet",
            "--no-git-ignore",
            "--metrics", "off",
            "--timeout", "10",
            ".",
        ],
        root,
        timeout,
    )
    payload = json.loads(result.stdout or "{}")
    findings: list[Finding] = []

    for item in payload.get("results", []):
        extra = item.get("extra", {})
        metadata = extra.get("metadata", {}) or {}
        category = metadata.get("category", "correctness")
        message = (extra.get("message") or "").strip()
        # The rule id is a better title than the first sentence of the message,
        # which is usually a whole paragraph.
        title = item.get("check_id", "semgrep").split(".")[-1].replace("-", " ").capitalize()

        findings.append(Finding(
            tool="semgrep",
            path=_relative(item.get("path", ""), root),
            line=max(1, int(item.get("start", {}).get("line", 1))),
            severity=_SEMGREP_SEVERITY.get(extra.get("severity", "WARNING"), "medium"),
            category=category if category in CATEGORIES else "correctness",
            title=title,
            description=message,
        ))
    return findings, {}


# ---------------------------------------------------------------------------
# lizard - cyclomatic complexity
# ---------------------------------------------------------------------------

# Thresholds, not a continuum. A function at 11 is not meaningfully worse than
# one at 10, so only the bands where the advice actually changes are reported.
COMPLEXITY_HIGH = 25
COMPLEXITY_MEDIUM = 15


def run_lizard(root: Path, timeout: int) -> tuple[list[Finding], dict[str, int]]:
    result = _run(["lizard", "--csv", "."], root, timeout)

    findings: list[Finding] = []
    complexity: dict[str, int] = {}

    for row in (result.stdout or "").splitlines():
        parts = row.split(",")
        # nloc,ccn,token,param,length,location,file,name,long_name,start,end
        if len(parts) < 8:
            continue
        try:
            ccn = int(parts[1])
            path = _relative(parts[6].strip('"'), root)
            name = parts[7].strip('"')
            start_line = int(parts[-2])
        except (ValueError, IndexError):
            continue

        complexity[path] = max(complexity.get(path, 0), ccn)

        if ccn < COMPLEXITY_MEDIUM:
            continue
        findings.append(Finding(
            tool="lizard",
            path=path,
            line=max(1, start_line),
            severity="medium" if ccn < COMPLEXITY_HIGH else "high",
            category="maintainability",
            title=f"{name} has cyclomatic complexity {ccn}",
            description=(
                f"{ccn} independent paths through one function. That is the number of "
                "cases a test suite has to cover to exercise it, and the number a reader "
                "has to hold in their head at once."
            ),
            suggestion="Extract the independent branches into named functions.",
        ))
    return findings, complexity


# ---------------------------------------------------------------------------
# ruff - Python linting
# ---------------------------------------------------------------------------

_RUFF_CATEGORY = {"S": "security", "B": "correctness", "C": "maintainability", "E": "style", "W": "style"}


def run_ruff(root: Path, timeout: int) -> tuple[list[Finding], dict[str, int]]:
    if not any(root.rglob("*.py")):
        raise SkipTool("no Python files")

    result = _run(
        ["ruff", "check", "--output-format", "json", "--no-cache",
         "--select", "E,F,B,S,C90,W", "--exit-zero", "."],
        root,
        timeout,
    )
    findings = []
    for item in json.loads(result.stdout or "[]"):
        code = item.get("code") or ""
        findings.append(Finding(
            tool="ruff",
            path=_relative(item.get("filename", ""), root),
            line=max(1, int((item.get("location") or {}).get("row", 1))),
            severity="high" if code.startswith("S") else "low",
            category=_RUFF_CATEGORY.get(code[:1], "style"),
            title=f"{code} {item.get('message', '')}".strip(),
            description=item.get("message", ""),
        ))
    return findings, {}


# ---------------------------------------------------------------------------
# gitleaks - committed secrets
# ---------------------------------------------------------------------------

def run_gitleaks(root: Path, timeout: int) -> tuple[list[Finding], dict[str, int]]:
    report = root.parent / "gitleaks.json"
    _run(
        ["gitleaks", "detect", "--no-git", "--source", ".",
         "--report-format", "json", "--report-path", str(report), "--redact", "--exit-code", "0"],
        root,
        timeout,
    )
    if not report.exists():
        return [], {}

    findings = []
    for item in json.loads(report.read_text() or "[]"):
        findings.append(Finding(
            tool="gitleaks",
            path=_relative(item.get("File", ""), root),
            line=max(1, int(item.get("StartLine", 1))),
            severity="critical",
            category="security",
            title=f"Possible {item.get('RuleID', 'secret')} committed",
            # --redact is on, so the value itself never reaches this process,
            # let alone the database or a model prompt.
            description=(
                f"{item.get('Description', 'A credential-shaped string')} was found in the "
                "working tree. Anything committed stays in history - rotate it first, then "
                "move it to configuration."
            ),
            suggestion="Rotate the credential, then read it from the environment.",
        ))
    report.unlink(missing_ok=True)
    return findings, {}


# ---------------------------------------------------------------------------
# osv-scanner - known vulnerabilities in declared dependencies
# ---------------------------------------------------------------------------

_MANIFESTS = ("pom.xml", "build.gradle", "package.json", "package-lock.json",
              "requirements.txt", "go.mod", "Cargo.toml", "Gemfile.lock")

_OSV_SEVERITY = {"CRITICAL": "critical", "HIGH": "high", "MODERATE": "medium",
                 "MEDIUM": "medium", "LOW": "low"}


def run_osv_scanner(root: Path, timeout: int) -> tuple[list[Finding], dict[str, int]]:
    manifests = [p for p in root.rglob("*") if p.name in _MANIFESTS]
    if not manifests:
        raise SkipTool("no dependency manifest")

    result = _run(["osv-scanner", "--format", "json", "--recursive", "."], root, timeout)
    payload = json.loads(result.stdout or "{}")

    findings = []
    for scanned in payload.get("results", []):
        source = _relative((scanned.get("source") or {}).get("path", ""), root)
        for package in scanned.get("packages", []):
            name = (package.get("package") or {}).get("name", "dependency")
            version = (package.get("package") or {}).get("version", "")
            for vuln in package.get("vulnerabilities", []):
                findings.append(Finding(
                    tool="osv-scanner",
                    path=source,
                    line=1,
                    severity=_worst_osv_severity(vuln),
                    category="security",
                    title=f"{name} {version}: {vuln.get('id', 'known vulnerability')}",
                    description=(vuln.get("summary") or "").strip(),
                    suggestion="Upgrade to a version that is not affected.",
                ))
    return findings, {}


def _worst_osv_severity(vuln: dict[str, Any]) -> str:
    for entry in vuln.get("severity", []) or []:
        mapped = _OSV_SEVERITY.get(str(entry.get("score", "")).upper())
        if mapped:
            return mapped
    for affected in vuln.get("affected", []) or []:
        rating = ((affected.get("database_specific") or {}).get("severity") or "").upper()
        if rating in _OSV_SEVERITY:
            return _OSV_SEVERITY[rating]
    return "medium"


# ---------------------------------------------------------------------------
# Orchestration
# ---------------------------------------------------------------------------

class SkipTool(Exception):
    """Raised when a tool has nothing to work on. Not a failure, and not reported as one."""


TOOLS = {
    "semgrep": run_semgrep,
    "lizard": run_lizard,
    "ruff": run_ruff,
    "gitleaks": run_gitleaks,
    "osv-scanner": run_osv_scanner,
}


def materialise(files: Iterable[dict[str, str]], root: Path) -> int:
    """
    Write the posted file contents into a scratch directory.

    Paths are re-validated here even though the backend already validated them.
    This service accepts input over HTTP and has no way to know what checked it;
    a traversal in a path would otherwise write outside the scratch directory.
    """
    written = 0
    resolved_root = root.resolve()

    for item in files:
        raw = (item.get("path") or "").replace("\\", "/").lstrip("/")
        if not raw or ".." in raw.split("/"):
            continue
        target = (root / raw).resolve()
        if not str(target).startswith(str(resolved_root)):
            continue
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(item.get("content") or "", encoding="utf-8", errors="replace")
        written += 1
    return written


def analyse(files: list[dict[str, str]], timeout: int = DEFAULT_TOOL_TIMEOUT) -> AnalysisResult:
    started = time.monotonic()
    result = AnalysisResult()

    workspace = Path(tempfile.mkdtemp(prefix="analyse-"))
    root = workspace / "repo"
    root.mkdir()

    try:
        materialise(files, root)

        # Every tool is a subprocess, so threads are the right primitive: they
        # spend their lives in wait(), and the work is in other processes.
        with ThreadPoolExecutor(max_workers=len(TOOLS)) as pool:
            futures = {name: pool.submit(fn, root, timeout) for name, fn in TOOLS.items()}

            for name, future in futures.items():
                try:
                    findings, complexity = future.result()
                except SkipTool as skipped:
                    log.info("%s skipped: %s", name, skipped)
                    continue
                except subprocess.TimeoutExpired:
                    result.tools_failed[name] = f"timed out after {timeout}s"
                    continue
                except Exception as ex:  # noqa: BLE001 - one tool must not fail the scan
                    log.warning("%s failed", name, exc_info=True)
                    result.tools_failed[name] = f"{type(ex).__name__}: {ex}"
                    continue

                if len(findings) > MAX_FINDINGS_PER_TOOL:
                    findings = findings[:MAX_FINDINGS_PER_TOOL]
                    result.truncated = True

                result.tools_run.append(name)
                result.findings.extend(findings)
                for path, ccn in complexity.items():
                    result.complexity[path] = max(result.complexity.get(path, 0), ccn)
    finally:
        shutil.rmtree(workspace, ignore_errors=True)

    result.tools_run.sort()
    result.duration_ms = int((time.monotonic() - started) * 1000)
    return result
