#!/usr/bin/env bash
# What CI runs on every pull request (.github/workflows/check.yml). Run it before you push:
#
#   tools/check.sh           # everything
#   tools/check.sh android   # only the Google TV build (needs what build.sh needs)
#   tools/check.sh web       # translations, the LG and Samsung packages, and ES5 (needs Python 3 and Node)
#
# One difference: here ./build.sh uses the newest SDK and JDK you have, while CI uses build-tools 34, android-34 and
# JDK 17, as the README says. A call newer than Android 34 can pass here and fail on the pull request.
set -euo pipefail
cd "$(dirname "$0")/.."
what="${1:-all}"
case "$what" in
  all|android|web) ;;
  *) echo "Usage: tools/check.sh [all|android|web]" >&2; exit 2 ;;
esac

if [ "$what" = all ] || [ "$what" = android ]; then
  bash tools/test-manifest.sh
  ./build.sh
  bash tools/test-remote.sh
  bash tools/test-order.sh
  bash tools/test-shelf.sh
  bash tools/test-net.sh
  bash tools/test-choice.sh
  bash tools/test-cec.sh
  bash tools/test-backup.sh
  bash tools/test-boot-home.sh
  bash tools/test-cvte.sh
fi

if [ "$what" = all ] || [ "$what" = web ]; then
  python3 tools/translate.py --check
fi

echo "All checks passed."
