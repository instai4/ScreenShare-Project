import socket
import cv2
import numpy as np
import time
import sys
import threading
import queue

# CONFIGURATION
PHONE_IP = sys.argv[1] if len(sys.argv) > 1 else '127.0.0.1'
CONTROL_PORT = 8080
PHONE_WIDTH, PHONE_HEIGHT = 1080, 2400
WIN_WIDTH, WIN_HEIGHT = 360, 800

command_queue = queue.Queue()

def network_worker():
    """Background thread to handle commands without freezing the UI"""
    while True:
        cmd = command_queue.get()
        if cmd is None: break
        try:
            with socket.create_connection((PHONE_IP, CONTROL_PORT), timeout=1) as s:
                s.sendall((cmd + "\n").encode())
                print(f"Successfully Sent: {cmd}")
        except Exception as e:
            print(f"Network Error: {e}")
        command_queue.task_done()

def mouse_callback(event, x, y, flags, param):
    px = int((x / WIN_WIDTH) * PHONE_WIDTH)
    py = int((y / WIN_HEIGHT) * PHONE_HEIGHT)

    if event == cv2.EVENT_LBUTTONDOWN:
        param['down'] = (px, py, time.time())
    elif event == cv2.EVENT_LBUTTONUP:
        if param['down']:
            x1, y1, t1 = param['down']
            duration = int((time.time() - t1) * 1000)
            dist = np.sqrt((px - x1)**2 + (py - y1)**2)
            if dist < 10:
                command_queue.put(f"TAP {px} {py}")
            else:
                command_queue.put(f"SWIPE {x1} {y1} {px} {py} {max(duration, 100)}")
            param['down'] = None

def main():
    threading.Thread(target=network_worker, daemon=True).start()
    state = {'down': None}
    img = np.zeros((WIN_HEIGHT, WIN_WIDTH, 3), np.uint8)
    cv2.putText(img, "Oppo Touchpad", (60, 350), cv2.FONT_HERSHEY_SIMPLEX, 0.8, (255,255,255), 2)
    cv2.putText(img, f"IP: {PHONE_IP}", (60, 400), cv2.FONT_HERSHEY_SIMPLEX, 0.5, (0,255,0), 1)
    cv2.putText(img, "Press 'Q' to Quit", (100, 750), cv2.FONT_HERSHEY_SIMPLEX, 0.4, (100,100,100), 1)

    cv2.namedWindow("Remote Control")
    cv2.setMouseCallback("Remote Control", mouse_callback, state)

    print(f"Touchpad running for {PHONE_IP}...")
    while True:
        cv2.imshow("Remote Control", img)
        if cv2.waitKey(1) & 0xFF == ord('q'): break
    cv2.destroyAllWindows()

if __name__ == "__main__":
    main()