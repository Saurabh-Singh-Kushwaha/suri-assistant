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

def _dump_once():
    adb("uiautomator", "dump", "/sdcard/ui.xml")
    xml = adb("cat", "/sdcard/ui.xml")
    xml = xml[xml.find("<?xml"):] if "<?xml" in xml else xml
    return ET.fromstring(xml)

def dump():
    """UI dump that also clicks away emulator ANR pop-ups ("System UI isn't
    responding"), which are common on slow CI machines and not app bugs."""
    for _ in range(12):
        try:
            root = _dump_once()
        except ET.ParseError:
            time.sleep(2); continue
        ts = [n.get("text") or "" for n in root.iter("node")]
        if any("isn't responding" in t or "keeps stopping" in t for t in ts) and \
                not any(PKG in (n.get("package") or "") for n in root.iter("node")):
            for n in root.iter("node"):
                if (n.get("text") or "") in ("Wait", "Close app"):
                    x, y = center(n); adb("input", "tap", str(x), str(y)); break
            time.sleep(2); continue
        return root
    return ET.fromstring("<hierarchy/>")      # emulator gave nothing: treat as empty screen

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
    # wait until the whole message is really in the box (slow emulators drop
    # the last characters if ENTER arrives too early)
    end = time.time() + 10
    while time.time() < end:
        boxes = [n for n in dump().iter("node") if n.get("class") == "android.widget.EditText"]
        if boxes and (boxes[0].get("text") or "") == msg:
            break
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
    raise AssertionError(f"no reply matching /{pattern}/ — screen had: {last[-16:]}")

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
time.sleep(20)                       # let the emulator settle
adb("input", "keyevent", "3")        # HOME
ok = False
for attempt in range(5):
    adb("am", "start", "-n", ACT)
    time.sleep(8)
    ts = texts(dump())
    if any("Hi, I'm SURI" in t for t in ts):
        ok = True; break
    print(f"launch attempt {attempt+1}: not on chat yet, screen = {ts[:10]}")
pid = adb("pidof", PKG).strip()
print("process alive:", bool(pid))
if not pid:
    print(adb("logcat", "-d", "-b", "crash")); sys.exit(1)
root = dump()
print("screen texts:", texts(root)[:12])
assert ok, "chat screen never appeared"
assert any("SURI" in t for t in texts(root)), "header missing"

check("hello", r"Hello! I'm SURI|Hey there! SURI here|Hi! Ready when you are")
# regression: after sending, typing must work WITHOUT tapping the box again
try:
    adb("input", "text", "keepfocus")
    time.sleep(1.5)
    boxes = [n for n in dump().iter("node") if n.get("class") == "android.widget.EditText"]
    got = (boxes[0].get("text") or "") if boxes else "<no box>"
    assert "keepfocus" in got, f"box text was {got!r}"
    for _ in range(9): adb("input", "keyevent", "67")     # DEL x9 to clear it
    print("PASS  typing works right after sending")
except Exception as e:
    fails.append("typing after send"); print("FAIL  typing after send ->", e)
check("what is 12 times 7", r"12 × 7 = 84")
check("what time is it", r"It's \d{1,2}:\d\d")
check("what is the date today", r"Today is ")
check("battery", r"[Bb]attery is at \d+%|battery is at \d+%")
check("volume up", r"Volume \d+ of \d+")
check("torch on", r"Torch on|can't find a flash|no camera")
check("torch off", r"Torch off|can't find a flash|no camera")
check("open settings", r"Opening Settings|Sure . opening Settings", returns=True)

# ---- Phase 2: screen reading + control through the accessibility service ----
adb("settings", "put", "secure", "enabled_accessibility_services",
    "app.suri.ai/app.suri.assistant.AssistantAccessibilityService")
adb("settings", "put", "secure", "accessibility_enabled", "1")
time.sleep(15)
check("read the screen", r"I can see: ", 40, returns=True)
check("scroll down", r"Swiped up|Done\.", 40, returns=True)
check("scroll up", r"Swiped down|Done\.", 40, returns=True)
check("tap network internet", r"“Network[^”]*”", 40, returns=True)
check("tap the purple unicorn button", r"can.t see|couldn.t see|nothing", 40, returns=True)
adb("am", "start", "-n", ACT); time.sleep(2)
check("torch chalu karo", r"Torch on kar di|Torch on ho gayi|can.t find a flash|no camera")
check("namaste", r"Namaste! Main SURI|haazir|Kya kaam")

check("tell me a joke", r"ghosts lie|didn't laugh|therapy|Boo-berries")
check("remember that my favourite colour is blue", r"Got it|Noted!")
check("what is my favourite colour", r"Your favourite colour is blue")
check("when I say my number, 6 times 7", r"my number.*6 times 7")
check("my number", r"6 × 7 = 42")                          # custom command works
check("what do you remember", r"I remember:")
check("who is Albert Einstein", r"Want me to search the web")   # offers, no auto-search
check("yes", r"Here.s what I found|couldn.t get search results|can.t reach the internet", 45)
check("weather in Delhi", r"Delhi.*°C", 40)                  # internet
check("forget everything", r"forgot")

# chat history dialog lists earlier chats and has New chat
try:
    root = dump()
    btn = find(root, **{"content-desc": "More options"})
    x, y = center(btn); adb("input", "tap", str(x), str(y)); time.sleep(1)
    item = [n for n in dump().iter("node") if (n.get("text") or "") == "Chat history"]
    assert item, "menu item missing"
    x, y = center(item[0]); adb("input", "tap", str(x), str(y)); time.sleep(1.5)
    ts = texts(dump())
    assert any("New chat" in t for t in ts), ts
    assert any("messages" in t for t in ts), ts        # at least this chat is listed
    print("PASS  chat history dialog")
    close = [n for n in dump().iter("node") if (n.get("text") or "").lower() == "close"]
    if close:
        x, y = center(close[0]); adb("input", "tap", str(x), str(y))
    else:
        adb("input", "keyevent", "4")
    time.sleep(1)
except Exception as e:
    fails.append("chat history"); print("FAIL  chat history ->", e)

# New chat: history disappears, fresh greeting appears
try:
    root = dump()
    btn = find(root, **{"content-desc": "New chat"})
    assert btn is not None, "New chat button missing"
    x, y = center(btn); adb("input", "tap", str(x), str(y))
    got = wait_for(r"New chat 👻", 10)
    ts = texts(dump())
    assert not any("6 × 7 = 42" in t for t in ts), "old messages still on screen"
    print("PASS  new chat clears history        ->", got[:60])
except Exception as e:
    fails.append("new chat"); print("FAIL  new chat ->", e)

# the ⋮ menu opens and has the voice items
try:
    root = dump()
    btn = find(root, **{"content-desc": "More options"})
    assert btn is not None, "menu button missing"
    x, y = center(btn); adb("input", "tap", str(x), str(y)); time.sleep(1)
    ts = texts(dump())
    assert any("Change voice" in t for t in ts) and any("Voice: deeper" in t for t in ts), ts
    print("PASS  voice menu present")
    adb("input", "keyevent", "4")
except Exception as e:
    fails.append("menu"); print("FAIL  menu ->", e)

crash = adb("logcat", "-d", "-b", "crash")
if "FATAL EXCEPTION" in crash:
    fails.append("CRASH"); print("CRASH LOG:\n", crash[:3000])
alive = bool(adb("pidof", PKG).strip())
print("process still alive at end:", alive)
if not alive: fails.append("process died")
print("RESULT:", "ALL PASSED" if not fails else f"FAILED: {fails}")
sys.exit(1 if fails else 0)
