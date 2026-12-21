import fcntl
import hashlib
import json
import os
import pathlib
import re
import select
import shutil
import signal
import subprocess
import sys
import time
import uuid

Path = pathlib.Path
os.umask(0o077)
ROOT = Path.home() / ".andmx" / "collaboration"
BACKENDS = {"Codex": ["codex-acp"], "Claude Code": ["claude-agent-acp"], "Gemini": ["gemini", "--acp"], "OpenCode": ["opencode", "acp"]}
FINAL = {"done", "failed", "stopped"}


def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":")).encode()


def save(path, value):
    tmp = path.with_suffix(".tmp-" + uuid.uuid4().hex)
    tmp.write_bytes(encode(value))
    tmp.replace(path)


def read(path):
    return json.loads(path.read_bytes())


def command(backend):
    if backend in BACKENDS:
        return BACKENDS[backend]
    if not re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_.-]*-acp", backend):
        raise ValueError("无效的 ACP 程序名")
    return [backend]


def config(data):
    result = []
    for option in data.get("configOptions") or []:
        if option.get("type") != "select":
            continue
        choices = []
        for row in option.get("options", []):
            for item in row.get("options", [row]):
                if isinstance(item.get("value"), str):
                    choices.append({"id": item["value"], "name": item.get("name") or item["value"]})
        if choices:
            result.append({"id": option["id"], "name": option.get("name", option["id"]),
                           "value": option.get("currentValue") or "", "choices": choices})
    models = data.get("models")
    if models and not result:
        result.append({"id": "_model", "name": "Model", "value": models.get("currentModelId", ""),
                       "choices": [{"id": x["modelId"], "name": x["name"]} for x in models["availableModels"]]})
    return result


