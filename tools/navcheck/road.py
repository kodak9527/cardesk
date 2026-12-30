"""Run python road.py start before departure, python road.py stop after parking."""
import argparse
import datetime
import pathlib
import os
import subprocess
import time

p = argparse.ArgumentParser()
p.add_argument("mode", choices=["start", "stop", "status", "test"])
p.add_argument("--serial", default="10.0.0.2:15555")
args = p.parse_args()
base = pathlib.Path(os.environ["LOCALAPPDATA"]) / "Cardesk/NavCheck"
adb = ["adb", "-s", args.serial]
pkg = "com.cardesk.navcheck"
amap = "com.autonavi.amapautolite"
component = pkg + "/.Probe"
csv = "/data/user/0/" + pkg + "/files/samples.csv"

def run(*cmd, check=True):
    return subprocess.run(adb + list(cmd), capture_output=True, text=True,
                          timeout=25, check=check).stdout.strip()

def shell(cmd):
    return run("shell", cmd)

def active():
    return "ServiceRecord{" in shell("dumpsys activity services " + pkg)

def status():
    print("running", active())
    print(shell("tail -3 " + csv))
    print(shell("cmd appops get " + amap + " FINE_LOCATION"))

if run("get-state", check=False) != "device":
    subprocess.run(["adb","connect",args.serial], timeout=20, check=True)
if shell("getprop ro.serialno") != "f4cf8852":
    raise SystemExit("Unexpected vehicle")
if args.mode == "status":
    status()
    raise SystemExit()
if args.mode == "stop":
    if active():
        run("shell", "am stopservice --user 0 -n " + component, check=False)
        time.sleep(1)
        if active():
            raise SystemExit("Stop not confirmed")
    dest = pathlib.Path((base / "latest.txt").read_text())
    print(run("pull", csv, str(dest / "sources.csv")))
    print(dest)
    status()
    raise SystemExit()
if active():
    raise SystemExit("Existing recording is running")
if not shell("pm path " + pkg):
    print(run("install", "-g", "--user", "0", str(base / "check.apk")))
if args.mode == "start":
    print(shell("am start --user 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p " + amap))
duration = 10 if args.mode == "test" else 900
dest = base / datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
dest.mkdir()
last = base / "latest.txt"
if last.exists():
    old = pathlib.Path(last.read_text()) / "sources.csv"
    if not old.exists() and shell("if [ -f " + csv + " ]; then echo yes; fi"):
        run("pull", csv, str(old))
print(shell("am start-foreground-service --user 0 -n " + component + " --ei seconds " + str(duration)))
time.sleep(2)
if not active():
    raise SystemExit("Recorder did not start")
last.write_text(str(dest))
# Separate PC log. Only GPS registration and permission access, no coordinates.
monitor = """end=$(( $(date +%%s) + %d ))
while [ $(date +%%s) -lt $end ]; do
 dumpsys activity services com.cardesk.navcheck | grep -q 'ServiceRecord{' || break
 date +%%s
 dumpsys location | grep 'UpdateRecord.gps .*com.autonavi.amapautolite' | sed -n '1,2p'
 cmd appops get com.autonavi.amapautolite FINE_LOCATION
 sleep 3
done""" % duration
with (dest / "amap.txt").open("wb") as output:
    subprocess.Popen(adb + ["shell", monitor], stdin=subprocess.DEVNULL,
                     stdout=output, stderr=subprocess.STDOUT,
                     creationflags=subprocess.CREATE_NO_WINDOW)
print(dest)
status()

