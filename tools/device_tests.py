import argparse
import os
from pathlib import Path
import re
import subprocess
import uuid

from verify_release import versions

ROOT = Path(__file__).resolve().parents[1]
APK = ROOT / "app/build/outputs/apk"
PROFILES = {
    "smoke": ["SmokeTest", "DynamicWorkflowRunnerTest", "TaskComposerTest", "WorkspaceFeaturesTest",
              "AndroidLifecycleTest#foregroundProjectionCanBeRequestedAgainAfterDenial",
              "AndroidLifecycleTest#incomingImagesSurviveActivityRecreationInOrder", "agent.JsReplRuntimeTest"],
    "ui": ["AppearanceTest", "ChatPresentationTest", "ControlCheckTest", "MobileWorkbenchUiTest",
           "MotionControlsTest", "TaskStorageTest", "WorkbenchRenderingTest", "collaboration.BoardPanelTest"],
    "arm64": ["AlpineRuntimeTest#updatingBootAssetsPreservesExistingDiskAndRejectsDamagedDisk",
              "AlpineRuntimeTest#embeddedAlpineStartsOfflineAndSharesTheProjectWithShellAndTerminal",
              "AlpineRuntimeTest#offlineCheckCompletes"],
    "network": ["AlpineRuntimeTest#runningGuestRefreshesDnsAfterWifiHandoff",
                "AlpineRuntimeTest#installedPackageRemainsAvailableAfterRestartingAlpineOffline"],
    "consent": ["AndroidLifecycleTest#systemConsentCanStartStopAndStartCaptureAgain", "ScreenRotationTest"],
    "upgrade": ["UpgradeInstallTest"],
    "ssh": ["collaboration.SshAgentTest"],
}
FLAGS = {
    "network": {"alpineNetworkHandoff": "true", "alpinePackageInstall": "true"},
    "consent": {"androidProjectionConsent": "true", "androidRotationCapture": "true"},
}


def test_inventory():
    inventory = {}
    for path in (ROOT / "app/src/androidTest/java/com/andmx").rglob("*.kt"):
        name = ".".join(path.relative_to(ROOT / "app/src/androidTest/java/com/andmx").with_suffix("").parts)
        source = path.read_text()
        if "@Test" not in source:
            continue
        methods = re.findall(r"@Test\s+(?:@\w+\([^\n]+\)\s+)*fun (\w+)\(", source)
        if not methods or len(methods) != source.count("@Test"):
            raise ValueError(f"Cannot inventory {path}")
        inventory[name] = methods
    remaining = {f"{name}#{method}" for name, methods in inventory.items() for method in methods}
    counts = {}
    for profile, selectors in PROFILES.items():
        counts[profile] = 0
        for selector in selectors:
            cases = [selector] if "#" in selector else [f"{selector}#{m}" for m in inventory[selector]]
            for case in cases:
                if case not in remaining:
                    raise ValueError(f"Duplicate or missing test: {case}")
                remaining.remove(case)
            counts[profile] += len(cases)
    if remaining:
        raise ValueError(f"Unassigned tests: {sorted(remaining)}")
    return counts


def check_result(output, count):
    codes = re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)", output, re.M)
    if (codes.count("0") != count or codes.count("1") != count or set(codes) != {"0", "1"}
            or not output.strip().endswith("INSTRUMENTATION_CODE: -1")
            or not re.search(rf"^OK \({count} tests?\)", output, re.M)):
        raise RuntimeError(f"Expected {count} completed tests with zero failures and zero skips")


