#!/usr/bin/env python3
"""What only a container shows: the image, the volume and the commands, over the example of Compose. Needs Docker, Python and nothing else.

  python3 -I server/container_test.py [--former <image>] [--suite <directory>] [--keep]

The image is `qorvel-server`, built as server/Dockerfile says. --former: an image of an earlier version, to update from, with room and without.
--suite: the jars of `./gradlew :sync-client:containerConformance`, for the conformance suite of the storages as well.

It has Compose projects, volumes and a port of its own, on the loopback, and removes them at the end, but for the volumes with --keep: a storage in use is
not touched.
"""
import argparse
import base64
import concurrent.futures
import http.client
import json
import os
import re
import secrets
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
NAME, PORT = "qorvel-container-test", 18080
# Of this run alone: the volumes of another may have been kept.
RUN = secrets.token_hex(4)
SUBNET, GATEWAY = "10.203.0.16/28", "10.203.0.17"
MAIN = "io.github.zimbrel.qorvel.server.MainKt"
CODE = secrets.token_hex(16)
FAILED = []
PROJECTS = []


def run(*command, ok=True, env=None):
    done = subprocess.run(command, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, env={**os.environ, **(env or {})})
    if ok and done.returncode:
        raise RuntimeError(f"{' '.join(command[:6])}…: exit {done.returncode}\n{done.stdout[-2000:]}")
    return done


class Storage:
    """The example of Compose, with another name, port and network, and [settings] on top."""

    def __init__(self, directory, image="qorvel-server", **settings):
        self.file = os.path.join(directory, "test.yaml")
        self.settings = {"QORVEL_CREATION_CODE": "${TEST_CODE}", "QORVEL_TRUSTED_PROXIES": GATEWAY, "QORVEL_MAX_VAULTS": "1000", **settings}
        self.use(image)
        self.renew()

    def renew(self):
        """Goes on with a new volume."""
        if hasattr(self, "project"):
            self.compose("down")
        self.project = f"{NAME}-{RUN}-{len(PROJECTS)}"
        PROJECTS.append(self.project)

    def use(self, image):
        lines = "".join(f"      {key}: '{value}'\n" for key, value in self.settings.items())
        with open(self.file, "w") as out:
            out.write(f"services:\n  qorvel:\n    image: {image}\n    container_name: {NAME}\n    ports: !override ['127.0.0.1:{PORT}:8080']\n    environment:\n{lines}"
                      f"networks:\n  default:\n    ipam:\n      config: !override [{{subnet: {SUBNET}, gateway: {GATEWAY}}}]\n")

    def compose(self, *args, ok=True):
        return run("docker", "compose", "-p", self.project, "-f", f"{HERE}/compose.example.yaml", "-f", self.file, *args, ok=ok, env={"TEST_CODE": CODE})

    def up(self):
        self.compose("up", "-d", "--force-recreate")
        for _ in range(120):
            try:
                if call("GET", "/api/v1/recovery")[0] == 401:
                    return
            except (OSError, http.client.HTTPException):
                pass
            time.sleep(0.5)
        raise RuntimeError("the server does not answer:\n" + self.log()[-2000:])

    def log(self):
        return run("docker", "logs", NAME, ok=False).stdout

    def command(self, *args):
        """A command of the server, beside it."""
        return run("docker", "exec", NAME, "java", "-cp", "/app/*", MAIN, *args, ok=False)

    def stopped(self, *args):
        """A command of the server, which is stopped."""
        return self.compose("run", "--rm", "qorvel", *args, ok=False)

    def shell(self, script):
        """In the volume, as the user of the server."""
        return run("docker", "run", "--rm", "--entrypoint", "bash", "-v", f"{self.project}_qorvel-data:/data", "qorvel-server", "-c", script).stdout


def call(method, path, body=None, base=f"http://127.0.0.1:{PORT}", **headers):
    data = json.dumps(body).encode() if isinstance(body, dict) else body
    request = urllib.request.Request(base + path, data=data, method=method, headers={k.replace("_", "-"): v for k, v in headers.items()})
    if isinstance(body, dict):
        request.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(request, timeout=60) as answer:
            return answer.status, answer.read()
    except urllib.error.HTTPError as answer:
        return answer.code, answer.read()


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def create_vault(name):
    """Asks for a vault of one device, whose contents are random: only their framing is real."""
    keyring = (b"\1" + name + (1).to_bytes(4, "big") * 2 + bytes(32) + (2).to_bytes(2, "big") + os.urandom(2 * 121 + 24)
               + (272).to_bytes(4, "big") + os.urandom(272 + 64))
    body = {"vault": name.hex(), "device": os.urandom(16).hex(), "recoveryTokenHash": b64(os.urandom(32)), "keyring": b64(keyring)}
    return call("POST", "/api/v1/vaults", body, X_QorveL_Creation_Code=CODE)


