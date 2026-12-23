"""Runs Rondo on an emulated phone: measures it beside the baseline, then walks it.

Run by the build's phone mode, with apks/new.apk, apks/baseline.apk and
apks/test.apk built and an emulator running. The two versions take turns on the
same data, so what is compared is the code. Exits with 1 if the walk found
anything wrong; the numbers never fail a run.
"""
import re
import statistics
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APP = "com.garrietta.rondo.debug"
MAIN = f"{APP}/com.ivor.ivormusic.MainActivityDefault"
TEST = "com.ivor.ivormusic.service.CarWalkTest"
problems = []


def adb(*args, timeout=180):
    try:
        return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout, errors="replace").stdout
    except subprocess.TimeoutExpired:
        return ""


def sh(command, timeout=180):
    return adb("shell", command, timeout=timeout)


def nodes():
    """Every node on the screen as (words, resource id, (left, top, right, bottom))."""
    for _ in range(4):
        sh("uiautomator dump /data/local/tmp/ui.xml", timeout=40)
        raw = sh("cat /data/local/tmp/ui.xml")
        if raw.startswith("<?xml"):
            return [
                (n.get("text") or n.get("content-desc") or "", n.get("resource-id", ""),
                 tuple(map(int, re.findall(r"\d+", n.get("bounds", "[0,0][0,0]")))))
                for n in ET.fromstring(raw).iter("node")
            ]
        time.sleep(1)
    return []


def words():
    return list(dict.fromkeys(w.replace("\n", " ") for w, _, _ in nodes() if w))


def find(text, exact=True):
    for w, _, b in nodes():
        if (w == text if exact else text in w) and b[2] > b[0]:
            return (b[0] + b[2]) // 2, (b[1] + b[3]) // 2
    return None


def tap(text, exact=True, wait=2.0):
    at = find(text, exact)
    if at:
        sh(f"input tap {at[0]} {at[1]}")
        time.sleep(wait)
    return at is not None


def playing():
    dump = sh("dumpsys media_session")
    at = dump.find(f"package={APP}")
    block = dump[at:at + 2500] if at >= 0 else ""
    state = re.search(r"state=PlaybackState \{state=(\w+)", block)
    title = re.search(r"description=([^\n]*)", block)
    return (state.group(1) if state else "none"), (title.group(1) if title else "")


def is_playing():
    return playing()[0].startswith(("3", "PLAYING"))


def launch(cold=True):
    out = sh(f"am start -W {'-S ' if cold else ''}-a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {MAIN}")
    found = re.search(r"TotalTime: (\d+)", out)
    return int(found.group(1)) if found else None


def size():
    return list(map(int, re.findall(r"\d+", sh("wm size"))))[-2:]


def swipe(x1, y1, x2, y2, ms=220):
    sh(f"input swipe {int(x1)} {int(y1)} {int(x2)} {int(y2)} {ms}")


def drag(x1, y1, x2, y2, steps=6):
    """A finger that is on the glass the whole way. `input swipe` sends a move
    only once the last has been drawn, and this machine draws about fifteen
    frames a second, so a quick one lifts before the app has seen it travel."""
    at = lambda i: (int(x1 + (x2 - x1) * i / steps), int(y1 + (y2 - y1) * i / steps))
    moves = "; ".join("input motionevent MOVE %d %d" % at(i) for i in range(1, steps + 1))
    sh("input motionevent DOWN %d %d; %s; input motionevent UP %d %d" % (*at(0), moves, *at(steps)))


def cpu_ticks():
    pid = sh(f"pidof {APP}").split()
    if not pid:
        return 0
    fields = sh(f"cat /proc/{pid[0]}/stat").rsplit(")", 1)[-1].split()
    return int(fields[11]) + int(fields[12]) if len(fields) > 12 else 0


