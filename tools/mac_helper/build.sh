#!/usr/bin/env bash
# Builds the Intel Mac window helper of Cosmopolitan builds (see scalaui_mac_helper.m) into the window module's
# resources. Needs Xcode's command line tools; runs on any Mac (Apple silicon cross-compiles to x86_64).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
out="$here/../../modules/window/src/main/resources/scalaui/mac-helper-x86_64"
xcrun clang -arch x86_64 -mmacosx-version-min=10.13 -fobjc-arc -Os -Wall -Wextra -Wno-unused-parameter \
  -framework Cocoa -framework QuartzCore -framework IOSurface "$here/scalaui_mac_helper.m" -o "$out"
strip -x "$out"
ls -l "$out"
