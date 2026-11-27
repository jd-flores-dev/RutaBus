#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"
exec java -jar ejecutable/bus-reservas-0.3.0.jar "$@"
