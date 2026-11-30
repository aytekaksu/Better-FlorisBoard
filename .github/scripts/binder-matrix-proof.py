"""One-off API 26 synthetic Binder proof. Safe to import without running."""

import hashlib
import json
import os
import platform
import re
import shutil
import signal
import socket
import stat
import subprocess as sp
import sys
import tempfile
import threading
import time
import zipfile
from pathlib import Path


REPO = "aytekaksu/Better-FlorisBoard"
REF = "refs/heads/codex/proof-binder-api26-1130"
COMMIT = "9f1f044d6c946eb9f9c7d64f42bbce15030ed91f"
TREE = "4591d1faebfedc42e8dfe9b3debe2193aa54a61f"
APP = "dev.patrickgold.florisboard.debug"
TEST = APP + ".test"
FIXTURE = "org.florisboard.autocorrect.fixture"
CLASS = "dev.patrickgold.florisboard.ime.nlp.plugin.AutocorrectHostBinderAndroidTest"
RUNNER = TEST + "/androidx.test.runner.AndroidJUnitRunner"
SDK_IMAGES = ((26, "default"),)
ADB_PORT = 5041
CONSOLE_PORT = 5554
SERIAL = f"emulator-{CONSOLE_PORT}"
METHODS = (
    "callerCancellationRetiresRequestBeforeLateMalformedReply",
    "consumedHintsRetireRequestBeforeLateMalformedReply",
    "disconnectedPickerLeaseDoesNotKeepUiBindingDemandAlive",
    "documentPreparationKeepsTheProviderBoundUntilItsReply",
    "failedDocumentPreparationReleasesTheLastUiBinding",
    "learningPolicyChangeStartsANewSessionBeforeNextSuggestion",
    "learningPolicyFlipOrdersFinishBeforeNextStartEvenWhileAckIsHeld",
    "malformedCorrelatedUiReplyKeepsSnapshotAndRevokesOnlyItsActionGrant",
    "malformedSuggestionWithCurrentIdFailsPromptlyAndUpdatesHealth",
    "malformedSuggestionWithStaleIdCannotFailNewerRequest",
    "malformedSuggestionWithoutIdFailsCurrentBindingAndAllowsNextRequest",
    "missingUiReplyIdFailsPendingOperationsWithoutDroppingPickerLease",
    "normalDoubleFinishRetainsClosureContentButPrivateFinishDoesNot",
    "providerProcessDeathReconnectsWithANewEpochBeforeSuggestingAgain",
    "providerReselectionRevokesPickerLeaseWithoutGhostUiBinding",
    "providerSwitchCannotRouteUiToTheOldPhysicalConnection",
    "providerSwitchWithHeldFinishRejectsOldEpochReply",
    "retiredProviderEndpointKeepsTerminalRepliesAndClosesDocuments",
    "sessionStartsBeforeSuggestAndHeldFinishKeepsItsBinding",
    "uiOnlyDemandBindsAndReleasesWithoutStartingATypingSession",
)
APKS = (
    ("fixture", FIXTURE, "autocorrect-provider-fixture/build/outputs/apk/debug/autocorrect-provider-fixture-debug.apk"),
    ("app", APP, "app/build/outputs/apk/debug/app-debug.apk"),
    ("test", TEST, "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"),
)
TEST_SOURCE = "app/src/androidTest/kotlin/" + CLASS.replace(".", "/") + ".kt"
PROVIDER_SOURCE = "autocorrect-provider-fixture/src/main/kotlin/org/florisboard/autocorrect/fixture/SyntheticAutocorrectProviderService.kt"
OUTCOMES = {0: "pass", -1: "error", -2: "fail", -3: "skipped", -4: "assumption"}
BOOT_LOG_LIMIT = 128 * 1024
BOOT_SIGNALS = {
    "AVD_CONFIG": rb"unknown avd name|invalid avd|broken avd system path|(?:failed|unable|cannot|could not) to (?:open|parse|load|read)[^\r\n]*(?:config\.ini|hardware-qemu\.ini|avd configuration)",
    "DISK_SPACE": rb"not enough (?:disk )?space|no space left on device|insufficient disk space|\bENOSPC\b",
    "CPU_KVM": rb"CPU acceleration is not supported|KVM is required|(?:failed|unable|cannot|could not|permission denied)[^\r\n]*(?:/dev/kvm|KVM acceleration)|(?:/dev/kvm|KVM acceleration)[^\r\n]*(?:permission denied|not available|not supported)",
    "GPU_RENDERER": rb"(?:failed|unable|cannot|could not)[^\r\n]*(?:initialize (?:the )?(?:GL|EGL|Vulkan|GPU|OpenGL|SwiftShader)|create (?:a )?(?:GL|EGL|OpenGL|Vulkan) context|load [^\r\n]*renderer)|(?:GLES|GPU|renderer) initialization failed",
    "SNAPSHOT": rb"snapshot[^\r\n]*(?:operation timeout|timed out|failed to load|invalid snapshot)|(?:failed|unable|could not) to (?:load|open|restore) [^\r\n]*snapshot",
    "QT_DISPLAY": rb"could not (?:load|find) the Qt platform plugin|no Qt platform plugin could be initialized|(?:could not|cannot|failed to) connect to (?:the )?display|QXcbConnection[^\r\n]*could not connect",
    "DYNAMIC_LIBRARY": rb"error while loading shared libraries|cannot open shared object file|\bGLIBC_[0-9.]+[^\r\n]*not found",
    "MISSING_IMAGE_ASSET": rb"(?:missing|could not find|cannot find|no such file|not found)[^\r\n]*(?:system image|system\.img|vendor\.img|userdata\.img|ramdisk|kernel)|(?:system image|system\.img|vendor\.img|userdata\.img|ramdisk|kernel)[^\r\n]*(?:no such file|not found|is missing)|cannot open (?:the )?required ramdisk",
    "EMULATOR_ARGUMENT": rb"(?:unrecognized|unknown|invalid) (?:option|argument|flag)",
    "PORT": rb"address already in use|port [0-9]+ is already in use|(?:failed|unable|cannot|could not) to (?:bind|listen on) [^\r\n]*(?:port|socket)",
}


