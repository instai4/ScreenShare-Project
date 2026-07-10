import socket
import sys
import subprocess
import os

# CONFIGURATION
PHONE_IP = '10.132.63.92'  # Ensure this matches your phone IP
PORT = 8081

# Find VLC path
vlc_paths = [
    r"C:\Program Files\VideoLAN\VLC\vlc.exe",
    r"C:\Program Files (x86)\VideoLAN\VLC\vlc.exe"
]
vlc_path = next((p for p in vlc_paths if os.path.exists(p)), None)

if not vlc_path:
    print("Error: VLC not found. Please install VLC Media Player.")
    sys.exit(1)

def main():
    print(f"Connecting to phone at {PHONE_IP}:{PORT}...")
    
    try:
        # Connect to phone
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.connect((PHONE_IP, PORT))
        print("Connected! Launching VLC...")

        # Start VLC as a subprocess (this is binary-safe)
        vlc_cmd = [vlc_path, "--demux", "h264", "--network-caching=200", "--clock-jitter=0", "-"]
        p = subprocess.Popen(vlc_cmd, stdin=subprocess.PIPE)

        print("Streaming... Swipe on your phone to see movement!")
        
        while True:
            data = s.recv(8192)
            if not data:
                print("Phone closed connection.")
                break
            # Write raw bytes directly to VLC's stdin
            p.stdin.write(data)
            p.stdin.flush()

    except Exception as e:
        print(f"Error: {e}")
    finally:
        if 's' in locals(): s.close()
        if 'p' in locals(): 
            p.stdin.close()
            p.terminate()

if __name__ == "__main__":
    main()