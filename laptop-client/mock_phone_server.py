"""
Mock stand-in for the Kotlin ScreenShareService, just to validate that
client.py's handshake/ping-pong logic is correct before you test on a real phone.
"""
import socket
import threading


def handle_client(conn, addr):
    print(f"[mock phone] Client connected: {addr}")
    f = conn.makefile("r")
    conn.sendall(b"HELLO_FROM_PHONE\n")
    while True:
        line = f.readline()
        if not line:
            break
        line = line.strip()
        print(f"[mock phone] Received: {line}")
        if line == "PING":
            conn.sendall(b"PONG\n")
    print(f"[mock phone] Client disconnected: {addr}")


def main():
    server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind(("0.0.0.0", 8080))
    server.listen(1)
    print("[mock phone] Listening on port 8080...")
    conn, addr = server.accept()
    handle_client(conn, addr)


if __name__ == "__main__":
    main()
