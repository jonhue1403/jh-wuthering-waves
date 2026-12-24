"""Check a USB-connected phone and collect game screens for JH WuWa Mobile.

Run from the repository root with the phone plugged in and USB debugging enabled:

    python android/tools/phone_check.py --apk path/to/jh-wuwa-mobile.apk

It only installs the app and takes the screenshots you confirm. It never taps, uninstalls
or changes settings. Results go to phone-check/: report.txt holds the device facts, the
recognised words with their positions, and app crashes, so it can be shared without images.
"""
import argparse
import glob
import os
import re
import shutil
import struct
import subprocess
import sys
from pathlib import Path

APP = "com.jh.wuwa.mobile"
SCREENS = [
    ("combat-ready", "a fight, with every skill ready"),
    ("combat-cooldown", "a fight, right after using the skills"),
    ("world", "the open world, standing still (minimap visible)"),
    ("map", "the full map"),
    ("guidebook-activity", "Guidebook: daily activity page"),
    ("guidebook-nests", "Guidebook: Nightmare Nest list"),
    ("domain-start", "a domain: the start prompt"),
    ("domain-claim", "a domain: the claim dialog (do not claim)"),
    ("domain-result", "a domain: the page with the rechallenge button"),
    ("echo-prompt", "a dropped echo with its Absorb prompt"),
    ("menu", "the main menu"),
    ("mail", "the mail page"),
    ("battle-pass", "the battle pass page"),
    ("echo-enhance", "the enhancement page of an echo"),
]


class CheckFailed(Exception):
    pass


