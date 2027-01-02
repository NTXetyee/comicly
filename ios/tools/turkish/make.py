"""Writes the app's Turkish: ios/Comicly/Resources/tr.lproj/{Localizable.strings,core_messages.json}.

The English text in the code is the key. A Turkish text comes from, in this order: ios.json here (texts only iOS has, or
says differently), the Windows app's table, the Android app's. Values are {0}, {1} … in all of them.

Usage: make.py <texts.json>   the list a CI build makes (artifact "texts", ios/scripts/app-texts.py)
       make.py --source       the texts as found in the source, to see what is missing before a build
"""

import json
import pathlib
import re
import sys
import xml.etree.ElementTree as xml

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[2]
OUT = ROOT / "ios/Comicly/Resources/tr.lproj"
SPECIFIER = re.compile(r"%(?:(\d+)\$)?(?:@|lld|llu|ld|lf|d|f|u)")


def plain(text):
    """One way to write a text: values as {n}, one kind of apostrophe, dots and spaces."""
    count = iter(range(99))
    text = SPECIFIER.sub(lambda m: "{%d}" % (int(m[1]) - 1 if m[1] else next(count)), text)
    return text.replace("%%", "%").replace("’", "'").replace("`", "'").replace("…", "...").strip()


def android():
    def read(folder):
        found = {}
        for file in sorted((ROOT / "android/app/src/main/res" / folder).glob("strings*.xml")):
            for node in xml.parse(file).getroot():
                clean = lambda t: re.sub(r"\\(['\"@?])", r"\1", (t or "").replace("\\n", "\n")).strip()
                if node.tag == "string":
                    found[node.get("name")] = clean("".join(node.itertext()))
                elif node.tag == "plurals":
                    for item in node:
                        found[f"{node.get('name')}/{item.get('quantity')}"] = clean(item.text)
        return found
    english, turkish = read("values"), read("values-tr")
    table = {}
    for name, text in english.items():
        own = turkish.get(name)
        if name.endswith("/one"):
            # "%1$s title" for one: here the 1 is part of the text. Turkish has one form for every number.
            own = own or turkish.get(name[:-4] + "/other")
            if own and text.startswith(("%1$s ", "%1$d ")):
                later = lambda t: re.sub(r"%(\d+)\$", lambda m: "%%%d$" % (int(m[1]) - 1), re.sub(r"%1\$[sd]", "1", t))
                table.setdefault(plain(later(text).replace("$s", "$@")), plain(later(own).replace("$s", "$@")))
        if own:
            table.setdefault(plain(text.replace("$s", "$@")), plain(own.replace("$s", "$@")))
    return table


def literals(code, i=0, until=None):
    """Every string literal from `i` on, also those inside another's values; ends at the bracket `until`."""
    depth = 0
    while i < len(code):
        if code.startswith("//", i):
            i = code.find("\n", i) % (len(code) + 1)
        elif code[i] == '"':
            start, out, n, i = i, "", 0, i + 1
            while code[i] != '"':
                if code.startswith("\\(", i):
                    inner = literals(code, i + 2, ")")
                    end = yield from inner
                    i, out, n = end, out + "{%d}" % n, n + 1
                elif code[i] == "\\":
                    out, i = out + {"n": "\n"}.get(code[i + 1], code[i + 1]), i + 2
                else:
                    out, i = out + code[i], i + 1
            i += 1
            yield start, out
        else:
            if until:
                if code[i] == until and depth == 0:
                    return i + 1
                depth += (code[i] == "(") - (code[i] == ")")
            i += 1
    return i


def source():
    """Every text in the app's code that looks like one for the user."""
    texts = {}
    for file in sorted((ROOT / "ios/Comicly").rglob("*.swift")):
        code = file.read_text(encoding="utf-8")
        for start, text in literals(code):
            line = code[code.rfind("\n", 0, start) + 1 : start]
            words = re.sub(r"\{\d\}", "", text)
            if re.search(r"[A-Za-z]{2}", words) and (re.search(r"[A-Z ]", words) or "localized" in line):
                texts.setdefault(plain(text), f"{file.name}: {line.strip()[-50:]}")
    return texts


def main():
    load = lambda p: json.loads(pathlib.Path(p).read_text(encoding="utf-8"))
    windows = load(ROOT / "windows/Strings/tr.json")
    own = {plain(k): v for k, v in load(HERE / "ios.json").items()}
    table = android()
    table.update({plain(k): plain(v) for k, v in windows["app"].items()})
    table.update(own)
    if sys.argv[1] == "--source":
        for text, where in source().items():
            if text not in table:
                print(json.dumps(text, ensure_ascii=False), "  #", where)
        return
    same = set(load(HERE / "same.json"))
    missing, lines = [], []
    for key in load(sys.argv[1]):
        if not re.search(r"[A-Za-z]{2}", SPECIFIER.sub("", key)) or key in same:
            continue
        turkish = table.get(plain(key))
        if turkish is None:
            missing.append(key)
            continue
        kinds = [m[0] if not m[1] else "%" + m[0].split("$")[1] for m in SPECIFIER.finditer(key)]
        # A value keeps its kind and says which one it is: Turkish often turns them around.
        text = re.sub(r"\{(\d+)\}", lambda m: f"%{int(m[1]) + 1}${kinds[int(m[1])][1:]}", turkish.replace("%", "%%") if kinds else turkish)
        quote = lambda t: t.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "\\n")
        lines.append(f'"{quote(key)}" = "{quote(text.replace(chr(39), "’").replace("...", "…"))}";')
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "Localizable.strings").write_text("/* Made by ios/tools/turkish/make.py. Do not edit. */\n" + "\n".join(sorted(lines)) + "\n", encoding="utf-8", newline="\n")
    (OUT / "core_messages.json").write_text(json.dumps({**windows["core"], **load(HERE / "core.json")}, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
    print(f"{len(lines)} texts in Turkish, {len(missing)} missing")
    for key in missing:
        print("  ", json.dumps(key, ensure_ascii=False))
    sys.exit(1 if missing else 0)


main()
