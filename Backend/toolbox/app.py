"""
Toolbox sidecar: tree-sitter parsing for the Java backend.

Exists because tree-sitter's JVM bindings are immature while the platform must
parse many languages (Architecture.md, ADR-4). Stateless and a pure function of
its input, so it can be restarted or scaled without coordination.

Contract: never raise for a malformed file. The backend falls back to window
chunking when this returns nothing, and one bad source file must never fail the
indexing of an entire repository.
"""
from __future__ import annotations

import logging
from typing import Iterable

from fastapi import FastAPI
from pydantic import BaseModel, Field
from tree_sitter_language_pack import get_parser

import analysis

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
log = logging.getLogger("toolbox")

app = FastAPI(title="Project Analyser Toolbox", version="1.0.0")

# Node types that represent a declaration worth indexing, per grammar.
DEFINITION_NODES: dict[str, set[str]] = {
    "java": {
        "class_declaration", "interface_declaration", "enum_declaration",
        "record_declaration", "method_declaration", "constructor_declaration",
    },
    "kotlin": {"class_declaration", "function_declaration", "object_declaration"},
    "python": {"function_definition", "class_definition"},
    "typescript": {
        "class_declaration", "function_declaration", "method_definition",
        "interface_declaration", "type_alias_declaration", "enum_declaration",
    },
    "tsx": {
        "class_declaration", "function_declaration", "method_definition",
        "interface_declaration", "type_alias_declaration",
    },
    "javascript": {"class_declaration", "function_declaration", "method_definition"},
    "go": {"function_declaration", "method_declaration", "type_declaration"},
    "rust": {"function_item", "struct_item", "enum_item", "impl_item", "trait_item"},
    "ruby": {"method", "class", "module"},
    "c_sharp": {"class_declaration", "method_declaration", "interface_declaration"},
    "cpp": {"function_definition", "class_specifier", "struct_specifier"},
    "c": {"function_definition", "struct_specifier"},
    "php": {"class_declaration", "function_definition", "method_declaration"},
    "swift": {"class_declaration", "function_declaration", "protocol_declaration"},
    "scala": {"class_definition", "object_definition", "function_definition"},
}

IMPORT_NODES: dict[str, set[str]] = {
    "java": {"import_declaration"},
    "kotlin": {"import_header"},
    "python": {"import_statement", "import_from_statement"},
    "typescript": {"import_statement"},
    "tsx": {"import_statement"},
    "javascript": {"import_statement"},
    # import_spec only: Go nests one or more specs inside an import_declaration,
    # so matching both collects every path twice.
    "go": {"import_spec"},
    "rust": {"use_declaration"},
    "c_sharp": {"using_directive"},
    "php": {"namespace_use_declaration"},
    "scala": {"import_declaration"},
}

# The backend resolves an import edge by matching the LAST SEGMENT of a specifier
# against file stems, so it needs the module path ("app.models", "./models/user")
# and not the statement that declares it. Returning raw statement text made every
# match fail silently: "from app.models import User" reduced to "models import
# User", and "import b.C;" to "C;", neither of which is any file's stem.
#
# Most grammars expose the path as a named field, which is both cheaper and more
# reliable than walking. Those are tried first, per language, before the fallback.
IMPORT_SPECIFIER_FIELDS = ("source", "module_name", "path", "argument")

# Fallback node types, scoped per language so that an imported *name* is never
# mistaken for a module path - "import { User } from ..." must not yield "User".
IMPORT_SPECIFIER_TYPES: dict[str, tuple[str, ...]] = {
    "java": ("scoped_identifier", "identifier"),
    "kotlin": ("identifier",),
    "python": ("dotted_name",),
    "typescript": ("string",),
    "tsx": ("string",),
    "javascript": ("string",),
    "go": ("interpreted_string_literal", "raw_string_literal"),
    "rust": ("scoped_identifier", "identifier"),
    "c_sharp": ("qualified_name", "identifier"),
    "php": ("qualified_name", "name"),
    "scala": ("stable_identifier", "identifier"),
}

# Chunks larger than this are split; a chunk must fit comfortably inside an
# embedding request and still leave room for neighbours in a prompt.
MAX_CHUNK_CHARS = 6000
MIN_CHUNK_CHARS = 40


