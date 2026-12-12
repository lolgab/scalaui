#!/bin/bash
# Runs the Orca screen reader against the demo (`<app>` with no arguments) under Xvfb and a private AT-SPI bus, moves
# the keyboard focus with Tab, and checks what Orca would say: its debug log records each utterance ("SPEECH OUTPUT")
# even without a speech synthesizer. The window and the widget Tab focuses (the "Basics" page tab) must be spoken.
# Needs xvfb, dbus, at-spi2-core, orca and xdotool.
#
#   tools/orca_check.sh ./scalaui-demo.com
set -u
app=${1:?usage: tools/orca_check.sh <app>}
log=$PWD/orca.log; rm -f "$log"
xvfb-run -a -s "-screen 0 1024x900x24" dbus-run-session -- bash -c '
  /usr/libexec/at-spi-bus-launcher --launch-immediately >/dev/null 2>&1 &
  sleep 2
  sh "'"$app"'" > orca-demo.log 2>&1 & app_pid=$!
  sleep 8
  orca --replace --debug-file="'"$log"'" > orca.out 2>&1 & orca_pid=$!
  sleep 8
  w=$(xdotool search --name "scalaui demo" | head -1)
  xdotool windowfocus --sync "$w"; sleep 1
  for k in Tab Tab Tab; do xdotool key --window "$w" $k; sleep 1.5; done
  sleep 2
  kill $orca_pid $app_pid'
grep "SPEECH OUTPUT" "$log" | sed "s/^/orca: /"
fail=0
echo "orca: focus events received: $(grep -c "object:state-changed:focused" "$log")"
# Orca 43 says "Basics page tab.", Orca 46 "tab", "Basics", "page tab."
grep -q "SPEECH OUTPUT: 'scalaui demo" "$log" || { echo "orca: FAIL the window was not announced"; fail=1; }
grep -q "SPEECH OUTPUT: '.*page tab" "$log" && grep -q "SPEECH OUTPUT: '.*Basics" "$log" || { echo "orca: FAIL Tab did not announce the focused widget"; fail=1; }
[ $fail -eq 0 ] && echo "orca: ok"
exit $fail
