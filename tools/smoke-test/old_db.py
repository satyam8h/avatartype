#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Prints SQL that creates the clipboard history database as version N wrote it, with one pinned clip.
import json
import pathlib
import sys

version = int(sys.argv[1])
root = pathlib.Path(__file__).resolve().parent.parent.parent
name = "dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardHistoryDatabase"
database = json.loads((root / f"app/schemas/{name}/{version}.json").read_text())["database"]
for entity in database["entities"]:
    for sql in [entity["createSql"], *(index["createSql"] for index in entity["indices"])]:
        print(sql.replace("${TABLE_NAME}", entity["tableName"]) + ";")
for sql in database["setupQueries"]:
    print(sql + ";")
print("INSERT INTO clipboard_history(type,text,creationTimestampMs,isPinned,mimeTypes) "
      f"VALUES(1,'from v{version}',1766000000000,1,'text/plain');")
print(f"PRAGMA user_version={version};")
