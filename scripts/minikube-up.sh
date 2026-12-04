#!/usr/bin/env bash
# Deploys the whole system to a local minikube cluster. Safe to run again: it skips what already exists.
#
#   ./scripts/minikube-up.sh            # start minikube, create secrets, build images, deploy, wait
#   ./scripts/minikube-up.sh --no-build # redeploy without rebuilding the images
#
# kubectl uses its own kubeconfig (~/.kube/minikube.yaml) so your other clusters and your current
# context stay untouched. In your shell: export KUBECONFIG=~/.kube/minikube.yaml
set -euo pipefail
cd "$(dirname "$0")/.."

export KUBECONFIG=${SHOP_KUBECONFIG:-$HOME/.kube/minikube.yaml}
IP=192.168.49.2
DOMAIN=$IP.nip.io
OVERLAY=k8s/overlays/minikube

step() { printf '\n== %s\n' "$1"; }

step "minikube"
if ! minikube status >/dev/null 2>&1; then
  # Calico enforces NetworkPolicies; the default minikube network plugin ignores them.
  minikube start --driver=docker --cpus=6 --memory=7g --cni=calico \
    --addons=ingress,metrics-server,dashboard
fi
minikube update-context >/dev/null
if [[ $(minikube ip) != "$IP" ]]; then
  echo "minikube runs on $(minikube ip), but the overlay expects $IP." >&2
  echo "Replace $IP in $OVERLAY/*.yaml and this script, then run it again." >&2
  exit 1
fi
echo "running on $IP"

step "secrets (gitignored, created once)"
if [[ ! -f k8s/base/secrets.env ]]; then
  {
    for key in POSTGRES_PASSWORD AUTH_DB_PASSWORD PRODUCT_DB_PASSWORD INVENTORY_DB_PASSWORD \
               ORDER_DB_PASSWORD NOTIFICATION_DB_PASSWORD ORDER_SERVICE_CLIENT_SECRET; do
      echo "$key=$(openssl rand -hex 24)"
    done
    echo "ADMIN_PASSWORD=$(openssl rand -hex 12)"
  } > k8s/base/secrets.env
  chmod 600 k8s/base/secrets.env
  echo "wrote k8s/base/secrets.env with random passwords"
fi
if [[ ! -f k8s/base/jwt-private.pem ]]; then
  ./scripts/generate-jwt-keys.sh k8s/base
fi
if [[ ! -f $OVERLAY/tls.key ]]; then
  openssl req -x509 -newkey rsa:2048 -nodes -days 365 -subj "/CN=shop.$DOMAIN" \
    -addext "subjectAltName=DNS:*.$DOMAIN" \
    -keyout "$OVERLAY/tls.key" -out "$OVERLAY/tls.crt" 2>/dev/null
  echo "wrote a self-signed certificate for *.$DOMAIN"
fi

if [[ ${1:-} != "--no-build" ]]; then
  step "images (built with local Docker, then copied into minikube; nothing is pushed)"
  # minikube runs containerd, so the images are built here and loaded rather than built through docker-env.
  docker compose build
  # ops-service only runs in Kubernetes, so docker-compose.yml does not build it.
  docker build -q --build-arg SERVICE=ops-service -t shop/ops-service:latest . >/dev/null
  for svc in discovery-server api-gateway auth-service product-service inventory-service \
             order-service notification-service ops-service; do
    echo "loading shop/$svc"
    minikube image load --overwrite "shop/$svc:latest"
  done
fi

step "deploy"
kubectl apply -k "$OVERLAY"
# Pick up freshly built images even when the manifests did not change.
kubectl -n shop rollout restart deployment discovery-server api-gateway auth-service product-service \
  inventory-service order-service notification-service ops-service >/dev/null

step "waiting for every pod (first start takes 2 to 4 minutes)"
kubectl -n shop rollout status statefulset/postgres --timeout=5m
kubectl -n shop rollout status statefulset/kafka --timeout=5m
for d in $(kubectl -n shop get deploy -o name); do
  kubectl -n shop rollout status "$d" --timeout=8m
done
kubectl -n shop get pods -o wide

ADMIN_PASSWORD=$(grep '^ADMIN_PASSWORD=' k8s/base/secrets.env | cut -d= -f2-)
cat <<EOF

Ready.
  Demo page     http://shop.$DOMAIN/
  API gateway   http://shop.$DOMAIN/api/products   (also https, self-signed)
  Zipkin        http://shop.$DOMAIN/zipkin/
  Mailpit       http://shop.$DOMAIN/mailpit/
  Prometheus    http://shop.$DOMAIN/prometheus/
  Eureka        http://eureka.$DOMAIN
  Public link   ./scripts/public-link.sh
  Admin login   admin / $ADMIN_PASSWORD

  export KUBECONFIG=~/.kube/minikube.yaml   # bash, or: set -x KUBECONFIG ~/.kube/minikube.yaml  (fish)
  ./scripts/minikube-smoke-test.sh --chaos
EOF
