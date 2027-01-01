#!/usr/bin/env bash
set -euo pipefail
# apksigner reports a signing scheme prefix as well as the certificate.
# Match every verified SHA-256 fingerprint, independent of scheme and order.
for apk in "$1" "$2"; do
  "$APKSIGNER" verify --print-certs "$apk" |
    awk '/certificate SHA-256 digest:/ {print $NF}' | LC_ALL=C sort -u > "$apk.certs"
  test -s "$apk.certs"
  if grep -Evq '^[0-9a-fA-F]{64}$' "$apk.certs"; then exit 1; fi
done
cmp "$1.certs" "$2.certs"
