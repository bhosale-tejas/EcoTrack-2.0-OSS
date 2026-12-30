"""Offline operational checks using only disposable keys, simulated input and loopback mocks."""
import ast
from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
import json
import os
from pathlib import Path
import runpy
import subprocess
from tempfile import TemporaryDirectory
from unittest.mock import patch
import jsonschema

for path in [*Path("ops").glob("*.py"),*Path("scripts").glob("*.py")]:
    ast.parse(path.read_text())
spec=json.loads(Path("contracts/rest/openapi.json").read_text())["paths"]
op=spec["/api/v1/identity/session/admin-factor"]["post"]
schema=op["requestBody"]["content"]["application/json"]["schema"]
for sample in (dict(action="enroll",password="fixture"),dict(action="verify",code="123456"),
               dict(action="recover",password="fixture",code="a"*32)):
    jsonschema.Draft7Validator(schema).validate(sample)
assert not jsonschema.Draft7Validator(schema).is_valid(dict(action="verify",code="123"))
assert "ADMIN" not in spec["/api/v1/identity/session/role"]["put"]["requestBody"]["content"]["application/json"]["schema"]["properties"]["role"]["enum"]

with patch("urllib.request.urlopen",side_effect=OSError("private fixture")),redirect_stdout(StringIO()) as output,redirect_stderr(StringIO()) as errors:
    try:
        runpy.run_path("ops/monitor.py",run_name="__main__")
        raise AssertionError("missing alarm")
    except SystemExit as e:
        assert e.code==1
    assert errors.getvalue().count("ALERT")==10 and "private fixture" not in errors.getvalue()
    assert output.getvalue().count("ecotrack_ready{")==10
with TemporaryDirectory() as temp:
    root=Path(temp)
    cfg=root/"client.cnf"
    cfg.write_text("[client]\n")
    cfg.chmod(0o600)
    stub=root/"mysqldump"
    stub.write_text("#!/bin/sh\n[ \"$1\" = \"--defaults-extra-file=$MYSQL_BACKUP_CNF\" ] || exit 1\nprintf 'SELECT 123;'\n")
    stub.chmod(0o700)
    env=dict(os.environ,GNUPGHOME=temp,PATH=temp+":"+os.environ["PATH"],MYSQL_BACKUP_CNF=str(cfg),BACKUP_DIR=temp)
    def execute(*args):
        return subprocess.check_output(args,env=env,timeout=25,stderr=subprocess.DEVNULL)
    try:
        execute("gpg","--batch","--passphrase","","--quick-gen-key","Synthetic <ops@example.invalid>","rsa2048","encr","1d")
        env["BACKUP_RECIPIENT"]=next(line.split(":")[9] for line in execute("gpg","--with-colons","--list-keys").decode().splitlines() if line.startswith("fpr:"))
        execute("bash","ops/backup.sh","identity")
        backup=next(root.glob("*/snapshot.gpg"))
        assert execute("gpg","--batch","--decrypt",str(backup))==b"SELECT 123;"
        assert (backup.parent/"SHA256SUMS").exists()
    finally:
        execute("gpgconf","--kill","gpg-agent")
print("MFA schemas, monitor failure isolation and encrypted synthetic backup round trip passed")
