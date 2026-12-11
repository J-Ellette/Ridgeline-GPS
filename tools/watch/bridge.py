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


def adb(serial, *args):
    return subprocess.run(["adb", "-s", serial, *args], capture_output=True, text=True)


def broadcast(serial, receiver, path=None, data="", ident="-"):
    command = f"am broadcast -a {ACTION} -n {receiver}"
    if path:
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
    return base64.urlsafe_b64decode(data).decode()


def from_phone(phone, watch):
    for path, data in lines(phone):
        print("phone >", path, text(data), flush=True)
        broadcast(watch, WATCH, path, data)


def from_watch(phone, watch):
    for path, ident, data in lines(watch):
        print("watch >", path, text(data), flush=True)
        if path == "open":
            # As Wear OS does it: the link opens on the phone, with nothing of ours running there.
            adb(phone, "shell", f"am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d '{text(data)}'")
        else:
            broadcast(phone, PHONE, path, data, ident)


if __name__ == "__main__":
    phone, watch = sys.argv[1:3]
    for target in (from_phone, from_watch):
        threading.Thread(target=target, args=(phone, watch), daemon=True).start()
    broadcast(phone, PHONE)
    broadcast(watch, WATCH)
    print("bridging", phone, "and", watch, flush=True)
    threading.Event().wait()
