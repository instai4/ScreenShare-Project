import socket
import cv2
import numpy as np
import subprocess
import threading
import time
import sys
import queue

# ==========================================
# CONFIGURATION
# ==========================================
PHONE_IP = sys.argv[1] if len(sys.argv) > 1 else '127.0.0.1'
VIDEO_PORT = 8081
CONTROL_PORT = 8080

# Physical resolution of Oppo F19s
PHONE_WIDTH, PHONE_HEIGHT = 1080, 2400 
# The exact resolution of the video stream sent by the phone
STREAM_WIDTH, STREAM_HEIGHT = 576, 1280 
FRAME_SIZE = STREAM_WIDTH * STREAM_HEIGHT * 3

frame_queue = queue.Queue(maxsize=1)
cmd_queue = queue.Queue()

def send_command_worker():
    while True:
        cmd = cmd_queue.get()
        if cmd is None: break
        try:
            with socket.create_connection((PHONE_IP, CONTROL_PORT), timeout=0.2) as s:
                s.sendall((cmd + "\n").encode())
        except: pass
        cmd_queue.task_done()

def mouse_callback(event, x, y, flags, param):
    # CRITICAL FIX: In OpenCV setMouseCallback, x and y are already 
    # relative to the IMAGE pixels (0-576, 0-1280), not the window pixels.
    # So we must scale from STREAM size to PHONE size.
    
    px = int((x / STREAM_WIDTH) * PHONE_WIDTH)
    py = int((y / STREAM_HEIGHT) * PHONE_HEIGHT)

    if event == cv2.EVENT_LBUTTONDOWN:
        param['down'] = (px, py, time.time())
    elif event == cv2.EVENT_LBUTTONUP:
        if param['down']:
            x1, y1, t1 = param['down']
            dur = int((time.time() - t1) * 1000)
            dist = np.sqrt((px - x1)**2 + (py - y1)**2)
            
            if dist < 25:
                # Debug: This will print the exact coordinate sent to the phone
                print(f"TAP -> Phone X: {px}, Y: {py}")
                cmd_queue.put(f"TAP {px} {py}")
            else:
                cmd_queue.put(f"SWIPE {x1} {y1} {px} {py} {max(dur, 200)}")
            param['down'] = None

def video_processor():
    try:
        sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        sock.connect((PHONE_IP, VIDEO_PORT))
        
        ffmpeg_cmd = [
            'ffmpeg', '-loglevel', 'quiet', '-probesize', '32', '-analyzeduration', '0',
            '-flags', 'low_delay', '-i', 'pipe:0', '-f', 'rawvideo', '-pix_fmt', 'bgr24', 
            '-s', f'{STREAM_WIDTH}x{STREAM_HEIGHT}', '-vcodec', 'rawvideo', '-an', '-sn',
            '-fflags', 'nobuffer', '-'
        ]
        proc = subprocess.Popen(ffmpeg_cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)

        def socket_to_ffmpeg():
            try:
                while True:
                    data = sock.recv(16384)
                    if not data: break
                    proc.stdin.write(data)
                    proc.stdin.flush()
            except: pass
        
        threading.Thread(target=socket_to_ffmpeg, daemon=True).start()

        while True:
            raw_frame = proc.stdout.read(FRAME_SIZE)
            if len(raw_frame) != FRAME_SIZE: continue
            frame = np.frombuffer(raw_frame, dtype=np.uint8).reshape((STREAM_HEIGHT, STREAM_WIDTH, 3))
            if not frame_queue.empty():
                try: frame_queue.get_nowait()
                except: pass
            frame_queue.put(frame)
    except Exception as e:
        print(f"Video Error: {e}")

def main():
    print(f"Connecting to {PHONE_IP}... Clicks will be mapped to {PHONE_WIDTH}x{PHONE_HEIGHT}")
    threading.Thread(target=video_processor, daemon=True).start()
    threading.Thread(target=send_command_worker, daemon=True).start()

    state = {'down': None}
    cv2.namedWindow("Oppo Remote", cv2.WINDOW_NORMAL)
    # Resize window just for viewing comfort; math stays based on stream size
    cv2.resizeWindow("Oppo Remote", 360, 800)
    cv2.setMouseCallback("Oppo Remote", mouse_callback, state)

    while True:
        if not frame_queue.empty():
            frame = frame_queue.get()
            cv2.imshow("Oppo Remote", frame)
        
        if cv2.waitKey(1) & 0xFF == ord('q'):
            break

    cv2.destroyAllWindows()

if __name__ == "__main__":
    main()