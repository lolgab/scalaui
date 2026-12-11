#!/bin/bash
# Checks the client-side title bar a scalaui window draws on Wayland when the compositor leaves decorations to it (GNOME):
# on a headless sway with floating windows and SCALAUI_WAYLAND_CSD=1, the window must show a light title bar above its
# content (grim screenshot), dragging the bar (wlroots virtual pointer, tools/wl_vptr.py) must move the window, and its
# close button must ask the app to close (Event.CloseRequested). Needs sway, grim, python3.
#
#   tools/wayland_csd_check.sh ./scalaui-demo.com
set -u
app=${1:?usage: tools/wayland_csd_check.sh <app>}
here=$(cd "$(dirname "$0")" && pwd)
export XDG_RUNTIME_DIR=$(mktemp -d); chmod 700 "$XDG_RUNTIME_DIR"
export WLR_BACKENDS=headless WLR_LIBINPUT_NO_DEVICES=1 WLR_RENDERER=pixman WLR_RENDERER_ALLOW_SOFTWARE=1
conf=$(mktemp); printf 'default_border none\noutput HEADLESS-1 resolution 1024x768\nfor_window [title=".*"] floating enable, move position 100 100\n' > "$conf"
sway -c "$conf" > sway-csd.log 2>&1 & sway_pid=$!
for i in $(seq 1 50); do ls "$XDG_RUNTIME_DIR"/wayland-* >/dev/null 2>&1 && break; sleep 0.2; done
if ! ls "$XDG_RUNTIME_DIR"/wayland-* >/dev/null 2>&1; then echo "csd: FAIL sway did not start"; cat sway-csd.log; exit 1; fi
export WAYLAND_DISPLAY=$(basename "$(ls "$XDG_RUNTIME_DIR"/wayland-* | grep -v lock | head -1)")
export SWAYSOCK=$(ls "$XDG_RUNTIME_DIR"/sway-ipc.* | head -1)
unset DISPLAY

SCALAUI_WAYLAND_CSD=1 SCALAUI_SMOKE_CLIPBOARD=0 SCALAUI_DEBUG=1 sh "$app" smoke 900 > csd-smoke.txt 2>&1 & app_pid=$!
sleep 4
rect() { swaymsg -t get_tree | python3 -c '
import json, sys
def walk(n):
    if n.get("name") == "scalaui smoke": r = n["rect"]; print(r["x"], r["y"], r["width"], r["height"]); sys.exit()
    for k in n.get("nodes", []) + n.get("floating_nodes", []): walk(k)
walk(json.load(sys.stdin))'; }
read x y w h < <(rect)
echo "csd: window at $x,$y size ${w}x$h"
grim -t ppm shot-csd.ppm
bar=$(python3 - shot-csd.ppm "$x" "$y" "$w" <<'EOF'
import sys
data = open(sys.argv[1], 'rb').read(); parts = data.split(maxsplit=4)
W, px = int(parts[1]), parts[4]
x, y, w = int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
def at(px_, py_): i = 3 * (py_ * W + px_); return tuple(px[i:i + 3])
# the bar's background (235,235,235) a few pixels below the window's top, left of the buttons
print("yes" if at(x + 20, y + 4) == (0xeb, 0xeb, 0xeb) else "no %s" % (at(x + 20, y + 4),))
EOF
)
echo "csd: title bar drawn: $bar"
# drag the bar by its left part 150 pixels to the right and 80 down
python3 "$here/wl_vptr.py" "move $((x + 40)) $((y + 16))" "down" "sleep 0.2" "move $((x + 120)) $((y + 60))" "sleep 0.2" "move $((x + 190)) $((y + 96))" "sleep 0.2" "up" > /dev/null 2>&1
sleep 1
read x2 y2 w2 h2 < <(rect)
echo "csd: after the drag at $x2,$y2"
# the close button is the right-most 32 pixels of the bar
python3 "$here/wl_vptr.py" "move $((x2 + w2 - 16)) $((y2 + 16))" "click" > /dev/null 2>&1
sleep 1
wait $app_pid
kill $sway_pid 2>/dev/null
grep -E "client-side|CloseRequested|smoke: window" csd-smoke.txt | head -5
fail=0
[ "${bar%% *}" = yes ] || { echo "csd: FAIL no title bar"; fail=1; }
[ "$x2" -ne "$x" ] && [ "$y2" -ne "$y" ] || { echo "csd: FAIL the drag did not move the window"; fail=1; }
grep -q "CloseRequested" csd-smoke.txt || { echo "csd: FAIL the close button did not ask to close"; fail=1; }
[ $fail -eq 0 ] && echo "csd: ok"
exit $fail
