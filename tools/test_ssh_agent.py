import base64
import hashlib
import socket
import subprocess
import sys
import tempfile
import threading
from pathlib import Path

import paramiko

from test_acp_host import HOST, fixture


class Server(paramiko.ServerInterface):
    def check_auth_password(self, username, password):
        if (username, password) == ("test", "fixture"):
            return paramiko.AUTH_SUCCESSFUL
        return paramiko.AUTH_FAILED

    def check_channel_request(self, kind, chanid):
        return paramiko.OPEN_SUCCEEDED if kind == "session" else paramiko.OPEN_FAILED_ADMINISTRATIVELY_PROHIBITED

    def check_channel_pty_request(self, channel, term, width, height, pixelwidth, pixelheight, modes):
        return True

    def check_channel_exec_request(self, channel, command):
        def serve():
            try:
                if command.startswith(b"echo REMOTE_OK; "):
                    output = b"REMOTE_OK\n" + str(folder).encode() + b"\nLinux\nfixture\n" + str(folder).encode()
                elif b"ANDMX_CAP:workspace" in command:
                    output = b"ANDMX_CAP:workspace\nANDMX_CAP:files\nANDMX_CAP:export\nANDMX_CAP:tmux\nANDMX_CAP:python\nANDMX_CAP:upload\n"
                elif command.startswith(b"command -v tmux"):
                    output = b"ANDMX_PANE:0:\nlast output before disconnect\n"
                elif command.startswith(b"exec tmux attach-session"):
                    channel.sendall(b"active shell\n")
                    channel.settimeout(10)
                    data = channel.recv(4096)
                    (folder / "terminal-input").write_bytes(data)
                    output = b"received\n"
                elif command.startswith(b"cd "):
                    target = folder / "payload.bin"
                    if target.exists() or b"p='./payload.bin'" not in command:
                        channel.send_exit_status(1)
                        return
                    if b"cat > .andmx-incoming-" in command:
                        with target.open("xb") as out:
                            out.write(channel.makefile("rb").read(65537))
                    elif b"df -Pk ." not in command:
                        channel.send_exit_status(1)
                        return
                    channel.send_exit_status(0)
                    return
                else:
                    raw = channel.makefile("rb").read(100000)
                    output = subprocess.check_output([sys.executable, HOST], input=raw, cwd=folder, env=env, timeout=25)
                channel.sendall(output)
                channel.send_exit_status(0)
            finally:
                channel.close()
        if command.startswith((b"echo REMOTE_OK; ", b"python3 -c ", b"cd ", b"command -v tmux", b"exec tmux attach-session")):
            threading.Thread(target=serve, daemon=True).start()
            return True
        return False


def accept():
    while True:
        try:
            client, _ = listener.accept()
        except OSError:
            return
        transport = paramiko.Transport(client)
        transport.add_server_key(key)
        try:
            transport.start_server(server=Server())
        except (paramiko.SSHException, EOFError):
            continue
        threading.Thread(target=channels, args=(transport,), daemon=True).start()


def channels(transport):
    refs = []
    while transport.is_active():
        channel = transport.accept(1)
        if channel:
            refs.append(channel)


if __name__ == "__main__":
    adb = ["adb", "-s", sys.argv[1]]
    with tempfile.TemporaryDirectory() as tmp, socket.socket() as listener:
        folder = Path(tmp)
        env = fixture(folder)
        key = paramiko.RSAKey.generate(2048)
        pin = "SHA256:" + base64.b64encode(hashlib.sha256(key.asbytes()).digest()).decode().rstrip("=")
        listener.bind(("127.0.0.1", 0))
        listener.listen()
        port = str(listener.getsockname()[1])
        threading.Thread(target=accept, daemon=True).start()
        mapped = subprocess.check_output(adb + ["reverse", "tcp:0", "tcp:" + port], text=True).strip()
        try:
            output = subprocess.check_output(adb + [
                "shell", "am", "instrument", "-w", "-e", "fixturePin", pin, "-e", "fixturePath", str(folder),
                "-e", "fixturePort", mapped, "-e", "class", "com.andmx.collaboration.SshAgentTest",
                "com.andmx.test/androidx.test.runner.AndroidJUnitRunner"], timeout=120, text=True)
            print(output)
            assert "OK (1 test)" in output
            assert (folder / "terminal-input").read_bytes() == b"fresh\n"
            assert (folder / "payload.bin").read_bytes() == bytes(range(256)) * 256
            assert (folder / "deliveries").read_text() == "check\n"
        finally:
            subprocess.run(adb + ["reverse", "--remove", "tcp:" + mapped], check=True)
