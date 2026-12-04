#!/usr/bin/env bash
# Puts the minikube demo on a public HTTPS link through a Cloudflare quick tunnel. No account needed.
#
#   ./scripts/public-link.sh          start the tunnel, or print the link if it already runs
#   ./scripts/public-link.sh --stop   remove the tunnel; the link stops working
#
# The tunnel is a pod in the shop-public namespace (k8s/public-link). The link stays the same while that
# pod lives, and changes when it restarts.
set -euo pipefail
cd "$(dirname "$0")/.."
export KUBECONFIG=${SHOP_KUBECONFIG:-$HOME/.kube/minikube.yaml}

if [[ ${1:-} == "--stop" ]]; then
  kubectl delete -f k8s/public-link/cloudflared.yaml --ignore-not-found >/dev/null
  echo "Tunnel removed. The public link no longer works."
  exit 0
fi

kubectl apply -f k8s/public-link/cloudflared.yaml >/dev/null
kubectl -n shop-public rollout status deployment/cloudflared --timeout=3m >/dev/null

URL=""
for _ in $(seq 1 40); do
  URL=$(kubectl -n shop-public logs deployment/cloudflared 2>&1 | grep -o 'https://[a-z0-9-]*\.trycloudflare\.com' | tail -1 || true)
  [[ -n $URL ]] && break
  sleep 1
done
if [[ -z $URL ]]; then
  echo "The tunnel started but printed no link yet. Check: kubectl -n shop-public logs deployment/cloudflared" >&2
  exit 1
fi
echo "Public link: $URL"
