#!/usr/bin/env python3
"""Generate translated strings.xml and plurals.xml from values/ (Spanish default)."""

from __future__ import annotations

import json
import re
import time
import xml.etree.ElementTree as ET
from pathlib import Path

try:
    from deep_translator import GoogleTranslator
except ImportError:
    raise SystemExit("Install: pip install deep-translator")

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "app" / "src" / "main" / "res"
CACHE_FILE = ROOT / "scripts" / ".translation_cache.json"

LOCALES = {
    "en": "en",
    "fr": "fr",
    "it": "it",
    "de": "de",
    "pt": "pt",
}

# Keep brand names and technical tokens intact.
SKIP_NAMES = {
    "app_name",
    "app_name_punto",
}

DO_NOT_TRANSLATE = re.compile(
    r"(\%[\d]+\$?[sd]|%[sd]|%\.?\d*[fd]|\\n|Xtream|M3U|EPG|VOD|TS|FFmpeg|LibVLC|MediaCodec|"
    r"SMB|TMDB|MX Player|VLC|Trama|Catch Up|Catch-up|catch-up|User-Agent|User Agent|UDP Proxy|"
    r"SurfaceView|TextureView|LIVE|N/A|Card Text|Avatar|POCO|OPPO|Realme|OnePlus|Vivo|iQOO|"
    r"Huawei|Honor|Samsung|Xiaomi|Redmi|Big Buck Bunny|#EXTM3U)",
    re.IGNORECASE,
)


def load_cache() -> dict[str, str]:
    if CACHE_FILE.exists():
        return json.loads(CACHE_FILE.read_text(encoding="utf-8"))
    return {}


def save_cache(cache: dict[str, str]) -> None:
    CACHE_FILE.parent.mkdir(parents=True, exist_ok=True)
    CACHE_FILE.write_text(json.dumps(cache, ensure_ascii=False, indent=2), encoding="utf-8")


def protect(text: str) -> tuple[str, dict[str, str]]:
    tokens: dict[str, str] = {}

    def repl(match: re.Match[str]) -> str:
        key = f"__TOK{len(tokens)}__"
        tokens[key] = match.group(0)
        return key

    protected = DO_NOT_TRANSLATE.sub(repl, text)
    return protected, tokens


def unprotect(text: str, tokens: dict[str, str]) -> str:
    for key, value in tokens.items():
        text = text.replace(key, value)
    return text


def translate_text(text: str, target: str, cache: dict[str, str]) -> str:
    if not text.strip():
        return text
    cache_key = f"{target}::{text}"
    if cache_key in cache:
        return cache[cache_key]

    protected, tokens = protect(text)
    translated = GoogleTranslator(source="es", target=target).translate(protected)
    if translated is None:
        translated = text
    result = unprotect(translated, tokens)
    cache[cache_key] = result
    time.sleep(0.05)
    return result


def read_source_lines(filename: str) -> list[str]:
    return (RES / "values" / filename).read_text(encoding="utf-8").splitlines(keepends=True)


def translate_strings_file(target_locale: str, cache: dict[str, str]) -> None:
    source_lines = read_source_lines("strings.xml")
    out_dir = RES / f"values-{target_locale}"
    out_dir.mkdir(parents=True, exist_ok=True)
    out_path = out_dir / "strings.xml"

    out_lines: list[str] = []
    string_re = re.compile(r'^\s*<string\s+name="([^"]+)"([^>]*)>(.*)</string>\s*$')
    string_open_re = re.compile(r'^\s*<string\s+name="([^"]+)"([^>]*)>(.*)$')
    translatable_false_re = re.compile(r'translatable="false"')

    i = 0
    while i < len(source_lines):
        line = source_lines[i]
        stripped = line.strip()

        if stripped.startswith("<!--") or stripped.startswith("<?") or stripped in ("<resources>", "</resources>"):
            out_lines.append(line)
            i += 1
            continue

        match = string_re.match(line.rstrip("\n"))
        if match:
            name, attrs, body = match.groups()
            if name in SKIP_NAMES or translatable_false_re.search(attrs):
                out_lines.append(line)
            else:
                translated = translate_text(body, target_locale, cache)
                out_lines.append(f'    <string name="{name}"{attrs}>{translated}</string>\n')
            i += 1
            continue

        open_match = string_open_re.match(line.rstrip("\n"))
        if open_match and not line.rstrip().endswith("</string>"):
            name, attrs, body_start = open_match.groups()
            chunk = body_start
            i += 1
            while i < len(source_lines) and "</string>" not in source_lines[i]:
                chunk += source_lines[i]
                i += 1
            if i < len(source_lines):
                chunk += source_lines[i].split("</string>")[0]
            if name in SKIP_NAMES or translatable_false_re.search(attrs):
                out_lines.append(line)
                while i > 0 and "</string>" not in out_lines[-1]:
                    i += 1
            else:
                translated = translate_text(chunk, target_locale, cache)
                out_lines.append(f'    <string name="{name}"{attrs}>{translated}</string>\n')
            i += 1
            continue

        out_lines.append(line)
        i += 1

    out_path.write_text("".join(out_lines), encoding="utf-8")
    print(f"Wrote {out_path}")


def translate_plurals_file(target_locale: str, cache: dict[str, str]) -> None:
    tree = ET.parse(RES / "values" / "plurals.xml")
    root = tree.getroot()
    for plural in root.findall("plurals"):
        for item in plural.findall("item"):
            if item.text:
                item.text = translate_text(item.text, target_locale, cache)

    out_dir = RES / f"values-{target_locale}"
    out_dir.mkdir(parents=True, exist_ok=True)
    out_path = out_dir / "plurals.xml"
    ET.indent(tree, space="    ")
    tree.write(out_path, encoding="utf-8", xml_declaration=True)
    print(f"Wrote {out_path}")


def main() -> None:
    cache = load_cache()
    for locale in LOCALES.values():
        print(f"Translating to {locale}...")
        translate_strings_file(locale, cache)
        translate_plurals_file(locale, cache)
        save_cache(cache)
    save_cache(cache)
    print("Done.")


if __name__ == "__main__":
    main()
