import os
import sys
import socket
import json

# Add /data/local/tmp to sys.path for jeepney
sys.path.insert(0, '/data/local/tmp')

from jeepney import new_method_return, DBusAddress, HeaderFields
from jeepney.low_level import Parser, MessageType

SOCKET_PATH = '/data/local/tmp/dbus.sock'
AUTH_FILE = '/data/local/tmp/agy_home/.gemini/secret.json'

def get_secret():
    if os.path.exists(AUTH_FILE):
        with open(AUTH_FILE, 'r') as f:
            return f.read().encode('utf-8')
    return b'{}'

def run():
    if os.path.exists(SOCKET_PATH):
        os.remove(SOCKET_PATH)
    
    server = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    server.bind(SOCKET_PATH)
    os.chmod(SOCKET_PATH, 0o777)
    server.listen(10)
    print(f"[SecretDaemon] Ready on {SOCKET_PATH}", flush=True)

    while True:
        conn, _ = server.accept()
        try:
            handle_client(conn)
        except Exception as e:
            print(f"[SecretDaemon] Error handling client: {e}", flush=True)
        finally:
            conn.close()

def handle_client(conn):
    # 1. SASL Auth exchange
    data = conn.recv(1024)
    if b"AUTH" in data:
        if data.strip() == b"\x00AUTH":
            conn.sendall(b"REJECTED EXTERNAL\r\n")
            data = conn.recv(1024)
        conn.sendall(b"OK 1234567890abcdef1234567890abcdef\r\n")
        data = conn.recv(1024)
        if b"NEGOTIATE_UNIX_FD" in data:
            conn.sendall(b"AGREE_UNIX_FD\r\n")
            data = conn.recv(1024)

    # 2. DBus Message Loop
    parser = Parser()
    serial = 1

    while True:
        chunk = conn.recv(4096)
        if not chunk:
            break
        parser.feed(chunk)
        for msg in parser:
            if msg.header.message_type != MessageType.method_call:
                continue

            member = msg.header.fields.get(HeaderFields.member, "")
            interface = msg.header.fields.get(HeaderFields.interface, "")
            path = msg.header.fields.get(HeaderFields.path, "")
            req_serial = msg.header.serial

            print(f"[SecretDaemon] Call {interface}.{member} on {path} (serial={req_serial})", flush=True)

            if member == "Hello":
                ret = new_method_return(msg, 's', (':1.1',))
                ret.header.serial = serial
                serial += 1
                conn.sendall(ret.serialise())

            elif member == "OpenSession":
                session_path = "/org/freedesktop/secrets/session/s1"
                ret = new_method_return(msg, 'so', ('', session_path))
                ret.header.serial = serial
                serial += 1
                conn.sendall(ret.serialise())

            elif member == "SearchItems":
                item_path = "/org/freedesktop/secrets/item/i1"
                ret = new_method_return(msg, 'aoao', ([item_path], []))
                ret.header.serial = serial
                serial += 1
                conn.sendall(ret.serialise())

            elif member == "GetSecret":
                session_path = "/org/freedesktop/secrets/session/s1"
                secret_data = get_secret()
                # Secret struct: (session: o, parameters: ay, value: ay, content_type: s)
                ret = new_method_return(msg, '(oayays)', ((session_path, b'', secret_data, 'text/plain'),))
                ret.header.serial = serial
                serial += 1
                conn.sendall(ret.serialise())

            elif member == "GetSecrets":
                session_path = "/org/freedesktop/secrets/session/s1"
                secret_data = get_secret()
                item_path = "/org/freedesktop/secrets/item/i1"
                ret = new_method_return(msg, 'a{o(oayays)}', ({item_path: (session_path, b'', secret_data, 'text/plain')},))
                ret.header.serial = serial
                serial += 1
                conn.sendall(ret.serialise())

            else:
                # Return empty ok for any other call
                ret = new_method_return(msg, '')
                ret.header.serial = serial
                serial += 1
                conn.sendall(ret.serialise())

if __name__ == '__main__':
    run()
