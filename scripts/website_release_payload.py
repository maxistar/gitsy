#!/usr/bin/env python3
"""Create a website dispatch payload from the checked-out release metadata."""
import json
import re

import release_tool as release

value = release.version()
cfg = release.config()
paths = release.notes(value, cfg)
if not all(locale in paths and paths[locale].is_file() for locale in ("en-US", "ru-RU", "de-DE")):
    raise SystemExit("Complete tagged EN/RU/DE release notes are required for website synchronization")
release.validate_notes(value, cfg)

def note_lines(path):
    lines = path.read_text(encoding="utf-8").splitlines()
    if lines and re.fullmatch(r"\s*RELEASE NOTES\s*\([^)]*\)\s*", lines[0], re.I):
        lines = lines[1:]
    result = [re.sub(r"^\s*[-*]\s+", "", line).strip() for line in lines if line.strip()]
    if not result:
        raise ValueError(f"No release notes in {path}")
    return result

tag = f'{cfg["tagPrefix"]}{value.name}'
payload = {
    "versionName": value.name,
    "versionCode": value.code,
    "tag": tag,
    "releaseUrl": f"https://github.com/maxistar/gitsy/releases/tag/{tag}",
    "playStatus": "submitted-alpha",
    "notesProvenance": "Release notes from the immutable release tag.",
    "notes": {locale: note_lines(paths[source]) for locale, source in (("en", "en-US"), ("ru", "ru-RU"), ("de", "de-DE"))},
}
print(json.dumps({"event_type": "android-release", "client_payload": payload}, ensure_ascii=False))