class Vault:
    """A vault that the server took."""

    def __init__(self):
        name = os.urandom(16)
        status, answer = create_vault(name)
        assert status == 201, f"no vault: {status}"
        self.path = f"/api/v1/vaults/{name.hex()}/entries"
        self.auth = {"Authorization": "Bearer " + json.loads(answer)["deviceToken"]}

    def add(self):
        """Sends an entry: its identifier once the server has said that it is stored, else None."""
        name = os.urandom(16)
        entry = b"\1" + (1).to_bytes(4, "big") + name + os.urandom(24 + 256 + 16)
        try:
            status, _ = call("POST", self.path, {"entries": [b64(entry)]}, **self.auth)
        except (OSError, http.client.HTTPException):
            return None
        return name.hex() if status == 200 else None

    def read(self):
        found, cursor = set(), ""
        while True:
            status, answer = call("GET", f"{self.path}?limit=100{cursor}", **self.auth)
            assert status == 200, f"no page: {status}"
            page = json.loads(answer)
            found |= {base64.urlsafe_b64decode(e + "=" * (-len(e) % 4))[5:21].hex() for e in page["entries"]}
            if not page["more"]:
                return found
            cursor = "&after=" + page["cursor"]


def check(what, is_right, seen=""):
    print(f"{'ok  ' if is_right else 'FAIL'} {what}" + ("" if is_right else f": {seen}"), flush=True)
    if not is_right:
        FAILED.append(what)


def visitors(storage):
    storage.up()
    # On the volume of a server that made it: one that `restore` put there has the rights of the copy.
    rights = storage.shell("stat -c %a /data/qorvel.db").strip()
    check("the database is for its owner alone", rights == "600", rights)
    token = {"Authorization": "Bearer " + "B" * 42 + "A"}
    first = [call("GET", "/api/v1/recovery", X_Forwarded_For="192.0.2.1", **token)[0] for _ in range(11)]
    second = call("GET", "/api/v1/recovery", X_Forwarded_For="192.0.2.2", **token)[0]
    check("the declared proxy says who visits: one that fails too often does not stop another", first[-1] == 429 and second == 401, (first, second))
    # From an address of the network that is not declared: each request says it is of another visitor, and all count as one.
    script = (f"for i in $(seq 11); do exec 3<>/dev/tcp/{NAME}/8080; printf 'GET /api/v1/recovery HTTP/1.1\\r\\nHost: x\\r\\nX-Forwarded-For: 198.51.100.%s\\r\\n"
              "Authorization: Bearer %s\\r\\nConnection: close\\r\\n\\r\\n' $i " + "B" * 42 + "A >&3; read -r _ status _ <&3; echo $status; done")
    seen = run("docker", "run", "--rm", "--network", f"{storage.project}_default", "--entrypoint", "bash", "qorvel-server", "-c", script).stdout.split()
    check("anyone else is not believed", seen[0] == "401" and seen[-1] == "429", seen)


