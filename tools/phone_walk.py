"""Runs Rondo on an emulated phone: measures it beside the baseline, then walks it.

Run by the build's phone mode, with apks/new.apk, apks/baseline.apk and
apks/test.apk built and an emulator running. The two versions take turns on the
same data, so what is compared is the code. Exits with 1 if the walk found
anything wrong; the numbers never fail a run. With "walk" as its argument it
leaves the measuring out and needs no baseline.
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
# A Fold's outer screen as its owner has it set, from a screenshot, and the inner one.
FOLDED, UNFOLDED = ("1248x1972", 421), ("1968x2184", 380)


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
    if "OK (1 test)" not in out:
        problems.append(f"{method} failed")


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


def screen(shape):
    sh(f"wm size {shape[0]}")
    sh(f"wm density {shape[1]}")
    time.sleep(5)


def scale():
    return int(re.findall(r"\d+", sh("wm density"))[-1]) / 160


def middle(box):
    return (box[0] + box[2]) // 2, (box[1] + box[3]) // 2


def bar():
    """The song's row where it is a bar: a play button with the song's name to
    its left. A song still loading has no play button, so it is given a while."""
    reach_y = 36 * scale()
    for _ in range(4):
        name, seen = title(), nodes()
        for word, _, play in sorted((n for n in seen if n[0] in ("Play", "Pause")), key=lambda n: -n[2][3]):
            level = lambda box: abs(middle(box)[1] - middle(play)[1]) < reach_y
            names = [b for w, _, b in seen if w == name and b[2] <= play[0] + 4 and level(b)]
            if names:
                after = [b for w, _, b in seen if w == "Next" and b[0] >= play[2] - 4 and level(b)]
                return {"name": names[0], "play": play, "next": after[0] if after else None, "paused": word == "Play", "seen": seen}
        time.sleep(3)
    return None


def reach(text):
    """Scrolls down to it."""
    for _ in range(9):
        at = find(text)
        w, h = size()
        if at and at[1] < h * .9:
            return at
        swipe(w / 2, h * .7, w / 2, h * .42, 500)
        time.sleep(2)
    return None


def choose(shape):
    """Circle or Bar in Settings, found the way a person finds it."""
    tap("Home", wait=3)
    way = [tap("Settings", wait=4)]
    for place in ("Customization", "Home and navigation"):
        way.append(bool(reach(place)) and tap(place, wait=3))
    way.append(bool(reach(shape)) and tap(shape, wait=2))
    if not check(all(way), f"{shape} can be chosen in Settings {way}"):
        print("   ", " / ".join(words())[:600])
    for _ in range(6):
        if circle() is not None:
            break
        sh("input keyevent 4")
        time.sleep(2)


def walk_bar(shape):
    """The Refrain layout with the song as a bar."""
    print(f"\n=== the bar, {shape}, {size()}")
    sh("cmd media_session dispatch pause")
    launch()
    time.sleep(9)
    settle()
    tap("Home", wait=3)
    dpi, (width, height) = scale(), size()
    at = bar()
    print("   ", " / ".join(words())[:700])
    if not check(at is not None, f"{shape}: the bar has the song's name and a play button"):
        return
    name = title()
    tabs = {w: b for w, _, b in at["seen"] if w in ("Home", "Search", "DJ", "Library")}
    print("    name", at["name"], "play", at["play"], "next", at["next"], "tabs", tabs)
    top, foot = middle(at["play"])[1] - 34 * dpi, middle(at["play"])[1] + 34 * dpi
    check(at["next"] is not None, f"{shape}: and a next button")
    if shape == "folded":
        check(len(tabs) == 4 and all(b[1] >= foot - 2 for b in tabs.values()), f"{shape}: it stands above the four tabs")
        page = width
    else:
        page = min((b[0] for w, _, b in at["seen"] if w == "All"), default=0)
        rail = max(b[2] for b in tabs.values())
        check(rail <= at["name"][0] and at["next"][2] <= page, f"{shape}: it stands in Home's block, between the rail and the page")
        under = [(w, b) for w, _, b in at["seen"] if w and rail <= b[0] and b[2] <= page and b[3] > top + 2 and b[1] < foot - 2 and
                 not (b[1] >= top - 2 and b[3] <= foot + 2)]
        check(not under, f"{shape}: nothing in the block runs under it {under[:3]}")
        # Shelves on the page beside the block may well list the same song.
        print("    the block:", [(w, b) for w, _, b in at["seen"] if w and rail <= b[0] and b[2] <= page][-14:])
    check(sum(w == name and b[2] <= page for w, _, b in at["seen"]) == 1, f"{shape}: Home's block leaves the name to it")
    press = lambda box, wait: (sh("input tap %d %d" % middle(box)), time.sleep(wait))
    press(at["play"], 7)
    check(is_playing(), f"{shape}: its button plays")
    at = bar()
    press(at["play"], 3)
    check(not is_playing(), f"{shape}: and pauses")
    press(at["next"], 6)
    second = title()
    check(second != name, f"{shape}: next is the next song ({name} to {second})")
    at = bar()
    if check(at is not None and at["name"], f"{shape}: which the bar then names"):
        x, y = middle(at["name"])
        swipe(x, y, x + 150 * dpi, y, 600)
        time.sleep(5)
        check(title() == name, f"{shape}: a swipe on it goes back ({title()})")
    sh("cmd media_session dispatch pause")
    time.sleep(2)
    at = bar()
    x, y = middle(at["name"])
    sh(f"input tap {x} {y}")
    time.sleep(4)
    check(circle() is None and "Collapse" in words(), f"{shape}: a tap on the name opens the player")
    sh("input keyevent 4")
    time.sleep(3)
    swipe(x, y, x, y - 260 * dpi, 300)
    time.sleep(4)
    check(circle() is None and "Collapse" in words(), f"{shape}: a pull up does too")
    sh("input keyevent 4")
    time.sleep(3)
    for tab in ("Search", "DJ", "Library", "Home"):
        tap(tab, wait=5)
        now = bar()
        same = now is not None and all(abs(p - q) < 6 for p, q in zip(now["play"], at["play"]))
        check(same, f"{shape}: {tab} has it in the same place ({now and now['play']})")
    if shape == "folded":
        for _ in range(2):
            swipe(width / 2, height * .6, width / 2, height * .25, 400)
            time.sleep(2)
        check(bar() is not None, f"{shape}: and Home still has it further down")
        print("   ", " / ".join(words())[:300])


def walk(shape):
    """The Refrain layout by touch, on the screen as it is."""
    print(f"\n=== walking, {shape}, {size()}")
    sh("cmd media_session dispatch pause")
    launch()
    time.sleep(9)
    settle()
    print("   ", " / ".join(words())[:600])
    dpi = scale()
    at = circle()
    if not check(at is not None, f"{shape}: the dock names Search and DJ either side of the circle"):
        return
    print("    circle at", at)
    # The app opens on the tab it was left on.
    tap("Home", wait=3)
    check("Next" in words(), f"{shape}: Home opens on what plays next")
    check(bar() is None, f"{shape}: the song is a circle, not a bar")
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
    # The end of a swipe comes with the finger's lift, which no app counts as
    # travel, and here the last move before it can be halfway. A phone sends
    # one every few milliseconds; this gets three goes and says how many.
    # RefrainTest has the distance itself.
    for go in range(1, 4):
        swipe(at[0], at[1], to, at[1], int(700 * (at[0] - to) / (90 * dpi)))
        time.sleep(4)
        second = title()
        if second != first:
            break
    check(second != first, f"{shape}: a push to the side changes the song ({first} to {second}, go {go})")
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


def turns(shape):
    """The DJ with no AI key: each way to turn the music, and a new set, from the tap to the songs having changed."""
    print(f"\n=== the DJ without a key, {shape}")
    if not start_playing():
        print("   nothing would play:", playing())
    tap("Home", wait=3)
    names = lambda: [w for w in words() if w.startswith("Play ") and " by " in w]
    # Before anything turns the music: a DJ that is on shows what it is playing instead.
    tap("DJ", wait=4)
    shown = words()
    print("    DJ:", " / ".join(shown)[:500])
    check(not any("API key" in w for w in shown), f"{shape}: the DJ asks for no key")
    if "New set" in shown:
        adb("logcat", "-c")
        tap("New set", wait=3)
        log = next((line.split("DJ: ")[1] for line in adb("logcat", "-d").splitlines() if "DJ: " in line), "")
        now = words()
        print("    New set:", log, "|", " / ".join(now)[:300])
        took = re.search(r"in (\d+) ms", log)
        check(bool(took) and int(took.group(1)) < 1500 and now != shown, f"{shape}: a new set is there at once ({log})")
    tap("Home", wait=3)
    for name, said in (("Slower", "Slower"), ("Faster", "Faster"), ("Something new", "Songs you"), ("More like this", "Staying close")):
        # Folded, the row of them is wider than the screen: it is moved until this one is on it.
        for back in (False, False, True, True):
            row = [b for word, _, b in nodes() if word in ("Slower", "Something new", "More like this", "Faster")]
            if find(name) or not row:
                break
            left, right, y = min(b[0] for b in row), max(b[2] for b in row), (row[0][1] + row[0][3]) // 2
            swipe(left if back else right, y, right if back else left, y, 400)
            time.sleep(1)
        before = names()
        adb("logcat", "-c")
        if not check(tap(name, wait=1), f"{shape}: {name} is on Home"):
            print("   ", " / ".join(words())[:400])
            continue
        seen = words()
        log = next((line.split("DJ: ")[1] for line in adb("logcat", "-d").splitlines() if "DJ: " in line), "")
        after = names()
        print(f"    {name}: {log or 'nothing in the log'}; says {[w for w in seen if w.startswith(said) and w != name] or seen[:12]}; next {after[:3]}")
        took = re.search(r"in (\d+) ms", log)
        # More like this may ask YouTube Music once for a song it has not met.
        check(bool(took) and (int(took.group(1)) < 1500 or name == "More like this"), f"{shape}: {name} answers at once ({log})")
        check(bool(after) and after != before, f"{shape}: {name} changes what plays next")
        time.sleep(6)
    tap("DJ", wait=4)
    print("    DJ, playing:", " / ".join(words())[:500])
    sh("cmd media_session dispatch pause")
    tap("Home", wait=3)


def picture(name):
    """Prints the screen into the log as a small JPEG, since that is all that comes back from here."""
    import base64, io
    from PIL import Image
    raw = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout
    image = Image.open(io.BytesIO(raw)).convert("RGB")
    image.thumbnail((900, 1100))
    out = io.BytesIO()
    image.save(out, "JPEG", quality=62)
    text = base64.b64encode(out.getvalue()).decode()
    for i in range(0, len(text), 3000):
        print(f"IMG {name} {text[i:i + 3000]}")


def pictures():
    for shape, dims in (("folded", FOLDED), ("unfolded", UNFOLDED)):
        screen(dims)
        launch()
        time.sleep(9)
        settle()
        start_playing()
        tap("Home", wait=3)
        picture(f"{shape}-home")
        tap("Slower", wait=1)
        picture(f"{shape}-slower")
        time.sleep(6)
        picture(f"{shape}-after")
        tap("DJ", wait=4)
        picture(f"{shape}-dj")
        if tap("DJ settings", wait=4):
            picture(f"{shape}-settings")
            for _ in range(3):
                if find("Your DJ\u2019s songs"):
                    break
                w, h = size()
                swipe(w / 2, h * .7, w / 2, h * .4, 500)
                time.sleep(2)
            w, h = size()
            swipe(w / 2, h * .7, w / 2, h * .5, 500)
            time.sleep(2)
            picture(f"{shape}-settings-2")
            print("   ", " / ".join(words())[:900])
        sh("input keyevent 4")
        time.sleep(2)


def main():
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    for setting in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        sh(f"settings put global {setting} 1")
    measuring = "walk" not in sys.argv
    for apk in ("baseline" if measuring else "new", "test"):
        print(adb("install", "-r", "-g", "-t", f"apks/{apk}.apk").strip(), apk)
    instrument("seed")
    instrument("leaveSomethingToPlay")
    results = {}
    if measuring:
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
    instrument("measureTempos")
    instrument("fillTheDj")
    print(subprocess.run("adb logcat -d -s CrateWalk:V CrateFiller:V CrateDj:V PaceMeter:V AudioProfiler:V | cut -c32-", shell=True, capture_output=True, text=True).stdout[-9000:])
    adb("logcat", "-c")
    pictures()
    sh("wm size reset")
    sh("wm density reset")
    crashes = [line for line in adb("logcat", "-d").splitlines() if "FATAL EXCEPTION" in line or "ANR in " + APP in line]
    check(not crashes, f"no crashes {crashes[:3]}")


subprocess.run([sys.executable, "-m", "pip", "install", "-q", "--break-system-packages", "pillow"])
import site
sys.path.append(site.getusersitepackages())
main()
walks()
print("\nPROBLEMS\n" + "\n".join(problems) if problems else "\nNo problems")
sys.exit(1 if problems else 0)
