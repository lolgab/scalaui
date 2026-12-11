#!/bin/bash
# Runs `<app> smoke` as a Wayland client of GNOME's compositor (mutter, headless with a virtual monitor) and KDE's
# (kwin_wayland --virtual): the window must be a WaylandWindow that gets keyboard focus and the app must exit 0. The
# clipboard is skipped (SCALAUI_SMOKE_CLIPBOARD=0): neither compositor has a keyboard here. Ubuntu 24.04 packages: mutter,
# kwin-wayland, dbus.
#
#   tools/wayland_desktops_check.sh ./scalaui-demo.com
set -u
app=${1:?usage: tools/wayland_desktops_check.sh <app>}
fail=0
for de in mutter kwin; do
  export XDG_RUNTIME_DIR=$(mktemp -d); chmod 700 "$XDG_RUNTIME_DIR"
  dbus-run-session -- bash -c '
    if [ '"$de"' = mutter ]; then
      mutter --wayland --headless --no-x11 --virtual-monitor 1024x768 --wayland-display wl-test > compositor-'"$de"'.log 2>&1 & cp=$!
    else
      kwin_wayland --virtual --no-lockscreen --socket wl-test --width 1024 --height 768 > compositor-'"$de"'.log 2>&1 & cp=$!
    fi
    for i in $(seq 1 75); do [ -S "$XDG_RUNTIME_DIR/wl-test" ] && break; sleep 0.2; done
    if [ -S "$XDG_RUNTIME_DIR/wl-test" ]; then
      WAYLAND_DISPLAY=wl-test SCALAUI_SMOKE_CLIPBOARD=0 SCALAUI_DEBUG=1 sh "'"$app"'" smoke 120 > smoke-'"$de"'.log 2>&1
      echo "exit $?" >> smoke-'"$de"'.log
    else
      echo "no compositor socket" > smoke-'"$de"'.log
    fi
    kill $cp 2>/dev/null'
  grep -E "smoke: (window|gpu|  Focused)|exit|no compositor" "smoke-$de.log" | sed "s/^/$de: /"
  # mutter has no xdg-decoration: the window must draw its own title bar there
  csd_ok=yes; [ $de = mutter ] && ! grep -q "wl: client-side decorations" "smoke-$de.log" && csd_ok=no
  [ $de = mutter ] && echo "$de: client-side title bar: $csd_ok"
  if [ $csd_ok = yes ] && grep -q "smoke: window WaylandWindow" "smoke-$de.log" && grep -q "Focused(true)" "smoke-$de.log" && grep -q "^exit 0" "smoke-$de.log"; then
    echo "$de: ok"
  else
    echo "$de: FAIL"; tail -15 "compositor-$de.log"; fail=1
  fi
done
exit $fail
