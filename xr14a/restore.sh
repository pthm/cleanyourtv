#!/usr/bin/env bash
# Put the XR14A back the way it was on 2026-12-04: re-enable every package in debloat.txt, Private DNS back
# to the default, the Home helper off, and the new launcher uninstalled so Google's home is Home again.
#
# Usage: TV_HOST=<projector ip> xr14a/restore.sh
set -euo pipefail
: "${TV_HOST:?set TV_HOST to the projector IP, e.g. TV_HOST=192.168.1.50 $0}"
cd "$(dirname "$0")/.."
tools/restore.sh xr14a/debloat.txt com.google.android.apps.tv.launcherx
tv() { tools/venv/bin/python -I tools/tv.py "$1"; }
tv 'settings delete global private_dns_mode'
tv 'settings delete global private_dns_specifier'
tv 'settings put secure enabled_accessibility_services ""'
tv 'settings put secure accessibility_enabled 0'
tv 'pm uninstall com.gathin.tvhome'
tv 'input keyevent HOME'
echo "Restored. Home should be Google TV again."
