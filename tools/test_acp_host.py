import json
import os
import pathlib
import subprocess
import sys
import tempfile
import time
import unittest
import uuid

HOST = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/assets/collaboration/acp_host.py"
FIXTURE = r'''import json,sys
def send(**kwargs):
    print(json.dumps(dict(kwargs,jsonrpc="2.0")),flush=True)
def update(text):
    send(method="session/update",params={"sessionId":"test","update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":text}}})
def config(v):
    return {"configOptions":[{"type":"select","id":"model","name":"Model","currentValue":v,"options":[{"name":k,"value":k} for k in ("one","two","reject")]}]}
for raw in sys.stdin:
    msg=json.loads(raw)
    op=msg.get("method")
    i=msg.get("id")
    if op=="initialize":
        send(id=i,result={"protocolVersion":1,"agentCapabilities":{"loadSession":True,"sessionCapabilities":{"list":{}}}})
    elif op=="session/list":
        send(id=i,result={"sessions":[{"cwd":msg["params"]["cwd"],"title":"Earlier","sessionId":"saved"}]})
    elif op in ("session/new","session/load"):
        if op=="session/load": update("history")
        send(id=i,result=dict(config("one"),sessionId="test"))
    elif op=="session/set_config_option":
        if msg["params"]["value"]=="reject":
            send(id=i,error={"message":"configuration unavailable"})
        else:
            send(id=i,result=config(msg["params"]["value"]))
    elif op=="session/prompt":
        prompt=i
        with open("deliveries","a") as f: f.write(msg["params"]["prompt"][0]["text"]+"\n")
        update("part")
        send(method="session/request_permission",id=99,params={"sessionId":"test","toolCall":{"title":"fixture","kind":"read"},"options":[{"optionId":"yes","name":"Once","kind":"allow_once"},{"optionId":"always","name":"Always","kind":"allow_always"}]})
    elif op=="session/cancel":
        break
    elif i==99:
        update(" ok" if msg["result"]["outcome"].get("optionId")=="yes" else " cancelled")
        send(id=prompt,result={"stopReason":"end_turn"})
'''


def fixture(folder):
    agent = folder / "fixture-acp"
    agent.write_text("#!" + sys.executable + "\n" + FIXTURE)
    agent.chmod(0o700)
    return dict(os.environ, HOME=str(folder), PATH=str(folder) + os.pathsep + os.environ["PATH"])


class BridgeTest(unittest.TestCase):
    def setUp(self):
        self.home = tempfile.TemporaryDirectory()
        self.path = pathlib.Path(self.home.name)
        self.env = fixture(self.path)
        self.job = dict(path=str(self.path), id=str(uuid.uuid4()), backend="fixture-acp")

    def tearDown(self):
        self.call("stop")
        self.home.cleanup()

    def call(self, op, **kw):
        raw = subprocess.check_output([sys.executable, HOST], input=json.dumps(dict(self.job, op=op, **kw)).encode(),
                                      env=self.env, timeout=25)
        return json.loads(raw)

    def wait(self, predicate):
        for _ in range(50):
            state = self.call("status")
            if predicate(state):
                return state
            time.sleep(.05)
        self.fail(str(state))

    def test_mcode_subcommand(self):
        executable = self.path / "mcode"
        executable.write_text("#!" + sys.executable + "\nimport sys\nassert sys.argv[1:] == ['acp']\n" + FIXTURE)
        executable.chmod(0o700)
        self.job["backend"] = "MiniMax Code"
        self.assertIn("MiniMax Code", self.call("probe")["available"])
        self.assertEqual("connecting", self.call("prepare")["phase"])
        self.wait(lambda s: s["phase"] == "ready")

    def test_disconnect_duplicate_permission_and_config(self):
        self.assertIn("fixture-acp", self.call("probe")["available"])
        self.assertEqual("connecting", self.call("prepare")["phase"])
        state = self.wait(lambda s: s["phase"] == "ready")
        self.assertEqual("saved", state["history"][0]["id"])
        self.assertIn("error", self.call("prepare", resume="other"))
        self.call("configure", key="model", value="two", revision=state["revision"])
        ready = self.wait(lambda s: s["options"][0]["value"] == "two")
        self.assertIn("error", self.call("send", prompt="bad", revision=state["revision"]))
        self.call("send", prompt="hello", revision=ready["revision"])
        state = self.wait(lambda s: s["approvals"])
        self.assertEqual("part", state["text"])
        self.assertIn("error", self.call("send", prompt="hello", revision=ready["revision"]))
        self.assertEqual(state, self.call("prepare"))
        token = state["approvals"][0]["id"]
        self.assertIn("error", self.call("answer", token="wrong", value="yes"))
        self.assertIn("error", self.call("answer", token=token, value="always"))
        self.call("answer", token=token, value="yes")
        self.assertEqual("part ok", self.wait(lambda s: s["phase"] == "done")["text"])
        self.assertEqual("hello\n", (self.path / "deliveries").read_text())

    def test_rejected_setting_preserves_session(self):
        self.call("prepare")
        state = self.wait(lambda s: s["phase"] == "ready")
        self.call("configure", key="model", value="reject", revision=state["revision"])
        ready = self.wait(lambda s: s["phase"] == "ready" and s.get("note"))
        self.assertEqual("one", ready["options"][0]["value"])
        self.assertEqual(state["session"], ready["session"])

    def test_abandoned_worker_is_not_relaunched(self):
        folder = self.path / ".andmx" / "collaboration" / self.job["id"]
        folder.mkdir(parents=True)
        (folder / "running").touch()
        (folder / "state").write_text(json.dumps(dict(phase="running", revision=3,
            source=str(self.path), backend=self.job["backend"])))
        state = self.call("status")
        self.assertEqual("failed", state["phase"])
        self.assertEqual(4, state["revision"])
        self.assertFalse((self.path / "deliveries").exists())

    def test_load_and_stop(self):
        self.call("prepare", resume="saved")
        ready = self.wait(lambda s: s["phase"] == "ready")
        self.assertEqual("history", ready["text"])
        self.call("send", prompt="two", revision=ready["revision"])
        self.wait(lambda s: s["approvals"])
        self.call("stop")
        self.assertFalse(self.wait(lambda s: s["phase"] == "stopped")["approvals"])

    def test_worktree_isolation(self):
        subprocess.run(["git", "init", "-q", self.path], check=True)
        subprocess.run(["git", "-C", self.path, "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                        "commit", "-q", "--allow-empty", "-m", "fixture"], check=True)
        self.assertTrue(self.call("probe")["git"])
        self.call("prepare", isolated=True)
        ready = self.wait(lambda s: s["phase"] == "ready")
        self.assertNotEqual(str(self.path), ready["path"])
        self.assertTrue(pathlib.Path(ready["path"], ".git").exists())
        self.call("stop")
        self.wait(lambda s: s["phase"] == "stopped")


if __name__ == "__main__":
    unittest.main()
