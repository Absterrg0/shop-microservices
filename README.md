# Shop microservices

An e-commerce backend split into Spring Boot microservices. Customers register, browse a catalog and place orders. Placing an order checks prices, reserves stock, stores the order and emails a confirmation.

Stack: Java 25, Spring Boot 4.2, Spring Cloud 2026.0 (Gateway, Eureka, LoadBalancer, CircuitBreaker), Spring Security 7, PostgreSQL 17 with Flyway, Apache Kafka 4.4, Redis, Resilience4j, Micrometer with Prometheus and Zipkin, Docker Compose and Kubernetes.

## Architecture

```mermaid
flowchart LR
    client([Client]) -->|HTTPS + JWT| gw[api-gateway :8080]
    gw -->|rate limits| redis[(Redis)]
    gw --> auth[auth-service :8081]
    gw --> product[product-service :8082]
    gw --> inventory[inventory-service :8083]
    gw --> order[order-service :8084]
    gw --> notification[notification-service :8085]

    order -->|"GET /api/products/by-ids"| product
    order -->|"POST reservations / release"| inventory
    order -->|"client-credentials token"| auth
    order -->|"outbox relay: order-events"| kafka[(Kafka)]
    kafka --> notification
    notification -->|SMTP| mail[Mailpit]

    auth --- authdb[(authdb)]
    product --- productdb[(productdb)]
    inventory --- inventorydb[(inventorydb)]
    order --- orderdb[(orderdb)]
    notification --- notificationdb[(notificationdb)]

    eureka[discovery-server :8761]
    gw -.->|service lookup| eureka
    order -.->|service lookup| eureka
```

| Service | Port | Owns | Responsibility |
| --- | --- | --- | --- |
| discovery-server | 8761 | | Eureka registry. Every service registers here and looks up the others by name. |
| api-gateway | 8080 | | The only public entry point. Routes `/api/**`, checks JWTs, rate-limits, applies circuit breakers. |
| auth-service | 8081 | `authdb` | Registration and login. Issues RS256 JWTs, publishes the public key as JWKS, runs the client-credentials grant for services. |
| product-service | 8082 | `productdb` | Product catalog. Reads are public, writes need the ADMIN role. |
| inventory-service | 8083 | `inventorydb` | Stock levels and per-order reservations. Reservations need the SERVICE role. |
| order-service | 8084 | `orderdb` | Places and cancels orders. Calls product and inventory services, publishes events to Kafka through an outbox. |
| notification-service | 8085 | `notificationdb` | Consumes order events and emails the customer. |
| common (library) | | | Event contracts, the shared resource-server security config, RFC 9457 error handling. |

## Technical implementation

### Database

Each service owns one PostgreSQL database and one database role (database-per-service). The init script in [infra/postgres/init-databases.sh](infra/postgres/init-databases.sh) creates `authdb`, `productdb`, `inventorydb`, `orderdb` and `notificationdb`, each owned by its own role, and revokes public access. A service cannot read another service's tables; it has to call that service's API. The local stack runs the five databases in one Postgres container to save memory. In production each service would point `DB_URL` at its own instance or managed database without code changes.

Flyway owns the schema. Migrations live in each service's `src/main/resources/db/migration`, and Hibernate runs with `ddl-auto: validate`, so the application fails at startup if the entities and the schema disagree. `open-in-view` is off, so no database connection stays open while a response renders.

Data integrity rules the database itself enforces:

- `CHECK` constraints keep prices positive and stock non-negative.
- Unique constraints back up the application checks for usernames, emails, SKUs, `(user_id, idempotency_key)` on orders and `event_id` on notifications, so concurrent requests cannot create duplicates.
- Products and orders carry a `@Version` column for optimistic locking.
- inventory-service locks the stock rows of an order with `SELECT ... FOR UPDATE`, in product-id order so two orders for the same products cannot deadlock. A reservation is all or nothing.

Prices on an order are copied from the catalog at the moment it is placed, so a later price change does not alter past orders.

### Cross-service communication