def frames(seconds):
    """Frames drawn and processor time used while nobody touches the phone."""
    sh(f"dumpsys gfxinfo {APP} reset")
    before, began = cpu_ticks(), time.time()
    time.sleep(seconds)
    used, took = cpu_ticks() - before, time.time() - began
    found = re.search(r"Total frames rendered: (\d+)", sh(f"dumpsys gfxinfo {APP}"))
    # A tick is a hundredth of a second: this is percent of one core.
    return (int(found.group(1)) / took if found else 0), used / took


def scroll():
    """Processor time for the same twelve swipes. The emulator draws without a
    graphics chip, so how long its frames take says nothing about a phone."""
    w, h = size()
    before = cpu_ticks()
    for _ in range(6):
        swipe(w / 2, h * .72, w / 2, h * .3, 180)
        time.sleep(.5)
    for _ in range(6):
        swipe(w / 2, h * .35, w / 2, h * .75, 180)
        time.sleep(.5)
    return (cpu_ticks() - before) * 10


def settle():
    """Closes whatever opened over the app by itself, and says so."""
    for _ in range(3):
        seen = words()
        over = next((w for w in ("Later", "Not now", "Got it", "Continue") if w in seen), None)
        if over is None and "What's new" not in seen:
            return
        print("    closing:", " / ".join(seen)[:80])
        if not (over and tap(over)):
            sh("input keyevent 4")
            time.sleep(2)


def start_playing():
    # Each version has its own play button; the media key is the same in both.
    for _ in range(3):
        if is_playing():
            return True
        sh("cmd media_session dispatch play")
        time.sleep(5)
    return is_playing()


def measure(name, results):
    print(adb("install", "-r", "-g", "-t", f"apks/{name}.apk").strip(), name)
    sh(f"cmd package compile -m speed -f {APP}")
    # The first starts after an install are slower whichever version it is.
    for _ in range(3):
        launch()
        time.sleep(6)
        settle()
    out = results.setdefault(name, {})
    keep = lambda key, value: out.setdefault(key, []).append(value)
    for _ in range(8):
        sh(f"am force-stop {APP}")
        time.sleep(2)
        ms = launch()
        if ms:
            keep("cold start ms", ms)
        time.sleep(2)
    time.sleep(8)
    print("   on screen:", " / ".join(words())[:400])
    keep("Home, twelve swipes: cpu ms", scroll())
    time.sleep(3)
    fps, cpu = frames(10)
    keep("Home still, silent: frames/s", fps)
    keep("Home still, silent: cpu %", cpu)
    if start_playing():
        print("   playing:", playing())
        fps, cpu = frames(12)
        keep("Home, playing: frames/s", fps)
        keep("Home, playing: cpu %", cpu)
        tap("Library")
        time.sleep(3)
        fps, cpu = frames(12)
        keep("Library, playing: frames/s", fps)
        keep("Library, playing: cpu %", cpu)
        sh("input keyevent KEYCODE_HOME")
        time.sleep(3)
        _, cpu = frames(12)
        keep("In the background, playing: cpu %", cpu)
    else:
        print("   nothing would play:", playing())
    found = re.search(r"TOTAL PSS:\s+(\d+)", sh(f"dumpsys meminfo {APP}"))
    if found:
        keep("memory MB", int(found.group(1)) / 1024)
    sh(f"am force-stop {APP}")


def instrument(method):
    out = sh(f"am instrument -w -e class {TEST}#{method} {APP}.test/androidx.test.runner.AndroidJUnitRunner")
    print(f"--- {method}:", "ok" if "OK (1 test)" in out else out.strip()[-1500:])


def check(ok, what):
    print(("ok      " if ok else "PROBLEM ") + what)
    if not ok:
        problems.append(what)
    return ok


def circle():
    """The middle of the dock: between the two inner places, on whichever side they stand."""
    seen = {w: b for w, _, b in nodes() if w in ("Search", "DJ")}
    if len(seen) < 2:
        return None
    a, b = seen["Search"], seen["DJ"]
    w, h = size()
    if abs(a[1] - b[1]) < abs(a[0] - b[0]):
        return (a[2] + b[0]) // 2, (a[1] + a[3]) // 2 - int(h * .012)
    return (a[0] + a[2]) // 2, (a[3] + b[1]) // 2


