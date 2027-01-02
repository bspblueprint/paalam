#!/usr/bin/env python3
"""Turns both servers on in the installed (shrunk) app on a test phone, and talks to them over the phone's Wi-Fi address."""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

API = sys.argv[1] if len(sys.argv) > 1 else "x"


def adb(*args):
    return subprocess.run(["adb", *args], capture_output=True, text=True, errors="replace", timeout=60).stdout


def screen():
    for _ in range(5):
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        xml = adb("exec-out", "cat", "/sdcard/ui.xml")
        if xml.startswith("<?xml"):
            return list(ET.fromstring(xml).iter("node"))
        time.sleep(1)
    raise SystemExit("can't read the screen")


def middle(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    return (x1 + x2) // 2, (y1 + y2) // 2


def tap(node):
    adb("shell", "input", "tap", *map(str, middle(node)))
    time.sleep(2)


def fail(why):
    print("FAILED:", why)
    print("on screen:", [n.get("text") for n in screen() if n.get("text")])
    raise SystemExit(1)


def find(test, what, scrolls=4):
    for _ in range(scrolls + 1):
        for node in screen():
            if test(node):
                return node
        adb("shell", "input", "swipe", "500", "1500", "500", "900", "400")
        time.sleep(1)
    fail("not on screen: " + what)


def text(t):
    return lambda n: n.get("text") == t


def switch_beside(title):
    """The switch on the same row as a card's title."""
    for _ in range(5):
        nodes = screen()
        heads = [n for n in nodes if n.get("text") == title]
        if heads:
            y = middle(heads[0])[1]
            near = [n for n in nodes if n.get("checkable") == "true" and abs(middle(n)[1] - y) < 90]
            if near:
                return max(near, key=lambda n: middle(n)[0])
        adb("shell", "input", "swipe", "500", "1500", "500", "1000", "400")
        time.sleep(1)
    fail("no switch beside " + title)


def talk(host, port, *lines, body=None):
    """Sends lines from the phone itself to host:port and returns the answer."""
    script = "(" + "".join("printf '%s\\r\\n'; sleep 1; " % line for line in lines)
    if body is not None:
        script += "printf '%s'; " % body
    script += "sleep 3) | nc %s %s" % (host, port)
    return adb("shell", script)


def picture(name):
    with open(name, "wb") as out:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=out, timeout=60)


adb("shell", "pm", "grant", "com.bspblueprint.paalam", "android.permission.POST_NOTIFICATIONS")
adb("shell", "mkdir", "-p", "/sdcard/Movies")
adb("shell", "echo video > /sdcard/Movies/clip.mp4")

tap(find(text("Share"), "Share tab"))

def address_shown():
    return next((m.group(1) for n in screen() for m in [re.search(r"Wi-Fi: (\d+\.\d+\.\d+\.\d+)", n.get("text", ""))] if m), None)


address = address_shown()
if not address:
    fail("the app found no Wi-Fi address")
print("phone address", address)

tap(switch_beside("Play on TV or in a browser"))
time.sleep(3)
picture("release-share-%s.png" % API)

description = talk(address, 8895, "GET /device.xml HTTP/1.1", "Host: %s:8895" % address, "")
if "MediaServer" not in description:
    fail("DLNA didn't answer: " + description[:300])
browse = "<Browse><ObjectID>0</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag></Browse>"
listing = talk(
    address, 8895, "POST /control/cds HTTP/1.1", "Host: %s:8895" % address,
    'SOAPACTION: "urn:schemas-upnp-org:service:ContentDirectory:1#Browse"', "Content-Length: %d" % len(browse), "",
    body=browse,
)
if "Movies" not in listing:
    fail("DLNA listed no folder: " + listing[:300])
print("DLNA answered and listed Movies")
playlist = talk(address, 8895, "GET /tv.m3u HTTP/1.1", "Host: %s:8895" % address, "")
if "#EXTM3U" not in playlist or "clip.mp4" not in playlist:
    fail("no TV playlist: " + playlist[:300])
print("TV playlist lists the video")

