"""Carries the watch app's messages between a phone emulator and a watch emulator.

Two emulators can't be paired without the Wear OS companion app and a Google account. Debug builds of both
apps can instead write their messages to the log and take them as broadcasts from adb; this passes them
across. It tests everything except Google's own message delivery.

    python tools/watch/bridge.py emulator-5554 emulator-5556     (phone, then watch)
"""
import base64
import subprocess
import sys
import threading

APP = "com.jamesellette.trailmaster.debug"
ACTION = "com.jamesellette.trailmaster.WATCH_BRIDGE"
PHONE = APP + "/com.jamesellette.trailmaster.core.integration.watch.WatchBridgeReceiver"
WATCH = APP + "/com.jamesellette.trailmaster.wear.PhoneBridgeReceiver"

# Longer messages than this go through a file: Windows caps a command line at 32,767 characters.
LONG = 20_000


def adb(serial, *args):
    return subprocess.run(["adb", "-s", serial, *args], capture_output=True, text=True)


def broadcast(serial, receiver, path=None, data="", ident="-"):
    command = f"am broadcast -a {ACTION} -n {receiver}"
    if path and len(data) > LONG:
        # Too long for one command on Windows (the map picture): into the app's own files, and the name across.
        name = "bridge-" + "".join(c for c in path + ident if c.isalnum())
        subprocess.run(["adb", "-s", serial, "shell", f"run-as {APP} sh -c 'cat > files/{name}'"], input=data, text=True)
        command += f" --es path '{path}' --es file '{name}' --es id '{ident}'"
    elif path:
        command += f" --es path '{path}' --es data '{data}' --es id '{ident}'"
    result = adb(serial, "shell", command)
    if "result=" not in result.stdout:
        print("!!", result.stdout.strip(), result.stderr.strip(), flush=True)


def lines(serial):
    adb(serial, "logcat", "-c")
    log = subprocess.Popen(["adb", "-s", serial, "logcat", "-v", "raw", "-s", "WatchBridge:I"], stdout=subprocess.PIPE, text=True)
    for line in log.stdout:
        if not line.startswith("---"):
            yield line.split()


def text(data):
    # The map picture is an image after its header: shown as text, it's only for the log.
    return base64.urlsafe_b64decode(data).decode(errors="replace")


def from_phone(phone, watch):
    parts = {}
    for fields in lines(phone):
        path, data = (fields + [""])[:2]
        # A long message (the map) comes in parts: "part:<n>/<of>:<path>".
        if path.startswith("part:"):
            _, count, path = path.split(":", 2)
            n, of = map(int, count.split("/"))
            parts.setdefault(path, {})[n] = data
            if len(parts[path]) < of:
                continue
            got = parts.pop(path)
            data = "".join(got[i] for i in range(1, of + 1))
        shown = text(data)
        print("phone >", path, shown if len(shown) < 600 else f"{shown[:300]}... ({len(shown)} chars)", flush=True)
        broadcast(watch, WATCH, path, data)


def from_watch(phone, watch):
    for fields in lines(watch):
        # A request with no body (the map) has no data field.
        path, ident, data = (fields + ["", ""])[:3]
        print("watch >", path, text(data), flush=True)
        if path == "open":
            # As Wear OS does it: the link opens on the phone, with nothing of ours running there.
            adb(phone, "shell", f"am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d '{text(data)}'")
        else:
            broadcast(phone, PHONE, path, data, ident)


if __name__ == "__main__":
    # The console may not take every character (a map picture's bytes, a place's name): print what it can.
    sys.stdout.reconfigure(errors="replace")
    phone, watch = sys.argv[1:3]
    for target in (from_phone, from_watch):
        threading.Thread(target=target, args=(phone, watch), daemon=True).start()
    broadcast(phone, PHONE)
    broadcast(watch, WATCH)
    print("bridging", phone, "and", watch, flush=True)
    threading.Event().wait()
