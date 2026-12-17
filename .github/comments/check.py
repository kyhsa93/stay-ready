import hashlib
import os
import subprocess
from functools import cache
from pathlib import Path

import yaml
from tree_sitter_language_pack import get_parser

LANGUAGES = {
    suffix: language
    for language, suffixes in {
        "kotlin": "kt kts",
        "java": "java",
        "javascript": "js jsx mjs cjs",
        "typescript": "ts mts cts",
        "tsx": "tsx",
        "python": "py pyi pyw",
        "bash": "sh bash env",
        "yaml": "yaml yml",
        "toml": "toml",
        "properties": "properties factories marker",
        "css": "css",
        "html": "html htm",
        "sql": "sql",
        "json": "json jsonc",
    }.items()
    for suffix in suffixes.split()
}

WRAPPERS = {
    "backend/gradlew": "a5a5c199ba02189ae8c46a334223371a20599d9c298ef65e7540ede4a3f72d59",
    "backend/gradlew.bat": "f17917f8dbe61182b149273ee78090fec1197442c3f38276af907bfa5190db16",
}

parser = cache(get_parser)


def language_for(path):
    if path.name.lower().split(".")[0] == "dockerfile":
        return "dockerfile"
    return LANGUAGES.get(path.suffix.lower().lstrip("."))


def comments(language, source, workflow=False):
    stack = [parser(language).parse(source).root_node]
    while stack:
        node = stack.pop()
        if node.type.endswith("comment") or node.type == "marginalia":
            if language in {"bash", "python"} and node.start_byte == 0 and node.text.startswith(b"#!"):
                continue
            yield node.start_point.row + 1
        if workflow and node.type == "block_mapping_pair":
            key = node.child_by_field_name("key")
            value = node.child_by_field_name("value")
            if key and value and key.text.strip(b"\"'") == b"run":
                body = value.text
                if body.startswith((b'"', b"'")):
                    body = yaml.safe_load(body).encode()
                elif body.startswith((b"|", b">")):
                    body = body[body.find(b"\n"):]
                for inner in comments("bash", body):
                    yield inner + value.start_point.row
        stack.extend(reversed(node.named_children))


def main():
    paths = subprocess.check_output(["git", "ls-files", "-z"]).split(b"\0")
    scanned = violations = 0
    for raw in filter(None, paths):
        name = os.fsdecode(raw)
        path = Path(name)
        if name in WRAPPERS:
            if hashlib.sha256(path.read_bytes()).hexdigest() != WRAPPERS[name]:
                print(f"{name}: Gradle 배포본 변경을 확인하세요.")
                violations += 1
            continue
        language = language_for(path)
        if not language:
            if path.suffix.lower() in {".md", ".txt", ".png", ".jpg", ".jpeg", ".webp", ".ico", ".woff2", ".jar"}:
                continue
            if path.name in {"LICENSE", ".gitignore", ".dockerignore", ".prettierignore", ".gitattributes"}:
                continue
            print(f"{name}: 검사할 언어 또는 비코드 파일 유형을 등록하세요.")
            violations += 1
            continue
        scanned += 1
        for line in comments(language, path.read_bytes(), name.startswith(".github/workflows/")):
            print(f"{name}:{line}: 코드 주석 금지")
            violations += 1
    print(f"{scanned}개 파일 검사, 위반 {violations}건")
    return int(bool(violations) or not scanned)


if __name__ == "__main__":
    raise SystemExit(main())
