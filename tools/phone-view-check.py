#!/usr/bin/env python3
"""Tries the player's touch controls and the picture viewer in the installed (shrunk) app on a test phone."""
import hashlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

API = sys.argv[1] if len(sys.argv) > 1 else "x"
APP = "com.bspblueprint.paalam"
FOLDER = "/sdcard/AViewCheck"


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
    fail("can't read the screen")


def picture(name):
    with open(name, "wb") as out:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=out, timeout=60)
    with open(name, "rb") as f:
        return hashlib.md5(f.read()).hexdigest()


def front():
    return "".join(line for line in adb("shell", "dumpsys", "activity", "activities").splitlines() if "ResumedActivity" in line)


def fail(why):
    print("FAILED:", why)
    picture("view-failed-%s.png" % API)
    print("in front:", front())
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    print("on screen:", re.findall(r'(?:text|content-desc)="([^"]+)"', adb("exec-out", "cat", "/sdcard/ui.xml")))
    print(adb("logcat", "-d", "-s", "AndroidRuntime")[-4000:])
    raise SystemExit(1)


def bounds(node):
    return list(map(int, re.findall(r"\d+", node.get("bounds"))))


def find(test, what, scrolls=4):
    for _ in range(scrolls + 1):
        for node in screen():
            if test(node):
                return node
        adb("shell", "input", "swipe", "500", "1500", "500", "900", "400")
        time.sleep(1)
    fail("not on screen: " + what)


def tap_on(test, what):
    x1, y1, x2, y2 = bounds(find(test, what))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(2)


def text(t):
    return lambda n: n.get("text") == t


def size():
    """The screen as it is turned now."""
    x1, y1, x2, y2 = bounds(screen()[0])
    return x2, y2


def tap(x, y, wait=1.5):
    adb("shell", "input", "tap", str(int(x)), str(int(y)))
    time.sleep(wait)


def swipe(x1, y1, x2, y2, ms=500):
    adb("shell", "input", "swipe", str(int(x1)), str(int(y1)), str(int(x2)), str(int(y2)), str(ms))
    time.sleep(1.5)


def controls_shown():
    """Asks Android itself, which works while a video plays. Reading the screen does not: it waits for it to be still."""
    found = re.search(r"\{\w+ (\S)[^\n]*app:id/exo_center_controls\}", adb("shell", "dumpsys", "activity", "top"))
    return bool(found) and found.group(1) == "V"


def still():
    first = picture("view-still.png")
    time.sleep(1)
    return picture("view-still.png") == first


