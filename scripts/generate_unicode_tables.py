#!/usr/bin/env python3
"""Writes UnicodeTables.kt and the test copy of GraphemeBreakTest from Unicode 15.1 data files.

Folder names are compared and counted by one fixed Unicode version, not by the phone's own ICU, so the
same name is equal and has the same length on every Android version. Usage, with these files of
https://www.unicode.org/Public/15.1.0/ucd/ in one folder: CaseFolding.txt, DerivedCoreProperties.txt,
auxiliary/GraphemeBreakProperty.txt, auxiliary/GraphemeBreakTest.txt, emoji/emoji-data.txt

    python3 scripts/generate_unicode_tables.py <folder>
"""
import pathlib
import re
import sys
import textwrap

ROOT = pathlib.Path(__file__).resolve().parent.parent
KOTLIN = ROOT / "app/src/main/java/com/kimjisub/launchpad/folders/UnicodeTables.kt"
BREAK_TEST = ROOT / "app/src/test/resources/pack-folders/grapheme-break-15.1.txt"


def properties(path, prop=None):
    """{code point: value} of a UCD property file; [prop] picks one property of a file with several."""
    values = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        fields = [f.strip() for f in line.split("#")[0].split(";")]
        if len(fields) < 2:
            continue
        if prop is not None:
            if fields[1] != prop:
                continue
            value = fields[2] if len(fields) > 2 else prop
        else:
            value = fields[1]
        first, _, last = fields[0].partition("..")
        for cp in range(int(first, 16), int(last or first, 16) + 1):
            values[cp] = value
    return values


def ranges(points):
    out = []
    for cp in sorted(points):
        if out and out[-1][1] == cp - 1:
            out[-1][1] = cp
        else:
            out.append([cp, cp])
    return " ".join(f"{a:X}" if a == b else f"{a:X}-{b:X}" for a, b in out)


def constant(name, value):
    lines = textwrap.wrap(value, 110, break_long_words=False)
    body = " +\n".join(f'\t\t"{line}{" " if i < len(lines) - 1 else ""}"' for i, line in enumerate(lines))
    return f"\tconst val {name} =\n{body}\n"


def main():
    data = pathlib.Path(sys.argv[1])
    gcb = properties(data / "GraphemeBreakProperty.txt")
    conjunct = properties(data / "DerivedCoreProperties.txt", "InCB")
    pictographic = properties(data / "emoji-data.txt", "Extended_Pictographic")

    classes = {}
    for cp, value in gcb.items():
        if value in ("LV", "LVT", "CR", "LF", "ZWJ"):
            continue  # Hangul syllables are computed; the others are single code points.
        classes[cp] = value
    for cp, value in conjunct.items():
        if value == "Consonant":
            assert cp not in gcb, hex(cp)
            classes[cp] = "Consonant"
        elif cp != 0x200D:
            assert gcb.get(cp) == "Extend", hex(cp)
            classes[cp] = "Linker" if value == "Linker" else "ConjunctExtend"
    for cp in pictographic:
        assert cp not in classes, hex(cp)
        classes[cp] = "Pictographic"

    folding = []
    for line in (data / "CaseFolding.txt").read_text(encoding="utf-8").splitlines():
        fields = [f.strip() for f in line.split("#")[0].split(";")]
        if len(fields) >= 3 and fields[1] in ("C", "F"):
            folding.append(fields[0].lstrip("0") + ":" + ",".join(p.lstrip("0") for p in fields[2].split()))

    names = {
        "CONTROL": "Control", "EXTEND": "Extend", "CONJUNCT_EXTEND": "ConjunctExtend", "LINKER": "Linker",
        "CONSONANT": "Consonant", "REGIONAL_INDICATOR": "Regional_Indicator", "PREPEND": "Prepend",
        "SPACING_MARK": "SpacingMark", "HANGUL_L": "L", "HANGUL_V": "V", "HANGUL_T": "T", "PICTOGRAPHIC": "Pictographic",
    }
    assert set(classes.values()) == set(names.values())
    constants = "\n".join(
        constant(name, ranges(cp for cp, v in classes.items() if v == value)) for name, value in names.items()
    )
    KOTLIN.parent.mkdir(parents=True, exist_ok=True)
    KOTLIN.write_text(
        "package com.kimjisub.launchpad.folders\n\n"
        "/**\n"
        " * Unicode 15.1 data for folder names, written by scripts/generate_unicode_tables.py: do not edit.\n"
        " * Grapheme break classes as hexadecimal ranges, and full case folding as \"from:to\" pairs.\n"
        " * © 2023 Unicode®, Inc. Terms of use: https://www.unicode.org/terms_of_use.html\n"
        " */\n"
        "internal object UnicodeTables {\n"
        + constants + "\n" + constant("CASE_FOLDING", " ".join(folding)) + "}\n",
        encoding="utf-8",
    )

    cases = []
    for line in (data / "GraphemeBreakTest.txt").read_text(encoding="utf-8").splitlines():
        line = re.sub(r"\s+", " ", line.split("#")[0]).strip()
        if line:
            cases.append(line)
    BREAK_TEST.parent.mkdir(parents=True, exist_ok=True)
    BREAK_TEST.write_text(
        "# GraphemeBreakTest-15.1.0 without its comments. © 2023 Unicode®, Inc.\n"
        "# Terms of use: https://www.unicode.org/terms_of_use.html\n" + "\n".join(cases) + "\n",
        encoding="utf-8",
    )


if __name__ == "__main__":
    main()