home = talk(address, 8895, "GET / HTTP/1.1", "Host: %s:8895" % address, "")
folder = re.search(r'href="(/open/\d+)"', home)
if not folder:
    fail("no web page with the folders: " + home[:400])
page = talk(address, 8895, "GET %s HTTP/1.1" % folder.group(1), "Host: %s:8895" % address, "")
if "clip.mp4" not in page:
    fail("the web page doesn't list the video: " + page[-600:])
print("the web pages list the video")
web = "http://%s:8895" % address
code = find(lambda n: n.get("content-desc") == "QR code for " + web, "the QR code")
picture("release-qr-%s.png" % API)
x1, y1, x2, y2 = map(int, re.findall(r"\d+", code.get("bounds")))
subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", "release-qr-%s.png" % API, "-vf", "crop=%d:%d:%d:%d" % (x2 - x1, y2 - y1, x1, y1), "qr.png"], check=True)
read = subprocess.run(["zbarimg", "-q", "--raw", "qr.png"], capture_output=True, text=True).stdout.strip()
if read != web:
    fail("the QR code says %r, not %r" % (read, web))
print("the QR code on the screen leads to", read)
adb("shell", "input", "swipe", "500", "700", "500", "1900", "300")
adb("shell", "input", "swipe", "500", "700", "500", "1900", "300")
time.sleep(1)

# Wi-Fi goes and comes back, without anyone touching the app: sharing has to carry on by itself.
adb("shell", "svc", "wifi", "disable")
for _ in range(20):
    time.sleep(2)
    if address_shown() is None:
        break
else:
    fail("the app still shows a Wi-Fi address with Wi-Fi off")
picture("release-waiting-%s.png" % API)
if "MediaServer" in talk(address, 8895, "GET /device.xml HTTP/1.1", "Host: %s:8895" % address, ""):
    fail("DLNA still answers on a network that is gone")
adb("shell", "svc", "wifi", "enable")
for turn in range(60):
    time.sleep(2)
    if turn == 25:
        # A virtual phone's Wi-Fi sometimes stays away; switching it off and on again wakes it up.
        adb("shell", "svc", "wifi", "disable")
        time.sleep(3)
        adb("shell", "svc", "wifi", "enable")
    address = address_shown()
    if address and "MediaServer" in talk(address, 8895, "GET /device.xml HTTP/1.1", "Host: %s:8895" % address, ""):
        break
else:
    fail("DLNA didn't come back with Wi-Fi")
print("sharing waited for Wi-Fi and went on by itself at", address)

# Only the Movies folder for the PC.
tap(find(text("Choose folder"), "Choose folder button"))
tap(find(text("Movies"), "Movies folder"))
tap(find(text("Choose"), "Choose button"))
find(text("Only Movies"), "the chosen folder")
tap(switch_beside("Access from a PC"))
time.sleep(3)
tap(find(lambda n: n.get("content-desc") == "Show password", "Show password button"))
password = find(lambda n: n.get("text", "").startswith("Password  "), "password").get("text").split()[-1]
wrong = talk(address, 2121, "USER paalam", "PASS nottheone", "QUIT")
right = talk(address, 2121, "USER paalam", "PASS " + password, "PWD", "SIZE /clip.mp4", "SIZE /Movies/clip.mp4", "SIZE /../Download/hello.txt", "QUIT")
if "530" not in wrong or "230" in wrong:
    fail("FTP let a wrong password in: " + wrong[:300])
if "230" not in right or "257" not in right:
    fail("FTP sign-in didn't work: " + re.sub(password, "***", right)[:300])
if right.count("213 ") != 1:
    fail("FTP should reach clip.mp4 in the chosen folder and nothing else: " + re.sub(password, "***", right)[:400])
print("FTP reaches only the chosen folder")
print("FTP refused a wrong password and accepted the right one")

adb("shell", "input", "swipe", "500", "1500", "500", "700", "400")
time.sleep(1)
tap(find(lambda n: n.get("content-desc") == "Hide password", "Hide password button"))
picture("release-ftp-%s.png" % API)
if "FATAL EXCEPTION" in adb("logcat", "-d", "-s", "AndroidRuntime"):
    fail("the app crashed")
