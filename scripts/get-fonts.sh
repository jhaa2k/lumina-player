#!/usr/bin/env bash
# Downloads Poppins into the app's font resources (they are not committed).
set -euo pipefail
mkdir -p app/src/main/res/font
base=https://raw.githubusercontent.com/google/fonts/main/ofl/poppins
for pair in Regular:regular Medium:medium SemiBold:semibold; do
  curl --retry 4 --retry-all-errors --connect-timeout 15 -fsSL "$base/Poppins-${pair%%:*}.ttf" -o "app/src/main/res/font/poppins_${pair##*:}.ttf"
done