**Synchronous (HTTP).** order-service calls product-service and inventory-service through declarative HTTP interface clients ([ProductClient](order-service/src/main/java/com/example/shop/order/client/ProductClient.java), [InventoryClient](order-service/src/main/java/com/example/shop/order/client/InventoryClient.java)) registered with `@ImportHttpServices`. Each client group is named after a Eureka service id, and Spring Cloud LoadBalancer resolves `http://inventory-service` to a live instance on every call. Connect and read timeouts are 2 s and 3 s.

**Asynchronous (Kafka).** Order changes become events on the `order-events` topic, keyed by order id so all events for one order land on one partition in order. The payload is JSON and an `eventType` header names the type, so consumers do not depend on producer class names.

order-service writes events with the **transactional outbox** pattern. The order row and its event row are written in the same database transaction, and [OutboxRelay](order-service/src/main/java/com/example/shop/order/outbox/OutboxRelay.java) publishes pending rows to Kafka every 500 ms. An event is published if and only if the order change committed, and a Kafka outage delays notifications instead of losing them. The relay uses `FOR UPDATE SKIP LOCKED`, so several order-service replicas can run it at once. The `outbox.pending` gauge shows the backlog.

**Placing an order** is a small saga:

1. Fetch current prices for all items from product-service in one batch call. Unknown or inactive products get 422.
2. Reserve stock in inventory-service under a new order id. Not enough stock gets 409.
3. In one local transaction, save the order and an `OrderPlaced` outbox event.
4. If step 3 fails, release the reservation (compensation) and return the original error.

Remote calls happen outside the database transaction, so a slow dependency never holds a database connection.

### Resilience

| Mechanism | Where | What it does |
| --- | --- | --- |
| Timeouts | order-service HTTP clients, gateway | 2 s connect and 3 s read per call; the gateway gives up after 5 s (15 s for orders). Nothing waits forever. |
| Retry with exponential backoff | order-service (Resilience4j), gateway (GET only) | 3 attempts at 200 ms, then 400 ms. Only for timeouts, connection errors and 5xx. 4xx is never retried. |
| Circuit breaker | order-service per dependency, gateway per route | Opens when half of the last 20 calls fail or are slow; for 15 s calls fail fast with 503 instead of piling up, then a few trial calls probe recovery. |
| Bulkhead | order-service per dependency | At most 25 concurrent calls to each dependency, so one slow service cannot take all request threads. |
| Fallbacks | order-service, gateway | Failures become a clear 503 problem detail ("inventory-service is unavailable (circuit open)") instead of a stack trace or a hang. Business errors such as 409 pass through unchanged. |
| Idempotent operations | inventory-service, order-service | Reservations are keyed by order id, so retrying reserve or release is safe. Clients may send `Idempotency-Key` on `POST /api/orders`; a repeated key returns the original order with 200. |
| Rate limiting | gateway (Redis token bucket) | 5 requests/s per IP on `/api/auth/**` against credential stuffing, 10 requests/s per user on orders. Excess requests get 429. |
| Transactional outbox | order-service | Events survive a Kafka outage and are sent once Kafka is back. |
| Consumer retries and DLT | notification-service | A failing event is retried 4 times with exponential backoff (1, 2, 4, 8 s), then moved to `order-events.DLT` so it cannot block the partition. Malformed JSON goes to the DLT at once. |
| Idempotent consumer | notification-service | Kafka delivers at least once. Each event id is stored with a unique constraint, so a redelivered event sends no second email. |
| Health probes and graceful shutdown | all services | Liveness and readiness endpoints for Docker and Kubernetes; in-flight requests finish before a pod stops. |

The order of the Resilience4j annotations matters. Retry is the outer layer, the circuit breaker sits inside it, and the fallback is on Retry ([ProductCatalog](order-service/src/main/java/com/example/shop/order/client/ProductCatalog.java)). Every attempt counts towards the breaker, and once it opens the retry stops at once because `CallNotPermittedException` is not retryable.

### Security

