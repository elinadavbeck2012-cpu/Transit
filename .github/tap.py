"""Taps the first thing on the emulator's screen whose text or description matches. Usage: tap.py <adb> <regex> <seconds to keep trying>"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

adb, pattern, seconds = sys.argv[1], re.compile(sys.argv[2]), int(sys.argv[3])
end = time.time() + seconds
while time.time() < end:
    subprocess.run([adb, "shell", "uiautomator dump /sdcard/tap.xml"], capture_output=True)
    text = subprocess.run([adb, "shell", "cat /sdcard/tap.xml"], capture_output=True).stdout.decode(errors="replace")
    try:
        nodes = list(ET.fromstring(text).iter("node"))
    except ET.ParseError:
        nodes = []
    for node in nodes:
        if pattern.fullmatch(node.get("text", "")) or pattern.fullmatch(node.get("content-desc", "")):
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
            subprocess.run([adb, "shell", f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"], check=True)
            print("tapped", node.get("text") or node.get("content-desc"))
            sys.exit(0)
    time.sleep(1)
print("not on screen:", pattern.pattern)
sys.exit(1)
