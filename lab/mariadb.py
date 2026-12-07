"""Run the matrix with a private, disposable MariaDB; never attach to an existing service."""
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import time

project = Path(__file__).resolve().parents[1]
lab = Path(sys.argv[1]).resolve()
sqlbin = Path(sys.argv[2]).resolve()
assert lab.name == 'lab' and 'server-ip=127.0.0.1' in (lab/'server.properties').read_text(encoding='utf8')
port = 29768
with socket.socket() as sock:
    sock.bind(('127.0.0.1', port))
dbdir = lab.parent/'mariadb'
dbdir.mkdir(exist_ok=False)
account = secrets.token_urlsafe(32)
flags = getattr(subprocess, 'CREATE_NO_WINDOW', 0)
completed = subprocess.run([str(sqlbin/'mariadb-install-db.exe'), '--datadir='+str(dbdir), '--port='+str(port),
                            '--password='+account, '--silent'],capture_output=True,creationflags=flags)
if completed.returncode: raise RuntimeError('MariaDB lab initialization failed')
client = [str(sqlbin/'mariadb.exe'),'--no-defaults','--protocol=TCP','-h127.0.0.1','-P'+str(port),'-uroot','--batch','--skip-column-names']
env = dict(os.environ, MYSQL_PWD=account)
config = lab/'plugins/ExcellentCrates/engine.yml'
with (lab.parent/'mariadb.log').open('wb') as out:
    db = subprocess.Popen([str(sqlbin/'mariadbd.exe'),'--no-defaults','--datadir='+str(dbdir),'--bind-address=127.0.0.1','--port='+str(port),
                           '--innodb-buffer-pool-size=48M','--max-connections=18','--console'],stdout=out,stderr=out,creationflags=flags)
    def sql(stmt):
        return subprocess.run(client,input=stmt,text=True,capture_output=True,timeout=5,env=env,creationflags=flags)
    try:
        for _ in range(80):
            if db.poll() is not None: raise RuntimeError('Temporary MariaDB exited')
            if sql('SELECT 1').returncode==0: break
            time.sleep(.2)
        else: raise RuntimeError('MariaDB did not accept local connections')
        app = secrets.token_urlsafe(32)
        init = sql("CREATE DATABASE cratelab CHARACTER SET utf8mb4;CREATE USER 'cratelab'@'127.0.0.1' IDENTIFIED BY '"+app+"';GRANT ALL ON cratelab.* TO 'cratelab'@'127.0.0.1';")
        assert init.returncode==0,'fixture schema'
        config.write_text("Plugin:\n  Language: en\nDatabase:\n  Type: MYSQL\n  Sync_Interval: 5\n  MySQL:\n    Username: cratelab\n    Password: '"+app+"'\n    Host: 127.0.0.1:"+str(port)+"\n    Database: cratelab\n",encoding='utf-8')
        runenv=dict(os.environ,CRATES_DB='mysql')
        proc = subprocess.run(['node',str(project/'lab/integration.cjs'),str(lab)],env=runenv,timeout=430)
        tables=sql('SHOW TABLES FROM cratelab').stdout.strip().splitlines()
        assert any('user' in t for t in tables) and any('reward' in t for t in tables),'MySQL schema used by plugin'
        (lab.parent/'mariadb-result.json').write_text(json.dumps({'engine':sql('select version()').stdout.strip(),'tables':tables,
          'suiteExit':proc.returncode},indent=2),encoding='utf-8')
        sys.exit(proc.returncode)
    finally:
        if db.poll() is None:
            sql('SHUTDOWN')
            try: db.wait(timeout=16)
            except subprocess.TimeoutExpired: db.terminate();db.wait(timeout=8)
        if config.exists():
            contents = config.read_text(encoding='utf-8')
            if 'app' in locals(): config.write_text(contents.replace(app,'lab-credential-removed'),encoding='utf-8')
