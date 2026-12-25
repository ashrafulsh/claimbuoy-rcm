#!/usr/bin/env python3
import io
import re
import subprocess
import sys
import tokenize

DOUBLE = r'"(?:\\.|[^"\\])*"'
SINGLE = r"'(?:\\.|[^'\\\n])*'"
HASH = r"(?<!\S)(?P<comment>#[^\n]*)"
C_STYLE = r"(?P<comment>//[^\n]*|/\*.*?\*/)"
RULES = {
    ".java": re.compile(r'"""(?:\\.|[^\\])*?"""|"(?:\\.|[^"\\\n])*"|' + SINGLE + "|" + C_STYLE, re.S),
    ".sql": re.compile(r"'(?:''|[^'])*'|\"(?:\"\"|[^\"])*\"|(?P<comment>--[^\n]*|/\*.*?\*/)", re.S),
    ".sh": re.compile(r"\\.|" + DOUBLE + r"|'[^']*'|" + HASH, re.S),
    ".yaml": re.compile(r'"(?:\\.|[^"\\\n])*"|(?<![\w])\'(?:\'\'|[^\'\n])*\'|' + HASH, re.S),
    ".css": re.compile(DOUBLE + "|" + SINGLE + r"|(?P<comment>/\*.*?\*/)", re.S),
    ".ts": re.compile(DOUBLE + "|" + SINGLE + r"|`(?:\\.|[^`\\])*`|(?<![:\w\\])" + C_STYLE, re.S),
    ".xml": re.compile(r"(?P<comment><!--.*?-->)", re.S),
    "Dockerfile": re.compile(DOUBLE + "|" + HASH, re.S),
}
ALIASES = {".yml": ".yaml", ".bash": ".sh", ".tsx": ".ts", ".js": ".ts"}
DIRECTIVES = re.compile(r"#!.*|# shellcheck .*")
VERSION_NOTE = re.compile(r"# v\d+(\.\d+)*")
PINNED_ACTION = re.compile(r"\./\S+|\S+@[0-9a-f]{40}(\s+# v\d+(\.\d+)*)?")
ACTION = re.compile(r"\buses:\s*([^\s,}]+(?:\s+#.*)?)")
JOB_IMAGE = re.compile(r"\b(?:container|image):\s*([^\s{][^\s,}]*)")
BASE_IMAGE = re.compile(r"^FROM\s+(?:--\S+\s+)*(\S+)(?:\s+AS\s+(\S+))?", re.I)
LITERAL_OR_COMMENT = RULES[".java"]
DOMAIN = re.compile(r"^(?!.*/src/test/).*(?:^|/)domain/.*\.java$")
FLOATING_POINT = re.compile(r"\b(?:double|float|Double|Float)\b|\b\d[\d_]*(?:\.\d|[eE][+-]?\d|[dDfF]\b)|(?<![\w.])\.\d")
PUBLISHED_PORT = re.compile(r"\"((?:[\d.]+:)?)(\d+):\d+\"")
PINNED_IMAGE = re.compile(r"[A-Z_]+_IMAGE=[a-z0-9./-]+:[\w.-]+@sha256:[0-9a-f]{64}")
DEPENDENCY = re.compile(r"<dependency>.*?</dependency>", re.S)
TEST_ONLY = "<groupId>com.imsweb</groupId>"
DOCUMENT = re.compile(r"^(?:(?:docs|site)/.*|[^/]+)\.(?:md|mdx|png|svg)$")
MADE_BY_TOOLS = re.compile(r"(?:^|/)(?:node_modules|dist|\.astro|\.cache)/")


def git(*arguments):
    return subprocess.run(["git", *arguments], capture_output=True, text=True, check=True).stdout


def our_files():
    return [path for path in git("ls-files", "--cached", "--others", "--exclude-standard", "-z").split("\0") if path]


def suffix(path):
    name = path.rpartition("/")[2]
    if name.startswith("Dockerfile"):
        return "Dockerfile"
    ending = name[name.rfind("."):] if "." in name else ""
    return ALIASES.get(ending, ending)