def copies(storage):
    vault = Vault()
    before = {vault.add() for _ in range(5)}
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        # Four writers of one device: under its 600 requests a minute.
        until = time.time() + 12
        writers = [pool.submit(lambda: [vault.add() for _ in iter(lambda: time.time() < until and not time.sleep(0.2), False)]) for _ in range(4)]
        time.sleep(1)
        done = storage.command("backup", "/data/copy.db")
        sent = {name for writer in writers for name in writer.result()}
    check("backup, while devices write", done.returncode == 0 and None not in sent and len(sent) > 20, (done.stdout, len(sent)))
    check("everything the server took is there", vault.read() == before | sent)
    check("a copy never replaces a file", storage.command("backup", "/data/copy.db").returncode != 0)
    check("the copy is for its owner alone", storage.shell("stat -c %a /data/copy.db").strip() == "600")

    # Killed as it writes: its last writes may be in the log beside the database, which is what must not be played into the copy. At rest there is no log,
    # the server closes the database after each request; so it takes a few tries.
    after, has_log = set(), False
    for _ in range(8):
        with concurrent.futures.ThreadPoolExecutor(4) as pool:
            writers = [pool.submit(lambda: [vault.add() for _ in range(15)]) for _ in range(4)]
            time.sleep(0.4)
            run("docker", "kill", NAME)
            after |= {name for writer in writers for name in writer.result()} - {None}
        has_log = storage.shell("[ ! -s /data/qorvel.db-wal ] || echo yes").strip() == "yes"
        if has_log:
            break
        storage.up()
        time.sleep(6)
    check("a server killed as it writes left a log", has_log)
    done = storage.stopped("restore", "/data/copy.db")
    check("restore, on a volume that has a database", done.returncode == 0, done.stdout)
    names = storage.shell("ls -A /data").split()
    check("the former files went aside", any(n.startswith("before-restore-") for n in names) and not {"qorvel.db-wal", "qorvel.db-shm"} & set(names), names)
    storage.up()
    found = vault.read()
    check("the copy has what came before it, nothing of after, nothing unknown", before <= found and not found & after and found <= before | sent, (len(found), len(sent)))
    check("the storage goes on from there", vault.add() in vault.read())
    storage.compose("cp", "qorvel:/data/copy.db", os.path.join(os.path.dirname(storage.file), "copy.db"))

    storage.renew()
    storage.compose("create")
    run("docker", "run", "--rm", "-u", "0", "--entrypoint", "install", "-v", f"{storage.project}_qorvel-data:/data", "-v", f"{os.path.dirname(storage.file)}:/from:ro", "qorvel-server",
        "-o", "10001", "-g", "10001", "-m", "600", "/from/copy.db", "/data/copy.db")
    done = storage.stopped("restore", "/data/copy.db")
    storage.up()
    check("restore, on a new volume", done.returncode == 0 and vault.read() == found, done.stdout)


def refusals(storage):
    """What restore refuses, and a restore that is killed: the storage serves as before."""
    vault = Vault()
    copied = {vault.add() for _ in range(3)}
    storage.command("backup", "/data/cut.db")
    sent = copied | {vault.add() for _ in range(3)}
    done = storage.command("restore", "/data/cut.db")
    check("restore refuses beside a running server, which goes on", done.returncode != 0 and "stop it first" in done.stdout and vault.read() == sent, done.stdout)
    run("docker", "kill", NAME)
    storage.shell("echo not a database > /data/text.db")
    for file in ("/data/none.db", "/data/text.db", "/data/qorvel.db"):
        done = storage.stopped("restore", file)
        check(f"restore refuses {file}", done.returncode != 0 and "stop it first" not in done.stdout, done.stdout)
    storage.up()
    check("the storage is as it was", vault.read() == sent)

    seen = []
    for tenths in range(2, 22, 2):
        run("docker", "kill", NAME)
        storage.compose("run", "-d", "--name", f"{NAME}-cut", "qorvel", "restore", "/data/cut.db")
        time.sleep(tenths / 10)
        run("docker", "rm", "-f", f"{NAME}-cut")
        storage.up()
        found = vault.read()
        seen.append("former" if found == sent else "copy" if found == copied else f"neither: {len(found)}")
        if found == copied:
            sent = copied | {vault.add() for _ in range(3)}
    check("a restore that is killed leaves the former database or the copy, whole", {"former", "copy"} >= set(seen), seen)
    print("     killed after 0.2 to 2 s:", " ".join(seen))


def versions(storage, former):
    storage.renew()
    storage.use(former)
    storage.up()
    vault = Vault()
    sent = {vault.add() for _ in range(3)}
    storage.use("qorvel-server")
    storage.up()
    copies_there = re.findall(r"qorvel-version-\d+\.db", storage.shell("ls /data"))
    check("the update keeps the data, and a copy from before", vault.read() == sent and len(copies_there) == 1, copies_there)

    # The same update, on a volume that has room for the database and not for its copy.
    size = int(storage.shell(f"stat -c %s /data/{copies_there[0]}"))
    # One stream, for the lines to come in order; and an end, for a server that would start all the same.
    script = (f"exec 2>&1; cp /from/{copies_there[0]} /data/qorvel.db; sha256sum < /data/qorvel.db; timeout 60 java -cp '/app/*' {MAIN}; echo exit $?; sha256sum < /data/qorvel.db; ls -A /data")
    lines = run("docker", "run", "--rm", "--read-only", "--tmpfs", "/tmp:exec", "--tmpfs", f"/data:size={2 * size},uid=10001,gid=10001",
                "-v", f"{storage.project}_qorvel-data:/from:ro", "--entrypoint", "bash", "qorvel-server", "-c", script).stdout.splitlines()
    end = next(i for i, line in enumerate(lines) if line.startswith("exit "))
    check("without room for the update the server says so, stops, and leaves the database as it was",
          any("No room in /data to update the database" in line for line in lines) and lines[end] != "exit 0" and lines[end + 1] == lines[0]
          and set(lines[end + 2:]) <= {"qorvel.db", "qorvel.lock"}, lines[-8:])


