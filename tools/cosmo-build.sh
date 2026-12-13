#!/usr/bin/env bash
# Builds the examples (main class `demo`) as one Cosmopolitan libc executable: a single file that runs on Linux, macOS
# and Windows, x86_64 and ARM64 (Intel Macs through a helper process). Needs scalino (https://github.com/lolgab/scalino) >= 0.0.40,
# which builds from these sources directly, not through sbt.
#
#   tools/cosmo-build.sh <out> [scalino options...]     e.g. tools/cosmo-build.sh scalaui-demo.com --native-mode release-fast
#   (one architecture only: add --native-target-triple x86_64-unknown-cosmo or aarch64-unknown-cosmo)
#
# Run it from the repository root. On Windows the file needs a `.exe` or `.com` name; elsewhere run it with `sh <out>`
# from shells that do not know APE files.
set -euo pipefail
out=${1:?usage: tools/cosmo-build.sh <out> [scalino options...]}; shift
modules="geom deflate unicode brotli xmlstub color raster codecs cms imaging font shaping text svg pdf gpu window dialogs clipboard ui"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
# scalino takes the dependencies and resource directories (fonts, shaders, the C shims) as directives
{
  echo '//> using dep org.scala-lang.modules::scala-xml::2.4.0'
  for m in $modules; do
    if [ -d "modules/$m/src/main/resources" ]; then echo "//> using resourceDir $PWD/modules/$m/src/main/resources"; fi
  done
} > "$work/build.scala"
srcs=(); for m in $modules; do srcs+=("modules/$m/src/main/scala"); done
# both architectures unless the options name one (x86_64-unknown-cosmo or aarch64-unknown-cosmo)
target=(--native-target-triple cosmo)
for a in "$@"; do case "$a" in --native-target-triple*) target=() ;; esac; done
scalino package "${srcs[@]}" examples/src/main/scala "$work/build.scala" --main-class demo --embed-resources \
  ${target[@]+"${target[@]}"} -o "$out" "$@"