def read(path):
    try:
        with open(path, encoding="utf-8") as handle:
            return handle.read()
    except FileNotFoundError:
        return ""


def python_comments(source):
    for token in tokenize.generate_tokens(io.StringIO(source).readline):
        if token.type == tokenize.COMMENT:
            yield token.start[0], token.string


def comments(source, kind):
    if kind == ".py":
        found = python_comments(source)
    elif kind in RULES:
        found = (
            (source.count("\n", 0, token.start("comment")) + 1, token.group("comment").splitlines()[0])
            for token in RULES[kind].finditer(source)
            if token.group("comment")
        )
    else:
        return
    for line, text in found:
        text = text.strip()
        if DIRECTIVES.fullmatch(text) or kind == ".yaml" and VERSION_NOTE.fullmatch(text):
            continue
        yield line, text


def check_comments():
    for path in our_files():
        if suffix(path) not in RULES and suffix(path) != ".py":
            continue
        for line, text in comments(read(path), suffix(path)):
            yield f"{path}:{line}: comment in code: {text[:80]}"


def check_documents():
    for entry in git("status", "--ignored", "--porcelain", "--untracked-files=all", "-z").split("\0"):
        path = entry[3:]
        if entry.startswith("!! ") and DOCUMENT.match(path) and not MADE_BY_TOOLS.search(path):
            yield f"{path}: a document that git ignores"


def check_domain():
    for path in our_files():
        if DOMAIN.search(path):
            code = LITERAL_OR_COMMENT.sub(lambda literal: re.sub(r"[^\n]", " ", literal.group()), read(path))
            for number, line in enumerate(code.splitlines(), 1):
                if FLOATING_POINT.search(line):
                    yield f"{path}:{number}: floating point in a domain: {line.strip()[:80]}"


def workflow_pins(line):
    action = ACTION.search(line)
    if action and not PINNED_ACTION.fullmatch(action.group(1).strip()):
        yield f"action without a commit SHA: {action.group(1)}"
    image = JOB_IMAGE.search(line)
    if image and "@sha256:" not in image.group(1):
        yield f"image without a digest: {image.group(1)}"


def check_pins():
    for path in our_files():
        stages = {"scratch"}
        for number, line in enumerate(lines_with_pins(path), 1):
            if path.startswith(".github/"):
                for problem in workflow_pins(line):
                    yield f"{path}:{number}: {problem}"
            elif path.endswith("images.env"):
                if line and not PINNED_IMAGE.fullmatch(line):
                    yield f"{path}:{number}: image without tag and digest: {line}"
            elif base := BASE_IMAGE.match(line):
                name, stage = base.groups()
                if name not in stages and "@sha256:" not in name and not name.startswith("$"):
                    yield f"{path}:{number}: image without a digest: {name}"
                stages.add(stage)


def lines_with_pins(path):
    wanted = path.startswith(".github/") or path.endswith("images.env") or suffix(path) == "Dockerfile"
    return read(path).splitlines() if wanted else []


def check_ports():
    for path in our_files():
        if path.startswith("deploy/") and suffix(path) == ".yaml":
            for number, line in enumerate(read(path).splitlines(), 1):
                for address, port in PUBLISHED_PORT.findall(re.sub(r"\buser:.*", "", line)):
                    if address != "127.0.0.1:" or not 21400 <= int(port) <= 21450:
                        yield f"{path}:{number}: port outside 21400 to 21450 or open to the network: {address}{port}"


def check_test_libraries():
    for path in our_files():
        if path.endswith("pom.xml"):
            for dependency in DEPENDENCY.findall(read(path)):
                if TEST_ONLY in dependency and "<scope>test</scope>" not in dependency:
                    yield f"{path}: a library for tests only, without the scope test: {TEST_ONLY}"


def main():
    problems = [problem for check in (check_comments, check_documents, check_domain, check_pins, check_ports, check_test_libraries) for problem in check()]
    for problem in problems:
        print(problem)
    print(f"guards: {len(problems)} problems")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
