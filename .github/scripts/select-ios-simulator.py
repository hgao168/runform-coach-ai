import json
import re
import sys


def select_iphone(devices):
    candidates = []
    for runtime, simulators in devices.items():
        match = re.fullmatch(r"com\.apple\.CoreSimulator\.SimRuntime\.iOS-([0-9-]+)", runtime)
        if not match:
            continue
        version = tuple(int(part) for part in match[1].split("-"))
        for simulator in simulators:
            if simulator.get("isAvailable") and simulator["name"].startswith("iPhone "):
                candidates.append((version, simulator["state"] == "Booted", simulator["name"], simulator["udid"]))
    return max(candidates)[-1] if candidates else None


if __name__ == "__main__":
    udid = select_iphone(json.load(sys.stdin)["devices"])
    if not udid:
        sys.exit("No available iPhone simulator found for the selected Xcode.")
    print(udid)