def hold(at, dx, dy):
    x, y = at
    sh(f"input motionevent DOWN {x} {y}; sleep 0.7; input motionevent MOVE {x + dx // 2} {y + dy // 2}; "
       f"input motionevent MOVE {x + dx} {y + dy}; sleep 0.4; uiautomator dump /data/local/tmp/held.xml; input motionevent UP {x + dx} {y + dy}")
    time.sleep(3)


def title():
    return playing()[1].split(",")[0]


def walk(shape):
    """The Refrain layout by touch, on the screen as it is."""
    print(f"\n=== walking, {shape}, {size()}")
    sh("cmd media_session dispatch pause")
    launch()
    time.sleep(9)
    settle()
    print("   ", " / ".join(words())[:600])
    dpi = int(re.findall(r"\d+", sh("wm density"))[-1]) / 160
    at = circle()
    if not check(at is not None, f"{shape}: the dock names Search and DJ either side of the circle"):
        return
    print("    circle at", at)
    # The app opens on the tab it was left on.
    tap("Home", wait=3)
    check("Next" in words(), f"{shape}: Home opens on what plays next")
    before = is_playing()
    sh(f"input tap {at[0]} {at[1]}")
    time.sleep(7)
    check(not before and is_playing(), f"{shape}: a tap on the circle plays")
    sh(f"input tap {at[0]} {at[1]}")
    time.sleep(3)
    check(not is_playing(), f"{shape}: another pauses")
    first = title()
    # One slow swipe: separate events come far enough apart here to read as a hold.
    # Unfolded the edge of the screen cuts it short, so it takes less time as well,
    # or the first third of a second would hardly move and read as a hold too.
    to = max(6, at[0] - 90 * dpi)
    swipe(at[0], at[1], to, at[1], int(700 * (at[0] - to) / (90 * dpi)))
    time.sleep(4)
    second = title()
    check(second != first, f"{shape}: a push to the side changes the song ({first} to {second})")
    print("   ", playing())
    swipe(at[0], at[1], at[0] + 90 * dpi, at[1], 700)
    time.sleep(4)
    check(second != first and title() == first, f"{shape}: and back ({title()})")
    swipe(at[0], at[1], at[0], at[1] - 260 * dpi, 200)
    time.sleep(3)
    check(circle() is None, f"{shape}: a pull up opens the player")
    print("   ", " / ".join(words())[:300])
    sh("input keyevent 4")
    time.sleep(3)
    check(circle() is not None, f"{shape}: Back closes it again")
    standing = shape == "unfolded"
    state = is_playing()
    hold(at, int(130 * dpi) if standing else 0, 0 if standing else int(-130 * dpi))
    now = words()
    check(circle() is None, f"{shape}: hold and slide to what\u2019s next opens the queue")
    print("   ", " / ".join(now)[:300])
    check(is_playing() == state, f"{shape}: holding does not pause or play")
    sh("input keyevent 4")
    time.sleep(2)
    if circle() is None:
        sh("input keyevent 4")
        time.sleep(2)
    hold(at, 0, 12)
    check(circle() is not None, f"{shape}: letting go without choosing does nothing")
    tab = {"Search": "Search", "DJ": "DJ", "Library": "Library"}
    for name in tab:
        ok = tap(name, wait=5)
        print(f"    {name}:", " / ".join(words())[:260])
        check(ok and circle() is not None, f"{shape}: {name} opens with the dock still there")
    sh("cmd media_session dispatch pause")
    tap("Home", wait=3)
    names = [w for w in words() if w.startswith("Play ") and " by " in w]
    if check(bool(names), f"{shape}: the deck is on Home ({names[:3]})"):
        # The front card is the leftmost; the ones behind it are listed first.
        cards = sorted((b, w) for w, _, b in nodes() if w in names)
        (left, top, right, bottom), front = cards[0]
        y = (top + bottom) // 2
        # Once on the front card, and once with the thumb on the card at the back.
        # Kept off the screen's edges, where a sideways drag is Android's Back.
        most = size()[0] - int(40 * dpi)
        print("    the deck:", cards, "of", size())
        for where, x in (("on it", (left + right) // 2), ("on the one at the back", min(cards[-1][0][2] - 12, most))):
            drag(x, y, x - 120 * dpi, y)
            time.sleep(1)
            # One look for both: Undo is only there for a few seconds.
            seen = nodes()
            shown = [w for w, _, _ in seen if w]
            if not check("Next" not in shown and "Undo" in shown and front not in shown, f"{shape}: a flick {where} takes {front} out"):
                print("   ", " / ".join(shown)[:500])
                continue
            box = next(b for w, _, b in seen if w == "Undo")
            sh(f"input tap {(box[0] + box[2]) // 2} {(box[1] + box[3]) // 2}")
            time.sleep(3)
            back = sorted((b, w) for w, _, b in nodes() if w.startswith("Play ") and " by " in w)
            check(bool(back) and back[0][1] == front, f"{shape}: Undo puts it back in front")
    front_app = sh("dumpsys activity activities | grep ResumedActivity").strip()
    if not check(APP in front_app, f"{shape}: still running"):
        print("   ", front_app[:400])
        print(sh("logcat -d -t 200 | grep -E 'ActivityTaskManager|ActivityManager|lowmemory|Rondo'")[-1500:])


def main():
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    for setting in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        sh(f"settings put global {setting} 1")
    for apk in ("baseline", "test"):
        print(adb("install", "-r", "-g", "-t", f"apks/{apk}.apk").strip(), apk)
    instrument("seed")
    instrument("leaveSomethingToPlay")
    results = {}
    if "walk" not in sys.argv:
        for name in ("baseline", "new", "new", "baseline"):
            measure(name, results)
        print("\n%-40s %10s %10s" % ("median", "baseline", "new"))
        for key in results["new"]:
            old, new = (statistics.median(results[n].get(key, [0])) for n in ("baseline", "new"))
            print("%-40s %10.1f %10.1f" % (key, old, new))
        print("cold starts:", {n: results[n].get("cold start ms") for n in results})


def walks():
    print(adb("install", "-r", "-g", "-t", "apks/new.apk").strip(), "new")
    instrument("leaveSomethingToPlay")
    adb("logcat", "-c")
    walk("folded")
    sh("wm size 1968x2184")
    sh("wm density 380")
    time.sleep(5)
    walk("unfolded")
    sh("wm size reset")
    sh("wm density reset")
    crashes = [line for line in adb("logcat", "-d").splitlines() if "FATAL EXCEPTION" in line or "ANR in " + APP in line]
    check(not crashes, f"no crashes {crashes[:3]}")


main()
instrument("leaveSomethingToPlay")
sh("wm size 1968x2184"); sh("wm density 380"); time.sleep(5)
launch(); time.sleep(9); settle(); tap("Home", wait=3)
dpi = 380 / 160
at = circle()
print("===", at)
sh(f"input tap {at[0]} {at[1]}"); time.sleep(6)
sh("cmd media_session dispatch pause"); time.sleep(2)
seen = lambda: print(sh("logcat -d | grep -E 'PROBE|ackGesture|ilfer' | cut -c1-260"))
for name, by, ms in (("left", -48, 370), ("right", 90, 700), ("left", -48, 250), ("right", 60, 250), ("left", -48, 150), ("left", -48, 600)):
    sh("cmd media_session dispatch pause"); time.sleep(1)
    was = title(); adb("logcat", "-c")
    swipe(at[0], at[1], max(2, at[0] + by * dpi), at[1], ms)
    time.sleep(4)
    print(f"{name} {by}dp in {ms}: {was} -> {title()}")
    seen()
sh("cmd media_session dispatch previous"); time.sleep(3)
print("==== the walk itself")
adb("logcat", "-c")
walk("unfolded")
seen()
