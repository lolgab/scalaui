#!/bin/bash
# Runs `<app> smoke` as a Wayland client of a headless sway (wlroots) and checks it: the window is a WaylandWindow, the
# frame it draws shows the smoke test's rounded rectangle (color 70,90,200, read from a grim screenshot), the clipboard
# round trip works and the app exits 0. A wtype virtual keyboard gives the window keyboard focus, which Wayland
# clipboards need. Needs sway, wtype, grim and python3 (Ubuntu 24.04: apt-get install sway wtype grim).
#
#   tools/wayland_cosmo_check.sh ./scalaui-demo.com
set -u
app=${1:?usage: tools/wayland_cosmo_check.sh <app>}
export XDG_RUNTIME_DIR=$(mktemp -d); chmod 700 "$XDG_RUNTIME_DIR"
export WLR_BACKENDS=headless WLR_LIBINPUT_NO_DEVICES=1 WLR_RENDERER=pixman WLR_RENDERER_ALLOW_SOFTWARE=1
conf=$(mktemp); printf 'default_border none\noutput HEADLESS-1 resolution 1024x768\n' > "$conf"
sway -c "$conf" > sway.log 2>&1 &
sway_pid=$!
for i in $(seq 1 50); do ls "$XDG_RUNTIME_DIR"/wayland-* >/dev/null 2>&1 && break; sleep 0.2; done
if ! ls "$XDG_RUNTIME_DIR"/wayland-* >/dev/null 2>&1; then echo "wayland: FAIL sway did not start"; cat sway.log; exit 1; fi
export WAYLAND_DISPLAY=$(basename "$(ls "$XDG_RUNTIME_DIR"/wayland-* | grep -v lock | head -1)")
unset DISPLAY
wtype -s 600000 >/dev/null 2>&1 &   # a keyboard on the seat for as long as the test runs
wtype_pid=$!
sleep 0.5

SCALAUI_DEBUG=1 sh "$app" smoke 300 > wayland-smoke.txt 2>&1 &
app_pid=$!
sleep 4
grim -t ppm shot-wayland.ppm
wait $app_pid; code=$?
kill $wtype_pid $sway_pid 2>/dev/null

grep -E "smoke:|gpu backend" wayland-smoke.txt
drawn=$(python3 - shot-wayland.ppm <<'EOF'
import sys
data = open(sys.argv[1], 'rb').read()
# binary PPM: "P6\n<w> <h>\n<max>\n" then RGB bytes
parts = data.split(maxsplit=4)
w, h, pixels = int(parts[1]), int(parts[2]), parts[4]
found = any(abs(pixels[i] - 70) <= 6 and abs(pixels[i + 1] - 90) <= 6 and abs(pixels[i + 2] - 200) <= 6
            for i in range(0, min(len(pixels), w * h * 3), 3 * 7))
print("yes" if found else "no")
EOF
)
echo "wayland: exit $code, frame drawn $drawn"
fail=0
grep -q "smoke: window WaylandWindow" wayland-smoke.txt || { echo "wayland: FAIL not a Wayland window"; fail=1; }
grep -q "smoke: clipboard ok" wayland-smoke.txt || { echo "wayland: FAIL clipboard"; fail=1; }
[ "$drawn" = yes ] || { echo "wayland: FAIL the frame is not on screen"; fail=1; }
[ $code -eq 0 ] || { echo "wayland: FAIL exit $code"; fail=1; }
[ $fail -eq 0 ] && echo "wayland: ok"
exit $fail
