#!/usr/bin/env bash
# End-to-end check of the running stack, driven through the API gateway like a real client.
#
#   docker compose up -d --build
#   ./scripts/smoke-test.sh            # functional checks
#   ./scripts/smoke-test.sh --chaos    # also stops inventory-service to exercise the circuit breaker
#
# Against minikube, scripts/minikube-smoke-test.sh sets the URLs and the chaos commands below.
#
# Needs curl and jq.
set -euo pipefail

BASE=${BASE_URL:-http://localhost:8080}
MAILPIT=${MAILPIT_URL:-http://localhost:8025}
ADMIN_USER=${ADMIN_USERNAME:-admin}
ADMIN_PASS=${ADMIN_PASSWORD:-admin-dev-password}
CHAOS=${1:-}
STOP_INVENTORY=${STOP_INVENTORY:-docker compose stop inventory-service}
START_INVENTORY=${START_INVENTORY:-docker compose start inventory-service}

TMP=$(mktemp)
trap 'rm -f "$TMP"' EXIT
STATUS=""
RESP=""

pass() { printf '  ok    %s\n' "$1"; }
fail() { printf '  FAIL  %s\n' "$1" >&2; exit 1; }
section() { printf '\n== %s\n' "$1"; }

# call METHOD PATH TOKEN BODY [extra curl args...]   sets STATUS and RESP
call() {
  local method=$1 path=$2 token=$3 body=$4
  shift 4
  local args=(-s -o "$TMP" -w '%{http_code}' -X "$method" -H 'Accept: application/json')
  [[ -n $token ]] && args+=(-H "Authorization: Bearer $token")
  [[ -n $body ]] && args+=(-H 'Content-Type: application/json' -d "$body")
  STATUS=$(curl "${args[@]}" "$@" "$BASE$path" || echo 000)
  RESP=$(cat "$TMP")
}

expect() {
  if [[ $STATUS == "$1" ]]; then pass "$2 ($STATUS)"; else fail "$2: expected $1, got $STATUS: $RESP"; fi
}

# wait_for DESCRIPTION SECONDS COMMAND...   retries COMMAND every 2 s until it succeeds
wait_for() {
  local description=$1 seconds=$2
  shift 2
  local deadline=$((SECONDS + seconds))
  until "$@"; do
    if ((SECONDS >= deadline)); then fail "timed out after ${seconds}s waiting for: $description"; fi
    sleep 2
  done
  pass "$description"
}

login() {
  call POST /api/auth/login "" "{\"username\":\"$1\",\"password\":\"$2\"}"
  [[ $STATUS == 200 ]] || fail "login as $1: $STATUS $RESP"
  jq -r .accessToken <<<"$RESP"
}

RUN=$(date +%s)
ALICE="alice$RUN"
BOB="bob$RUN"
PASSWORD="correct-horse-$RUN"

section "Startup"
catalog_ready() { call GET /api/products "" ""; [[ $STATUS == 200 ]]; }
wait_for "gateway routes to product-service" 300 catalog_ready

section "Catalog is public"
call GET "/api/products?size=50" "" ""
expect 200 "anonymous user lists products"
[[ $(jq '.totalElements' <<<"$RESP") -ge 5 ]] && pass "seeded products present" || fail "expected seeded products: $RESP"

section "Authentication"
call POST /api/orders "" '{"items":[{"productId":1,"quantity":1}]}'
expect 401 "placing an order without a token is rejected"
call POST /api/auth/register "" "{\"username\":\"$ALICE\",\"email\":\"$ALICE@example.com\",\"password\":\"$PASSWORD\"}"
expect 201 "register $ALICE"
call POST /api/auth/register "" "{\"username\":\"$ALICE\",\"email\":\"other$RUN@example.com\",\"password\":\"$PASSWORD\"}"
expect 409 "duplicate username is rejected"
call POST /api/auth/register "" "{\"username\":\"x$RUN\",\"email\":\"not-an-email\",\"password\":\"short\"}"
expect 400 "invalid registration is rejected with field errors"
call POST /api/auth/register "" "{\"username\":\"$BOB\",\"email\":\"$BOB@example.com\",\"password\":\"$PASSWORD\"}"
expect 201 "register $BOB"
call POST /api/auth/login "" "{\"username\":\"$ALICE\",\"password\":\"wrong-password\"}"
expect 401 "wrong password is rejected"
ALICE_TOKEN=$(login "$ALICE" "$PASSWORD")
BOB_TOKEN=$(login "$BOB" "$PASSWORD")
ADMIN_TOKEN=$(login "$ADMIN_USER" "$ADMIN_PASS")
pass "users and admin logged in"
call GET /api/auth/me "$ALICE_TOKEN" ""
expect 200 "token works for /api/auth/me"

section "Authorization"
NEW_PRODUCT="{\"sku\":\"SMOKE-$RUN\",\"name\":\"Smoke Test Widget\",\"description\":\"created by smoke test\",\"price\":25.00}"
call POST /api/products "$ALICE_TOKEN" "$NEW_PRODUCT"
expect 403 "regular user cannot create products"
call POST /api/products "$ADMIN_TOKEN" "$NEW_PRODUCT"
expect 201 "admin creates a product"
PRODUCT_ID=$(jq -r .id <<<"$RESP")
call PUT "/api/inventory/$PRODUCT_ID" "$ADMIN_TOKEN" '{"available":3}'
expect 200 "admin sets stock to 3"
call POST /api/inventory/reservations "$ALICE_TOKEN" "{\"orderId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"lines\":[{\"productId\":1,\"quantity\":1}]}"
expect 403 "users cannot call the service-only reservation endpoint"

section "Placing an order (product + inventory + outbox + Kafka)"
orders_ready() { call GET /api/orders "$ALICE_TOKEN" ""; [[ $STATUS == 200 ]]; }
wait_for "gateway routes to order-service" 120 orders_ready
ORDER_BODY="{\"items\":[{\"productId\":1,\"quantity\":2},{\"productId\":$PRODUCT_ID,\"quantity\":1}]}"
KEY="smoke-$RUN"
call POST /api/orders "$ALICE_TOKEN" "$ORDER_BODY" -H "Idempotency-Key: $KEY"
expect 201 "order placed"
ORDER_ID=$(jq -r .id <<<"$RESP")
TOTAL=$(jq -r .total <<<"$RESP")
[[ $TOTAL == "204.98" ]] && pass "total uses catalog prices (2 x 89.99 + 25.00 = $TOTAL)" || fail "unexpected total $TOTAL"
call POST /api/orders "$ALICE_TOKEN" "$ORDER_BODY" -H "Idempotency-Key: $KEY"
expect 200 "retry with the same Idempotency-Key returns the original order"
[[ $(jq -r .id <<<"$RESP") == "$ORDER_ID" ]] && pass "same order id on replay" || fail "replay created a new order"
call GET "/api/inventory/$PRODUCT_ID" "$ALICE_TOKEN" ""
[[ $(jq -c '[.available,.reserved]' <<<"$RESP") == "[2,1]" ]] && pass "stock reserved (available 2, reserved 1)" \
  || fail "unexpected stock: $RESP"
call POST /api/orders "$ALICE_TOKEN" "{\"items\":[{\"productId\":$PRODUCT_ID,\"quantity\":5}]}"
expect 409 "ordering more than the available stock is rejected"
call POST /api/orders "$ALICE_TOKEN" '{"items":[{"productId":999999,"quantity":1}]}'
expect 422 "ordering an unknown product is rejected"
call GET "/api/orders/$ORDER_ID" "$BOB_TOKEN" ""
expect 404 "another user cannot see the order"
call GET "/api/orders/$ORDER_ID" "$ADMIN_TOKEN" ""
expect 200 "admin can see any order"

section "Asynchronous notification"
notified() {
  call GET /api/notifications/me "$ALICE_TOKEN" ""
  [[ $STATUS == 200 ]] && jq -e --arg id "$ORDER_ID" --arg t "$1" \
    'any(.[]; .orderId == $id and .type == $t)' <<<"$RESP" >/dev/null
}
wait_for "OrderPlaced notification stored" 60 notified OrderPlaced
mail_sent() {
  curl -s "$MAILPIT/api/v1/messages?limit=200" | jq -e --arg to "$ALICE@example.com" \
    'any(.messages[]; any(.To[]; .Address == $to))' >/dev/null
}
wait_for "confirmation email delivered to Mailpit" 30 mail_sent

section "Cancelling (compensation)"
call POST "/api/orders/$ORDER_ID/cancel" "$ALICE_TOKEN" ""
expect 200 "order cancelled"
[[ $(jq -r .status <<<"$RESP") == CANCELLED ]] && pass "status is CANCELLED" || fail "status: $RESP"
call GET "/api/inventory/$PRODUCT_ID" "$ALICE_TOKEN" ""
[[ $(jq -c '[.available,.reserved]' <<<"$RESP") == "[3,0]" ]] && pass "stock returned (available 3, reserved 0)" \
  || fail "unexpected stock: $RESP"
wait_for "OrderCancelled notification stored" 60 notified OrderCancelled

section "Rate limiting at the gateway"
# All 30 at once, so the burst exceeds the limit even when each request takes a slow network round trip.
LIMITED=$(seq 1 30 | xargs -P 30 -I{} curl -s -o /dev/null -w '%{http_code}\n' -X POST "$BASE/api/auth/login" \
  -H 'Content-Type: application/json' -d '{"username":"nobody","password":"guess"}' | grep -c '^429$' || true)
((LIMITED > 0)) && pass "$LIMITED of 30 rapid login attempts got 429" || fail "no request was rate-limited"

if [[ $CHAOS == "--chaos" ]]; then
  section "Resilience: inventory-service down"
  bash -c "$STOP_INVENTORY" >/dev/null
  pass "inventory-service stopped"
  sleep 2
  for i in $(seq 1 6); do
    START=$SECONDS
    call POST /api/orders "$ALICE_TOKEN" '{"items":[{"productId":2,"quantity":1}]}'
    [[ $STATUS == 503 ]] || fail "attempt $i: expected 503, got $STATUS: $RESP"
    printf '        attempt %d: 503 in %ss, detail: %s\n' "$i" $((SECONDS - START)) "$(jq -r .detail <<<"$RESP")"
  done
  pass "order-service answers 503 with a problem detail instead of hanging"
  bash -c "$START_INVENTORY" >/dev/null
  pass "inventory-service restarted"
  recovered() {
    call POST /api/orders "$ALICE_TOKEN" '{"items":[{"productId":2,"quantity":1}]}'
    [[ $STATUS == 201 ]]
  }
  wait_for "orders succeed again after recovery (circuit closes)" 240 recovered
fi

printf '\nAll checks passed.\n'
