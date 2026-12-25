"""Exercise exported Room DDL (v1 and v2) and actual queue compare-and-swap SQL on SQLite."""
import json
import re
import sqlite3
import tempfile
import unittest
from pathlib import Path

root = Path(__file__).resolve().parents[1] / 'core/database'
schemas = sorted((root / 'schemas').glob('*/*.json'), key=lambda p: int(p.stem))
latest = json.loads(schemas[-1].read_text())['database']
queue_src = (root / 'src/main/java/Queue.kt').read_text()
change = re.search(r'@Query\("(UPDATE Task SET state=:next, revision=revision\+1 [^"]+)"\)', queue_src)[1]
end_sql = re.search(r'@Query\("(UPDATE Task SET state=:next, problem=:problem, revision=revision\+1 WHERE id=:id AND attempt=:attempt [^"]+)"\)', queue_src)[1]


class QueueTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / 'queue.db'
        self.conn = sqlite3.connect(self.path)
        self.addCleanup(self.conn.close)
        self.conn.execute('pragma foreign_keys = on')
        for entity in latest['entities']:
            for obj in [entity, *entity.get('indices', [])]:
                self.conn.execute(obj['createSql'].replace('${TABLE_NAME}', entity['tableName']))
        self.insert = "insert into Task(url,name,state,bytes,revision,attempt,retries,created) values('https://example.invalid/file','ملف','QUEUED',0,0,0,0,0)"
        self.conn.execute(self.insert)
        self.conn.commit()

    def test_active_rename_retains_partial_and_attempt(self):
        rename = re.search(r'@Query\("(UPDATE Task SET name=:name, displayName=[^"]+)"\)', queue_src)[1]
        self.conn.execute("UPDATE Task SET state='DOWNLOADING', attempt=4, revision=7, bytes=5000, file='x.part', stateFile='x.state' WHERE id=1")
        self.conn.execute("insert into Segment values(1,0,8000,5000)")
        self.conn.execute(rename, dict(id=1, name="الحلقة ٢.mp4", updatedAt=42))
        for old,new,revision in [('DOWNLOADING','PAUSED',7),('PAUSED','QUEUED',8),('QUEUED','DOWNLOADING',9)]:
            self.assertEqual(self.conn.execute(change, dict(id=1, old=old, next=new, revision=revision)).rowcount,1)
        self.conn.commit()
        with sqlite3.connect(self.path) as db:
            self.assertEqual(db.execute('select name,bytes,file,stateFile,attempt,filenameOrigin from Task').fetchone(),
                             ('الحلقة ٢.mp4',5000,'x.part','x.state',4,'USER_MANUAL'))
            self.assertEqual(db.execute('select * from Segment').fetchone(), (1,0,8000,5000))
        db.close()

    def test_restart_requires_stopped_revision(self):
        start = queue_src.index('@Query("UPDATE Task SET url=:url')
        stop = queue_src.index('abstract suspend fun relink', start)
        sql = ''.join(re.findall(r'"([^"]*)"', queue_src[start:stop]))
        args = dict(id=1, revision=0, url="https://example.invalid/new", tag=None,
                    modified=None, total=2048, supported=1, mime=None, restart=1)
        self.conn.execute("update Task set state='DOWNLOADING', bytes=1000, stateFile='checkpoint'")
        self.assertEqual(self.conn.execute(sql, args).rowcount, 0)
        self.conn.execute("update Task set state='PAUSED'")
        self.assertEqual(self.conn.execute(sql, dict(args, restart=0)).rowcount, 1)
        read = "select bytes,stateFile from Task"
        self.assertEqual(self.conn.execute(read).fetchone(), (1000, 'checkpoint'))
        self.assertEqual(self.conn.execute(sql, args).rowcount, 0)
        self.assertEqual(self.conn.execute(sql, dict(args, revision=1)).rowcount, 1)
        self.assertEqual(self.conn.execute(read).fetchone(), (0, None))

    def test_numbered_duplicate_allowed(self):
        # Room v4 drops UNIQUE on url so the same video can be downloaded in multiple qualities/copies.
        self.conn.execute(self.insert)
        self.assertEqual(self.conn.execute('select count(*) from Task').fetchone(), (2,))

    def test_restart_large_offsets_and_cascade(self):
        self.conn.execute('insert into Segment values(1,?,?,?)', (2**32, 2**33, 2**31))
        self.conn.commit()
        with sqlite3.connect(self.path) as reopened:
            self.assertEqual(reopened.execute('select * from Segment').fetchone(), (1, 2**32, 2**33, 2**31))
        reopened.close()
        self.conn.execute('delete from Task')
        self.assertEqual(self.conn.execute('select count(*) from Segment').fetchone(), (0,))

    def test_stale_worker_after_pause_resume(self):
        def move(old, new, version):
            return self.conn.execute(change, dict(id=1, old=old, next=new, revision=version)).rowcount
        self.assertEqual(move('QUEUED', 'DOWNLOADING', 0), 1)
        self.assertEqual(move('DOWNLOADING', 'PAUSED', 1), 1)
        self.assertEqual(move('PAUSED', 'QUEUED', 2), 1)
        self.assertEqual(move('QUEUED', 'DOWNLOADING', 3), 1)
        self.assertEqual(move('DOWNLOADING', 'VERIFYING', 1), 0)

    def test_stale_attempt_rejected(self):
        self.conn.execute("UPDATE Task SET state='DOWNLOADING', attempt=2, revision=1 WHERE id=1")
        self.assertEqual(self.conn.execute(end_sql, dict(id=1, attempt=1, old='DOWNLOADING', next='FAILED', problem='NETWORK')).rowcount, 0)
        self.assertEqual(self.conn.execute(end_sql, dict(id=1, attempt=2, old='DOWNLOADING', next='PAUSED', problem=None)).rowcount, 1)


if __name__ == '__main__':
    unittest.main()
