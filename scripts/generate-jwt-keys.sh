#!/usr/bin/env bash
# Generates the RSA key pair auth-service signs tokens with.
#   ./scripts/generate-jwt-keys.sh k8s/base  -> k8s/base/jwt-private.pem, k8s/base/jwt-public.pem
# Never commit the private key; both files are gitignored.
set -euo pipefail

OUT=${1:-secrets}
mkdir -p "$OUT"
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$OUT/jwt-private.pem"
openssl pkey -in "$OUT/jwt-private.pem" -pubout -out "$OUT/jwt-public.pem"
chmod 600 "$OUT/jwt-private.pem"
echo "Wrote $OUT/jwt-private.pem (PKCS#8) and $OUT/jwt-public.pem (X.509)"
