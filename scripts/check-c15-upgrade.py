"""Exercise real KSP generated v7 to v8 SQL after :core:database:kspDebugKotlin."""
from pathlib import Path
import json
import sqlite3
import re

root = Path(__file__).resolve().parents[1] / "core/database"
src = next((root / "build/generated/ksp/debug").rglob("Store_AutoMigration_7_8_Impl.kt"))
queries = re.findall(r'connection.execSQL\("([^"]+)"\)', src.read_text())
assert len(queries) == 3

def database(version):
    db = sqlite3.connect(":memory:")
    db.execute("pragma foreign_keys = on")
    for entity in json.loads(next((root / "schemas").glob(f"*/{version}.json")).read_text())["database"]["entities"]:
        for item in [entity, *entity.get("indices", [])]:
            db.execute(item["createSql"].replace("${TABLE_NAME}", entity["tableName"]))
    return db

db = database(7)
target = database(8)
db.execute("insert into Task(id,url,name,state,bytes,revision) values(1,'https://example.invalid','فيديو','PAUSED',?,3)", (2**33,))
db.execute("insert into Segment values(1,0,?,?)", (2**34, 2**33))
db.execute("insert into Attempt(id,task,time,reason) values(1,1,100,'network')")
db.execute("insert into Bookmark(url,title) values('https://example.invalid','اختبار')")
tables = ("Task", "Segment", "Attempt", "Bookmark", "PlaylistCache")
before = {t: db.execute(f"select * from {t}").fetchall() for t in tables}
with db:
    for query in queries:
        db.execute(query)
for t in tables:
    def schema(conn):
        # SQLite implicit nullable default and explicit DEFAULT NULL are equivalent.
        return sorted(r[1:4] + (None if r[4] == "NULL" and not r[3] else r[4], r[5]) for r in conn.execute(f"pragma table_info({t})"))
    assert schema(db) == schema(target), t
    expected = before[t]
    if t == "Task":
        expected = [row + (None, None, None) for row in expected]
    assert db.execute(f"select * from {t}").fetchall() == expected, t
assert not db.execute("pragma foreign_key_check").fetchall()
print("C15 v7 -> v8 OK, paused 8 GiB progress, segment, attempt and Arabic bookmark preserved")