- **Authentication.** auth-service hashes passwords with BCrypt and issues JWTs signed with RS256. The public key is published at `/.well-known/jwks.json`. Tokens last 1 hour and carry `sub`, `uid`, `email`, `roles`, `iss` and `aud`.
- **No shared secret between services.** The gateway and every service download the public key from JWKS and verify signature, expiry, issuer and audience themselves. Only auth-service holds the private key.
- **Defence in depth.** The gateway rejects bad tokens first, and each service checks the token again. A request that reaches a service from inside the network without going through the gateway is still rejected.
- **Authorization.** Roles map to Spring Security authorities and are enforced with `@PreAuthorize`. USER places and views their own orders; ADMIN manages products and stock and can see any order; SERVICE is for service-to-service calls only. A user asking for someone else's order gets 404, so order ids cannot be probed.
- **Service-to-service identity.** order-service authenticates to inventory-service with its own token, obtained from auth-service's OAuth 2.0 client-credentials endpoint (`/oauth2/token`) and cached until it expires. The reservation endpoints require the SERVICE role, so a customer cannot reserve stock directly. The gateway does not route `/oauth2/token`.
- **Login hardening.** Unknown users and wrong passwords return the same message after the same amount of work (a dummy hash comparison), so attackers cannot find valid usernames. The gateway rate-limits login per IP.
- **Secrets.** No secret is in source control. Passwords and the client secret come from `.env` (Compose) or a Kubernetes Secret. In Kubernetes, auth-service loads a fixed RSA key pair from a mounted Secret so replicas share it. Without one it generates a key at startup and logs a warning.
- **Input validation.** Bean Validation on every request body. Errors come back as RFC 9457 problem details with per-field messages.
- **Network.** Only the gateway publishes a port. In Kubernetes, NetworkPolicies deny all inbound traffic except to the gateway, containers run as non-root with a read-only root filesystem and no Linux capabilities, and the namespace enforces the `restricted` Pod Security Standard. TLS terminates at the ingress.

### Deployment

- **Container images.** One multi-stage [Dockerfile](Dockerfile) builds any service (`--build-arg SERVICE=order-service`). It caches Maven dependencies, splits the Spring Boot jar into layers so a code change rebuilds only the small application layer, and runs on a JRE image as UID 10001 with `MaxRAMPercentage=75`.
- **Docker Compose.** [docker-compose.yml](docker-compose.yml) runs everything: the seven services, Postgres, Kafka (KRaft, no ZooKeeper), Redis, Zipkin, Mailpit, Prometheus and Grafana. Health checks and `depends_on` conditions start things in order.
- **Kubernetes.** [k8s/base](k8s/base) is a Kustomize setup: Deployments with two replicas, startup, readiness and liveness probes, resource requests and limits, a `preStop` delay for graceful shutdown, HorizontalPodAutoscalers for the gateway, order and product services, a PodDisruptionBudget, NetworkPolicies, an Ingress with TLS, and dev-grade StatefulSets for Postgres and Kafka.
- **CI.** [.github/workflows/ci.yml](.github/workflows/ci.yml) builds and runs the unit tests on every push and pull request. On `main` it builds the seven images and pushes them to GitHub Container Registry as `ghcr.io/<owner>/shop-microservices/<service>:<sha>` and `:latest`.
- **Configuration.** Services follow twelve-factor config: defaults in `application.yml`, overrides from environment variables.

### Observability

