"""Makes a copy of a stock Notable data folder Notable Personal's own: python3 repoint_notes.py <copied folder>

Images and PDFs are stored by absolute path, so an unchanged copy would go on using the stock app's files.
"""
import json
import sqlite3
import sys
from pathlib import Path
from urllib.parse import unquote

OLD, NEW = "/Documents/notabledb/", "/Documents/notabledb-personal/"
PATHS = [("Image", "uri"), ("Page", "background"), ("Notebook", "defaultBackground")]


def main(folder: Path) -> int:
    db = sqlite3.connect(folder / "app_database")
    if db.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
        print("The copied database is damaged. Is the stock app still open?", file=sys.stderr)
        return 1
    with db:
        for table, column in PATHS:
            changed = db.execute(
                f"UPDATE {table} SET {column} = replace({column}, ?, ?) WHERE instr({column}, ?) > 0", (OLD, NEW, OLD)
            ).rowcount
            print(f"  {table}.{column}: {changed} changed")
        # A linked notebook is written to its .xopp file whenever it closes: that file stays the stock app's.
        unlinked = db.execute("UPDATE Notebook SET linkedExternalUri = NULL WHERE linkedExternalUri IS NOT NULL").rowcount
        print(f"  linked .xopp files let go: {unlinked}")
        # Its password can't be read by another app anyway.
        row = db.execute("SELECT value FROM Kv WHERE key = 'SYNC_SETTINGS'").fetchone()
        if row:
            settings = json.loads(row[0]) | {"syncEnabled": False, "password": "", "lastSyncTime": None}
            db.execute("UPDATE Kv SET value = ? WHERE key = 'SYNC_SETTINGS'", (json.dumps(settings),))
            print("  sync turned off")
        # What is known of the server is about the stock app's folder there, not Notable Personal's.
        for table in ("notebook_sync_state", "page_sync_state"):
            db.execute(f"DELETE FROM {table}")
        db.execute("DELETE FROM Kv WHERE key = 'SYNC_SERVER_CAPABILITIES'")

    missing, outside = set(), set()
    for table, column in PATHS:
        for (value,) in db.execute(f"SELECT DISTINCT {column} FROM {table} WHERE instr({column}, '/') > 0"):
            if NEW not in value:
                outside.add(value)
                continue
            # A file: address is percent-encoded, and so is the path of an image an old version downloaded.
            relative = value.split(NEW, 1)[1]
            if not any((folder / name).exists() for name in (relative, unquote(relative))):
                missing.add(value)
    # One file, so that no log of the old database is left beside it.
    db.execute("PRAGMA wal_checkpoint(TRUNCATE)")
    db.execute("PRAGMA journal_mode = DELETE")
    db.close()
    for value in sorted(missing):
        print(f"  missing already in the stock app: {value}")
    for value in sorted(outside):
        print(f"  outside the data folder, still shared with the stock app: {value}")
    return 0


if __name__ == "__main__":
    sys.exit(main(Path(sys.argv[1])))