def find_adb(explicit):
    name = "adb.exe" if os.name == "nt" else "adb"
    candidates = [explicit, shutil.which("adb")]
    for root in (os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"),
                 os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")):
        if root:
            candidates.append(os.path.join(root, "platform-tools", name))
    for folder in sys.path:
        candidates += glob.glob(os.path.join(folder, "adbutils", "binaries", name))
    for candidate in candidates:
        if candidate and os.path.isfile(candidate):
            return candidate
    raise CheckFailed("adb was not found. Install Android platform-tools, or pass --adb with its path.")


class Phone:
    def __init__(self, adb, serial=None):
        self.adb = adb
        self.serial = serial or self._only_device()

    def _only_device(self):
        listing = subprocess.run([self.adb, "devices"], capture_output=True, text=True, timeout=30).stdout
        devices = [line.split()[:2] for line in listing.splitlines()[1:] if len(line.split()) >= 2]
        ready = [serial for serial, state in devices if state == "device"]
        if len(ready) == 1:
            return ready[0]
        if len(ready) > 1:
            raise CheckFailed(f"Several devices are connected. Pass --serial with one of: {', '.join(ready)}")
        if any(state == "unauthorized" for _, state in devices):
            raise CheckFailed("Unlock the phone and accept the USB debugging prompt, then run this again.")
        raise CheckFailed("No phone found. Turn on USB debugging in Developer options and use a data cable.")

    def run(self, *args, binary=False, timeout=60):
        result = subprocess.run([self.adb, "-s", self.serial, *args], capture_output=True, timeout=timeout)
        output = result.stdout if binary else (result.stdout + result.stderr).decode("utf-8", "replace").strip()
        return result.returncode, output

    def shell(self, *args):
        return self.run("shell", *args)[1]

    def screenshot(self):
        code, png = self.run("exec-out", "screencap", "-p", binary=True)
        # Phones with several displays print a warning before the image.
        start = png.find(b"\x89PNG\r\n\x1a\n")
        if code != 0 or start < 0:
            raise CheckFailed("The phone did not return a screenshot.")
        return png[start:]


def png_size(png):
    return struct.unpack(">II", png[16:24])


def device_facts(phone):
    facts = {
        "model": f"{phone.shell('getprop', 'ro.product.manufacturer')} {phone.shell('getprop', 'ro.product.model')}",
        "android": phone.shell("getprop", "ro.build.version.release"),
        "sdk": phone.shell("getprop", "ro.build.version.sdk"),
        "abis": phone.shell("getprop", "ro.product.cpu.abilist"),
        "screen": phone.shell("wm", "size").replace("\n", "; "),
        "density": phone.shell("wm", "density").replace("\n", "; "),
    }
    problems = []
    if "arm64-v8a" not in facts["abis"]:
        problems.append("This phone has no 64-bit ARM support, which the app needs.")
    if not facts["sdk"].isdigit() or int(facts["sdk"]) < 26:
        problems.append("The app needs Android 8.0 or newer.")
    games = re.findall(r"package:(\S*kurogame\S*)", phone.shell("pm", "list", "packages"))
    facts["game packages"] = ", ".join(sorted(games)) or "none found"
    return facts, problems


def install(phone, apk):
    if not os.path.isfile(apk):
        raise CheckFailed(f"APK not found: {apk}")
    _, output = phone.run("install", "-r", apk, timeout=300)
    if "Success" in output:
        return "installed"
    if "UPDATE_INCOMPATIBLE" in output:
        raise CheckFailed("The installed app was signed on another computer. Export your flows in the app, "
                          "uninstall it on the phone, then run this again.")
    raise CheckFailed(f"Android refused the APK: {output.splitlines()[-1] if output else 'no message'}")


def text_reader():
    """The desktop version's OCR when it is installed; otherwise only images are saved."""
    try:
        import logging

        import cv2
        from onnxocr.onnx_paddleocr import ONNXPaddleOcr

        logging.disable(logging.WARNING)
        # The desktop version installs OpenVINO, not onnxruntime. A missing backend shows up only here.
        engine = ONNXPaddleOcr(use_angle_cls=False, use_gpu=False, use_openvino=True)
    except ImportError:
        return None

    def read(path):
        image = cv2.imread(str(path))
        height, width = image.shape[:2]
        lines = []
        for box, (text, score) in engine.ocr(image, cls=False)[0] or []:
            x = sum(point[0] for point in box) / 4 / width
            y = sum(point[1] for point in box) / 4 / height
            lines.append(f"  {x:.3f} {y:.3f} {score:.2f} {text}")
        return lines

    return read


def crashes(phone):
    log = phone.run("logcat", "-d", "-t", "4000", "AndroidRuntime:E", "JHWuwaCapture:W", "*:S")[1]
    lines = log.splitlines()
    keep = set()
    for index, line in enumerate(lines):
        if "com.jh.wuwa" in line or "JHWuwaCapture" in line:
            keep.update(range(index, min(index + 12, len(lines))))  # The stack trace follows its first line.
    return [lines[index] for index in sorted(keep)][-60:]


def collect(phone, folder, ask=input):
    shots = []
    for number, (name, description) in enumerate(SCREENS, 1):
        answer = ask(f"[{number}/{len(SCREENS)}] Show {description}. Enter = capture, s = skip, q = finish: ")
        answer = answer.strip().lower()
        if answer == "q":
            break
        if answer == "s":
            continue
        png = phone.screenshot()
        width, height = png_size(png)
        path = folder / f"{name}.png"
        path.write_bytes(png)
        shots.append((name, path, width, height))
        print(f"    saved {path.name} ({width}x{height})" + ("" if width > height else " - not landscape?"))
    return shots


def main(argv=None, ask=input):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--apk", help="install or update the app first")
    parser.add_argument("--adb", help="path to adb")
    parser.add_argument("--serial", help="which device to use when several are connected")
    parser.add_argument("--out", default="phone-check", help="result folder")
    parser.add_argument("--no-screens", action="store_true", help="only check the phone and app")
    options = parser.parse_args(argv)
    try:
        phone = Phone(find_adb(options.adb), options.serial)
        facts, problems = device_facts(phone)
        report = ["JH WuWa phone check", ""] + [f"{key}: {value}" for key, value in facts.items()]
        print("\n".join(report[2:]))
        if problems:
            raise CheckFailed(" ".join(problems))
        if options.apk:
            report.append(f"app: {install(phone, options.apk)}")
            print(report[-1])
        version = re.search(r"versionName=(\S+)", phone.shell("dumpsys", "package", APP))
        report.append(f"app version: {version.group(1) if version else 'not installed'}")
        folder = Path(options.out)
        folder.mkdir(parents=True, exist_ok=True)
        shots = [] if options.no_screens else collect(phone, folder, ask)
        read = text_reader() if shots else None
        if shots and read is None:
            report.append("text: not read, the desktop OCR is not installed for this Python")
        for name, path, width, height in shots:
            report += ["", f"[{name}] {width}x{height}"] + (read(path) if read else [])
        log = crashes(phone)
        report += ["", "app errors:"] + (log or ["  none"])
        (folder / "report.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
        print(f"\nDone. Send {folder / 'report.txt'} first; the images only if asked.")
        return 0
    except CheckFailed as problem:
        print(f"\n{problem}", file=sys.stderr)
        return 1
    except subprocess.TimeoutExpired:
        print("\nThe phone stopped answering. Reconnect the cable and try again.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
