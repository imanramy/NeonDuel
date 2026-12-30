"""Auto-player for on-device verification of Neon Duel.

Drives the game through adb: holds a finger down on the bottom paddle, tracks the ball with
screencaps and moves the paddle only while the ball approaches (so the charge builds up while the
ball is in the far half), which exercises touch input, charge, smash, rally and overdrive on a real
device without a second phone.

Usage: python tools/autoplay.py [seconds]
"""
import io
import os
import shutil
import subprocess
import sys
import time

from PIL import Image


def find_adb():
    """Locate adb without hard-coding a personal path: $ADB, then $ANDROID_HOME/$ANDROID_SDK_ROOT, then PATH."""
    env = os.environ.get("ADB")
    if env and os.path.exists(env):
        return env
    for var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        root = os.environ.get(var)
        if root:
            for name in ("adb.exe", "adb"):
                cand = os.path.join(root, "platform-tools", name)
                if os.path.exists(cand):
                    return cand
    found = shutil.which("adb")
    if found:
        return found
    sys.exit("adb not found: set ANDROID_HOME or put adb on PATH")


ADB = find_adb()
ARENA_TOP = 336       # oy for a 1080x2400 screen
ARENA_BOTTOM = 2064
ARENA_W = 1080
PADDLE_Y = 1900


def adb(*args):
    return subprocess.run([ADB, "shell", *args], capture_output=True, text=True)


def shot():
    out = subprocess.run([ADB, "exec-out", "screencap", "-p"], capture_output=True)
    return Image.open(io.BytesIO(out.stdout)).convert("RGB")


def find_ball(img):
    """Returns (x, y) of the white ball inside the arena, or None."""
    px = img.load()
    w, h = img.size
    best_row, best_cnt = None, 0
    for y in range(ARENA_TOP + 40, ARENA_BOTTOM - 40, 4):
        cnt = 0
        xs = 0
        for x in range(0, w, 4):
            r, g, b = px[x, y]
            if r > 246 and g > 246 and b > 246:
                cnt += 1
                xs += x
        if cnt > best_cnt:
            best_cnt = cnt
            best_row = (xs / cnt if cnt else None, y, cnt)
    if best_row is None or best_cnt < 8:      # a ball row is ~70px wide -> ~17 samples
        return None
    return best_row[0], best_row[1]


def main():
    seconds = float(sys.argv[1]) if len(sys.argv) > 1 else 25.0
    t_end = time.time() + seconds
    finger_down = False
    last_x = ARENA_W // 2
    adb("input", "motionevent", "DOWN", str(last_x), str(PADDLE_Y))
    finger_down = True
    hits = 0
    while time.time() < t_end:
        img = shot()
        ball = find_ball(img)
        if ball:
            bx, by = ball
            # move only while the ball is in our half; otherwise rest and charge
            if by > (ARENA_TOP + ARENA_BOTTOM) // 2 + 200:
                tx = max(130, min(ARENA_W - 130, int(bx)))
                if abs(tx - last_x) > 12:
                    adb("input", "motionevent", "MOVE", str(tx), str(PADDLE_Y))
                    last_x = tx
                    hits += 1
    if finger_down:
        adb("input", "motionevent", "UP", str(last_x), str(PADDLE_Y))
    print(f"autoplay done: {hits} paddle moves, {time.time() - (t_end - seconds):.1f}s")


if __name__ == "__main__":
    main()
