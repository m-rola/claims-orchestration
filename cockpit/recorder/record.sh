#!/usr/bin/env bash
# Records a fresh run of the cutover into cockpit/public/recording.json. See record.py for what it does.
set -euo pipefail
cd "$(dirname "$0")/../.."
exec python3 cockpit/recorder/record.py "$@"
