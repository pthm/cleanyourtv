#!/usr/bin/env bash
# Build the launcher (with Continue watching) in Docker, install it on the XR14A as Home, and push this
# folder's theme. Run it again after any launcher change; Android drops the Home helper on every reinstall
# and this puts it back.
#
# Usage: TV_HOST=<projector ip> xr14a/install.sh
#        SKIP_BUILD=1 ... to install the APK already built
set -euo pipefail
: "${TV_HOST:?set TV_HOST to the projector IP, e.g. TV_HOST=192.168.1.50 $0}"
cd "$(dirname "$0")/.."
[ "${SKIP_BUILD:-}" = 1 ] || tools/docker-build.sh
# STOCK_LAUNCHER=none: Google's home stays enabled (Netflix and Disney+ need it); HomeKeyService sends
# Home back to this launcher whenever Google's home comes up (stock_home_redirect in config.xml).
SKIP_BUILD=1 STOCK_LAUNCHER=none HOME_KEY_SERVICE=1 launcher/build-and-install.sh
tools/theme.sh xr14a/theme
