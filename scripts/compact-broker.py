"""Optional Linux amd64 workaround for Docker vfs on a small local workstation."""

import json
import subprocess
import tempfile

image = "registry-1.docker.io/library/rabbitmq@sha256:7238c0fb55d0f18f338b675113e8d09222a2bf9749cd3bccc74e88a8fae99151"
options = ["--platform", "linux/amd64", image]
config = json.loads(subprocess.check_output(["crane", "config", *options]))["config"]
assert config.get("User", "") == ""
assert config.get("WorkingDir") == "/"
args = ["docker", "import"]
for value in config["Env"]:
    args.extend(["--change", "ENV " + value])
for key in ["Entrypoint", "Cmd"]:
    args.extend(["--change", key.upper() + " " + json.dumps(config[key])])
args.extend(
    ["--change", 'VOLUME ["/var/lib/rabbitmq"]', "-", "ecotrack-rabbitmq-local:4.4.2"]
)
with tempfile.TemporaryDirectory() as tmp:
    target = tmp + "/broker.tar"
    subprocess.run(["crane", "export", *options, target], check=True)
    with open(target, "rb") as stream:
        subprocess.run(args, stdin=stream, check=True)
