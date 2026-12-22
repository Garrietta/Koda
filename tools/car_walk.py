"""Opens every Rondo menu on an emulated car and prints what its screen shows.

Run by the build's car mode, on a machine with an Android Automotive emulator
running and the debug APKs built:

1. seeds the app and walks the service as a car would (CarWalkTest),
2. opens Android's car media screen on Rondo and goes through the same menus
   by touch, checking each shows its rows, and plays a song from it.

Pictures of every screen go to car-screens/. Exits with 1 if anything was wrong.
"""
import json
import pathlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APP = "com.garrietta.rondo.debug"
SERVICE = f"{APP}/com.ivor.ivormusic.service.MusicService"
TEST = "com.ivor.ivormusic.service.CarWalkTest"
OUT = pathlib.Path("car-screens")
problems = []


def sh(*args, check=False):
    done = subprocess.run(["adb", "shell", *args], capture_output=True, text=True)
    if check and done.returncode:
        sys.exit(f"{args}: {done.stdout}{done.stderr}")
    return done.stdout


USER = sh("am", "get-current-user").strip()


def instrument(method):
    out = sh("am", "instrument", "-w", "--user", USER, "-e", "class", f"{TEST}#{method}",
             f"{APP}.test/androidx.test.runner.AndroidJUnitRunner")
    print(f"--- {method}\n{out.strip()}")
    if "OK (1 test)" not in out:
        problems.append(f"{method} failed")