def pause():
    """Pauses with the button in the middle, first bringing up the controls with a middle tap if they are away."""
    for attempt in range(3):
        shown = controls_shown()
        if not shown:
            tap(w // 2, h // 2, 0.3)
        tap(w // 2, h // 2, 4)
        if still():
            return
        print("still playing after try %d, controls shown before it: %s, now: %s" % (attempt + 1, shown, controls_shown()))
    fail("the middle of the screen didn't pause the video")


def position():
    """
    The second of the video on screen, read from the picture: its columns spell it out in black and white.
    Reading the words on the controls does not work, as they are redrawn every second and the screen is never still.
    Right after a jump a busy test phone can show black for a moment, so this waits for the picture.
    """
    for attempt in range(3):
        for _ in range(8):
            picture("view-time.png")
            raw = subprocess.run(["ffmpeg", "-v", "error", "-i", "view-time.png", "-f", "rawvideo", "-pix_fmt", "gray", "-"], capture_output=True, timeout=60).stdout
            if len(raw) != w * h:
                fail("the picture of the screen is %d bytes, not %d by %d" % (len(raw), w, h))
            wide = min(w, h * 16 // 9)
            start_of_line = int(h * 0.3) * w + (w - wide) // 2
            levels = [raw[start_of_line + (2 * n + 1) * wide // 16] for n in range(8)]
            # the last column is always white, dimmed or not
            if levels[7] >= 40:
                return sum(1 << n for n in range(7) if levels[n] > levels[7] // 2)
            time.sleep(1)
        # The video chip that a virtual phone imitates sometimes hangs after a jump. Leaving the app and coming back
        # gives the player a fresh one, and it has to go on from the same second.
        print("no picture after a jump; leaving the app and coming back")
        adb("shell", "input", "keyevent", "HOME")
        time.sleep(2)
        # The same words that started the app bring it back as it was, with the player in front.
        adb("shell", "am", "start", "-n", APP + "/.MainActivity")
        time.sleep(4)
        check("PlayerActivity" in front(), "the player wasn't there any more: " + front())
    fail("the video isn't on screen: %s" % levels)


def reaches(seconds, why):
    """A busy test phone can take a few seconds to draw the frame it jumped to."""
    for _ in range(10):
        now = position()
        if abs(now - seconds) <= 1:
            return
        time.sleep(1)
    fail("%s: the video is at %d seconds, not %d (controls shown: %s)" % (why, now, seconds, controls_shown()))


def volume():
    """
    The media volume, from Android's own report. The volume command sets it on every version,
    but on Android 11 it answers to the system log instead of to the person asking.
    """
    report = adb("shell", "dumpsys", "audio")
    block = report.partition("- STREAM_MUSIC:")[2].partition("- STREAM_")[0]
    found = re.search(r"streamVolume:\s*(\d+)", block)
    if not found:
        device = re.search(r"Devices:\s*([a-z_]+)", block)
        levels = dict((name, level) for name, level in re.findall(r"\((\w+)\): (\d+)", block))
        level = levels.get(device.group(1) if device else "speaker", levels.get("speaker", levels.get("default")))
        if level is None:
            fail("can't read the volume: " + (block or report)[:800])
        return int(level)
    return int(found.group(1))


def set_volume(level):
    adb("shell", "cmd", "media_session", "volume", "--stream", "3", "--set", str(level))
    time.sleep(1)


def brightness():
    """The brightness the player's own window asks for, or None."""
    for block in re.split(r"\n\s*Window #\d+ ", adb("shell", "dumpsys", "window", "windows")):
        if "PlayerActivity" in block.split("\n")[0]:
            found = re.search(r"sbrt=([\d.]+)", block)
            return float(found.group(1)) if found else None
    fail("the player's window isn't listed")


def check(ok, why):
    if not ok:
        fail(why)


def open_folder():
    adb("shell", "am", "force-stop", APP)
    adb("shell", "am", "start", "-W", "-n", APP + "/.MainActivity")
    time.sleep(4)
    tap_on(text("Internal storage"), "Internal storage")
    tap_on(text("AViewCheck"), "the test folder")


# The video's second, in binary, as seven black or white columns, and an eighth that stays white.
CLOCK = "format=gray,geq=lum='255*if(eq(floor(X*8/W),7),1,mod(floor(floor(T)/pow(2,floor(X*8/W))),2))',format=yuv420p"

# A two minute video, a photo, a drawing and a moving picture.
def make(*args):
    run("ffmpeg", "-y", "-v", "error", *args, timeout=300)


make("-f", "lavfi", "-i", "color=black:size=160x90:rate=25", "-f", "lavfi", "-i", "sine=frequency=330", "-t", "120",
     "-vf", CLOCK, "-c:v", "libx264", "-preset", "veryfast", "-g", "25", "-c:a", "aac", "-shortest", "clip.mp4")
make("-f", "lavfi", "-i", "testsrc2=size=6000x4000", "-frames:v", "1", "a.jpg")
make("-f", "lavfi", "-i", "smptebars=size=800x1200", "-frames:v", "1", "b.png")
make("-f", "lavfi", "-i", "testsrc=size=480x320:rate=5", "-t", "2", "-loop", "0", "c.gif")

adb("shell", "rm", "-rf", FOLDER)
adb("shell", "mkdir", "-p", FOLDER)
for name in ("clip.mp4", "a.jpg", "b.png", "c.gif"):
    adb("push", name, FOLDER + "/" + name)
adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
adb("shell", "settings", "put", "system", "screen_brightness", "60")
adb("logcat", "-c")

open_folder()
tap_on(text("clip.mp4"), "the video")
# long enough for the controls to have left again
time.sleep(6)
check("PlayerActivity" in front(), "the player didn't open: " + front())
# The screen can't be read while a video plays, as it is never still. The player turns sideways for this wide video.
h, w = sorted(map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1]))
# A slow test phone can take a while to start the video, and the controls stay until it does.
for _ in range(20):
    if not controls_shown():
        break
    time.sleep(1)
else:
    fail("the controls didn't leave by themselves")
pause()
check(controls_shown(), "the controls left a paused video")
start = position()
print("paused at", start, "seconds")
right, left, row = w * 0.85, w * 0.15, h * 0.4
tap(right, row, 0.1)
picture("view-skip-%s.png" % API)
reaches(start + 10, "one tap on the right")
tap(right, row, 0)
tap(right, row)
reaches(start + 30, "two more taps on the right")
tap(left, row)
reaches(start + 20, "a tap on the left")
print("taps skip 10 seconds each way")

held = position()
set_volume(5)
check(volume() == 5, "the test couldn't set the volume: %d" % volume())
swipe(right, h * 0.7, right, h * 0.3)
louder = volume()
picture("view-volume-%s.png" % API)
check(louder > 5, "swiping up on the right left the volume at %d" % louder)
swipe(right, h * 0.3, right, h * 0.7)
check(volume() < louder, "swiping down on the right left the volume at %d" % volume())
print("swipes on the right set the volume: 5 to %d to %d" % (louder, volume()))

heard = volume()
swipe(left, h * 0.7, left, h * 0.3)
bright = brightness()
picture("view-brightness-%s.png" % API)
check(bright is not None, "swiping up on the left didn't set the brightness")
swipe(left, h * 0.3, left, h * 0.7)
dim = brightness()
check(dim is not None and dim < bright, "swiping down on the left: brightness %s to %s" % (bright, dim))
check(volume() == heard, "a swipe on the left changed the volume")
check(position() == held, "swiping moved the video: %d to %d" % (held, position()))
print("swipes on the left set the brightness: %.2f then %.2f" % (bright, dim))

for _ in range(2):
    if "PlayerActivity" in front():
        adb("shell", "input", "keyevent", "BACK")
        time.sleep(2)
check("PlayerActivity" not in front(), "Back didn't close the player")


def shows(words):
    find(lambda n: n.get("text", "").startswith(words), words, scrolls=0)


open_folder()
tap_on(text("a.jpg"), "the photo")
check("PictureActivity" in front(), "the picture didn't open in Paalam: " + front())
w, h = size()
shows("a.jpg  ·  1 of 3")
picture("view-photo-%s.png" % API)
swipe(w * 0.85, h / 2, w * 0.15, h / 2, 250)
shows("b.png  ·  2 of 3")
picture("view-drawing-%s.png" % API)
swipe(w * 0.85, h / 2, w * 0.15, h / 2, 250)
shows("c.gif  ·  3 of 3")
first = picture("view-moving-%s.png" % API)
time.sleep(0.7)
second = picture("view-moving-later-%s.png" % API)
check(first != second, "the moving picture didn't move")
swipe(w * 0.85, h / 2, w * 0.15, h / 2, 250)
shows("c.gif  ·  3 of 3")
swipe(w * 0.15, h / 2, w * 0.85, h / 2, 250)
shows("b.png  ·  2 of 3")
tap(w / 2, h / 2)
check(not any(n.get("text", "").startswith("b.png") for n in screen()), "a tap didn't hide the words")
tap(w / 2, h / 2)
shows("b.png  ·  2 of 3")
adb("shell", "input", "keyevent", "BACK")
time.sleep(2)
check("PictureActivity" not in front(), "Back didn't close the picture")
check("FATAL EXCEPTION" not in adb("logcat", "-d", "-s", "AndroidRuntime"), "the app crashed")
print("pictures open in Paalam and swipe one to the next")

# Crop a photo to a square and make it medium sized.
before = hashlib.md5(open("a.jpg", "rb").read()).hexdigest()
open_folder()
tap_on(text("a.jpg"), "the photo")
tap_on(text("Edit"), "the Edit button")
check("EditActivity" in front(), "the editor didn't open: " + front())


def facts(words):
    """Waits for the editor to say what the new picture will be."""
    for _ in range(15):
        said = [n.get("text") for n in screen() if "New " in n.get("text", "")]
        if said and words in said[0]:
            return said[0].replace("\n", " -> ")
        time.sleep(1)
    fail("the editor didn't say " + words)


print("editor, whole picture:", facts("New 6000 × 4000"))
tap_on(text("Square"), "Square")
tap_on(text("Medium"), "Medium")
print("editor, square and medium:", facts("New 1600 × 1600"))
picture("view-edit-%s.png" % API)
# drag the top left corner of the frame towards the middle: still a square, now of a smaller part
x1, y1, x2, y2 = bounds(find(lambda n: n.get("content-desc") == "Crop frame", "the crop frame"))
density = int(re.findall(r"\d+", adb("shell", "wm", "density"))[-1]) / 160
pad = 28 * density
room_w, room_h = x2 - x1 - 2 * pad, y2 - y1 - 2 * pad
scale = min(room_w / 6000, room_h / 4000)
side = 4000 * scale
corner = ((x1 + x2 - side) / 2, (y1 + y2 - side) / 2)
swipe(corner[0], corner[1], corner[0] + side * 0.7, corner[1] + side * 0.7, 800)
small = facts("New 1")
found = re.search(r"New (\d+) × (\d+)", small)
check(found.group(1) == found.group(2) and int(found.group(1)) < 1600, "the corner didn't shrink the square: " + small)
print("editor, corner dragged:", small)
picture("view-edit-corner-%s.png" % API)
tap_on(text("Save copy"), "Save copy")
time.sleep(3)
adb("pull", FOLDER + "/a (edited).jpg", "edited.jpg")
adb("pull", FOLDER + "/a.jpg", "after.jpg")
shape = run("ffprobe", "-v", "error", "-show_entries", "stream=width,height", "-of", "csv=p=0", "edited.jpg").strip()
check(shape == "%s,%s" % found.groups(), "the saved picture is %s" % shape)
check(hashlib.md5(open("after.jpg", "rb").read()).hexdigest() == before, "the original photo changed")
check(".paalam-edit" not in adb("shell", "ls", "-a", FOLDER), "a half-made picture was left behind")
print("the edited copy is saved and the original is untouched")

# A phone full of photos: the list has to be there at once.
make("-f", "lavfi", "-i", "testsrc2=size=1600x1200", "-frames:v", "1", "many.jpg")
adb("shell", "mkdir", "-p", "/sdcard/DCIM/Many")
adb("push", "many.jpg", "/sdcard/DCIM/Many/p0.jpg")
run("adb", "shell", "cd /sdcard/DCIM/Many; i=1; while [ $i -lt 2000 ]; do cp p0.jpg p$i.jpg; i=$((i+1)); done", timeout=900)
for _ in range(6):
    run("adb", "shell", "content call --method scan_volume --uri content://media --arg external_primary", timeout=900)
    # Android may still be busy with its list. The app can only show what is on it.
    known = adb("shell", "content query --uri content://media/external/images/media --projection _id").count("_id=")
    if known >= 2000:
        break
    print("Android's own list has %d pictures so far" % known)
    time.sleep(10)
adb("shell", "am", "force-stop", APP)
adb("logcat", "-c")
adb("shell", "am", "start", "-W", "-n", APP + "/.MainActivity")
time.sleep(8)
tap_on(text("Images"), "Images")
time.sleep(6)
said = re.findall(r"(Listed|Checked) (\d+) of IMAGE in (\d+) ms", adb("logcat", "-d", "-s", "Paalam"))
print("opening Images:", said)
picture("view-many-%s.png" % API)
listed = [(int(n), int(ms)) for what, n, ms in said if what == "Listed"]
check(listed and listed[0][0] >= 2000, "not all pictures were listed: %s" % said)
check(listed[0][1] < 1500, "the list took %d ms" % listed[0][1])
adb("shell", "rm", "-rf", "/sdcard/DCIM/Many")
check("FATAL EXCEPTION" not in adb("logcat", "-d", "-s", "AndroidRuntime"), "the app crashed")
