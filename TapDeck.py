"""
TapDeck - PC side
Setup : pip install aiohttp pynput
Run   : python pc_server.py            (random PIN)
        python pc_server.py 123456     (your own PIN)
Keep pc_server.py and phone.html in the same folder.
"""
import asyncio, json, secrets, socket, sys
from pathlib import Path

if sys.platform == "win32":  # correct mouse scaling on high-DPI screens
    import ctypes
    ctypes.windll.user32.SetProcessDPIAware()

from aiohttp import web, WSMsgType
from pynput.keyboard import Controller as Keyboard, Key
from pynput.mouse import Controller as Mouse, Button

PORT = 8765
PIN = sys.argv[1] if len(sys.argv) > 1 else f"{secrets.randbelow(10**6):06d}"
mouse, kb = Mouse(), Keyboard()

KEYS = {n: getattr(Key, v) for n, v in {
    "enter": "enter", "esc": "esc", "tab": "tab", "backspace": "backspace",
    "delete": "delete", "space": "space", "up": "up", "down": "down",
    "left": "left", "right": "right", "home": "home", "end": "end",
    "ctrl": "ctrl", "alt": "alt", "shift": "shift", "win": "cmd",
    "vol_up": "media_volume_up", "vol_down": "media_volume_down",
    "mute": "media_volume_mute", "play": "media_play_pause",
}.items()}
KEYS["mod"] = Key.cmd if sys.platform == "darwin" else Key.ctrl  # copy/paste modifier
for i in range(1, 13):
    KEYS[f"f{i}"] = getattr(Key, f"f{i}")
MODS = ("win", "ctrl", "alt", "shift")
held = set()  # modifiers currently held down on the PC
BTN = {"left": Button.left, "right": Button.right, "middle": Button.middle}


def clamp(v, lim=500):
    return max(-lim, min(lim, int(v)))


def key_state(name, down):
    if name in MODS and down != (name in held):
        (kb.press if down else kb.release)(KEYS[name])
        (held.add if down else held.discard)(name)


def release_all():
    for n in list(held):
        key_state(n, False)


def press_combo(spec):
    parts = [str(p) for p in (spec if isinstance(spec, list) else str(spec).split("+"))][:6]
    ks = [KEYS.get(p) or (p.lower() if len(p) == 1 else None) for p in parts]
    if not ks or None in ks:
        return
    for k in ks[:-1]:
        kb.press(k)
    kb.press(ks[-1]); kb.release(ks[-1])
    for k in reversed(ks[:-1]):
        kb.release(k)


def handle(m):
    t = m.get("t")
    if t == "move":
        mouse.move(clamp(m["dx"]), clamp(m["dy"]))
    elif t == "scroll":
        mouse.scroll(0, clamp(m["dy"], 20))
    elif t == "click":
        mouse.click(BTN[m["b"]])
    elif t == "btn":
        (mouse.press if m["s"] else mouse.release)(BTN[m["b"]])
    elif t == "key":
        press_combo(m["k"])
    elif t == "kd":
        key_state(str(m["k"]), True)
    elif t == "ku":
        key_state(str(m["k"]), False)
    elif t == "text":
        kb.type(str(m["s"])[:200])


async def ws(request):
    try:
        return await ws_inner(request)
    finally:
        release_all()  # never leave Ctrl/Alt/Win stuck if the phone drops


async def ws_inner(request):
    sock = web.WebSocketResponse(heartbeat=20, max_msg_size=4096)
    await sock.prepare(request)
    authed = False
    async for msg in sock:
        if msg.type != WSMsgType.TEXT:
            continue
        try:
            m = json.loads(msg.data)
        except ValueError:
            continue
        if not authed:
            ok = m.get("t") == "auth" and secrets.compare_digest(
                str(m.get("pin", "")).encode(), PIN.encode())
            if not ok:
                await asyncio.sleep(1)
                await sock.send_json({"t": "bad"})
                await sock.close()
                break
            authed = True
            await sock.send_json({"t": "ok"})
            print("Phone connected:", request.remote)
            continue
        try:
            handle(m)
        except (KeyError, ValueError, TypeError):
            pass
    return sock


async def index(_):
    return web.FileResponse(Path(__file__).with_name("phone.html"))


def local_ips():
    found = set()
    try:
        found.update(socket.gethostbyname_ex(socket.gethostname())[2])
    except OSError:
        pass
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80)); found.add(s.getsockname()[0]); s.close()
    except OSError:
        pass
    return sorted(i for i in found if not i.startswith("127."))


if __name__ == "__main__":
    print(f"\n  TapDeck   PIN: {PIN}\n")
    for ip in local_ips():
        print(f"  Wi-Fi / USB tether / Bluetooth tether :  http://{ip}:{PORT}")
    print(f"  USB cable (adb) :  adb reverse tcp:{PORT} tcp:{PORT}"
          f"   then phone opens  http://localhost:{PORT}\n")
    app = web.Application()
    app.add_routes([web.get("/", index), web.get("/ws", ws)])
    web.run_app(app, host="0.0.0.0", port=PORT, print=None)