- Logs carry trace and span ids. Micrometer Tracing propagates W3C trace context across HTTP calls (gateway to order-service to product and inventory) and from the outbox relay through Kafka to notification-service, and reports spans to Zipkin (http://localhost:9411). The outbox starts a new trace, because the relay publishes from a scheduled job rather than from the original request.
- Every service exposes Prometheus metrics at `/actuator/prometheus`: HTTP latency, JVM, connection pools, Kafka, circuit breaker states, and `outbox.pending`. Prometheus (http://localhost:9090) finds the targets through Eureka. HTTP latency is recorded as a histogram, so p95 and p99 can be computed.
- Grafana (http://localhost:3000) comes with Prometheus as its data source and a "Shop overview" dashboard: instances up, request rate, 5xx share, p95 latency per service, circuit breaker states, outbox backlog, JVM heap and connection pools. Anyone can view it; the admin login is `admin` with `ADMIN_PASSWORD` from `.env`.
- Health endpoints: `/actuator/health/liveness` and `/actuator/health/readiness`. order-service also reports its circuit breakers in `/actuator/health`.

## Running locally

Requirements: Docker with Compose v2 and about 6 GB of free RAM. Java 25 is only needed to build outside Docker.

```bash
cp .env.example .env          # change the passwords for anything but your own machine
docker compose up -d --build  # first build takes a few minutes
docker compose ps             # wait until every service is healthy
```

| URL | What |
| --- | --- |
| http://localhost:8080 | API gateway |
| http://localhost:8761 | Eureka dashboard |
| http://localhost:9411 | Zipkin traces |
| http://localhost:8025 | Mailpit inbox (order emails) |
| http://localhost:9090 | Prometheus |
| http://localhost:3000 | Grafana (dashboard opens on the home page) |

### Smoke test

[scripts/smoke-test.sh](scripts/smoke-test.sh) drives the whole flow through the gateway and checks every result: registration, login, role checks, order placement, idempotent replay, stock reservation and release, the Kafka notification, the email in Mailpit, cancellation and rate limiting. With `--chaos` it also stops inventory-service, checks that orders fail fast with 503, restarts it and waits for the circuit breaker to close.

```bash
./scripts/smoke-test.sh --chaos   # needs curl and jq
```

### Unit tests

```bash
./mvnw verify
```

### Trying the API

```bash
# Register and log in
curl -s -X POST localhost:8080/api/auth/register -H 'Content-Type: application/json' \
  -d '{"username":"alice","email":"alice@example.com","password":"a-long-password"}'
TOKEN=$(curl -s -X POST localhost:8080/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"alice","password":"a-long-password"}' | jq -r .accessToken)

# Browse (public) and order
curl -s localhost:8080/api/products | jq
curl -s -X POST localhost:8080/api/orders -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
  -d '{"items":[{"productId":1,"quantity":2},{"productId":5,"quantity":1}]}' | jq

# A few seconds later
curl -s localhost:8080/api/notifications/me -H "Authorization: Bearer $TOKEN" | jq
```

## API

| Method and path | Who | Description |
| --- | --- | --- |
| `POST /api/auth/register` | anyone | Create an account (role USER) |
| `POST /api/auth/login` | anyone | Exchange username and password for an access token |
| `GET /api/auth/me` | user | Current user's profile |
| `GET /api/auth/users` | ADMIN | All users |
| `GET /api/products?page=&size=` | anyone | Active products, paged |
| `GET /api/products/{id}` | anyone | One product |
| `POST /api/products` | ADMIN | Create a product |
| `PUT /api/products/{id}` | ADMIN | Update a product |
| `DELETE /api/products/{id}` | ADMIN | Deactivate a product |
| `GET /api/inventory/{productId}` | user | Stock level |
| `PUT /api/inventory/{productId}` | ADMIN | Set available stock |
| `POST /api/inventory/reservations` | SERVICE | Reserve stock for an order (internal) |
| `POST /api/inventory/reservations/{orderId}/release` | SERVICE | Release a reservation (internal) |
| `POST /api/orders` | user | Place an order; optional `Idempotency-Key` header |
| `GET /api/orders` | user | The caller's orders, newest first |
| `GET /api/orders/{id}` | owner or ADMIN | One order |
| `POST /api/orders/{id}/cancel` | owner or ADMIN | Cancel and release the stock |
| `GET /api/notifications/me` | user | The caller's notifications |

Errors use `application/problem+json` (RFC 9457) everywhere, for example:

```json
{ "type": "about:blank", "title": "Conflict", "status": 409,
  "detail": "Insufficient stock: product 3 (requested 20, available 15).", "instance": "/api/orders" }
```

## Running on minikube

[k8s/overlays/minikube](k8s/overlays/minikube) runs the same manifests on a laptop:
- It uses locally built images and one replica of each service.
- Calico enforces the network policies.
- A TLS ingress serves `nip.io` hostnames, so you don't edit `/etc/hosts`.
- It adds Prometheus, Grafana and ingresses for the dashboards.
- The autoscalers go from 1 to at most 2 replicas, so the cluster fits in laptop memory.

Requirements: Docker, minikube, kubectl, openssl, and about 7 GB of free RAM.

```bash
./scripts/minikube-up.sh                  # start minikube, create secrets, build and load images, deploy, wait
export KUBECONFIG=~/.kube/minikube.yaml   # fish: set -x KUBECONFIG ~/.kube/minikube.yaml
./scripts/minikube-smoke-test.sh --chaos  # the smoke test through the ingress
```

The script keeps minikube's credentials in `~/.kube/minikube.yaml`, so your default kubectl context does not change. It writes random passwords to `k8s/base/secrets.env` and prints the admin password at the end.

| URL | What |
| --- | --- |
| http://shop.192.168.49.2.nip.io | Demo page with a button for each technical area |
| http://shop.192.168.49.2.nip.io/api/products | API through the ingress (also over HTTPS with a self-signed certificate) |
| http://eureka.192.168.49.2.nip.io | Eureka |
| http://zipkin.192.168.49.2.nip.io/zipkin/ | Zipkin |
| http://mailpit.192.168.49.2.nip.io | Mailpit |
| http://prometheus.192.168.49.2.nip.io | Prometheus |
| http://grafana.192.168.49.2.nip.io | Grafana (admin password is `ADMIN_PASSWORD` in `k8s/base/secrets.env`) |

Run `minikube dashboard` to open the Kubernetes dashboard. `minikube stop` pauses the cluster and keeps its data. `minikube delete` removes it.

### Things that trip people up

- Run Docker Compose or minikube, not both. Each needs 3 to 5 GB of RAM. Stop one (`docker compose down` or `minikube stop`) before starting the other.
- The `nip.io` URLs work only on the machine running minikube. nip.io is just DNS that maps the name to `192.168.49.2`, minikube's private address.
- `minikube status` reports `kubeconfig: Misconfigured`. That is expected, because the script keeps its credentials in `~/.kube/minikube.yaml`. Run `minikube update-context` if you want minikube in your default kubectl config too.
- For about 30 seconds after a deploy or restart, the gateway can answer 503 while services register with Eureka. Wait and retry.
- A service may restart once or twice on the first start if it comes up before Postgres or Kafka is ready. Kubernetes and Compose restart it, and it settles on its own.
- Bind mounts carry the `:z` flag so they work on SELinux systems such as Fedora.

## Deploying to Kubernetes

```bash
./scripts/generate-jwt-keys.sh k8s/base                    # k8s/base/jwt-*.pem (gitignored)
cp k8s/base/secrets.env.example k8s/base/secrets.env      # set real passwords (gitignored)
kubectl apply -k k8s/base
kubectl -n shop get pods
```

The manifests pull `ghcr.io/absterrg0/shop-microservices/<service>:latest`, which CI publishes. The packages are private while the repository is, so either make them public or add an `imagePullSecret`. Set the real hostname in [k8s/base/ingress.yaml](k8s/base/ingress.yaml) and `CORS_ALLOWED_ORIGINS` in [k8s/base/config.yaml](k8s/base/config.yaml).

The Postgres, Kafka, Redis, Zipkin and Mailpit manifests are single-node and meant for development clusters. For production, replace them with managed services or operators (for example a managed Postgres per service, Strimzi or a managed Kafka with replication factor 3, and a real SMTP provider) and change only the connection settings.

## Project layout

```
common/                 shared events, security config, error handling
discovery-server/       Eureka
api-gateway/            Spring Cloud Gateway (WebFlux)
auth-service/           users, JWT issuing, JWKS, client-credentials endpoint
product-service/        catalog
inventory-service/      stock and reservations
order-service/          orders, HTTP clients with Resilience4j, outbox relay
notification-service/   Kafka consumer, email
infra/                  Postgres init script, Prometheus config, Grafana data source and dashboard
k8s/                    Kustomize manifests; overlays/minikube for local clusters
scripts/                smoke test, JWT key generation, minikube deploy
```

## Known limits and next steps

- If both the order write and the compensating release fail, stock stays reserved for an order that does not exist. The error is logged. A scheduled reconciliation job that releases reservations with no matching order would close this gap.
- Email is sent inside the consumer's database transaction. If the commit fails after the email went out, the retry sends the email again. A provider that accepts an idempotency key would remove the duplicate.
- Reserved stock stays reserved after an order is placed. Payment and shipping services would move it on to "sold" or release it on timeout.
- Eureka runs as one node. Run two or three peers for high availability, or replace Eureka with Kubernetes service discovery when deploying only to Kubernetes.