def run_instrumentation(adb, names, count, flags, diagnostics):
    try:
        result = adb("shell", "am", "instrument", "-w", "-r", *flags, "-e", "class", names,
                     "com.andmx.test/androidx.test.runner.AndroidJUnitRunner", timeout=900)
        print(result, flush=True)
        check_result(result, count)
    except (RuntimeError, subprocess.SubprocessError) as failure:
        if diagnostics:
            partial = getattr(failure, "output", None)
            if partial:
                print(partial.decode(errors="replace") if isinstance(partial, bytes) else partial, flush=True)
            for command in [
                ("logcat", "-d", "-b", "crash", "-t", "200"),
                ("logcat", "-d", "-b", "main", "-b", "system", "-t", "3000", "AndroidRuntime:E",
                 "ActivityManager:I", "chromium:W", "AndMXWorkflow:E", "libc:F", "lmkd:I", "TestRunner:I", "*:S"),
                ("shell", "dumpsys", "activity", "exit-info", "com.andmx"),
                ("shell", "dumpsys", "webviewupdate"),
            ]:
                print("Device diagnostics", *command, flush=True)
                try:
                    print(adb(*command, timeout=15), flush=True)
                except (OSError, subprocess.SubprocessError) as error:
                    print("Diagnostic unavailable", error, flush=True)
        raise


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("serial")
    parser.add_argument("profiles", nargs="+", choices=PROFILES)
    parser.add_argument("--physical", action="store_true")
    parser.add_argument("--diagnostics", action="store_true")
    parser.add_argument("--page-size", type=int, choices=(4096, 16384))
    args = parser.parse_args()
    diagnostics = args.diagnostics or (os.getenv("GITHUB_ACTIONS") == "true" and args.serial.startswith("emulator-"))
    counts = test_inventory()

    def adb(*command, timeout=120):
        return subprocess.check_output(["adb", "-s", args.serial, *command], text=True, errors="replace", timeout=timeout).strip()

    def install(app, tests, replace):
        for path in (app, tests):
            result = adb("install", *(["-r"] if replace else []), "-t", str(path))
            if "Success" not in result:
                raise RuntimeError(result)

    def run(selectors, count, **extras):
        names = ",".join("com.andmx." + name for name in selectors)
        flags = [part for key, value in extras.items() for part in ("-e", key, value)]
        run_instrumentation(adb, names, count, flags, diagnostics)

    abi = adb("shell", "getprop", "ro.product.cpu.abi")
    page = int(adb("shell", "getconf", "PAGE_SIZE"))
    print(f"Device ABI {abi}, page size {page}, API {adb('shell', 'getprop', 'ro.build.version.sdk')}", flush=True)
    if args.physical and (args.serial.startswith("emulator-") or adb("shell", "getprop", "ro.kernel.qemu") == "1"):
        raise RuntimeError("Physical device required")
    if args.page_size and page != args.page_size:
        raise RuntimeError("Unexpected device page size")
    if ({"arm64", "network"} & set(args.profiles) or args.physical) and abi != "arm64-v8a":
        raise RuntimeError("ARM64 device required")
    packages = adb("shell", "pm", "list", "packages", "com.andmx").splitlines()
    if {"package:com.andmx", "package:com.andmx.test"} & set(packages):
        raise RuntimeError("Use an empty dedicated test device. Existing installation left untouched.")
    upgrade = "upgrade" in args.profiles
    if upgrade:
        old, new = versions()[-2:]
        base = ROOT / "build/upgrade-base" / abi
        if (base / "version").read_text().strip() != old[0]:
            raise RuntimeError("Rebuild upgrade base")
        token = uuid.uuid4().hex
        install(base / "app-debug.apk", base / "app-debug-androidTest.apk", False)
        run(["UpgradeSeedTest"], 1, upgradeToken=token, expectedName=old[0], expectedCode=old[1])
    install(APK / "debug/app-debug.apk", APK / "androidTest/debug/app-debug-androidTest.apk", upgrade)
    if upgrade:
        run(PROFILES["upgrade"], counts["upgrade"], upgradeToken=token, expectedName=new[0], expectedCode=new[1])
        print(f"Upgrade {old[0]} → {new[0]} preserved preferences and conversation", flush=True)
    for profile in args.profiles:
        if profile == "upgrade":
            continue
        print(f"Running {profile} ({counts[profile]} tests)", flush=True)
        if profile == "ssh":
            import sys
            subprocess.run([sys.executable, str(ROOT / "tools/test_ssh_agent.py"), args.serial], check=True)
        elif profile == "arm64":
            for selector in PROFILES[profile]:
                run([selector], 1)
        else:
            run(PROFILES[profile], counts[profile], **FLAGS.get(profile, {}))
        print(f"Passed {profile} ({counts[profile]} tests)", flush=True)


if __name__ == "__main__":
    main()
