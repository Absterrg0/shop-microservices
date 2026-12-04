#!/usr/bin/env bash
# Puts the minikube demo on a public HTTPS link through a Cloudflare quick tunnel. No account needed.
#
#   ./scripts/public-link.sh          start the tunnel, or print the link if it already runs
#   ./scripts/public-link.sh --stop   remove the tunnel; the link stops working
#
# The tunnel is a Docker container on minikube's network. It connects out to Cloudflare and forwards
# requests to the ingress controller's NodePort, so no port opens on this machine. The link stays the
# same while the container lives, and changes when it is recreated.
set -euo pipefail
cd "$(dirname "$0")/.."
export KUBECONFIG=${SHOP_KUBECONFIG:-$HOME/.kube/minikube.yaml}

NAME=shop-public-link
NODE=$(minikube ip)
HOST=shop.192.168.49.2.nip.io

if [[ ${1:-} == "--stop" ]]; then
  docker rm -f "$NAME" >/dev/null 2>&1 && echo "Tunnel removed. The public link no longer works." || echo "No tunnel was running."
  exit 0
fi

if ! docker ps --format '{{.Names}}' | grep -qx "$NAME"; then
  docker rm -f "$NAME" >/dev/null 2>&1 || true
  PORT=$(kubectl -n ingress-nginx get svc ingress-nginx-controller -o jsonpath='{.spec.ports[?(@.name=="http")].nodePort}')
  # The ingress routes by hostname, and the tunnel's random hostname is not one it knows, so the tunnel
  # sends the hostname the ingress rule expects.
  docker run -d --name "$NAME" --restart unless-stopped --network minikube \
    cloudflare/cloudflared:2026.12.0 tunnel --no-autoupdate \
    --url "http://$NODE:$PORT" --http-host-header "$HOST" >/dev/null
fi

URL=""
for _ in $(seq 1 40); do
  URL=$(docker logs "$NAME" 2>&1 | grep -oE 'https://[a-z0-9]+(-[a-z0-9]+)+\.trycloudflare\.com' | tail -1 || true)
  [[ -n $URL ]] && break
  sleep 1
done
if [[ -z $URL ]]; then
  echo "The tunnel started but printed no link yet. Check: docker logs $NAME" >&2
  exit 1
fi
echo "Public link: $URL"
