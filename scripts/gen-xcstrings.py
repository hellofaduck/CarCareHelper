#!/usr/bin/env python3
"""Generate ios/CarCareHelper/Localizable.xcstrings from Android string resources.

Sources of truth: app/src/main/res/values/strings*.xml (English, default) and
app/src/main/res/values-ru/strings*.xml (Russian). The generated String
Catalog is committed so Xcode sees a normal source file; when Android strings
change, re-run this script in the same change — the JUnit parity test
(StringsXcstringsParityTest) fails check.sh otherwise.

Known differences from the sources (Android stays verbatim — single source of
truth; both happen only while writing catalog values, and the parity test
(StringsXcstringsParityTest) mirrors them on the Android side):
- Android positional specifiers are converted to their NSString counterparts
  (%1$s → %1$@, %1$d → %1$ld — position kept), so `String(format:)` consumes
  them directly; the test fails if an unconverted specifier ever leaks in.
- One enclosing double-quote pair is stripped, mirroring aapt's build-time
  rule (see strip_enclosing_quotes below).

Usage: python3 scripts/gen-xcstrings.py   (from the repo root or anywhere —
paths resolve relative to this file's ../app).
"""
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
RES_EN = REPO / "app/src/main/res/values"
RES_RU = REPO / "app/src/main/res/values-ru"
OUT = REPO / "ios/CarCareHelper/Localizable.xcstrings"

PLURAL_CATEGORIES = ("zero", "one", "two", "few", "many", "other")

ANDROID_SPECIFIER = re.compile(r"%(\d+)\$([sd])")


def ios_format(value: str) -> str:
    """Android positional specifier → NSString counterpart, position kept.

    %N$s (string) becomes %N$@ (NSObject); %N$d (int) becomes %N$ld (CInt
    long). Literal %% passes through — valid in both engines — and the audit
    that landed this conversion found no non-positional %s/%d in the sources.
    """
    return ANDROID_SPECIFIER.sub(lambda m: "%" + m.group(1) + "$" + ("@" if m.group(2) == "s" else "ld"), value)


def strip_enclosing_quotes(text: str) -> str:
    """Strip ONE enclosing double-quote pair, mirroring aapt's build-time rule.

    Android resource values may be wrapped in a single pair of double quotes to
    protect leading/trailing whitespace from being trimmed; aapt removes exactly
    that pair when compiling the resources, so the Android UI shows the inner
    text — with its whitespace intact and without any quote characters. The raw
    XML text read here still carries the quote characters, so the catalog must
    apply the same strip or iOS would render them literally.

    Canonical example: app/src/main/res/values/strings_oil.xml oil_delta_ml,
    `" (%1$s ml)"` — Android renders ` (150 ml)`; so must iOS. Inner quotes and
    escaped quotes are untouched, and the whitespace inside the pair is
    preserved (that is the whole point of the Android quoting).
    """
    if len(text) >= 2 and text[0] == '"' and text[-1] == '"':
        return text[1:-1]
    return text


def parse_locale(res_dir: Path):
    """key -> value for <string>, key -> {quantity: value} for <plurals>."""
    strings, plurals = {}, {}
    for xml in sorted(res_dir.glob("strings*.xml")):
        for el in ET.parse(xml).getroot():
            if el.tag == "string" and el.get("name"):
                strings[el.get("name")] = strip_enclosing_quotes("".join(el.itertext()))
            elif el.tag == "plurals" and el.get("name"):
                plurals[el.get("name")] = {
                    item.get("quantity"): strip_enclosing_quotes("".join(item.itertext()))
                    for item in el.findall("item")
                }
    return strings, plurals


def main():
    en_s, en_p = parse_locale(RES_EN)
    ru_s, ru_p = parse_locale(RES_RU)

    keys = sorted(set(en_s) | set(en_p))
    problems = [k for k in keys if k not in ru_s and k not in ru_p]
    if problems:
        sys.exit(f"Keys missing from values-ru (RU+EN rule): {problems}")

    catalog = {"sourceLanguage": "en", "strings": {}, "version": "1.0"}
    for key in keys:
        entry = {"localizations": {}}
        for lang, table in (("en", en_s), ("ru", ru_s)):
            if key in table:
                entry["localizations"][lang] = {
                    "stringUnit": {"state": "translated", "value": ios_format(table[key])}
                }
        for lang, table in (("en", en_p), ("ru", ru_p)):
            if key in table:
                variations = {}
                for qty, value in table[key].items():
                    if qty not in PLURAL_CATEGORIES:
                        sys.exit(f"Unknown quantity {qty!r} in plural {key}")
                    variations[qty] = {
                        "stringUnit": {"state": "translated", "value": ios_format(value)}
                    }
                entry["localizations"][lang] = {"variations": {"plural": variations}}
        catalog["strings"][key] = entry

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(catalog, ensure_ascii=False, indent=2, sort_keys=True) + "\n")
    print(f"{OUT.relative_to(REPO)}: {len(catalog['strings'])} keys "
          f"({len(en_s)} strings + {len(en_p)} plurals per locale)")


if __name__ == "__main__":
    main()
