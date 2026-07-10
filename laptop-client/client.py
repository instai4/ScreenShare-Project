"""
Phase 1 laptop client — connects to the phone over Wi-Fi and does a basic
text handshake (HELLO / PING-PONG) to prove the socket pipe works.

Usage:
    python client.py <PHONE_IP> [PORT]

Example:
    python client.py 192.168.1.42 8080
"""

import socket
import sys
import time


def connect(phone_ip: str, port: int = 8080, timeout: float = 5.0) -> socket.socket:
    print(f"Connecting to {phone_ip}:{port} ...")
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    sock.settimeout(timeout)
    sock.connect((phone_ip, port))
    sock.settimeout(None)  # switch to blocking mode after connecting
    print("Connected!")
    return sock


def main():
    if len(sys.argv) < 2:
        print("Usage: python client.py <PHONE_IP> [PORT]")
        sys.exit(1)

    phone_ip = sys.argv[1]
    port = int(sys.argv[2]) if len(sys.argv) > 2 else 8080

    sock = connect(phone_ip, port)
    reader = sock.makefile("r")  # line-based reading, like the Kotlin side

    # Expect the phone's greeting
    hello = reader.readline().strip()
    print(f"Phone says: {hello}")

    # Simple ping loop to prove bidirectional communication
    try:
        while True:
            sock.sendall(b"PING\n")
            reply = reader.readline().strip()
            print(f"Phone replied: {reply}")
            time.sleep(2)
    except KeyboardInterrupt:
        print("\nClosing connection.")
    finally:
        sock.close()


if __name__ == "__main__":
    main()
