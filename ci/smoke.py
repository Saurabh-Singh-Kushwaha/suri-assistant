#!/usr/bin/env python3
"""Emulator smoke test: launches SURI, types real messages into the chat,
and checks the replies that appear on screen (also internet answers)."""
import re, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG = "app.suri.ai"
ACT = "app.suri.ai/app.suri.assistant.MainActivity"

def adb(*a, check=True):
    r = subprocess.run(["adb", "shell", *a], capture_output=True, text=True)
    return r.stdout

def dump():
    adb("uiautomator", "dump", "/sdcard/ui.xml")
    xml = adb("cat", "/sdcard/ui.xml")
    xml = xml[xml.find("<?xml"):] if "<?xml" in xml else xml
    return ET.fromstring(xml)

def texts(root):
    out = []
    for n in root.iter("node"):
        t = n.get("text") or ""
        if t: out.append(t)
    return out

def center(node):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds"))
    x1, y1, x2, y2 = map(int, m.groups())
    return (x1 + x2) // 2, (y1 + y2) // 2

def find(root, **kw):
    for n in root.iter("node"):
        if all((n.get(k) or "") == v for k, v in kw.items()):
            return n
    return None

def send(msg):
    root = dump()
    box = None
    for n in root.iter("node"):
        if n.get("class") == "android.widget.EditText":
            box = n
    assert box is not None, "chat input box not found"
    x, y = center(box)
    adb("input", "tap", str(x), str(y))
    time.sleep(0.5)
    adb("input", "text", msg.replace(" ", "%s"))
    time.sleep(0.5)
    adb("input", "keyevent", "66")           # ENTER → IME send
    time.sleep(1)
    root = dump()
    box = [n for n in root.iter("node") if n.get("class") == "android.widget.EditText"]
    if box and (box[0].get("text") or "").strip() not in ("", "Message SURI…"):
        btn = find(root, **{"content-desc": "Send"})
        if btn is not None:
            bx, by = center(btn); adb("input", "tap", str(bx), str(by))

def wait_for(pattern, timeout=25):
    end = time.time() + timeout
    last = []
    while time.time() < end:
        last = texts(dump())
        for t in last:
            if re.search(pattern, t, re.S):
                return t
        time.sleep(1.5)
    raise AssertionError(f"no reply matching /{pattern}/ — screen had: {last[-8:]}")

fails = []
def check(msg, pattern, timeout=25, returns=False):
    try:
        send(msg)
        if returns:                 # the command opened another app: come back
            time.sleep(3)
            adb("am", "start", "-n", ACT)
            time.sleep(2)
        got = wait_for(pattern, timeout)
        print(f"PASS  {msg!r:34} -> {got[:110]!r}")
    except Exception as e:
        fails.append(msg)
        print(f"FAIL  {msg!r:34} -> {e}")

adb("pm", "grant", PKG, "android.permission.RECORD_AUDIO")
adb("logcat", "-c")
adb("am", "start", "-n", ACT)
time.sleep(6)
pid = adb("pidof", PKG).strip()
print("process alive:", bool(pid))
if not pid:
    print(adb("logcat", "-d", "-b", "crash")); sys.exit(1)
root = dump()
print("screen texts:", texts(root)[:12])
assert any("SURI" in t for t in texts(root)), "header missing"
assert any("Hi, I'm SURI" in t for t in texts(root)), "greeting missing"

check("hello", r"Hello! I'm SURI")
check("what is 12 times 7", r"12 × 7 = 84")
check("what time is it", r"It's \d{1,2}:\d\d")
check("what is the date today", r"Today is ")
check("battery", r"Battery is at \d+%")
check("volume up", r"Volume \d+ of \d+")
check("torch on", r"Torch on|can't find a flash|no camera")
check("torch off", r"Torch off|can't find a flash|no camera")
check("open settings", r"Opening Settings", returns=True)
check("tell me a joke", r"ghosts lie|didn't laugh|therapy|Boo-berries")
check("who is Albert Einstein", r"physicist", 40)           # internet (Wikipedia/DDG)
check("weather in Delhi", r"Delhi.*°C", 40)                  # internet

crash = adb("logcat", "-d", "-b", "crash")
if "FATAL EXCEPTION" in crash:
    fails.append("CRASH"); print("CRASH LOG:\n", crash[:3000])
alive = bool(adb("pidof", PKG).strip())
print("process still alive at end:", alive)
if not alive: fails.append("process died")
print("RESULT:", "ALL PASSED" if not fails else f"FAILED: {fails}")
sys.exit(1 if fails else 0)
