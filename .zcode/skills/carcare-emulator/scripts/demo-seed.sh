#!/usr/bin/env bash
# Seed the standard CarCareHelper demo dataset through the real UI (taps).
# Use after a FRESH install (adb uninstall wipes data). Requires the app
# launched and on the Timeline tab. Fails loudly at the step that broke.
#
#   source .zcode/skills/carcare-emulator/scripts/ui-helpers.sh
#   .zcode/skills/carcare-emulator/scripts/demo-seed.sh
set -euo pipefail

# Self-contained: a child process does NOT inherit sourced shell functions —
# always resolve and source the helpers from our own location.
SKILL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=ui-helpers.sh
source "$SKILL_DIR/scripts/ui-helpers.sh"

step() { echo "==> $1"; }
check() { local n; n=$(emu_grep "$1"); echo "   ok: $n match(es) for '$1'"; }

emu_kill_stylus_tutorial

# --- 1. vehicle -------------------------------------------------------------
step "vehicle"
emu_tap_text 'Add vehicle'
emu_tap_text 'Name (optional)' && emu_type 'Volga'
emu_tap_text 'Make' && emu_type 'Volga'
emu_tap_text 'Model' && emu_type 'Sigma'
emu_tap_text 'Save'; sleep 2
check 'Add record'

# --- 2. record 1: routine service -------------------------------------------
step "record 1 (Oil and filter service, 36 500 km, 13 700 ₽)"
emu_tap_text 'Add record'
emu_tap_edit_idx 1 && emu_type 'Oil and filter service'
emu_tap_edit_idx 2 && emu_clear 5 && emu_type '36500'
emu_tap_edit_idx 4 && emu_type '9200'    # parts cost
emu_tap_edit_idx 5 && emu_type '4500'    # labor cost -> total auto-sums
emu_tap_text 'Save'; sleep 2
check '13,700'

# --- 3. record 2: labor-only total -------------------------------------------
step "record 2 (Scheduled maintenance, 43 730 km, 80 320 ₽, ProMotors)"
emu_tap_text 'Add record'
emu_tap_edit_idx 1 && emu_type 'Scheduled maintenance + brake fluid + bumper'
emu_tap_edit_idx 2 && emu_clear 5 && emu_type '43730'
emu_tap_edit_idx 5 && emu_type '80320'   # labor only -> total derives (bug fix verified)
emu_tap_edit_idx 7 && emu_type 'ProMotors'
emu_tap_text 'Save'; sleep 2
check '80,320'

# --- 4. wear part (goes Overdue: 43 730 - 30 000 = 13 730 of 7 500) ---------
step "wear part (Engine oil, interval 7 500 km, installed at 30 000)"
emu_tap_text 'Parts'
emu_tap_text 'Add part' 2>/dev/null || emu_tap_text 'Add part'
emu_tap_edit_idx 0 && emu_type 'Engine oil'
emu_tap_edit_idx 2 && emu_type '7500'
emu_tap_edit_idx 4 && emu_clear 5 && emu_type '30000'
emu_hide_keyboard            # Save is at the BOTTOM of this AlertDialog
emu_tap_text 'Save'; sleep 2
check 'Overdue'

echo "==> demo data complete: vehicle, 2 records, overdue part"
echo "    timeline shows day block (94,020 ₽) + hero 'Volga 43,730 km'"
