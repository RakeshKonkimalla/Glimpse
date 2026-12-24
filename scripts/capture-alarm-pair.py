#!/usr/bin/env python3
"""Capture controlled Clock inputs for a later model evaluation (no Glimpse or API call).

Boot the disposable GlimpseTest35 AVD with its screen unlocked, then run:
    python3 scripts/capture-alarm-pair.py --serial emulator-5592

Screenshots and metadata go to a fresh, private directory under the system temp
folder. Set ANDROID_HOME or put adb on PATH. Only the stock English Android 15
Clock two-alarm fixture is supported. Do not use a personal device.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET

CLOCK = 'com.android.deskclock'
AVD = 'GlimpseTest35'
TARGET = '8:30 AM'
FIXTURE = {TARGET: 'Mon, Tue, Wed, Thu, Fri', '9:00 AM': 'Sun, Sat'}


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def run(serial):
    require(re.fullmatch(r'emulator-\d+', serial), 'An explicit local emulator serial is required.')
    sdk = Path(os.environ.get('ANDROID_HOME', Path.home() / 'Library/Android/sdk'))
    binary = shutil.which('adb') or str(sdk / 'platform-tools/adb')

    def adb(*args):
        return subprocess.check_output([binary, '-s', serial, *args], timeout=20)

    def property_(name):
        return adb('shell', 'getprop', name).decode().strip()

    require(adb('emu', 'avd', 'name').decode().splitlines() == [AVD, 'OK'], 'Wrong AVD; refusing to interact.')
    require(property_('ro.kernel.qemu') == '1' and property_('ro.build.version.sdk') == '35', 'Expected Android 15 emulator.')
    require(property_('sys.boot_completed') == '1', 'Emulator has not finished booting.')

    def focus():
        require(re.search(rb'mCurrentFocus=Window\{[^\n]* u0 com\.android\.deskclock/', adb('shell', 'dumpsys', 'window')), 'Clock is not focused; refusing interaction.')

    def inspect():
        focus()
        raw = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
        xml, sep, _ = raw.partition(b'</hierarchy>')
        require(sep, 'No complete UI hierarchy.')
        tree = ET.fromstring(xml + sep)
        rows = {}
        for row in tree.findall(f'.//*[@resource-id="{CLOCK}:id/alarms_recycler_view"]/node'):
            clock = row.find(f'.//*[@resource-id="{CLOCK}:id/digital_clock"]')
            day = row.find(f'.//*[@resource-id="{CLOCK}:id/days_of_week"]')
            switches = row.findall(f'.//*[@resource-id="{CLOCK}:id/onoff"]')
            require(clock is not None and day is not None and len(switches) == 1, 'Unexpected alarm row.')
            name = ' '.join(clock.get('text', '').split())
            require(name not in rows and FIXTURE.get(name) == day.get('text'), 'Unexpected alarm or schedule.')
            sw = switches[0]
            require(sw.get('class') == 'android.widget.Switch' and all(sw.get(k) == 'true' for k in ('checkable','enabled','clickable')) and sw.get('checked') in ('true','false'), 'Unexpected switch.')
            rows[name] = (sw.get('checked') == 'true', sw.get('bounds'))
        require(rows.keys() == FIXTURE.keys(), 'Expected both stock alarms.')
        return rows

    adb('shell', 'am', 'start', '-W', '-a', 'android.intent.action.SHOW_ALARMS', '-p', CLOCK)
    initial = inspect()
    original = initial[TARGET][0]
    dirty = False

    def set_state(wanted):
        nonlocal dirty
        rows = inspect()
        require(rows['9:00 AM'][0] == initial['9:00 AM'][0], 'Control alarm unexpectedly changed.')
        checked, bounds = rows[TARGET]
        if checked != wanted:
            box = re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', bounds)
            require(box, 'Could not locate switch bounds.')
            x0,y0,x1,y1 = map(int, box.groups())
            require(x0 < x1 and y0 < y1, 'Switch is offscreen.')
            focus()
            dirty = True
            adb('shell', 'input', 'tap', str((x0+x1)//2), str((y0+y1)//2))
        require(inspect()[TARGET][0] == wanted, 'Switch did not reach requested state.')

    dest = Path(tempfile.mkdtemp(prefix='glimpse-alarm-pair-'))
    print(f'Private artifact directory: {dest}', flush=True)
    frames = []
    try:
        for wanted, label in [(False,'off'), (True,'on')]:
            set_state(wanted)
            time.sleep(4)  # Allow the Clock confirmation toast to disappear.
            before = inspect()
            png = adb('exec-out', 'screencap', '-p')
            require(before == inspect() and before[TARGET][0] == wanted, 'UI changed during capture.')
            require(png.startswith(b'\x89PNG\r\n\x1a\n') and png[12:16] == b'IHDR', 'Expected a PNG frame.')
            filename = f'alarm-{label}.png'
            (dest / filename).write_bytes(png)
            frames.append(dict(file=filename, pixels=struct.unpack('>II', png[16:24]), sha256=hashlib.sha256(png).hexdigest(), alarms={k:dict(checked=v[0], schedule=FIXTURE[k], switch_bounds=v[1]) for k,v in before.items()}))
        require(frames[0]['sha256'] != frames[1]['sha256'], 'Identical capture files.')
    finally:
        if dirty:
            set_state(original)
    require(inspect() == initial, 'Could not verify restoration of the original Clock state.')
    (dest / 'ground-truth.json').write_text(json.dumps(dict(avd=AVD, api=35, target=TARGET, source='adb screencap; checked state from Android UIAutomator', frames=frames, restored=True), indent=2) + '\n')
    print(f'{TARGET}: OFF and ON captured; original state restored and verified.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True, help='Explicit serial from adb devices')
    run(parser.parse_args().serial)