class ProofFailure(Exception):
    """Only fixed, content-free categories may become receipt data."""


def require(condition, reason):
    if not condition:
        raise ProofFailure(reason)


def parse_instrumentation(raw):
    """Pair exact start/end records; retain neither raw status fields nor result text."""
    bundle, outcomes = {}, {}
    running = None
    result = terminal = False
    ok_counts = []
    for line in raw.splitlines():
        field = re.fullmatch(r"INSTRUMENTATION_STATUS: ([A-Za-z0-9_]+)=(.*)", line)
        code = re.fullmatch(r"INSTRUMENTATION_STATUS_CODE: (-?[0-9]+)", line)
        if field:
            key, value = field.groups()
            require(not result and key not in bundle, "TEST_STATUS_FIELD")
            bundle[key] = value
        elif code:
            method = bundle.get("test")
            require(not result and bundle.get("class") == CLASS and method in METHODS, "TEST_IDENTITY")
            require(bundle.get("id") == "AndroidJUnitRunner" and bundle.get("numtests") == str(len(METHODS))
                    and bundle.get("current") == str(len(outcomes) + 1), "TEST_STATUS_COUNT")
            status = int(code[1])
            if status == 1:
                require(running is None and method not in outcomes, "TEST_DUPLICATE_START")
                running = method
            else:
                require(running == method and status in OUTCOMES, "TEST_MISSING_START_OR_END")
                outcomes[method] = OUTCOMES[status]
                running = None
            bundle.clear()
        else:
            if line.startswith("INSTRUMENTATION_RESULT: stream="):
                require(not result and not bundle and running is None and set(outcomes) == set(METHODS), "TEST_RESULT_ORDER")
                result = True
                line = line.removeprefix("INSTRUMENTATION_RESULT: stream=")
            elif line.startswith("INSTRUMENTATION_CODE:"):
                require(result and not terminal and line == "INSTRUMENTATION_CODE: -1", "TEST_TERMINAL")
                terminal = True
            else:
                require(not line.startswith("INSTRUMENTATION_"), "TEST_UNKNOWN_RECORD")
            if result and not terminal and (match := re.fullmatch(r"OK \(([0-9]+) tests?\)\s*", line)):
                ok_counts.append(int(match[1]))
    require(terminal and set(outcomes) == set(METHODS), "TEST_INCOMPLETE")
    counts = {category: list(outcomes.values()).count(category) for category in OUTCOMES.values()}
    if counts["pass"] == len(METHODS):
        require(ok_counts == [len(METHODS)], "TEST_SUCCESS_SUMMARY")
    return {"counts": counts, "methods": dict(sorted(outcomes.items()))}


