#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Fails when a clipboard database version that Avatartype has shipped can no longer be read, or
# when a version was raised without committing its schema. Saved clips must survive every update.
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCE = ROOT / "app/src/main/kotlin/dev/patrickgold/florisboard/ime/clipboard/provider/ClipboardDatabase.kt"
SCHEMAS = ROOT / "app/schemas"
PACKAGE = "dev.patrickgold.florisboard.ime.clipboard.provider"
# Name in the source, Room class, first version Avatartype shipped.
DATABASES = [("HISTORY", "ClipboardHistoryDatabase", 4), ("FILES", "ClipboardFilesDatabase", 2)]

source = SOURCE.read_text()
problems = []
if "fallbackToDestructiveMigration" in source:
    problems.append("fallbackToDestructiveMigration deletes saved clips, don't use it")
for name, room_class, first in DATABASES:
    version = int(re.search(rf"CLIPBOARD_{name}_VERSION = (\d+)", source)[1])
    listed = re.search(rf"CLIPBOARD_{name}_READABLE_VERSIONS = setOf\(([\d, ]+)\)", source)[1]
    readable = {int(v) for v in listed.split(",")}
    missing = set(range(first, version + 1)) - readable
    if missing:
        problems.append(f"{room_class}: versions {sorted(missing)} have no migration listed")
    schema = SCHEMAS / f"{PACKAGE}.{room_class}" / f"{version}.json"
    if not schema.is_file() or json.loads(schema.read_text())["database"]["version"] != version:
        problems.append(f"{room_class}: schema {version}.json is missing or wrong")
for problem in problems:
    print(f"::error::{problem}")
sys.exit(1 if problems else 0)
