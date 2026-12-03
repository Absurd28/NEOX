"""NEOX's VPN helper (native messaging host org.neox.vpn): NEOX starts it for its own add-on only.

It relays the panel's VPN requests between NEOX (stdin/stdout, the browser's native-messaging
framing: a 4-byte length, then JSON) and neox-vpnd (/run/neox-vpn/vpn.sock). neox-vpnd judges this
process by its user id and polkit, so the helper itself has no rights of its own. It listens on
nothing.
"""
from __future__ import annotations

import json
import os
import socket
import struct
import sys
import threading
from pathlib import Path

VPN_SOCKET = Path(os.environ.get("NEOX_VPN_SOCKET", "/run/neox-vpn/vpn.sock"))
VPN_METHODS = {"status", "providers", "connect", "disconnect", "import_wireguard", "remove_wireguard", "check_ip"}
MAX_IN = 1024 * 1024          # the browser never sends more than this to a host


def read_native(stream) -> dict | None:
    """One message from the browser, or None when it closed the port."""
    head = stream.read(4)
    if len(head) < 4:
        return None
    (size,) = struct.unpack("=I", head)
    if size > MAX_IN:
        return None
    body = stream.read(size)
    if len(body) < size:
        return None
    try:
        msg = json.loads(body)
    except ValueError:
        return {}
    return msg if isinstance(msg, dict) else {}


def write_native(stream, msg: dict) -> None:
    data = json.dumps(msg).encode()
    stream.write(struct.pack("=I", len(data)) + data)
    stream.flush()


def vpn_request(method: str, params: dict, path: Path | None = None, timeout: float = 200) -> dict:
    """One request to neox-vpnd (connecting through Tor can take a minute or two)."""
    s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    s.settimeout(timeout)
    try:
        s.connect(str(path or VPN_SOCKET))
        s.sendall((json.dumps({"method": method, "params": params}) + "\n").encode())
        data = s.makefile("rb").readline()
    finally:
        s.close()
    if not data:
        raise ConnectionError("neox-vpnd closed the connection")
    return json.loads(data)


class Host:
    def __init__(self, stdin, stdout):
        self.stdin, self.stdout = stdin, stdout
        self._out = threading.Lock()

    def to_ext(self, msg: dict) -> None:
        with self._out:
            write_native(self.stdout, msg)

    def vpn(self, msg: dict) -> None:
        method = msg.get("method")
        params = msg.get("params") if isinstance(msg.get("params"), dict) else {}
        if method not in VPN_METHODS:
            out = {"ok": False, "error": f"unknown VPN request {method!r}"}
        else:
            try:
                out = vpn_request(method, params)
            except (OSError, ValueError):
                out = {"ok": False, "error": "NEOX VPN's service (neox-vpnd) isn't running.", "service": False}
        self.to_ext({"type": "vpn_result", "id": msg.get("id"), "method": method, **out})

    def run(self) -> None:
        while True:
            msg = read_native(self.stdin)
            if msg is None:          # NEOX closed the port
                return
            if msg.get("type") == "vpn":
                threading.Thread(target=self.vpn, args=(msg,), daemon=True).start()


def main() -> int:
    Host(sys.stdin.buffer, sys.stdout.buffer).run()
    return 0


if __name__ == "__main__":
    sys.exit(main())