class ParseRequest(BaseModel):
    language: str
    path: str = ""
    content: str = Field(default="")


class Symbol(BaseModel):
    kind: str
    name: str
    signature: str | None = None
    startLine: int
    endLine: int


class Chunk(BaseModel):
    content: str
    startLine: int
    endLine: int
    symbolName: str | None = None


class ParseResponse(BaseModel):
    symbols: list[Symbol] = []
    chunks: list[Chunk] = []
    imports: list[str] = []


def _node_text(source: bytes, node) -> str:
    return source[node.start_byte:node.end_byte].decode("utf-8", errors="replace")


def _name_of(source: bytes, node) -> str | None:
    """The declared name, via the grammar's `name` field where one exists."""
    child = node.child_by_field_name("name")
    if child is not None:
        return _node_text(source, child)
    for candidate in node.children:
        if candidate.type in ("identifier", "type_identifier", "field_identifier"):
            return _node_text(source, candidate)
    return None


def _signature(source: bytes, node) -> str:
    """First line of the declaration - enough to convey the shape, cheap in tokens."""
    text = _node_text(source, node)
    first = text.split("\n", 1)[0].strip()
    first = first.removesuffix("{").strip()
    return first[:200]


def _clean_specifier(text: str) -> str:
    """Strips the quoting and punctuation the grammar keeps on a path node."""
    return text.strip().strip("\"'`").strip().rstrip(";").strip()


def _collect_specifiers(source: bytes, node, types: tuple[str, ...], out: list[str]) -> None:
    """
    Descends only into nodes that did NOT match.

    Taking a matching node whole is what keeps "b.C" intact instead of
    collecting its "b" and "C" children separately.
    """
    for child in node.children:
        if child.type in types:
            text = _clean_specifier(_node_text(source, child))
            if text:
                out.append(text)
        else:
            _collect_specifiers(source, child, types, out)


def _import_specifiers(source: bytes, node, language: str) -> list[str]:
    found: list[str] = []
    for field in IMPORT_SPECIFIER_FIELDS:
        child = node.child_by_field_name(field)
        if child is not None:
            text = _clean_specifier(_node_text(source, child))
            if text:
                found.append(text)
    if found:
        return found

    _collect_specifiers(source, node, IMPORT_SPECIFIER_TYPES.get(language, ()), found)
    if found:
        return found

    # Unknown grammar shape: the raw statement is no worse than dropping the
    # edge entirely, and it keeps the failure visible rather than silent.
    return [_clean_specifier(_node_text(source, node))]


def _walk(node) -> Iterable:
    yield node
    for child in node.children:
        yield from _walk(child)


def _split_oversized(text: str, start_line: int, name: str | None) -> list[Chunk]:
    """Splits a large declaration on line boundaries rather than mid-token."""
    lines = text.split("\n")
    chunks: list[Chunk] = []
    buffer: list[str] = []
    buffer_start = start_line
    for offset, line in enumerate(lines):
        buffer.append(line)
        if sum(len(item) + 1 for item in buffer) >= MAX_CHUNK_CHARS:
            chunks.append(Chunk(
                content="\n".join(buffer),
                startLine=buffer_start,
                endLine=start_line + offset,
                symbolName=name,
            ))
            buffer = []
            buffer_start = start_line + offset + 1
    if buffer and len("\n".join(buffer).strip()) >= MIN_CHUNK_CHARS:
        chunks.append(Chunk(
            content="\n".join(buffer),
            startLine=buffer_start,
            endLine=start_line + len(lines) - 1,
            symbolName=name,
        ))
    return chunks


