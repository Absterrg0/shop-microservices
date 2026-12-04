#!/usr/bin/env bash
# Runs scripts/smoke-test.sh against the minikube deployment through the ingress.
#   ./scripts/minikube-smoke-test.sh [--chaos]
set -euo pipefail
cd "$(dirname "$0")/.."

export KUBECONFIG=${SHOP_KUBECONFIG:-$HOME/.kube/minikube.yaml}
DOMAIN=192.168.49.2.nip.io

export BASE_URL=http://shop.$DOMAIN
export MAILPIT_URL=http://shop.$DOMAIN/mailpit
ADMIN_PASSWORD=$(grep '^ADMIN_PASSWORD=' k8s/base/secrets.env | cut -d= -f2-)
export ADMIN_PASSWORD
# Wait for the pod to be gone: its preStop delay keeps it serving for a few seconds after the scale-down.
export STOP_INVENTORY="kubectl -n shop scale deployment/inventory-service --replicas=0 \
  && kubectl -n shop wait --for=delete pod -l app=inventory-service --timeout=90s"
export START_INVENTORY="kubectl -n shop scale deployment/inventory-service --replicas=1"

exec ./scripts/smoke-test.sh "$@"