def screen(titles=False):
    """[(text, x, y)] of what is on the screen, top to bottom."""
    for _ in range(4):
        sh("uiautomator", "dump", "/data/local/tmp/car.xml")
        raw = sh("cat", "/data/local/tmp/car.xml")
        if raw.startswith("<?xml"):
            break
        time.sleep(1)
    else:
        return []
    found = []
    for node in ET.fromstring(raw).iter("node"):
        words = node.get("text") or node.get("content-desc")
        # A song's second line can read the same as another row's title.
        if titles and "subtitle" in node.get("resource-id", ""):
            continue
        box = list(map(int, re.findall(r"\d+", node.get("bounds", ""))))
        if words and len(box) == 4:
            found.append((words, (box[0] + box[2]) // 2, (box[1] + box[3]) // 2))
    return found


def show(name, expect=()):
    """Prints the screen, waiting up to 15 s for one of [expect] to be on it."""
    started = time.time()
    seen = screen()
    while expect and not any(t in expect for t, _, _ in seen) and time.time() - started < 15:
        time.sleep(1)
        seen = screen()
    if expect:
        name = f"{name} {time.time() - started:.0f}s"
    print(f"[{name}] " + " / ".join(dict.fromkeys(t.replace("\n", " ") for t, _, _ in seen)))
    OUT.mkdir(exist_ok=True)
    with open(OUT / (re.sub(r"[^A-Za-z0-9]+", "_", name) + ".png"), "wb") as file:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=file)
    return seen


def width():
    return list(map(int, re.findall(r"\d+", sh("wm", "size"))))[-2:]


def tap(text, tries=6):
    """Taps the row reading [text], scrolling down to it. False if it is not there."""
    w, h = width()
    for _ in range(tries):
        for words, x, y in screen(titles=True):
            if words == text:
                sh("input", "tap", str(x), str(y))
                time.sleep(3)
                return True
        sh("input", "swipe", str(w // 2), str(int(h * .7)), str(w // 2), str(int(h * .4)), "400")
        time.sleep(1)
    return False


def open_app():
    sh("am", "start", "--user", USER, "-W", "-a", "android.car.intent.action.MEDIA_TEMPLATE",
       "--es", "android.car.intent.extra.MEDIA_COMPONENT", SERVICE)
    time.sleep(4)


def back():
    sh("input", "keyevent", "4")
    time.sleep(2)


def home(tab):
    for _ in range(4):
        open_app()
        if any(t == tab["title"] for t, _, _ in screen()):
            break
        if not tap("Back", tries=1):
            back()
    tap(tab["title"], tries=1)


def playing():
    found = re.search(rf"{re.escape(APP)}.*?description=([^\n]*)", sh("dumpsys", "media_session"), re.S)
    return found.group(1) if found else "nothing"


def main():
    for apk in ("app/build/outputs/apk/debug", "app/build/outputs/apk/androidTest/debug"):
        files = sorted(pathlib.Path(apk).glob("*.apk"), key=lambda p: "universal" not in p.name)
        done = subprocess.run(["adb", "install", "-r", "-g", "-t", str(files[0])], capture_output=True, text=True)
        print(files[0].name, (done.stdout + done.stderr).strip())
    print("user", USER, "size", width())
    instrument("seed")
    instrument("walk")
    print(subprocess.run("adb logcat -d -s CarWalk:V | cut -c32-", shell=True, capture_output=True, text=True).stdout)
    raw = sh("run-as", APP, "--user", USER, "cat", "files/car_walk.json")
    tree = json.loads(raw) if raw.startswith("[") else []
    sh("am", "force-stop", "--user", USER, APP)

    open_app()
    first = show("start")
    if not any(t == "Library" for t, _, _ in first):
        problems.append("the car's screen did not open on Rondo")
        print(sh("dumpsys", "activity", "activities")[:3000])
    shown_player = False
    for tab in tree:
        if not tap(tab["title"], tries=1):
            problems.append(f"no {tab['title']} tab on the screen")
            continue
        seen = {t for t, _, _ in show(tab["title"], [row["title"] for row in tab["rows"]])}
        if not any(row["title"] in seen for row in tab["rows"]):
            problems.append(f"{tab['title']} shows none of its rows")
        for row in tab["rows"]:
            # What a tab plays by itself: the DJ's sets, Shuffle Liked Songs.
            if row["menu"] or "|" in row["id"] and not row["id"].startswith("SHUFFLE"):
                continue
            before = playing()
            if not tap(row["title"]):
                problems.append(f"{tab['title']} > {row['title']} is not on the screen")
            else:
                print(f"    tapped {row['title']}: {before} -> {playing()}")
            home(tab)
        for menu in [row for row in tab["rows"] if row["menu"]]:
            if not tap(menu["title"]):
                problems.append(f"{tab['title']} > {menu['title']} is not on the screen")
                continue
            songs = [row["title"] for row in menu["rows"]]
            inside = {t for t, _, _ in show(f"{tab['title']} {menu['title']}", songs)}
            if not any(title in inside for title in songs):
                problems.append(f"{tab['title']} > {menu['title']} opened without its rows")
            else:
                title = next(row["title"] for row in menu["rows"] if row["title"] != "Shuffle")
                tap(title)
                print(f"    tapped {title}: {playing()}")
                if title not in playing():
                    problems.append(f"{menu['title']} > {title} did not play")
                on_player = {t for t, _, _ in show(f"playing from {menu['title']}", [title])}
                if title not in on_player:
                    # Not counted as a failure: this car image sorts Rondo as "non media
                    # template" and leaves its player blank, while the session it
                    # follows holds the title, the position and every button.
                    print(f"    note: Now Playing does not name {title}")
                if not shown_player:
                    shown_player = True
                    for node in ET.fromstring(sh("cat", "/data/local/tmp/car.xml")).iter("node"):
                        if node.get("resource-id"):
                            print("      ", node.get("resource-id").split("/")[-1], repr(node.get("text")), repr(node.get("content-desc")), node.get("bounds"))
                    session = sh("dumpsys", "media_session")
                    print(session[session.find(APP) - 200:][:2500])
                    print("the car's media service:", sh("dumpsys", "car_service", "--services", "CarMediaService")[:3500])
                    pid = sh("pidof", "com.android.car.media").strip()
                    print(subprocess.run(f"adb logcat -d --pid={pid.split()[0]} | cut -c1-300 | tail -80", shell=True,
                                         capture_output=True, text=True).stdout if pid else "no car media app")
            # Start from the tab again: back from the player differs between cars.
            home(tab)
    print("\nPROBLEMS" if problems else "\nNo problems")
    print("\n".join(problems))
    sys.exit(1 if problems else 0)


main()