def later(storage):
    """An older image on the database of a newer one: here this image, on a database that says it is of a later version."""
    storage.compose("stop")
    copy = storage.stopped("backup", "/data/later.db")
    run("docker", "run", "--rm", "-i", "-u", "10001", "-v", f"{storage.project}_qorvel-data:/data", "--entrypoint", "bash", "qorvel-server", "-c",
        # user_version is at byte 60 of the header.
        "cp /data/qorvel.db /data/kept.db && printf '\\x00\\x00\\x00\\x63' | dd of=/data/qorvel.db bs=1 seek=60 conv=notrunc status=none")
    storage.compose("up", "-d")
    time.sleep(8)
    log = storage.log()
    check("an older image refuses the database of a newer one, and says what to do", copy.returncode == 0 and "later version of the server" in log and "restore <file>" in log, log[-500:])
    restarts = run("docker", "inspect", "--format", "{{.RestartCount}}", NAME).stdout.strip()
    check("the container restarts over and over, as the notice says", int(restarts) > 0, restarts)
    storage.compose("stop")
    done = storage.stopped("restore", "/data/later.db")
    storage.up()
    check("restore gets it out of there", done.returncode == 0 and call("GET", "/api/v1/health")[0] == 204, done.stdout)


def drawn_code(directory):
    other = Storage(directory, QORVEL_CREATION_CODE="")
    other.up()
    code = other.shell("cat /data/creation-code").strip()
    check("the drawn code is in its file, 0600, and not in the log",
          len(code) == 29 and code not in other.log() and code.replace("-", "") not in other.log() and other.shell("stat -c %a /data/creation-code").strip() == "600")
    other.compose("down")


def full_volume():
    """A volume with less room than the server keeps free."""
    run("docker", "rm", "-f", NAME, ok=False)
    run("docker", "run", "-d", "--name", NAME, "--read-only", "--tmpfs", "/tmp:exec", "--tmpfs", "/data:size=32m,uid=10001,gid=10001", "-p", f"127.0.0.1:{PORT}:8080",
        "-e", "QORVEL_CREATION_CODE", "qorvel-server", env={"QORVEL_CREATION_CODE": CODE})
    status = None
    for _ in range(60):
        try:
            status = call("GET", "/api/v1/health")[0]
            break
        except (OSError, http.client.HTTPException):
            time.sleep(0.5)
    check("a volume that is almost full: the server starts, and says it is not well", status == 503, status)
    refused = create_vault(os.urandom(16))
    check("a vault that is well formed is refused there for want of room", refused[0] == 507, refused)
    run("docker", "rm", "-f", NAME)


def suite(storage, jars):
    storage.up()
    done = run("docker", "run", "--rm", "--network", "host", "--read-only", "--tmpfs", "/tmp:exec", "-e", "QORVEL_CONTAINER_URL", "-e", "QORVEL_CONTAINER_CODE",
               "-v", f"{os.path.abspath(jars)}:/suite:ro", "--entrypoint", "java", "qorvel-server", "-cp", "/suite/*", "io.github.zimbrel.qorvel.syncclient.ContainerConformanceKt",
               ok=False, env={"QORVEL_CONTAINER_URL": f"http://127.0.0.1:{PORT}", "QORVEL_CONTAINER_CODE": CODE})
    print("\n".join(line for line in done.stdout.splitlines() if re.match(r"cases|skipped|\d+\) ", line)))
    check("the conformance suite", done.returncode == 0, done.stdout[-3000:])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--former")
    parser.add_argument("--suite")
    parser.add_argument("--keep", action="store_true")
    options = parser.parse_args()
    with tempfile.TemporaryDirectory() as directory:
        os.chmod(directory, 0o755)
        storage = Storage(directory)
        try:
            visitors(storage)
            copies(storage)
            refusals(storage)
            later(storage)
            if options.former:
                versions(storage, options.former)
            if options.suite:
                suite(storage, options.suite)
            storage.compose("down")
            drawn_code(directory)
            full_volume()
        finally:
            run("docker", "rm", "-f", NAME, f"{NAME}-cut", ok=False)
            for storage.project in list(PROJECTS):
                storage.compose("down", *([] if options.keep else ["-v"]), ok=False)
    print(f"{len(FAILED)} failed" if FAILED else "all right")
    return 1 if FAILED else 0


if __name__ == "__main__":
    sys.exit(main())
