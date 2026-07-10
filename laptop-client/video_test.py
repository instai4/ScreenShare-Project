"""
Task 7/8 test script — connects to the phone's VIDEO port (8081) and saves the
incoming raw H.264 stream to a file. Run this for a few seconds, then Ctrl+C
to stop, and play the result back to confirm the pipeline works end to end.

Usage:
    python video_test.py <PHONE_IP> [PORT] [OUTPUT_FILE]

Example:
    python video_test.py 192.168.1.42 8081 capture.h264

Then play it back with FFplay (comes bundled with FFmpeg):
    ffplay capture.h264
"""

import socket
import sys


def main():
    if len(sys.argv) < 2:
        print("Usage: python video_test.py <PHONE_IP> [PORT] [OUTPUT_FILE]")
        sys.exit(1)

    phone_ip = sys.argv[1]
    port = int(sys.argv[2]) if len(sys.argv) > 2 else 8081
    output_file = sys.argv[3] if len(sys.argv) > 3 else "capture.h264"

    print(f"Connecting to {phone_ip}:{port} ...")
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    sock.connect((phone_ip, port))
    print(f"Connected! Writing incoming stream to {output_file}")
    print("Press Ctrl+C to stop recording.")

    total_bytes = 0
    try:
        with open(output_file, "wb") as f:
            while True:
                chunk = sock.recv(65536)
                if not chunk:
                    print("\nPhone closed the connection.")
                    break
                f.write(chunk)
                total_bytes += len(chunk)
                print(f"\rReceived: {total_bytes / 1024:.1f} KB", end="", flush=True)
    except KeyboardInterrupt:
        print("\nStopped by user.")
    finally:
        sock.close()

    print(f"\nSaved {total_bytes / 1024:.1f} KB to {output_file}")
    print(f"Play it back with: ffplay {output_file}")


if __name__ == "__main__":
    main()
