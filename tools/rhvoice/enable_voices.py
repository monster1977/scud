#!/usr/bin/env python3
"""Give the RHVoice TTS engine Russian voices on the phone, without root.

Why this script exists
----------------------
RHVoice keeps its language and voice packs in SharedPreferences + a data folder,
and it fetches them itself from the URLs in its package index. The official server
rhvoice.org is not reachable from this network (216.24.57.1 times out), but the
index also lists GitHub mirrors, and those work. So the recipe is:

  1. RHVoice must be installed as a *debuggable* APK, otherwise `run-as` cannot
     touch its private data (there is no root). The official debug build is a CI
     artifact of RHVoice/RHVoice; re-sign it with the local debug key.
  2. RHVoice is direct-boot aware, so its real data lives in the device-protected
     storage: /data/user_de/0/com.github.olga_yakovleva.rhvoice.android/
     (shared_prefs + app_data). Writing to /data/user/0/... is useless: the app
     moves those files away on the next start.
  3. Enabling a voice there = `<boolean name="voice.<id>.enabled" value="true"/>`.
     Start RHVoice once and it downloads the pack from its index into
     app_data/com.github.olga_yakovleva.rhvoice.android.voice.<id>.<versionCode>.
  4. Voices whose URL is rhvoice.org only (Anna, Irina, Aleksandr) never install on
     this network; keep them disabled so RHVoice stops retrying forever.

Usage
-----
    python3 tools/rhvoice/enable_voices.py --list             # show the installed packs
    python3 tools/rhvoice/enable_voices.py                    # keep exactly those enabled
    python3 tools/rhvoice/enable_voices.py mikhail tatiana    # also enable these (RHVoice downloads them)

Existing enabled voices are kept: disabling one makes RHVoice delete its pack.
"""

import os
import re
import subprocess
import sys
import tempfile

ADB = "adb"  # or an absolute path, e.g. ~/Library/Android/sdk/platform-tools/adb
PKG = "com.github.olga_yakovleva.rhvoice.android"
DE = f"/data/user_de/0/{PKG}"
PREFS = f"{DE}/shared_prefs/{PKG}_preferences.xml"
LANGUAGES = {"russian": 2170, "english": 2170}


def adb(shell_command: str) -> str:
    return subprocess.run([ADB, "shell", shell_command], capture_output=True, text=True).stdout.strip()


def installed_packs() -> dict:
    packs = {}
    for line in adb(f"run-as {PKG} ls {DE}/app_data").splitlines():
        m = re.match(r"com\.github\.olga_yakovleva\.rhvoice\.android\.voice\.([a-z0-9_]+)\.(\d+)$", line.strip())
        if m:
            packs[m.group(1)] = int(m.group(2))
    return packs


def main() -> int:
    args = sys.argv[1:]
    packs = installed_packs()
    if "--list" in args:
        for voice_id, version in sorted(packs.items()):
            print(f"{voice_id}\t{version}")
        return 0

    adb(f"am force-stop {PKG}")
    already = set(
        re.findall(r'<boolean name="voice\.([a-z0-9_]+)\.enabled" value="true"', adb(f"run-as {PKG} cat {PREFS}"))
    )
    wanted = sorted(set(packs) | already | set(args))

    lines = ["<?xml version='1.0' encoding='utf-8' standalone='yes' ?>", "<map>"]
    for lang, code in LANGUAGES.items():
        lines.append(f'    <int name="language.{lang}.version" value="{code}" />')
    for voice_id in wanted:
        lines.append(f'    <boolean name="voice.{voice_id}.enabled" value="true" />')
        if voice_id in packs:
            lines.append(f'    <int name="voice.{voice_id}.version" value="{packs[voice_id]}" />')
    lines.append("</map>")
    xml = "\n".join(lines) + "\n"

    # `run-as` cannot read /sdcard, but it can read /data/local/tmp: push, then copy.
    with tempfile.NamedTemporaryFile("w", suffix=".xml", delete=False) as handle:
        handle.write(xml)
        local = handle.name
    subprocess.run([ADB, "push", local, "/data/local/tmp/rhvoice_prefs.xml"], capture_output=True)
    adb(f"run-as {PKG} mkdir -p {DE}/shared_prefs")
    adb(f"run-as {PKG} cp /data/local/tmp/rhvoice_prefs.xml {PREFS}")
    os.unlink(local)

    print("enabled voices:", wanted)
    print("installed packs:", sorted(packs))

    adb(f"am start -n {PKG}/.MainActivity")
    print("RHVoice started: it now downloads the packs that are enabled but missing.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
