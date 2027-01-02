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


# A long download: it goes on behind another app, over a break in the network, and after the app was closed.
LONG = 300_000_000
subprocess.run(["sudo", "sh", "-c", "head -c %d /dev/urandom > /srv/nas/films/long.bin; chown tester /srv/nas/films/long.bin" % LONG], check=True)
wanted = hashlib.md5(open("/srv/nas/films/long.bin", "rb").read()).hexdigest()
FOLDER = "/sdcard/Download/Paalam"


def half():
    """How many bytes of the long file are on the phone, or None when there is no half-made file."""
    found = re.search(r"\s(\d+)\s+\S+\s+\S+\s+\.long\S*( \(\d+\))?\S*paalam-part", adb("shell", "ls", "-la", FOLDER))
    return int(found.group(1)) if found else None


def wait_half(least):
    for _ in range(200):
        now = half()
        if now and now > least:
            return now
        time.sleep(0.2)
    fail("the long download didn't get past %d bytes: %s" % (least, half()))


def wait_done(name):
    for _ in range(240):
        if "'%s'" % name in str(adb("shell", "ls", FOLDER).splitlines()):
            got = adb("shell", "md5sum '%s/%s'" % (FOLDER, name)).split()[0]
            if got != wanted:
                fail("%s arrived, but is different" % name)
            return
        time.sleep(1)
    print("network now:", adb("shell", "ip -4 addr show; dumpsys connectivity | grep -i 'default network'; ping -c 2 -W 3 %s" % HOST))
    print("it says:", re.findall(r"android\.(?:title|text)=.*", adb("shell", "dumpsys", "notification", "--noredact")))
    print("log:", adb("logcat", "-d", "--pid", adb("shell", "pidof", APP).strip() or "1")[-3000:])
    fail("%s didn't arrive; half-made: %s" % (name, half()))


tap(find(text("nas-sftp"), "the saved server"), 5)
tap(find(text("films"), "the folder films", tries=15), 3)
tap(find(text("long.bin"), "the long file", tries=15), 0)
wait_half(5_000_000)
picture("network-strip-%s.png" % API)
adb("shell", "input", "keyevent", "HOME")
time.sleep(1)
service = adb("shell", "dumpsys", "activity", "services", APP + "/.TransferService")
if half() and "isForeground=true" not in service:
    fail("no service keeps the download going: " + service[:1500])
adb("shell", "svc", "wifi", "disable")
time.sleep(3)
at_break = half()
time.sleep(5)
adb("shell", "svc", "wifi", "enable")
# A virtual phone's Wi-Fi sometimes stays away. That is not the app's doing, so wake it up before going on.
for turn in range(40):
    if re.search(r"Wifi is connected|mNetworkInfo.*CONNECTED/CONNECTED", adb("shell", "cmd wifi status; dumpsys wifi | grep mNetworkInfo")):
        break
    time.sleep(2)
    if turn in (12, 26):
        print("the virtual phone's Wi-Fi stayed away; switching it off and on")
        adb("shell", "svc", "wifi", "disable")
        time.sleep(3)
        adb("shell", "svc", "wifi", "enable")
if not at_break:
    fail("it was done before the network broke, so this proves nothing: make the file longer")
wait_done("long.bin")
print("network: the long download went on behind another app and over a break at %s bytes" % at_break)

adb("shell", "am", "start", "-n", APP + "/.MainActivity")
time.sleep(4)
tap(find(text("long.bin"), "the long file", tries=15), 0)
wait_half(20_000_000)
time.sleep(1)
adb("shell", "am", "force-stop", APP)
time.sleep(1)
at_close = half()
if not at_close:
    fail("nothing was left to go on with")
adb("shell", "am", "start", "-n", APP + "/.MainActivity")
least = at_close
for _ in range(20):
    now = half()
    if now is not None:
        least = min(least, now)
    time.sleep(0.2)
if least < at_close - 70_000:
    fail("it began again: from %d down to %d" % (at_close, least))
wait_done("long (1).bin")
print("network: the long download went on from %d bytes after the app was closed" % at_close)
adb("shell", "rm", "-rf", FOLDER)
for app in keyboards:
    adb("shell", "pm", "enable", app)
if "FATAL EXCEPTION" in adb("logcat", "-d", "-s", "AndroidRuntime"):
    fail("the app crashed")