def sha(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def run(argv, reason, *, cwd=None, env=None, seconds=15, capture=False, input_bytes=None):
    try:
        result = sp.run(argv, cwd=cwd, env=env, timeout=seconds, input=input_bytes,
                        stdin=sp.DEVNULL if input_bytes is None else None,
                        stdout=sp.PIPE if capture else sp.DEVNULL, stderr=sp.DEVNULL, check=False)
    except (OSError, sp.TimeoutExpired):
        raise ProofFailure(reason) from None
    require(result.returncode == 0, reason)
    if capture:
        require(len(result.stdout) <= 4 * 1024 * 1024, reason)
        return result.stdout.decode("utf-8", errors="replace").strip()


def clean_env():
    env = {k: v for k, v in os.environ.items() if not k.startswith("INPUT_")}
    for key in ("GITHUB_TOKEN", "GH_TOKEN", "ACTIONS_RUNTIME_TOKEN", "GITHUB_ENV", "GITHUB_PATH", "GITHUB_OUTPUT",
                "GITHUB_STEP_SUMMARY", "ANDROID_SERIAL", "ADB_SERVER_SOCKET", "ADB_EMU"):
        env.pop(key, None)
    return env | {"LC_ALL": "C.UTF-8", "LANG": "C.UTF-8"}


def verify_source(source, env):
    def git(*args):
        return run(["git", *args], "SOURCE_GIT", cwd=source, env=env, capture=True)

    require(git("rev-parse", "HEAD") == COMMIT and git("rev-parse", "HEAD^{tree}") == TREE, "SOURCE_IDENTITY")
    require(not git("status", "--porcelain=v1", "--untracked-files=all"), "SOURCE_DIRTY")
    roster = re.findall(r"(?m)^    @Test[ \t]*\n    fun ([A-Za-z_][A-Za-z_0-9]*)\(",
                        (source / TEST_SOURCE).read_text(encoding="utf-8"))
    require(tuple(sorted(roster)) == METHODS, "SOURCE_ROSTER")
    short = git("rev-parse", "--short", "HEAD")
    require(re.fullmatch(r"[0-9a-f]{7,40}", short) and COMMIT.startswith(short), "SOURCE_STAMP")
    return {"commit": COMMIT, "tree": TREE, "stamp": short, "test_sha256": sha(source / TEST_SOURCE),
            "provider_sha256": sha(source / PROVIDER_SOURCE), "roster_sha256": hashlib.sha256(
                ("\n".join(f"{CLASS}#{method}" for method in METHODS) + "\n").encode()).hexdigest()}


def verify_apks(source, sdk, stamp, env):
    tools = sdk / "build-tools/36.0.0"
    rows, signers = {}, set()
    for role, package, relative in APKS:
        apk = source / relative
        require(apk.is_file() and not apk.is_symlink(), "APK_PATH")
        badging = run([tools / "aapt", "dump", "badging", apk], "APK_BADGING", env=env, capture=True)
        header = re.search(r"^package: name='([^']+)' versionCode='[^']*' versionName='([^']*)'", badging, re.M)
        require(header and header[1] == package, "APK_PACKAGE")
        if role == "app":
            require(header[2].endswith("-debug+" + stamp) and "application-debuggable" in badging.splitlines(), "APK_APP_STAMP")
            with zipfile.ZipFile(apk) as archive:
                dex_names = [name for name in archive.namelist() if re.fullmatch(r"classes\d*\.dex", name)]
                require(any(COMMIT.encode() in archive.read(name) for name in dex_names), "APK_FULL_STAMP")
        signing = run([tools / "apksigner", "verify", "--print-certs", apk], "APK_SIGNING", env=env, seconds=45, capture=True)
        digest = re.findall(r"^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-f]{64})$", signing, re.M)
        require(len(digest) == 1, "APK_SIGNER")
        signers.update(digest)
        rows[role] = {"package": package, "sha256": sha(apk)}
    require(len(signers) == 1, "APK_SIGNER_MISMATCH")
    return rows, signers.pop()


def start_owned(argv, env, *, capture_bootstrap=False):
    return sp.Popen(argv, env=env, start_new_session=True, stdin=sp.DEVNULL,
                    stdout=sp.PIPE if capture_bootstrap else sp.DEVNULL,
                    stderr=sp.STDOUT if capture_bootstrap else sp.DEVNULL)


def stop_owned(process):
    if process is None or process.poll() is not None:
        return
    for sig in (signal.SIGTERM, signal.SIGKILL):
        try:
            os.killpg(process.pid, sig)
        except ProcessLookupError:
            pass
        try:
            process.wait(timeout=12)
            return
        except sp.TimeoutExpired:
            pass
    raise ProofFailure("OWNED_CLEANUP_TIMEOUT")


def port_open(port):
    with socket.socket() as sock:
        sock.settimeout(0.25)
        return sock.connect_ex(("127.0.0.1", port)) == 0


def free_bytes(path):
    try:
        return shutil.disk_usage(path).free
    except OSError:
        return None


class BootstrapCapture:
    """Bounded private tail; drain/discard the emulator pipe after retiring it."""

    def __init__(self, stream, directory):
        self.lock = threading.Lock()
        self.recording = True
        self.seen = 0
        self.io_error = False
        self.eof = False
        try:
            self.log = tempfile.TemporaryFile(dir=directory, buffering=0)
        except OSError:
            self.log = None
            self.io_error = True
        self.worker = threading.Thread(target=self.drain, args=(stream,), daemon=True)
        self.worker.start()

    def drain(self, stream):
        with stream:
            try:
                while chunk := stream.read1(8192):
                    with self.lock:
                        if not self.recording:
                            continue
                        offset = self.seen % BOOT_LOG_LIMIT
                        self.seen += len(chunk)
                        if self.log is not None and not self.io_error:
                            try:
                                self.log.seek(offset)
                                first = min(len(chunk), BOOT_LOG_LIMIT - offset)
                                self.io_error = self.log.write(chunk[:first]) != first
                                if len(chunk) > first:
                                    self.log.seek(0)
                                    self.io_error |= self.log.write(chunk[first:]) != len(chunk) - first
                            except OSError:
                                self.io_error = True
                with self.lock:
                    self.eof = True
            except OSError:
                with self.lock:
                    self.io_error = True

    def finish(self, *, failure=False, exit_code=None, free_before=None, free_at_failure=None):
        if failure and exit_code is not None:
            self.worker.join(timeout=2)
        with self.lock:
            self.recording = False
            raw = b""
            if self.log is not None:
                with self.log as log:
                    if failure and not self.io_error:
                        offset = self.seen % BOOT_LOG_LIMIT if self.seen > BOOT_LOG_LIMIT else 0
                        try:
                            log.seek(offset)
                            raw = log.read(BOOT_LOG_LIMIT - offset)
                            log.seek(0)
                            raw += log.read(offset)
                        except OSError:
                            self.io_error = True
                self.log = None
            if failure:
                return {"stage": "before_install", "exit_code": exit_code, "observed_bytes": self.seen,
                        "captured_bytes": len(raw), "truncated": self.seen > BOOT_LOG_LIMIT,
                        "capture_io_error": self.io_error, "pipe_eof": self.eof,
                        "captured_log_sha256": hashlib.sha256(raw).hexdigest(),
                        "free_bytes_before_launch": free_before, "free_bytes_at_failure": free_at_failure,
                        "signals": [name for name, pattern in BOOT_SIGNALS.items() if re.search(pattern, raw, re.I)]}


def sdk_image(api, image_label):
    return f"system-images;android-{api};{image_label};x86_64"


def prove_guest(source, sdk, temp, env, api, image_label, apks, receipt):
    require(all(not port_open(port) for port in (ADB_PORT, CONSOLE_PORT, CONSOLE_PORT + 1)), "PRIVATE_PORTS_BUSY")
    adb = sdk / "platform-tools/adb"
    emulator = sdk / "emulator/emulator"
    avd_home = temp / "android/avd"
    avd_home.mkdir(parents=True)
    key = avd_home.parent / "proof-adbkey"
    device_env = env | {"ANDROID_ADB_SERVER_PORT": str(ADB_PORT), "ADB_VENDOR_KEYS": str(key), "ADB_MDNS": "0",
                        "ADB_MDNS_AUTO_CONNECT": "0", "ADB_USB": "0", "ANDROID_USER_HOME": str(avd_home.parent),
                        "ANDROID_EMULATOR_HOME": str(avd_home.parent), "ANDROID_AVD_HOME": str(avd_home)}
    run([adb, "keygen", key], "PRIVATE_ADB_KEY", env=device_env)
    avd = f"bfb_binder_matrix_api{api}"
    image_package = sdk_image(api, image_label)
    run([sdk / "cmdline-tools/latest/bin/avdmanager", "create", "avd", "-n", avd, "-k", image_package],
        "AVD_CREATE", env=device_env, seconds=60, input_bytes=b"no\n")
    image_path = image_package.replace(";", "/")
    config = (avd_home / (avd + ".avd") / "config.ini").read_text(encoding="utf-8")
    require(f"image.sysdir.1={image_path}/" in config.splitlines()
            and (sdk / image_path / "system.img").is_file(), "AVD_IMAGE")

    server = guest = capture = None
    boot_verified = False
    boot_free = None

    def adb_run(*args, reason, seconds=15, scoped=True):
        require(server is not None and server.poll() is None and port_open(ADB_PORT), "PRIVATE_ADB_SERVER")
        selector = ["-s", SERIAL] if scoped else []
        return run([adb, "-P", str(ADB_PORT), *selector, *args], reason, env=device_env, seconds=seconds, capture=True)

    def shells(*args, reason):
        return adb_run("shell", *args, reason=reason)

    def devices():
        lines = adb_run("devices", reason="ADB_DEVICES", scoped=False).splitlines()
        require(lines and lines[0] == "List of devices attached", "ADB_DEVICES_HEADER")
        return [tuple(line.split()) for line in lines[1:] if line.strip()]

    def verify_guest():
        require(guest is not None and guest.poll() is None and devices() == [(SERIAL, "device")], "ONE_OWNED_TARGET")
        # The emulator publishes its name at boot, without a separate console protocol.
        names = [shells("getprop", prop, reason="GUEST_AVD")
                 for prop in ("ro.boot.qemu.avd_name", "ro.kernel.qemu.avd_name")]
        require(avd in names and all(name in ("", avd) for name in names), "GUEST_AVD")
        for prop, value in (("sys.boot_completed", "1"), ("ro.build.version.sdk", str(api)), ("ro.product.cpu.abi", "x86_64")):
            require(shells("getprop", prop, reason="GUEST_PROPERTIES") == value, "GUEST_PROPERTIES")
        require(shells("am", "get-current-user", reason="GUEST_USER") == "0", "GUEST_USER")

    def read_ime():
        return tuple(shells("settings", "--user", "0", "get", "secure", setting, reason="READ_IME")
                     for setting in ("enabled_input_methods", "default_input_method"))

    def installed(package, expected_sha):
        path = shells("pm", "path", "--user", "0", package, reason="INSTALLED_PATH")
        match = re.fullmatch(r"package:(/data/app/[A-Za-z0-9_~+./=-]+/base\.apk)", path)
        require(match and ".." not in match[1].split("/"), "INSTALLED_PATH")
        digests = shells("sha256sum", match[1], reason="INSTALLED_DIGEST").split()
        require(digests == [expected_sha, match[1]], "INSTALLED_DIGEST")
        rows = shells("pm", "list", "packages", "-U", "--user", "0", package, reason="INSTALLED_UID").splitlines()
        uids = [match[1] for line in rows if (match := re.fullmatch(rf"package:{re.escape(package)} uid:([0-9]+)", line))]
        require(len(uids) == 1 and 10000 <= int(uids[0]) < 100000, "INSTALLED_UID")
        return int(uids[0])

    try:
        server = start_owned([adb, "-L", f"tcp:{ADB_PORT}", "server", "nodaemon"], device_env)
        for _ in range(40):
            require(server.poll() is None, "PRIVATE_ADB_EXIT")
            if port_open(ADB_PORT):
                break
            time.sleep(0.25)
        require(devices() == [], "ADB_NOT_EMPTY_BEFORE_LAUNCH")
        boot_free = free_bytes(temp)
        print(f"BINDER_API26_BOOT free_bytes={boot_free}", flush=True)
        guest = start_owned([emulator, "-avd", avd, "-port", str(CONSOLE_PORT), "-no-window", "-no-snapshot", "-no-audio",
                             "-no-boot-anim", "-gpu", "swiftshader", "-accel", "on", "-memory", "3072"], device_env,
                            capture_bootstrap=True)
        capture = BootstrapCapture(guest.stdout, temp)
        deadline = time.monotonic() + 300
        while time.monotonic() < deadline:
            require(guest.poll() is None, "EMULATOR_EXIT")
            listing = devices()
            require(listing in ([], [(SERIAL, "offline")], [(SERIAL, "device")]), "UNEXPECTED_TARGET")
            if listing == [(SERIAL, "device")] and shells("getprop", "sys.boot_completed", reason="BOOT_PROPERTY") == "1":
                break
            time.sleep(2)
        else:
            raise ProofFailure("BOOT_TIMEOUT")
        verify_guest()
        boot_verified = True
        capture.finish()
        receipt["guest"] = {"api": api, "abi": "x86_64", "user": 0, "image": image_package, "kvm": True}
        print("BINDER_API26_GUEST_VERIFIED", flush=True)
        initial_ime = read_ime()
        uids = receipt["package_uids"] = {}
        for _, package, _ in APKS:
            require(f"package:{package}" not in shells("pm", "list", "packages", "--user", "0", package,
                                                       reason="PACKAGE_ABSENCE").splitlines(), "PACKAGE_ALREADY_PRESENT")
        for role, package, relative in APKS:
            verify_guest()
            expected = apks[role]["sha256"]
            require(sha(source / relative) == expected, "HOST_APK_CHANGED")
            output = adb_run("install", "--user", "0", "-t", str(source / relative), reason="INSTALL_APK", seconds=90)
            require(output.splitlines().count("Success") == 1, "INSTALL_SUCCESS")
            uids[role] = installed(package, expected)
        require(len(set(uids.values())) == len(APKS), "PACKAGE_UID_COLLISION")
        require(shells("pm", "list", "instrumentation", APP, reason="INSTRUMENTATION_TARGET")
                == f"instrumentation:{RUNNER} (target={APP})", "INSTRUMENTATION_TARGET")
        verify_guest()
        print("BINDER_API26_INSTRUMENTATION_STARTED", flush=True)
        raw = adb_run("shell", "am", "instrument", "--user", "0", "-w", "-r", "-e", "class", CLASS, RUNNER,
                      reason="INSTRUMENTATION_COMMAND", seconds=720)
        receipt["results"] = parse_instrumentation(raw)
        verify_guest()
        receipt["ime_unchanged"] = read_ime() == initial_ime
        require(receipt["ime_unchanged"], "IME_CHANGED")
        for role, row in apks.items():
            require(installed(row["package"], row["sha256"]) == uids[role], "INSTALLED_IDENTITY_CHANGED")
    except Exception:
        if capture is not None and not boot_verified:
            receipt["bootstrap_failure"] = capture.finish(failure=True, exit_code=guest.poll(), free_before=boot_free,
                                                          free_at_failure=free_bytes(temp))
        raise
    finally:
        try:
            try:
                stop_owned(guest)
            finally:
                stop_owned(server)
        finally:
            if capture is not None:
                capture.finish()
                capture.worker.join(timeout=2)
        require(all(not port_open(port) for port in (ADB_PORT, CONSOLE_PORT, CONSOLE_PORT + 1)), "PRIVATE_PORTS_STILL_OPEN")
        receipt["processes_closed"] = True


def prove_matrix(receipt, prove_one):
    """Do not install or start the next API unless the preceding proof fully passed and closed."""
    for api, image_label in SDK_IMAGES:
        evidence = receipt["apis"][str(api)]
        try:
            prove_one(api, image_label, evidence)
            require(evidence.get("processes_closed") is True, "PRIVATE_TEARDOWN_MISSING")
            require(evidence.get("results", {}).get("methods") == dict.fromkeys(METHODS, "pass"), "BINDER_CASE_NONPASS")
        except ProofFailure as error:
            evidence.update(state="failed", failure_category=str(error))
            raise
        except Exception:
            evidence.update(state="failed", failure_category="MATRIX_EXECUTION_ERROR")
            raise
        evidence["state"] = "passed"


def main(phase):
    # Refuse local execution even if a developer happens to have an SDK installed.
    if not (os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted"
            and os.environ.get("GITHUB_REPOSITORY") == REPO and os.environ.get("GITHUB_EVENT_NAME") == "push"
            and os.environ.get("GITHUB_REF") == REF and platform.system() == "Linux" and platform.machine() == "x86_64"):
        print("BINDER_API26_REFUSED")
        return 1
    if phase not in ("prepare", "instrument"):
        print("BINDER_API26_INVALID_PHASE")
        return 1

    os.umask(0o077)
    receipt = {"test_class": CLASS, "expected_method_count": len(METHODS), "passed": False,
               "apis": {str(api): {"state": "not_run"} for api, _ in SDK_IMAGES}}
    runner_temp = Path(os.environ["RUNNER_TEMP"]).resolve(strict=True)
    prepared = runner_temp / "binder-api26-prepare-receipt.json"
    receipt_path = runner_temp / f"binder-api26-{phase}-receipt.json"
    try:
        revision = os.environ.get("GITHUB_SHA", "")
        require(re.fullmatch(r"[0-9a-f]{40}", revision), "PROOF_REVISION")
        receipt["workflow_commit"] = revision
        env = clean_env()
        source = Path(os.environ["GITHUB_WORKSPACE"]).resolve(strict=True) / "target"
        sdk = Path(os.environ["ANDROID_HOME"]).resolve(strict=True)
        receipt["source"] = verify_source(source, env)
        if phase == "prepare":
            print("BINDER_API26_SOURCE_VERIFIED", flush=True)
            kvm = Path("/dev/kvm")
            require(kvm.exists() and stat.S_ISCHR(kvm.stat().st_mode), "KVM_ABSENT")
            if not os.access(kvm, os.R_OK | os.W_OK):
                # Grant only this runner account access to KVM in its own disposable VM.
                run(["sudo", "-n", "setfacl", "-m", f"u:{os.getuid()}:rw", kvm], "KVM_ACCESS")
            require(os.access(kvm, os.R_OK | os.W_OK), "KVM_ACCESS")
            sdkmanager = sdk / "cmdline-tools/latest/bin/sdkmanager"
            run([sdkmanager, "platforms;android-36", "build-tools;36.0.0", "platform-tools", "emulator"],
                "BASE_SDK_INSTALL", env=env, seconds=480)
            acceleration = run([sdk / "emulator/emulator", "-accel-check"], "KVM_CHECK", env=env, capture=True)
            require(re.search(r"(?mi)^KVM .*installed and usable", acceleration), "KVM_CHECK")
            print("BINDER_API26_TOOLCHAIN_READY", flush=True)
            run(["./gradlew", "--no-daemon", "--console=plain", "--max-workers=2", ":app:assembleDebug",
                 ":app:assembleDebugAndroidTest", ":autocorrect-provider-fixture:assembleDebug"],
                "GRADLE_DEBUG_BUILD", cwd=source, env=env, seconds=1080)
            print("BINDER_API26_BUILD_RETURNED", flush=True)
            run([sdkmanager, sdk_image(*SDK_IMAGES[0])], "GUEST_SDK_INSTALL", env=env, seconds=480)
        receipt["apks"], receipt["apk_signer_sha256"] = verify_apks(source, sdk, receipt["source"]["stamp"], env)
        receipt["free_bytes"] = {"guest_volume": free_bytes(runner_temp), "sdk_volume": free_bytes(sdk)}
        if phase == "instrument":
            require(prepared.is_file() and not prepared.is_symlink() and prepared.stat().st_size <= 16384,
                    "PREPARATION_RECEIPT")
            setup = json.loads(prepared.read_text(encoding="utf-8"))
            require(isinstance(setup, dict) and setup.get("passed") is True and all(setup.get(key) == receipt[key] for key in
                    ("workflow_commit", "source", "test_class", "expected_method_count", "apks", "apk_signer_sha256")),
                    "PREPARATION_IDENTITY")

            def prove_one(api, image_label, evidence):
                with tempfile.TemporaryDirectory(prefix=f"binder-api{api}-", dir=runner_temp) as temp:
                    prove_guest(source, sdk, Path(temp), env, api, image_label, receipt["apks"], evidence)

            prove_matrix(receipt, prove_one)
        require(verify_source(source, env) == receipt["source"], "SOURCE_CHANGED")
        receipt["passed"] = True
    except ProofFailure as error:
        receipt["failure_category"] = str(error)
    except Exception:
        receipt["failure_category"] = "API26_PROOF_EXECUTION_ERROR"

    with receipt_path.open("x", encoding="utf-8") as file:
        json.dump(receipt, file, indent=2, sort_keys=True)
        file.write("\n")
    prefix = "BINDER_API26_PREPARATION " if phase == "prepare" else "BINDER_API26_RECEIPT "
    print(prefix + json.dumps(receipt, sort_keys=True, separators=(",", ":")), flush=True)
    return 0 if receipt["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1] if len(sys.argv) == 2 else "invalid"))
