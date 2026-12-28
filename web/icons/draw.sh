#!/bin/sh
# Draws the PNG icons from the two SVG files. Needs rsvg-convert (librsvg).
cd "$(dirname "$0")/.." || exit 1
for size in 16 32; do rsvg-convert -w $size -h $size public/favicon.svg -o public/icons/favicon-$size.png || exit 1; done
for size in 180 192 512; do rsvg-convert -w $size -h $size icons/app-icon.svg -o public/icons/app-$size.png || exit 1; done
