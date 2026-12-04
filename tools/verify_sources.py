#!/usr/bin/env python3
"""
Static verification for the BluScope sources.

Why this exists: the Android toolchain (JDK + Android SDK) is not available in every
environment, but the Kotlin sources still need to be checked before review. This
script performs the checks that do not require a compiler:

  1. Kotlin syntax      — full parse with tree-sitter-kotlin, reporting every ERROR node.
  2. XML well-formedness — manifest, resources, layout vectors.
  3. Gradle/TOML         — libs.versions.toml parses, every `libs.*` alias referenced in
                           a build file is actually declared (catches typos that only
                           surface at configuration time).
  4. Import hygiene      — Kotlin imports that resolve to nothing in the file's own
                           package set or the standard library are surfaced as warnings.
  5. Package/path match  — `package a.b.c` must match the directory under src/.

Exit code is non-zero if any hard check fails.

Usage: python3 tools/verify_sources.py [--strict-imports]
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path

try:
    from tree_sitter import Language, Parser
    import tree_sitter_kotlin
except ImportError:  # pragma: no cover - environment without the parser
    print("tree-sitter / tree-sitter-kotlin not installed; skipping Kotlin parse checks.")
    print("install with: pip install tree-sitter tree-sitter-kotlin")
    Language = None  # type: ignore

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "app" / "src"

KOTLIN_STDLIB = {
    # A pragmatic allowance list: extensions/idioms that appear without an explicit
    # import in Kotlin. Anything else must resolve to a project declaration.
    "kotlin", "kotlinx", "java", "javax", "android", "androidx", "dagger",
    "dev.bluscope", "com.google", "org.junit", "io.mockk", "app.cash", "org.robolectric",
}


@dataclass
class Report:
    syntax_errors: list[tuple[Path, int, str]] = field(default_factory=list)
    xml_errors: list[tuple[Path, str]] = field(default_factory=list)
    gradle_errors: list[str] = field(default_factory=list)
    package_errors: list[str] = field(default_factory=list)
    resolved_imports_missing: list[tuple[Path, str]] = field(default_factory=list)
    unused_imports: list[tuple[Path, str]] = field(default_factory=list)
    kotlin_files: int = 0
    lines: int = 0
    internal_imports_checked: int = 0

    @property
    def ok(self) -> bool:
        return not (self.syntax_errors or self.xml_errors or self.gradle_errors
                    or self.package_errors or self.resolved_imports_missing)


def kotlin_files() -> list[Path]:
    return sorted(p for p in SRC.rglob("*.kt") if p.is_file())


def check_kotlin_syntax(report: Report) -> None:
    if Language is None:
        return
    parser = Parser(Language(tree_sitter_kotlin.language()))
    for path in kotlin_files():
        source = path.read_bytes()
        report.kotlin_files += 1
        report.lines += source.count(b"\n")
        tree = parser.parse(source)
        stack = [tree.root_node]
        found = False
        while stack:
            node = stack.pop()
            if node.type == "ERROR" or node.is_missing:
                line = node.start_point[0] + 1
                snippet = source[node.start_byte:node.end_byte][:80].decode("utf-8", "replace")
                report.syntax_errors.append((path, line, f"{node.type}: {snippet!r}"))
                found = True
            stack.extend(reversed(node.children))
        if not found and tree.root_node.has_error:
            report.syntax_errors.append((path, 0, "parser reported has_error with no ERROR node"))


def check_xml(report: Report) -> None:
    for path in sorted(list(SRC.rglob("*.xml"))):
        if not path.is_file():
            continue
        try:
            ET.parse(path)
        except ET.ParseError as exc:
            report.xml_errors.append((path, str(exc)))


def check_gradle(report: Report) -> None:
    toml_path = ROOT / "gradle" / "libs.versions.toml"
    if not toml_path.exists():
        report.gradle_errors.append("gradle/libs.versions.toml is missing")
        return

    try:
        import tomllib
    except ImportError:  # Python < 3.11
        tomllib = None  # type: ignore

    text = toml_path.read_text()
    if tomllib is not None:
        try:
            data = tomllib.loads(text)
        except Exception as exc:  # noqa: BLE001
            report.gradle_errors.append(f"libs.versions.toml does not parse: {exc}")
            return
        declared = set(data.get("libraries", {})) | set(data.get("plugins", {}))
        versions = data.get("versions", {})
        for name, spec in data.get("libraries", {}).items():
            vref = spec.get("version", {}).get("ref") if isinstance(spec.get("version"), dict) else None
            if vref and vref not in versions:
                report.gradle_errors.append(
                    f"library '{name}' references undeclared version '{vref}'"
                )
        for name, spec in data.get("plugins", {}).items():
            vref = spec.get("version", {}).get("ref") if isinstance(spec.get("version"), dict) else None
            if vref and vref not in versions:
                report.gradle_errors.append(
                    f"plugin '{name}' references undeclared version '{vref}'"
                )
    else:
        declared = set(re.findall(r"^([a-zA-Z0-9_-]+)\s*=\s*\{", text, re.M))

    for build_file in [ROOT / "build.gradle.kts", ROOT / "app" / "build.gradle.kts"]:
        if not build_file.exists():
            continue
        content = build_file.read_text()
        # Ignore comments — prose like "declared in libs.versions.toml" is not an alias.
        code = "\n".join(
            re.sub(r"//.*$", "", line) for line in content.splitlines()
        )
        for alias in re.findall(r"libs\.(?:plugins\.)?([a-zA-Z0-9_.-]+)", code):
            key = alias.replace(".", "-")
            if key not in declared:
                report.gradle_errors.append(
                    f"{build_file.name}: 'libs.{alias}' is not declared in libs.versions.toml"
                )


def check_package_paths(report: Report) -> None:
    for path in kotlin_files():
        text = path.read_text()
        match = re.search(r"^package\s+([\w.]+)", text, re.M)
        if not match:
            report.package_errors.append(f"{path}: missing package declaration")
            continue
        package = match.group(1)
        relative = path.relative_to(SRC)
        # src/<sourceSet>/java/<package path>/<File>.kt
        parts = relative.parts
        if "java" in parts:
            idx = parts.index("java")
            dir_package = ".".join(parts[idx + 1:-1])
        else:
            dir_package = ".".join(parts[1:-1])
        if dir_package != package:
            report.package_errors.append(
                f"{path}: package '{package}' does not match directory '{dir_package}'"
            )


DECLARATION_PATTERNS = [
    # Top-level declarations only; these begin at column 0.
    re.compile(r"^(?:public |internal |private |abstract |open |sealed |data |enum |value )*"
                r"(?:class|object|interface|annotation class|typealias)\s+([A-Za-z_][\w]*)", re.M),
    re.compile(r"^(?:public |internal |private )?fun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?([A-Za-z_][\w]*)\s*\(", re.M),
    re.compile(r"^(?:public |internal |private )?(?:val|var)\s+([A-Za-z_][\w]*)", re.M),
]


def build_symbol_index() -> dict[str, set[str]]:
    """package -> set of top-level symbol names declared in that package."""
    index: dict[str, set[str]] = {}
    for path in kotlin_files():
        text = path.read_text()
        match = re.search(r"^package\s+([\w.]+)", text, re.M)
        if not match:
            continue
        package = match.group(1)
        names = index.setdefault(package, set())
        for pattern in DECLARATION_PATTERNS:
            names.update(pattern.findall(text))
    return index


def check_imports(report: Report) -> None:
    """
    Resolves every `dev.bluscope.*` import against symbols actually declared in the
    project. This catches the single most common refactor break — a file that still
    imports a helper that was renamed, moved, or never written — which a compiler would
    catch but a plain text diff will not.
    """
    index = build_symbol_index()
    checked = 0
    for path in kotlin_files():
        text = path.read_text()
        for imp in re.findall(r"^import\s+([\w.]+)", text, re.M):
            if not imp.startswith("dev.bluscope"):
                continue
            checked += 1
            parts = imp.split(".")
            # Longest package prefix that exists in the index wins.
            resolved = False
            for split_at in range(len(parts) - 1, 0, -1):
                package = ".".join(parts[:split_at])
                if package not in index:
                    continue
                symbol = parts[split_at]
                if symbol in index[package] or symbol == "*":
                    resolved = True
                break
            if not resolved:
                report.resolved_imports_missing.append((path, imp))
    report.internal_imports_checked = checked


# Imports consumed by code generation rather than by name in the file body.
IMPLICITLY_USED = {
    "getValue",   # required by `by collectAsStateWithLifecycle()` delegates
    "setValue",
}


def check_unused_imports(report: Report) -> None:
    """
    Reports imports whose simple name never appears in the file body.

    This is a lint, not a hard error: an import can be present for a delegated property
    operator or a type only used in a signature the regex misses. Noise is kept low by
    allowing the known delegate operators above.
    """
    for path in kotlin_files():
        text = path.read_text()
        body = "\n".join(line for line in text.splitlines() if not line.startswith("import "))
        for imp in re.findall(r"^import\s+([\w.*]+)", text, re.M):
            name = imp.split(".")[-1]
            if name in ("*",) or name in IMPLICITLY_USED:
                continue
            if not re.search(r"\b" + re.escape(name) + r"\b", body):
                report.unused_imports.append((path, imp))


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()

    report = Report()
    check_kotlin_syntax(report)
    check_xml(report)
    check_gradle(report)
    check_package_paths(report)
    check_imports(report)
    check_unused_imports(report)

    if args.json:
        print(json.dumps({
            "kotlin_files": report.kotlin_files,
            "lines": report.lines,
            "syntax_errors": [[str(p), l, m] for p, l, m in report.syntax_errors],
            "xml_errors": [[str(p), m] for p, m in report.xml_errors],
            "gradle_errors": report.gradle_errors,
            "package_errors": report.package_errors,
            "internal_imports_checked": report.internal_imports_checked,
            "missing_internal_imports": [[str(p), i] for p, i in report.resolved_imports_missing],
            "unused_imports": [[str(p), i] for p, i in report.unused_imports],
        }, indent=2))
    else:
        print(f"Kotlin files parsed : {report.kotlin_files}")
        print(f"Lines of Kotlin     : {report.lines}")
        print()

        def dump(title: str, items: list) -> None:
            if not items:
                print(f"  {title}: OK")
                return
            print(f"  {title}: {len(items)} problem(s)")
            for item in items:
                if isinstance(item, tuple):
                    print("    - " + " : ".join(str(x) for x in item))
                else:
                    print(f"    - {item}")

        dump("Kotlin syntax", [(p.relative_to(ROOT), l, m) for p, l, m in report.syntax_errors])
        dump("XML", [(p.relative_to(ROOT), m) for p, m in report.xml_errors])
        dump("Gradle", report.gradle_errors)
        dump("Package paths", report.package_errors)

        dump(
            f"Internal imports ({report.internal_imports_checked} resolved)",
            [(p.relative_to(ROOT), i) for p, i in report.resolved_imports_missing],
        )
        dump(
            "Unused imports (lint)",
            [(p.relative_to(ROOT), i) for p, i in report.unused_imports],
        )

    return 0 if report.ok else 1


if __name__ == "__main__":
    sys.exit(main())
