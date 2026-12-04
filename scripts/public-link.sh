#!/usr/bin/env bash
# Puts the minikube demo on a public HTTPS link through a Cloudflare quick tunnel. No account needed.
#
#   ./scripts/public-link.sh          start the tunnel, or print the link if it already runs
#   ./scripts/public-link.sh --stop   remove the tunnel; the link stops working
#
# The tunnel runs in a Docker container that restarts with Docker. The link stays the same while that
# container lives, and changes when it is recreated.
set -euo pipefail

NAME=shop-public-link
NODE=192.168.49.2
HOST=shop.$NODE.nip.io

if [[ ${1:-} == "--stop" ]]; then
  docker rm -f "$NAME" >/dev/null 2>&1 && echo "Tunnel removed." || echo "No tunnel was running."
  exit 0
fi

if ! docker ps --format '{{.Names}}' | grep -qx "$NAME"; then
  docker rm -f "$NAME" >/dev/null 2>&1 || true
  # On minikube's Docker network the container reaches the ingress at the node address. The Host header
  # is set to the name the ingress rule expects.
  docker run -d --name "$NAME" --restart unless-stopped --network minikube \
    cloudflare/cloudflared:latest tunnel --no-autoupdate \
    --url "http://$NODE:80" --http-host-header "$HOST" >/dev/null
fi

URL=""
for _ in $(seq 1 30); do
  URL=$(docker logs "$NAME" 2>&1 | grep -o 'https://[a-z0-9-]*\.trycloudflare\.com' | tail -1 || true)
  [[ -n $URL ]] && break
  sleep 1
done
if [[ -z $URL ]]; then
  echo "The tunnel started but printed no link yet. Check: docker logs $NAME" >&2
  exit 1
fi

echo "Public link: $URL"
