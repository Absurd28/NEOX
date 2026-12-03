#!/bin/sh
# Render the add-on's PNG icons from NEOX's logo (needs rsvg-convert). Run from the repo root.
set -e
cp desktop/branding/neox.svg shared/addon/icons/neox.svg
for s in 16 32 48 96 128; do
    rsvg-convert -w "$s" -h "$s" -o "shared/addon/icons/neox-$s.png" desktop/branding/neox.svg
done
