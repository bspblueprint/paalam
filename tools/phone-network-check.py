#!/usr/bin/env python3
"""Adds this computer as a server in the installed (shrunk) app over SMB, SFTP and NFS, and downloads a file each way."""
import hashlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

API = sys.argv[1] if len(sys.argv) > 1 else "x"
APP = "com.bspblueprint.paalam"
# The name a virtual phone has for the computer it runs on.
HOST = "10.0.2.2"


def adb(*args, timeout=120):
    return subprocess.run(["adb", *args], capture_output=True, text=True, errors="replace", timeout=timeout).stdout


def screen():
    for _ in range(8):
        adb("shell", "rm", "-f", "/sdcard/ui.xml")
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        xml = adb("exec-out", "cat", "/sdcard/ui.xml")
        if xml.startswith("<?xml"):
            return list(ET.fromstring(xml).iter("node"))
        time.sleep(1)
    raise SystemExit("can't read the screen")


def words():
    return [n.get("text") or n.get("content-desc") for n in screen() if n.get("text") or n.get("content-desc")]


def picture(name):
    with open(name, "wb") as out:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=out, timeout=60)


def fail(why):
    print("FAILED:", why)
    print("on screen:", words())
    picture("network-failed-%s.png" % API)
    print(adb("logcat", "-d", "-s", "AndroidRuntime")[-3000:])
    raise SystemExit(1)


def middle(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    return (x1 + x2) // 2, (y1 + y2) // 2


def find(test, what, tries=6):
    for _ in range(tries):
        for node in screen():
            if test(node):
                return node
        time.sleep(1)
    fail("not on screen: " + what)


def tap(node, wait=1.5):
    adb("shell", "input", "tap", *map(str, middle(node)))
    time.sleep(wait)


def text(t):
    return lambda n: t in (n.get("text"), n.get("content-desc"))


def fill(label, value):
    """Types into the box with this label, moving the dialog up when the box is further down."""
    for _ in range(5):
        for box in screen():
            if box.get("class") == "android.widget.EditText" and any(label in (c.get("text") or "") for c in box.iter("node")):
                tap(box, 1)
                adb("shell", "input", "text", value)
                time.sleep(1)
                if label != "Password" and not any(n.get("text") == value for n in screen()):
                    fail("typed %s into %s, but it isn't there" % (value, label))
                return
        adb("shell", "input", "swipe", "540", "1300", "540", "1000", "400")
        time.sleep(1)
    fail("no box for " + label)


# No keyboard on screen, so that it can't cover the boxes or "correct" what is typed.
keyboards = {k.split("/")[0] for k in adb("shell", "ime", "list", "-s").split() if "/" in k}
for app in keyboards:
    adb("shell", "pm", "disable-user", "--user", "0", app)
adb("shell", "am", "force-stop", APP)
adb("logcat", "-c")
adb("shell", "am", "start", "-W", "-n", APP + "/.MainActivity")
time.sleep(4)
wanted = hashlib.md5(open("/srv/nas/films/clip.bin", "rb").read()).hexdigest()
adb("shell", "rm", "-rf", "/sdcard/Download/Paalam")

servers = [
    ("SMB", [("Name", "nas-smb"), ("Address", HOST), ("User name", "tester"), ("Password", "nas-secret")], ["media", "films"]),
    ("SFTP", [("Name", "nas-sftp"), ("Address", HOST), ("Folder to open", "/srv/nas"), ("User name", "tester"), ("Password", "nas-secret")], ["films"]),
    ("NFS", [("Name", "nas-nfs"), ("Address", HOST), ("Exported folder", "/srv/nas"), ("User number", "1500")], ["films"]),
]
for count, (kind, boxes, folders) in enumerate(servers):
    tap(find(text("Network"), "the Network tab"))
    tap(find(text("Add server"), "Add server"))
    tap(find(text(kind), "the %s button" % kind))
    for label, value in boxes:
        fill(label, value)
    picture("network-%s-%s.png" % (kind.lower(), API))
    tap(find(text("Save"), "Save"))
    tap(find(text("nas-" + kind.lower()), "the saved server"), 5)
    for folder in folders:
        tap(find(text(folder), "the folder " + folder, tries=15), 3)
    tap(find(text("clip.bin"), "the file", tries=15), 2)
    name = "clip.bin" if count == 0 else "clip (%d).bin" % count
    for _ in range(30):
        if "'%s'" % name in str(adb("shell", "ls", "/sdcard/Download/Paalam").splitlines()):
            break
        time.sleep(1)
    else:
        fail("%s: the download didn't arrive" % kind)
    time.sleep(1)
    adb("pull", "/sdcard/Download/Paalam/" + name, "got.bin")
    got = hashlib.md5(open("got.bin", "rb").read()).hexdigest()
    if got != wanted:
        fail("%s: the downloaded file is different" % kind)
    picture("network-%s-open-%s.png" % (kind.lower(), API))
    print("network: %s opened the folder and downloaded the same file" % kind)
    # Back out to the list of servers.
    for _ in range(6):
        if any(text("Add server")(n) for n in screen()):
            break
        adb("shell", "input", "keyevent", "BACK")
        time.sleep(2)
for app in keyboards:
    adb("shell", "pm", "enable", app)
if "FATAL EXCEPTION" in adb("logcat", "-d", "-s", "AndroidRuntime"):
    fail("the app crashed")
