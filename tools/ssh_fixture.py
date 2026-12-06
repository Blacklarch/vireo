#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Loopback SSH server for the opt-in Android emulator test."""
import argparse
import base64
import errno
import fcntl
import os
import pty
import select
import socket
import struct
import subprocess
import tempfile
import termios
import threading

import paramiko


class TestServer(paramiko.ServerInterface):
    def __init__(self, password, authorized_key):
        self.password = password
        self.authorized_key = authorized_key
        self.ready = threading.Event()
        self.master = None
        self.slave = None

    def get_allowed_auths(self, username):
        return "password,publickey" if self.authorized_key else "password"

    def check_auth_publickey(self, username, key):
        if username == "vireo-fixture" and self.authorized_key == key:
            return paramiko.AUTH_SUCCESSFUL
        return paramiko.AUTH_FAILED

    def check_auth_password(self, username, password):
        if username == "vireo-fixture" and password == self.password:
            return paramiko.AUTH_SUCCESSFUL
        return paramiko.AUTH_FAILED

    def check_channel_request(self, kind, chanid):
        return paramiko.OPEN_SUCCEEDED if kind == "session" else paramiko.OPEN_FAILED_ADMINISTRATIVELY_PROHIBITED

    def check_channel_pty_request(self, channel, term, width, height, pixelwidth, pixelheight, modes):
        self.master, self.slave = pty.openpty()
        return self.check_channel_window_change_request(channel, width, height, pixelwidth, pixelheight)

    def check_channel_window_change_request(self, channel, width, height, pixelwidth, pixelheight):
        if self.master is None:
            return False
        size = struct.pack("HHHH", height, width, min(pixelwidth, 65535), min(pixelheight, 65535))
        fcntl.ioctl(self.master, termios.TIOCSWINSZ, size)
        return True

    def check_channel_shell_request(self, channel):
        if self.slave is None:
            return False
        self.ready.set()
        return True


def serve(connection, key, password, directory, authorized_key):
    transport = paramiko.Transport(connection)
    transport.add_server_key(key)
    server = TestServer(password, authorized_key)
    child = None
    try:
        transport.start_server(server=server)
        channel = transport.accept(15)
        if channel is None or not server.ready.wait(15):
            return
        child = subprocess.Popen(
            ["/bin/sh", "-i"], cwd=directory,
            env={"PATH": os.defpath, "TERM": "xterm-256color", "PS1": "vireo-ssh$ "},
            stdin=server.slave, stdout=server.slave, stderr=server.slave, start_new_session=True,
        )
        os.close(server.slave)
        server.slave = None
        while transport.is_active() and not channel.closed:
            readable, _, _ = select.select([server.master, channel], [], [], 0.2)
            if channel in readable:
                data = channel.recv(8192)
                if not data:
                    break
                os.write(server.master, data)
            if server.master in readable:
                try:
                    data = os.read(server.master, 8192)
                except OSError as failure:
                    if failure.errno == errno.EIO:  # The shell closed its PTY.
                        break
                    raise
                if not data:
                    break
                channel.sendall(data)
        channel.close()
    except (EOFError, OSError, paramiko.SSHException):
        pass
    finally:
        transport.close()
        connection.close()
        for descriptor in [server.master, server.slave]:
            if descriptor is not None:
                os.close(descriptor)
        if child is not None:
            child.terminate()
            try:
                child.wait(timeout=2)
            except subprocess.TimeoutExpired:
                child.kill()
                child.wait()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=22220)
    parser.add_argument("--password", required=True, help="Throwaway value used only for this loopback fixture")
    parser.add_argument("--authorized-key", type=argparse.FileType("r"), help="Optional throwaway OpenSSH public key")
    args = parser.parse_args()
    authorized_key = None
    if args.authorized_key:
        with args.authorized_key as key_file:
            algorithm, blob, *_ = key_file.read().split()
        authorized_key = paramiko.PKey.from_type_string(algorithm, base64.b64decode(blob))
    key = paramiko.ECDSAKey.generate()
    with tempfile.TemporaryDirectory(prefix="vireo-ssh-") as directory, socket.socket() as listener:
        listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        listener.bind(("127.0.0.1", args.port))
        listener.listen()
        print(f"Vireo SSH fixture ready on {listener.getsockname()[1]}", flush=True)
        while True:
            connection, _ = listener.accept()
            threading.Thread(target=serve, args=(connection, key, args.password, directory, authorized_key), daemon=True).start()


if __name__ == "__main__":
    main()
