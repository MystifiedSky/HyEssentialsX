"""Restore a HyEssentialsX migration backup to a fresh directory for offline use."""
import argparse
import json
import os
from pathlib import Path, PurePosixPath
import shutil
import sqlite3
import tempfile
import zipfile


def restore(archive: Path, output: Path):
    if output.exists() or output.is_symlink():
        raise FileExistsError("Choose a new output directory. Existing data is never overwritten.")
    with tempfile.TemporaryDirectory(dir=output.parent) as scratch:
        stage = Path(scratch) / "HyEssentialsX"
        stage.mkdir()
        with zipfile.ZipFile(archive) as source:
            for entry in source.infolist():
                parts = PurePosixPath(entry.filename).parts
                if (not parts or parts[0] != "HyEssentialsX" or ".." in parts
                        or ":" in entry.filename or "\\" in entry.filename):
                    raise ValueError("Unexpected archive path")
                if entry.is_dir():
                    continue
                path = stage.joinpath(*parts[1:])
                if not path.resolve().is_relative_to(stage.resolve()):
                    raise ValueError("Archive entry outside restore directory")
                path.parent.mkdir(parents=True, exist_ok=True)
                with source.open(entry) as src, path.open("xb") as dest:
                    shutil.copyfileobj(src, dest)
        config = json.loads((stage / "config.json").read_text(encoding="utf-8-sig"))
        storage = config.get("storage", {})
        backend = storage.get("type", "sqlite").lower()
        if backend == "sqlite":
            database = stage / storage.get("sqliteFile", "hyessentialsx.db")
            if not database.resolve().is_relative_to(stage.resolve()) or not database.is_file():
                raise ValueError("Backup does not include the configured SQLite database")
            if database.stat().st_size == 0:
                raise ValueError("Empty SQLite database")
            connection = sqlite3.connect(database)
            try:
                tables = {row[0] for row in connection.execute("SELECT name FROM sqlite_master WHERE type='table'")}
                if not {"hex_players", "hex_warps", "hex_kits"}.issubset(tables):
                    raise ValueError("Backup is missing HyEssentialsX tables")
                if connection.execute("PRAGMA integrity_check").fetchall() != [("ok",)]:
                    raise ValueError("SQLite integrity check failed")
            finally:
                connection.close()
        elif backend != "json":
            raise ValueError("External database requires its own matching snapshot")
        else:
            for item in stage.rglob("*.json"):
                json.loads(item.read_text(encoding="utf-8-sig"))
        os.rename(stage, output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    restore(args.archive, args.output)
    print(f"Restored and checked {args.output}. Stop the server before switching data directories.")