@app.post("/parse", response_model=ParseResponse)
def parse(request: ParseRequest) -> ParseResponse:
    language = request.language
    if not request.content.strip():
        return ParseResponse()

    try:
        parser = get_parser(language)
    except Exception:
        # No grammar for this language. Empty response tells the backend to fall
        # back to window chunking, which is the correct degradation.
        log.info("No grammar for %s (%s)", language, request.path)
        return ParseResponse()

    try:
        source = request.content.encode("utf-8")
        tree = parser.parse(source)
    except Exception:
        log.warning("Parse failed for %s", request.path, exc_info=True)
        return ParseResponse()

    definition_types = DEFINITION_NODES.get(language, set())
    import_types = IMPORT_NODES.get(language, set())

    symbols: list[Symbol] = []
    imports: list[str] = []
    chunks: list[Chunk] = []
    covered_spans: list[tuple[int, int]] = []

    for node in _walk(tree.root_node):
        if node.type in import_types:
            imports.extend(_import_specifiers(source, node, language))
            continue

        if node.type not in definition_types:
            continue

        name = _name_of(source, node)
        if not name:
            continue

        start_line = node.start_point[0] + 1
        end_line = node.end_point[0] + 1
        symbols.append(Symbol(
            kind=node.type.replace("_declaration", "").replace("_definition", "").replace("_item", ""),
            name=name,
            signature=_signature(source, node),
            startLine=start_line,
            endLine=end_line,
        ))

        # Only chunk leaf-most definitions: a class that contains methods is
        # represented by its methods, so the class body is not duplicated.
        has_nested_definition = any(
            child is not node and child.type in definition_types
            for child in _walk(node)
        )
        if has_nested_definition:
            continue

        text = _node_text(source, node)
        if len(text.strip()) < MIN_CHUNK_CHARS:
            continue
        if len(text) > MAX_CHUNK_CHARS:
            chunks.extend(_split_oversized(text, start_line, name))
        else:
            chunks.append(Chunk(content=text, startLine=start_line, endLine=end_line, symbolName=name))
        covered_spans.append((start_line, end_line))

    # Anything outside a declaration - module-level config, top-level scripts -
    # is still worth retrieving, so sweep up the gaps.
    chunks.extend(_uncovered_chunks(request.content, covered_spans))

    return ParseResponse(symbols=symbols, chunks=chunks, imports=list(dict.fromkeys(imports)))


def _uncovered_chunks(content: str, covered: list[tuple[int, int]]) -> list[Chunk]:
    lines = content.split("\n")
    covered_lines = set()
    for start, end in covered:
        covered_lines.update(range(start, end + 1))

    chunks: list[Chunk] = []
    buffer: list[str] = []
    buffer_start = 1
    for number in range(1, len(lines) + 1):
        if number in covered_lines:
            if buffer and len("\n".join(buffer).strip()) >= MIN_CHUNK_CHARS:
                chunks.append(Chunk(
                    content="\n".join(buffer), startLine=buffer_start, endLine=number - 1))
            buffer = []
            buffer_start = number + 1
            continue
        buffer.append(lines[number - 1])
    if buffer and len("\n".join(buffer).strip()) >= MIN_CHUNK_CHARS:
        chunks.append(Chunk(
            content="\n".join(buffer), startLine=buffer_start, endLine=len(lines)))
    return chunks


class AnalyseFile(BaseModel):
    path: str
    language: str = ""
    content: str = ""


class AnalyseRequest(BaseModel):
    files: list[AnalyseFile] = Field(default_factory=list)
    timeoutSeconds: int = analysis.DEFAULT_TOOL_TIMEOUT


@app.post("/analyse")
def analyse(request: AnalyseRequest) -> dict:
    """
    Run the static analysis tools over the posted files.

    Synchronous, and deliberately so: the caller is a background job that is
    already waiting, and an async job API here would mean a second piece of
    state to poll, reconcile and clean up for no gain.

    Never raises for a tool that fails. The response names what ran and what did
    not, so a thin report is visibly thin rather than quietly wrong.
    """
    if not request.files:
        return analysis.AnalysisResult(duration_ms=0).to_dict()

    log.info("Analysing %d files", len(request.files))
    result = analysis.analyse(
        [f.model_dump() for f in request.files],
        timeout=max(10, min(request.timeoutSeconds, 600)),
    )
    log.info("Analysis produced %d findings in %d ms (ran %s, failed %s)",
             len(result.findings), result.duration_ms, result.tools_run, list(result.tools_failed))
    return result.to_dict()


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "up"}


@app.get("/tools")
def tools() -> dict[str, list[str]]:
    """What this image can actually run, so the backend never has to guess."""
    return {"analysis": sorted(analysis.TOOLS)}
