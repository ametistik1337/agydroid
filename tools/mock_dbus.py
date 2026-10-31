import socket
import os
import sys

sock_path = '/data/local/tmp/dbus.sock'
if os.path.exists(sock_path):
    os.remove(sock_path)

s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
s.bind(sock_path)
os.chmod(sock_path, 0o777)
s.listen(5)
print(f"Mock DBus listening on {sock_path}", flush=True)

while True:
    conn, _ = s.accept()
    print("Accepted client connection", flush=True)
    try:
        data = conn.recv(1024)
        print(f"1. Client sent: {data!r}", flush=True)
        if b"AUTH" in data:
            if data.strip() == b"\x00AUTH":
                conn.sendall(b"REJECTED EXTERNAL\r\n")
                data = conn.recv(1024)
                print(f"2. Client sent: {data!r}", flush=True)
            
            # Now accept whatever auth
            conn.sendall(b"OK 1234567890abcdef1234567890abcdef\r\n")
            data = conn.recv(1024)
            print(f"3. Client sent: {data!r}", flush=True)
            if b"NEGOTIATE_UNIX_FD" in data:
                conn.sendall(b"AGREE_UNIX_FD\r\n")
                data = conn.recv(1024)
                print(f"4. Client sent: {data!r}", flush=True)
            
            while True:
                data = conn.recv(4096)
                if not data:
                    break
                print(f"5. DBus message ({len(data)} bytes): {data!r}", flush=True)
    except Exception as e:
        print(f"Error: {e}", flush=True)
    finally:
        conn.close()
