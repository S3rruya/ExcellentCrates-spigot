"""Hold a write transaction briefly on a disposable fixture to check tick responsiveness."""
import sqlite3
import sys
import time
from pathlib import Path

db = Path(sys.argv[1]).resolve()
assert db.name == 'data.db' and db.parents[2].name == 'lab' and db.is_file()
with sqlite3.connect(db) as con:
    con.execute('BEGIN IMMEDIATE')
    print('LOCKED', flush=True)
    time.sleep(2.4)
    con.rollback()
