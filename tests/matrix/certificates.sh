#!/usr/bin/env bash
set -euo pipefail
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export APKSIGNER="$tmp/reader"
printf '%s\n' '#!/usr/bin/env bash' 'cat "$3"' > "$APKSIGNER"
chmod +x "$APKSIGNER"
check() { bash scripts/dialer-certificates.sh "$tmp/first" "$tmp/next"; }
printf 'V1 Signer: certificate SHA-256 digest: %064d\n' 1 > "$tmp/first"
printf 'V2 Signer: certificate SHA-256 digest: %064d\n' 1 > "$tmp/next"
check
printf 'V2 Signer: certificate SHA-256 digest: %064d\n' 2 > "$tmp/next"
if check >/dev/null; then exit 1; fi
: > "$tmp/next"
if check; then exit 1; fi
