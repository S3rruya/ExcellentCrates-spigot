"""Inject one targeted storage failure in a locally generated SQLite fixture."""
import sqlite3
import sys
from pathlib import Path

db = Path(sys.argv[1]).resolve()
assert db.name == 'data.db' and db.parents[2].name == 'lab' and db.is_file()
with sqlite3.connect(db) as con:
    action = sys.argv[2]
    if action == 'inject':
        con.execute("""CREATE TRIGGER lab_write_fault BEFORE INSERT ON excellentcrates_reward_limits
            WHEN NEW.crateId = 'limited' BEGIN SELECT RAISE(ABORT, 'LAB_STORAGE_FAULT'); END""")
    elif action == 'recover':
        con.execute('DROP TRIGGER lab_write_fault')
    elif action == 'count':
        print(con.execute("SELECT COALESCE(SUM(CAST(amount AS INTEGER)), 0) FROM excellentcrates_reward_limits WHERE crateId='limited'").fetchone()[0])
    else:
        raise ValueError(action)
