#!/usr/bin/env python3
"""Plays a video in the installed (shrunk) app on a test phone, then makes it smaller and checks the new file."""
import hashlib
import json
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

API = sys.argv[1] if len(sys.argv) > 1 else "x"
APP = "com.bspblueprint.paalam"
FOLDER = "/sdcard/Movies"
ORIGINAL = FOLDER + "/holiday.mp4"
SMALLER = FOLDER + "/holiday (smaller).mp4"


def run(*args, timeout=120):
    return subprocess.run(list(args), capture_output=True, text=True, errors="replace", timeout=timeout).stdout


def adb(*args):
    return run("adb", *args)


def screen():
    for _ in range(8):
        adb("shell", "rm", "-f", "/sdcard/ui.xml")
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        xml = adb("exec-out", "cat", "/sdcard/ui.xml")
        if xml.startswith("<?xml"):
            return list(ET.fromstring(xml).iter("node"))
        time.sleep(1)
    raise SystemExit("can't read the screen")


def fail(why):
    print("FAILED:", why)
    picture("video-failed-%s.png" % API)
    print("in front:", front())
    print(adb("shell", "dumpsys", "window").partition("mCurrentFocus")[2].split("\n")[0])
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    print("on screen:", re.findall(r'(?:text|content-desc)="([^"]+)"', adb("exec-out", "cat", "/sdcard/ui.xml")))
    print(adb("logcat", "-d", "-s", "AndroidRuntime", "ExoPlayerImplInternal", "TransformerInternal")[-4000:])
    raise SystemExit(1)


def find(test, what, scrolls=4):
    for _ in range(scrolls + 1):
        for node in screen():
            if test(node):
                return node
        adb("shell", "input", "swipe", "500", "1500", "500", "900", "400")
        time.sleep(1)
    fail("not on screen: " + what)


def tap(test, what):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", find(test, what).get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(2)


def text(t):
    return lambda n: n.get("text") == t


def picture(name):
    with open(name, "wb") as out:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=out, timeout=60)
    with open(name, "rb") as f:
        return hashlib.md5(f.read()).hexdigest()


def front():
    return "".join(line for line in adb("shell", "dumpsys", "activity", "activities").splitlines() if "ResumedActivity" in line)


def probe(path):
    out = json.loads(run("ffprobe", "-v", "error", "-show_format", "-show_streams", "-of", "json", path))
    return float(out["format"]["duration"]), {s["codec_type"]: s for s in out["streams"]}


# A short 720p video with far more bits than it needs, like a camera's.
run(
    "ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=30", "-f", "lavfi", "-i", "sine=frequency=440",
    "-vf", "noise=alls=8:allf=t", "-t", "20", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-b:v", "14M", "-minrate", "14M", "-maxrate", "14M",
    "-bufsize", "7M", "-x264-params", "nal-hrd=cbr", "-c:a", "aac", "-b:a", "128k", "-shortest", "holiday.mp4", timeout=300,
)
adb("shell", "am", "force-stop", APP)
adb("shell", "rm", "-rf", FOLDER)
adb("shell", "mkdir", "-p", FOLDER)
adb("push", "holiday.mp4", ORIGINAL)
# the first full screen app on a new phone brings up Android's "swipe down to exit" tip, which takes the next Back press
adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
adb("logcat", "-c")
adb("shell", "am", "start", "-W", "-n", APP + "/.MainActivity")
time.sleep(4)

tap(text("Internal storage"), "Internal storage")
tap(text("Movies"), "Movies folder")
tap(text("holiday.mp4"), "the video")
time.sleep(2)
if "PlayerActivity" not in front():
    fail("the built-in player didn't open: " + front())
first = picture("video-player-%s.png" % API)
time.sleep(3)
second = picture("video-player-later-%s.png" % API)
if first == second:
    fail("the picture didn't move, so the video isn't playing")
if "PlayerActivity" not in front():
    fail("the player closed by itself: " + front())
print("the built-in player plays the video")
adb("shell", "input", "keyevent", "BACK")
time.sleep(2)
if "PlayerActivity" in front():
    fail("Back didn't close the player")

tap(lambda n: n.get("content-desc") == "More for holiday.mp4", "the video's menu")
tap(text("Make smaller"), "Make smaller in the menu")
find(lambda n: n.get("text", "").startswith("Same picture size"), "the question before starting", scrolls=0)
picture("video-ask-%s.png" % API)
tap(text("Make smaller"), "the Make smaller button")
# Leave the app while it works, as a person would.
picture("video-working-%s.png" % API)
adb("shell", "input", "keyevent", "HOME")
for _ in range(120):
    listing = adb("shell", "ls", "-a", FOLDER)
    if "holiday (smaller).mp4" in listing:
        break
    if "FATAL EXCEPTION" in adb("logcat", "-d", "-s", "AndroidRuntime"):
        fail("the app crashed while making the video smaller")
    time.sleep(3)
else:
    adb("shell", "am", "start", "-n", APP + "/.MainActivity")
    time.sleep(3)
    print("on screen:", [n.get("text") for n in screen() if n.get("text")])
    fail("no smaller copy appeared: " + adb("shell", "ls", "-la", FOLDER))

adb("pull", SMALLER, "smaller.mp4")
adb("pull", ORIGINAL, "after.mp4")


def digest(path):
    with open(path, "rb") as f:
        return hashlib.md5(f.read()).hexdigest(), f.tell()


(was, old_size), (now, _), (_, new_size) = digest("holiday.mp4"), digest("after.mp4"), digest("smaller.mp4")
if was != now:
    fail("the original changed")
if ".paalam-smaller" in adb("shell", "ls", "-a", FOLDER):
    fail("the half-made file was left behind")
old_time, old = probe("holiday.mp4")
new_time, new = probe("smaller.mp4")
if "video" not in new or "audio" not in new:
    fail("picture or sound is missing: %s" % list(new))
if sorted((new["video"]["width"], new["video"]["height"])) != sorted((old["video"]["width"], old["video"]["height"])):
    fail("the picture size changed: %sx%s" % (new["video"]["width"], new["video"]["height"]))
if abs(new_time - old_time) > 1:
    fail("the length changed: %.1f to %.1f seconds" % (old_time, new_time))
if new_size > old_size * 0.75:
    fail("hardly smaller: %d to %d bytes" % (old_size, new_size))
likeness = subprocess.run(["ffmpeg", "-i", "smaller.mp4", "-i", "holiday.mp4", "-lavfi", "ssim", "-f", "null", "-"], capture_output=True, text=True, timeout=300).stderr
print("made smaller: %.1f MB to %.1f MB, %s" % (old_size / 1e6, new_size / 1e6, new["video"]["codec_name"]))
print("likeness to the original:", (re.findall(r"SSIM .*All:([\d.]+)", likeness) or ["?"])[-1])

adb("shell", "am", "start", "-W", "-n", APP + "/.MainActivity")
time.sleep(4)
picture("video-done-%s.png" % API)
if "FATAL EXCEPTION" in adb("logcat", "-d", "-s", "AndroidRuntime"):
    fail("the app crashed")
