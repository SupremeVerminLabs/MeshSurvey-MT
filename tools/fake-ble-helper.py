#!/usr/bin/env python3
"""Stand-in for meshsurvey-ble.exe, used only by automated tests on any OS.

Speaks the same line protocol (see desktopApp/native/windows-ble/meshsurvey-ble.cpp) and plays a
minimal Meshtastic node: answers want_config with my_info + config_complete. It is NOT a Bluetooth
implementation and proves nothing about real radios.

Usage: fake-ble-helper.py [mode]   modes: normal | adapter-off | bad-pin | drop-after-config | crash | random-pin | slow-tx | legacy
  slow-tx: every "tx" takes 0.4 s (like a slow Bluetooth write) and is echoed as "log got-tx <hex>"
  legacy: protocol 1 (no "txdone" after a "tx"), like helpers built before 2026-11-30
  random-pin: the radio shows PIN 482913 for this pairing attempt; "pair <addr> -" asks for it ("pin-request")
"""
import sys
import time

mode = sys.argv[1] if len(sys.argv) > 1 else "normal"


def out(s):
    sys.stdout.write(s + "\n")
    sys.stdout.flush()


def varint(n):
    b = bytearray()
    while True:
        x = n & 0x7F
        n >>= 7
        if n:
            b.append(x | 0x80)
        else:
            b.append(x)
            return bytes(b)


def read_varint(buf, i):
    r = s = 0
    while True:
        c = buf[i]
        i += 1
        r |= (c & 0x7F) << s
        if c < 0x80:
            return r, i
        s += 7


def want_config_nonce(buf):
    """ToRadio.want_config_id is field 3 (varint)."""
    i = 0
    while i < len(buf):
        tag, i = read_varint(buf, i)
        f, w = tag >> 3, tag & 7
        if w == 0:
            v, i = read_varint(buf, i)
            if f == 3:
                return v
        elif w == 2:
            n, i = read_varint(buf, i)
            i += n
        elif w == 5:
            i += 4
        elif w == 1:
            i += 8
        else:
            return None
    return None


out("ready meshsurvey-ble 1" if mode == "legacy" else "ready meshsurvey-ble 2")
if mode == "crash":
    sys.exit(3)
connected = False
waiting_pin = False
RANDOM_PIN = "482913"
for line in sys.stdin:
    parts = line.strip().split(" ")
    cmd = parts[0]
    if cmd == "adapter":
        out("adapter off" if mode == "adapter-off" else "adapter ok")
    elif cmd == "scan":
        out("dev AA:BB:CC:DD:EE:01 -61 0 Meshtastic_ee01")
        out("dev AA:BB:CC:DD:EE:02 - 1 RAK4631 base")
        out("scan-done")
    elif cmd == "pair":
        expected = RANDOM_PIN if mode == "random-pin" else "123456"
        given = parts[2] if len(parts) >= 3 else "-"
        if given == "-":
            waiting_pin = True          # the radio wants a PIN: ask the app, same pairing attempt
            out("pin-request")
        elif mode == "bad-pin" or given != expected:
            out("error pair status 19 (wrong PIN, or the radio rejected pairing)")
        else:
            out("paired")
    elif cmd in ("pin", "pin-cancel") and waiting_pin:
        waiting_pin = False
        expected = RANDOM_PIN if mode == "random-pin" else "123456"
        if cmd == "pin" and len(parts) >= 2 and parts[1] == expected and mode != "bad-pin":
            out("paired")
        else:
            out("error pair status 19 (wrong PIN, or the radio rejected pairing)")
    elif cmd == "connect":
        connected = True
        out("connected 247")
    elif cmd == "tx" and not connected:
        out("error tx not connected")
        if mode != "legacy":
            out("txdone")
    elif cmd == "tx" and connected:
        if mode == "slow-tx":
            time.sleep(0.4)
            out("log got-tx " + parts[1])
        nonce = want_config_nonce(bytes.fromhex(parts[1]))
        if nonce is not None:
            my_info = bytes([0x08]) + varint(0x1234ABCD)            # MyNodeInfo.my_node_num
            out("rx " + (bytes([0x1A, len(my_info)]) + my_info).hex())  # FromRadio.my_info (field 3)
            out("rx " + (bytes([0x38]) + varint(nonce)).hex())     # FromRadio.config_complete_id (field 7)
            if mode == "drop-after-config":
                out("lost")
                connected = False
        if mode != "legacy":
            out("txdone")                                       # protocol 2: one per "tx", success or not
    elif cmd == "disconnect":
        connected = False
        out("disconnected")
    elif cmd == "quit":
        break