class Runner:
    def __init__(self, req, folder, state):
        self.req, self.folder, self.state = req, folder, state
        self.child = None
        self.pending = {}
        self.changing = None
        self.refreshed = None
        self.waiting = {}
        self.buf = b""
        self.dirty = False
        self.last = 0
        self.seq = 0
        self.deadline = time.monotonic() + 60
        self.stream = ""

    def publish(self, **data):
        self.dirty = False
        self.state.update(data)
        self.state["revision"] += 1
        self.last = time.monotonic()
        save(self.folder / "state", self.state)

    def send(self, **msg):
        self.child.stdin.write(encode(dict(msg, jsonrpc="2.0")) + b"\n")
        self.child.stdin.flush()

    def call(self, method, **params):
        self.seq += 1
        self.waiting[self.seq] = method
        self.send(method=method, id=self.seq, params=params)

    def new_session(self):
        args = {"cwd": self.state["path"], "mcpServers": []}
        if self.req.get("resume"):
            if not self.cap.get("loadSession"):
                raise ValueError("该后端不支持恢复历史")
            self.call("session/load", sessionId=self.req["resume"], **args)
        else:
            self.call("session/new", **args)

    def response(self, msg):
        method = self.waiting.pop(msg.get("id"), None)
        if not method:
            return
        if "error" in msg:
            if method == "session/list":
                self.new_session()
                return
            if method in ("session/set_config_option", "session/set_model"):
                self.changing = None
                self.publish(phase="ready", note="配置未生效，请核对后端返回的选项")
                return
            raise ValueError(method + " · " + str(msg["error"].get("message", "ACP error"))[:360])
        result = msg.get("result") or {}
        if method == "initialize":
            if result.get("protocolVersion") != 1:
                raise ValueError("需要 ACP v1")
            self.cap = result.get("agentCapabilities", {})
            caps = self.cap.get("sessionCapabilities") or {}
            self.state["canLoad"] = bool(self.cap.get("loadSession"))
            self.state["agent"] = (result.get("agentInfo") or {}).get("name", self.req["backend"])
            if "list" in caps and caps["list"] is not None and not self.req.get("isolated"):
                self.call("session/list", cwd=self.state["path"])
            else:
                self.new_session()
        elif method == "session/list":
            self.state["history"] = [{"id": s["sessionId"], "name": s.get("title") or s["sessionId"]}
                                     for s in result.get("sessions", []) if s.get("cwd") == self.state["path"]][:30]
            self.new_session()
        elif method in ("session/new", "session/load"):
            self.deadline = time.monotonic() + 1800
            self.publish(session=result.get("sessionId") or self.req["resume"], phase="ready", options=config(result))
        elif method in ("session/set_config_option", "session/set_model"):
            key, value = self.changing
            self.changing = None
            options = config(result) if "configOptions" in result or "models" in result else self.refreshed
            note = ""
            if options is None:
                options = [dict(item, value=value) for item in self.state["options"] if item["id"] == key]
                note = "后端未返回完整选项，已隐藏未经确认的其他档位"
            elif not any(item["id"] == key and item["value"] == value for item in options):
                note = "已按后端返回的实际选项更新，请核对当前设置"
            self.publish(phase="ready", options=options, note=note)
        elif method == "session/prompt":
            reason = result.get("stopReason")
            phase = {"end_turn": "done", "cancelled": "stopped"}.get(reason, "failed")
            self.publish(phase=phase, note=str(reason or "无结束状态"), approvals=[])

    def update(self, event):
        kind = event.get("sessionUpdate")
        if kind in ("agent_message_chunk", "user_message_chunk"):
            content = event.get("content", {})
            if content.get("type") == "text":
                prefix = ("\n\n" if self.stream else "") if kind != self.stream else ""
                if kind != self.stream and kind == "user_message_chunk":
                    prefix += "› "
                self.stream = kind
                self.state["text"] = (self.state["text"] + prefix + content["text"])[-120000:]
        elif kind in ("tool_call", "tool_call_update"):
            name = str(event.get("title") or event.get("toolCallId", ""))[:240]
            self.state["tools"] = (self.state["tools"] + [name + " · " + str(event.get("status", ""))])[-60:]
        elif kind == "config_option_update":
            self.refreshed = config(event)
            self.state["options"] = self.refreshed
        self.dirty = True
        if time.monotonic() - self.last >= 0.15:
            self.publish()

    def handle(self, msg):
        method = msg.get("method")
        params = msg.get("params", {})
        if not method:
            self.response(msg)
        elif method == "session/update":
            self.update(params.get("update", {}))
        elif method == "session/request_permission":
            token = uuid.uuid4().hex
            options = [{"id": x["optionId"], "name": x["name"], "kind": x["kind"]}
                       for x in params["options"] if x["kind"] in ("allow_once", "reject_once")]
            tool = params.get("toolCall", {})
            info = [str(tool.get("title", "Permission")), str(tool.get("kind") or "")]
            info.extend(str(loc.get("path", "")) for loc in tool.get("locations") or [])
            for block in tool.get("content") or []:
                if block.get("type") == "diff":
                    info.extend([block.get("path", ""), block.get("newText", "")])
                elif block.get("type") == "content":
                    info.append(block.get("content", {}).get("text", ""))
            self.pending[token] = msg["id"]
            self.deadline = time.monotonic() + 1800
            self.publish(approvals=self.state["approvals"] + [
                {"id": token, "title": "\n".join(filter(None, info))[:3200], "choices": options}])
        elif "id" in msg:
            self.send(id=msg["id"], error={"code": -32601, "message": "Unsupported client method"})

    def action(self, act):
        op = act["op"]
        if op == "stop":
            if self.state.get("session"):
                self.send(method="session/cancel", params={"sessionId": self.state["session"]})
            self.publish(phase="stopped", approvals=[])
        elif op == "answer":
            token = act["token"]
            if token not in self.pending:
                return
            choice = act.get("value")
            outcome = {"outcome": "selected", "optionId": choice} if choice else {"outcome": "cancelled"}
            self.send(id=self.pending.pop(token), result={"outcome": outcome})
            self.publish(approvals=[a for a in self.state["approvals"] if a["id"] != token])
        elif self.state["phase"] == "ready":
            session = self.state["session"]
            if op == "configure":
                key, value = act["key"], act["value"]
                self.changing = key, value
                self.refreshed = None
                self.publish(phase="configuring", note="")
                if key == "_model":
                    self.call("session/set_model", sessionId=session, modelId=value)
                else:
                    self.call("session/set_config_option", sessionId=session, configId=key, value=value)
            elif op == "send":
                self.deadline = time.monotonic() + 7200
                self.stream = ""
                self.publish(phase="running", historyText=self.state["text"][-32000:], text="", tools=[])
                self.call("session/prompt", sessionId=session, prompt=[{"type": "text", "text": act["prompt"]}])

    def run(self):
        try:
            cwd = self.req["path"]
            if self.req.get("isolated"):
                target = self.folder / "worktree"
                subprocess.run(["git", "-C", cwd, "worktree", "add", "--detach", str(target), "HEAD"],
                               check=True, timeout=60)
                cwd = str(target)
                self.publish(path=cwd)
            self.child = subprocess.Popen(command(self.req["backend"]), cwd=cwd, stdin=subprocess.PIPE,
                                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, start_new_session=True)
            self.call("initialize", protocolVersion=1, clientCapabilities={},
                      clientInfo={"name": "AndMX", "version": "1"})
            while self.state["phase"] not in FINAL:
                if self.dirty and time.monotonic() - self.last >= 0.15:
                    self.publish()
                if time.monotonic() >= self.deadline:
                    raise TimeoutError("等待超时，已停止")
                inbox = self.folder / "action"
                if inbox.exists():
                    self.action(read(inbox))
                    inbox.unlink()
                    if self.state["phase"] in FINAL:
                        break
                if not select.select([self.child.stdout], [], [], 0.15)[0]:
                    continue
                data = os.read(self.child.stdout.fileno(), 65536)
                if not data:
                    raise ValueError("ACP 进程已断开，请检查主机的登录状态和后端版本")
                self.buf += data
                if len(self.buf) > 8388608:
                    raise ValueError("ACP 消息过大")
                while b"\n" in self.buf:
                    line, self.buf = self.buf.split(b"\n", 1)
                    if line.strip():
                        self.handle(json.loads(line))
                    if self.state["phase"] in FINAL:
                        break
        except Exception as e:
            self.publish(phase="failed", note=str(e)[:480], approvals=[])
        finally:
            if self.child:
                try:
                    os.killpg(self.child.pid, signal.SIGTERM)
                    self.child.wait(3)
                except subprocess.TimeoutExpired:
                    os.killpg(self.child.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass


def launch(req, folder, state):
    if os.fork():
        return
    os.setsid()
    if os.fork():
        os._exit(0)
    fd = os.open(os.devnull, os.O_RDWR)
    for index in (0, 1, 2):
        os.dup2(fd, index)
    try:
        with (folder / "running").open("a") as running:
            fcntl.flock(running, fcntl.LOCK_EX)
            Runner(req, folder, state).run()
    finally:
        os._exit(0)


def dispatch(req):
    op, path = req["op"], req["path"]
    if not os.path.isabs(path) or not os.path.isdir(path):
        raise ValueError("项目目录不可用")
    if op == "probe":
        names = list(BACKENDS)
        if req.get("backend") and req["backend"] not in names:
            names.append(req["backend"])
        return dict(available=[name for name in names if shutil.which(command(name)[0])],
                    git=bool(shutil.which("git") and subprocess.run(
                        ["git", "-C", path, "rev-parse", "--verify", "HEAD"], stdout=subprocess.DEVNULL,
                        stderr=subprocess.DEVNULL).returncode == 0),
                    terminal=bool(shutil.which("tmux")), files=os.access(path, os.R_OK),
                    writable=os.access(path, os.W_OK))
    key = str(uuid.UUID(req["id"]))
    folder = ROOT / key
    if op == "prepare":
        if not shutil.which(command(req["backend"])[0]):
            raise ValueError("未找到 ACP 后端，请在主机上配置")
        fingerprint = hashlib.sha256(encode([path, req["backend"], req.get("resume"), req.get("isolated")])).hexdigest()
        ROOT.mkdir(mode=0o700, parents=True, exist_ok=True)
        try:
            folder.mkdir(mode=0o700)
        except FileExistsError:
            if (folder / "fingerprint").read_text() != fingerprint:
                raise ValueError("任务标识冲突")
        else:
            (folder / "fingerprint").write_text(fingerprint)
            state = dict(phase="connecting", revision=0, source=path, path=path, backend=req["backend"],
                         text="", tools=[], approvals=[])
            save(folder / "state", state)
            launch(req, folder, state)
            return state
    with (folder / "lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        state = read(folder / "state")
        if state["source"] != path or state["backend"] != req["backend"]:
            raise ValueError("任务与目标不匹配")
        if state["phase"] not in FINAL and (folder / "running").exists():
            with (folder / "running").open("a") as running:
                try:
                    fcntl.flock(running, fcntl.LOCK_EX | fcntl.LOCK_NB)
                except BlockingIOError:
                    pass
                else:
                    state = read(folder / "state")
                    if state["phase"] not in FINAL:
                        state.update(phase="failed", approvals=[], revision=state["revision"] + 1,
                                     note="远端进程已中断，请核对实际改动。未自动重试。")
                        save(folder / "state", state)
        if op in ("status", "prepare"):
            return state if req.get("revision") != state["revision"] else {"unchanged": True}
        if state["phase"] in FINAL or (folder / "action").exists():
            raise ValueError("任务已结束或操作处理中")
        if op == "answer":
            approval = next((a for a in state["approvals"] if a["id"] == req.get("token")), None)
            if not approval or (req.get("value") and req["value"] not in [c["id"] for c in approval["choices"]]):
                raise ValueError("审批已失效")
        elif op != "stop":
            if state["phase"] != "ready" or state["revision"] != req.get("revision"):
                raise ValueError("状态已变化，请刷新")
            if op == "send":
                prompt = req.get("prompt", "")
                if not prompt.strip() or len(prompt) > 64000:
                    raise ValueError("内容为空或超过 64000 字")
            elif op == "configure":
                if not any(x["id"] == req["key"] and req["value"] in [c["id"] for c in x["choices"]]
                           for x in state["options"]):
                    raise ValueError("配置已变化，请重新选择")
            else:
                raise ValueError("未知操作")
        save(folder / "action", req)
        return state


if __name__ == "__main__":
    try:
        print(encode(dispatch(json.load(sys.stdin))).decode(), flush=True)
    except Exception as exc:
        print(encode({"error": str(exc)[:360]}).decode(), flush=True)
