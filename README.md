# e-Journey

e-Journey (also referred to as Travel-Plan in the deployment configuration) is
a travel discovery and administration application. It combines an Angular
client with Spring Boot services for user accounts and travel listings, with a
Spring Cloud Gateway as the API entry point.

## What the application includes

- Public travel listing and an Angular home page.
- User registration, sign-in, and profile pages.
- A role-protected administration area for managing travel listings and users.
- JWT-based authentication, Redis-backed gateway rate limiting, and health and
  Prometheus metrics endpoints.
- Local Docker Compose and a single-node k3s development deployment.

Both the local Docker Compose stack and the k3s development deployment include
booking and payment services, Elasticsearch travel search, and Neo4j
recommendations. The k3s deployment also includes Kafka, which carries booking
events from the booking service to the travel service.

## Architecture

```text
Angular client
     │
     ▼
Spring Cloud Gateway ───── Redis
     ├── User service ───── PostgreSQL (user_db)
     ├── Travel service ─── PostgreSQL (travel_db), Neo4j, Elasticsearch, Kafka
     ├── Booking service ── PostgreSQL (booking_db), Kafka
     └── Payment service ── PostgreSQL (payment_db), booking service

Development infrastructure also provides Jenkins, SonarQube, and a single-node
k3s cluster. These are development configurations, not production deployments.
```

The gateway runs on port `8089` and forwards API requests to the user and
travel services. The Angular client runs on port `4200`. For Kubernetes
development, Traefik exposes the frontend and gateway through port `8088`.

## Example workflow: Ali discovers and books Rabat

The examples use fake IDs and representative data. Search is public;
recommendations, bookings, and payments require Ali's JWT. Set `API` to
`http://localhost:8089` for the local Compose gateway or
`https://travel-plan.local:8443` for the k3s ingress.

### 1. Search for a trip

Ali searches for “discover Rabat” in the frontend. The gateway forwards the
request to the travel service:

```bash
API="http://localhost:8089"
curl --get "$API/api/v1/places/search" \
  --data-urlencode "q=discover rabat" \
  --data-urlencode "limit=5"
```

In the traveler dashboard, each input change is debounced for 250 ms and
queries shorter than two characters are not sent. The UI shows up to five
suggestions; the backend default is ten results and it caps requested limits
at twenty.

For a non-empty query, the travel service searches Elasticsearch's
`travelplan-travels` index. On its first search, it creates the index if needed
and copies the catalog from PostgreSQL; travel create/update operations keep
the search document current. The search matches titles, cities, countries,
destinations, and descriptions, weighting titles and cities more heavily. The
response is a list of travel records:

```json
[
  {
    "travelId": 42,
    "title": "Discover Rabat",
    "city": "Rabat",
    "country": "Morocco",
    "description": "Explore the old medina and the coast.",
    "imageUrl": "https://example.test/rabat.jpg",
    "duration": 3,
    "destinations": ["Rabat", "Kasbah of the Udayas"],
    "startDate": "2027-05-10",
    "endDate": "2027-05-13",
    "accommodation": "Hotel",
    "transportation": "Train",
    "paymentMethod": "PAYPAL",
    "priceMad": 1200.00,
    "createdByUserId": 8,
    "itinerary": []
  }
]
```

An empty `q` returns the catalog from PostgreSQL instead of searching
Elasticsearch. The frontend can load the selected trip's details with
`GET /api/v1/places/travels/42`.

### What Elasticsearch and Lucene do for this search

Elasticsearch stores and searches the travel documents; Apache Lucene is the
search/indexing engine underneath each Elasticsearch shard. The travel service
uses the index `travelplan-travels`, with each document ID set to its
`travelId`. The service creates the index the first time a non-empty search
runs, copies the PostgreSQL catalog into it, and then indexes travel changes
when they are created or updated.

On the first search, the app creates the index with this request (normally,
you do not need to create it yourself):

```bash
curl -X PUT "http://localhost:9200/travelplan-travels" \
  -H "Content-Type: application/json" \
  -d '{
    "settings": {
      "analysis": {
        "analyzer": {
          "travel_autocomplete": {
            "tokenizer": "standard",
            "filter": ["lowercase", "asciifolding"]
          }
        }
      }
    },
    "mappings": {
      "properties": {
        "title": {"type": "search_as_you_type"},
        "city": {"type": "search_as_you_type"},
        "country": {"type": "search_as_you_type"},
        "description": {"type": "search_as_you_type"},
        "destinations": {"type": "search_as_you_type"}
      }
    }
  }'
```

The first successful create returns an acknowledgement such as:

```json
{"acknowledged": true, "shards_acknowledged": true, "index": "travelplan-travels"}
```

`search_as_you_type` creates the root text field plus generated subfields. Its
default `max_shingle_size` is 3:

- The root field indexes individual analyzed words (unigrams).
- `title._2gram` indexes shingles of **two adjacent words**; for
  `Discover Rabat and the Coast`, examples include `discover rabat` and
  `rabat and`.
- `title._3gram` indexes shingles of **three adjacent words**, such as
  `discover rabat and` and `rabat and the`.
- `title._index_prefix` is generated to index prefixes of shingles so prefix
  lookups can be fast. Elasticsearch can use it internally when querying the
  root or shingle fields.

Here, “2-gram” and “3-gram” count words/tokens, **not characters**. The
standard analyzer turns `Discover Rabat` into lowercase tokens `discover` and
`rabat`. If Ali is still typing `discover rab`, the `bool_prefix` query treats
the last token (`rab`) as a prefix and can match `rabat`. Shingles help rank
the words when they appear together in the same order. The query can still
match terms in different orders; it is not a strict phrase-only search.

The travel service indexes a whole `TravelResponse` as the document source.
For example, its write for travel ID `42` is equivalent to:

```bash
curl -X PUT "http://localhost:9200/travelplan-travels/_doc/42" \
  -H "Content-Type: application/json" \
  -d '{
    "travelId": 42,
    "title": "Discover Rabat",
    "city": "Rabat",
    "country": "Morocco",
    "description": "Explore the medina and the coast.",
    "imageUrl": "https://example.test/rabat.jpg",
    "duration": 3,
    "destinations": ["Rabat", "Kasbah of the Udayas"],
    "startDate": "2027-05-10",
    "endDate": "2027-05-13",
    "accommodation": "Hotel",
    "transportation": "Train",
    "paymentMethod": "PAYPAL",
    "priceMad": 1200.00,
    "createdByUserId": 8,
    "itinerary": []
  }'
```

Elasticsearch acknowledges the write and stores the document under ID `42`.
The Java service does this automatically for each travel, using
`travelId` as `_id`. A write response includes the index, document ID, and
result (for example, `"result": "created"` for a new ID or `"updated"` when
that travel ID already exists).

For comparison, this is the Elasticsearch query the travel service sends for
`q=discover rab&limit=5` (the local Compose stack exposes Elasticsearch on
port 9200):

```bash
curl -X POST "http://localhost:9200/travelplan-travels/_search" \
  -H "Content-Type: application/json" \
  -d '{
    "size": 5,
    "query": {
      "multi_match": {
        "query": "discover rab",
        "type": "bool_prefix",
        "fields": [
          "title^4", "title._2gram", "title._3gram",
          "city^3", "city._2gram", "city._3gram",
          "country^2", "country._2gram", "country._3gram",
          "destinations^2", "destinations._2gram",
          "description"
        ]
      }
    }
  }'
```

The `^` values boost matches: title is strongest (`^4`), then city (`^3`),
then country and destinations (`^2`); description has no extra boost. A
representative Elasticsearch response contains hits and the stored source:

```json
{
  "hits": {
    "hits": [
      {
        "_index": "travelplan-travels",
        "_id": "42",
        "_score": 4.2,
        "_source": {
          "travelId": 42,
          "title": "Discover Rabat",
          "city": "Rabat",
          "country": "Morocco",
          "description": "Explore the medina and the coast.",
          "destinations": ["Rabat"],
          "priceMad": 1200.00
        }
      }
    ]
  }
}
```

Lucene builds an **inverted index**: instead of scanning every travel's text,
it looks up analyzed terms and their matching document IDs (and positions,
which help with word order and shingles). It also maintains scoring data. The
original JSON is retained by Elasticsearch as `_source`; the travel service
reads each hit's `_source`, converts it to a `TravelResponse`, and returns a
plain JSON array to the client (not the Lucene/Elasticsearch score or hit
metadata). Lucene writes searchable data in segments and merges segments as
the index changes.

One implementation detail: index settings declare an analyzer called
`travel_autocomplete` with lowercase and ASCII-folding filters, but the
mapping does not attach it to the fields. These fields therefore use the
default standard analyzer; the declared custom analyzer is currently unused.
See Elastic's [`search_as_you_type`](https://www.elastic.co/docs/reference/elasticsearch/mapping-reference/search-as-you-type)
and [`multi_match`](https://www.elastic.co/docs/reference/query-languages/query-dsl/query-dsl-multi-match-query)
documentation for the field and query behavior.

### 2. Show personalized recommendations

When Ali is signed in, the client can request recommendations:

```bash
TOKEN="<Ali's JWT>"
curl "$API/api/v1/places/recommendations?limit=6" \
  -H "Authorization: Bearer $TOKEN"
```

Recommendations are not generated from the current search text. The travel
service asks Neo4j for candidate trips based on Ali's **confirmed** bookings:
it adds 2 points for a matching city and 1 point each for matching country,
duration, and payment method. It excludes trips Ali has booked and returns
available trips with either no departure date recorded or a future departure
date, provided the score is at least 2. (A booking still requires a departure
date.) A new user, or one without a confirmed booking, can receive `[]`.
When matches exist, the response is a list of the same travel records returned
by search.
Booking events reach Neo4j asynchronously through the booking outbox and
Kafka, so a newly confirmed trip may take a short time to affect
recommendations.

### 3. Create a booking

After Ali chooses and books a trip, the client sends the travel ID:

```bash
curl -X POST "$API/api/v1/bookings" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"travelId":42}'
```

The booking service asks the travel service for current trip details, checks
the departure cutoff, saves the booking in PostgreSQL as `PENDING_PAYMENT`,
and writes a booking event to its outbox. A representative response is:

```json
{
  "id": 501,
  "travelId": 42,
  "userId": 17,
  "travelTitle": "Discover Rabat",
  "paymentMethod": "PAYPAL",
  "departureDate": "2027-05-10",
  "priceMad": 1200.00,
  "managerId": 8,
  "status": "PENDING_PAYMENT",
  "feedbackSubmitted": false,
  "createdAt": "2026-11-28T16:00:00Z"
}
```

The outbox publisher sends the event to Kafka; the travel service consumes it
to create or update the traveler, booking, and trip relationships in Neo4j.
The recommendation query only uses bookings after their status becomes
`CONFIRMED`.

### 4. Create and approve PayPal checkout

The client creates a payment order for that booking. It can pass the provider
explicitly or omit it to use the booking's payment method:

```bash
curl -X POST "$API/api/v1/payments/orders" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"bookingId":501,"provider":"PAYPAL","restart":false}'
```

The payment service verifies that the booking belongs to Ali and is awaiting
payment, then creates a PayPal order. The default conversion is 10 MAD to 1
USD, so this 1,200 MAD trip is sent to PayPal as 120.00 USD. The response
includes the provider's approval link:

```json
{
  "paymentId": 7001,
  "bookingId": 501,
  "travelId": 42,
  "managerId": 8,
  "amount": 120.00,
  "amountMad": 1200.00,
  "madPerUsdRate": 10,
  "currency": "USD",
  "providerOrderId": "PAYPAL_ORDER_EXAMPLE",
  "provider": "PAYPAL",
  "status": "CREATED",
  "approvalUrl": "https://www.sandbox.paypal.com/checkoutnow?token=PAYPAL_ORDER_EXAMPLE"
}
```

The browser sends Ali to `approvalUrl`. PayPal returns him to the frontend
with its order token. Returning to the site is not proof of payment: the
frontend checks that the returned order belongs to this booking and asks the
payment service to capture it.

### 5. Capture and complete the booking

The frontend requests capture using the payment ID:

```bash
curl -X POST "$API/api/v1/payments/7001/capture" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{}'
```

The payment service checks the PayPal order status, captures it if approved,
and verifies the captured currency and amount match the saved payment. Only
then does it save payment status `COMPLETED` and call the booking service's
protected internal confirmation operation. The response has the same payment
shape as before, now with `"status": "COMPLETED"`:

```json
{
  "paymentId": 7001,
  "bookingId": 501,
  "travelId": 42,
  "managerId": 8,
  "amount": 120.00,
  "amountMad": 1200.00,
  "madPerUsdRate": 10,
  "currency": "USD",
  "providerOrderId": "PAYPAL_ORDER_EXAMPLE",
  "provider": "PAYPAL",
  "status": "COMPLETED",
  "approvalUrl": "https://www.sandbox.paypal.com/checkoutnow?token=PAYPAL_ORDER_EXAMPLE"
}
```

The booking changes to `CONFIRMED`; the client reloads it with:

```bash
curl "$API/api/v1/bookings/501" \
  -H "Authorization: Bearer $TOKEN"
```

The booking response now has `"status": "CONFIRMED"`; its other booking
details remain as in the booking response above.

If Ali selects Stripe instead, the same order endpoint creates a Stripe
Checkout Session and returns its checkout URL. Stripe returns the browser with
a session ID, which the client submits to
`POST /api/v1/payments/stripe/complete` with
`{"sessionId":"cs_test_EXAMPLE"}`; the payment service verifies the paid
session and confirms the booking. Provider credentials are required to make
real sandbox/live payments; the example credentials in `.env.example` are
placeholders.

## Repository layout

| Path | Purpose |
| --- | --- |
| `services/client/` | Angular client |
| `services/user-service/` | Registration, authentication, profiles, and admin user operations |
| `services/travel-service/` | Public travel listings and admin travel operations |
| `services/booking-service/` | Subscriptions, cancellation, feedback, reports, and booking history |
| `services/gateway/` | API routing, JWT security, CORS, and Redis rate limiting |
| `services/payment-service/` | PayPal and Stripe payment flows; included in Docker Compose |
| `db/` | PostgreSQL initialization scripts |
| `infrastructure/ansible/` | Provisioning and deployment automation for the development VM |
| `infrastructure/ci-platform/` | Jenkins, SonarQube, and their database Compose configuration |
| `k8s/` | Kubernetes base manifests and the development overlay |
| `scripts/` | Ansible and Vagrant installation helper scripts |
| `docker-compose.yaml` | Local PostgreSQL, Redis, Neo4j, and application stack |
| `Jenkinsfile` | CI checks, image builds, SonarQube quality gate, and deployment |
| `Vagrantfile` | Single-node k3s development VM |

## Prerequisites

For local development:

- Java 21 and Maven
- Node.js and npm
- Docker Engine and the Docker Compose v2 plugin

For the VM-based Kubernetes and CI platform, also install Vagrant, VirtualBox,
and Ansible. The Ubuntu commands below use the repository's helper scripts to
install Vagrant and Ansible locally. See the
[Ansible and k3s guide](./infrastructure/ansible/README.md) for additional
workstation and VM details.

## Configure the environment

Create a local environment file from the example and edit it before starting
the stack:

```bash
cp .env.example .env
```

Replace the example credentials with local values. Compose requires a unique
`JWT_SECRET` of at least 32 bytes and
`BOOKING_PAYMENT_CONFIRMATION_SECRET` (the same value is used by booking and
payment services). Set PostgreSQL, Redis, and Neo4j passwords as well. If you
want to test PayPal or Stripe, set that provider's credentials. Keep `.env`
private; it is ignored by Git.

The database container creates `user_db`, `travel_db`, `booking_db`, and
`payment_db` on first initialization. Its initialization script runs only when
the PostgreSQL data volume is first created. The default host port for
PostgreSQL is `5433`; set `POSTGRES_FORWARD_PORT` in `.env` to change it.

## Run locally on Ubuntu with Docker Compose

If Docker is not installed, Ubuntu's packages can provide Docker Engine and
the Compose v2 plugin:

```bash
sudo apt update
sudo apt install -y docker.io docker-compose-v2
sudo systemctl enable --now docker
sudo usermod -aG docker "$USER"
newgrp docker
docker compose version
```

If you already have Docker and Compose, skip the installation. From the
repository root, create `.env` as described above, then build and start the
backend and dependency containers:

```bash
docker compose up -d --build
docker compose ps
```

The Compose stack starts PostgreSQL, Redis, Neo4j, Kafka, Elasticsearch, the
gateway, and the user, travel, booking, and payment services. The Angular
frontend runs separately. In another terminal, from the repository root:

```bash
npm --prefix services/client ci
npm --prefix services/client start -- --host 127.0.0.1
```

Open [http://127.0.0.1:4200](http://127.0.0.1:4200). The gateway is available
at `http://localhost:8089`; Elasticsearch is available locally at
`http://localhost:9200` for development inspection. The main client routes include
`/home`, `/login`, `/register`, `/profile`, and `/admin`. The administration
route requires an administrator account.

To view logs or stop the local stack:

```bash
docker compose logs --tail=100 travel-service
docker compose down
```

`docker compose down` retains named database volumes. To deliberately erase
the local database and search data as well, run `docker compose down --volumes`.
Service and dependency host ports can be changed with the corresponding
`*_FORWARD_PORT` variables in `.env`; containers use Compose service names to
reach each other.

## Build and test

Run backend verification for all five services from the repository root:

```bash
mvn -B -f services/gateway/pom.xml clean verify
mvn -B -f services/user-service/pom.xml clean verify
mvn -B -f services/travel-service/pom.xml clean verify
mvn -B -f services/booking-service/pom.xml clean verify
mvn -B -f services/payment-service/pom.xml clean verify
```

Build and test the Angular client:

```bash
npm --prefix services/client ci
npm --prefix services/client run build
npm --prefix services/client test -- --watch=false --code-coverage
```

The Angular test command writes an LCOV report to
`services/client/coverage/client/lcov.info`, which is imported by the
SonarQube analysis.

The CI pipeline runs the backend Maven verifications and Angular tests, builds
the application images, checks the SonarQube quality gate, and deploys
successful `main` builds. See the
[CI platform guide](./infrastructure/ci-platform/README.md) for Jenkins setup
and pipeline details.

## Run in a Vagrant VM with Ansible (k3s)

This is the VM-based alternative to local Docker Compose. Vagrant creates the
VirtualBox VM, and Ansible runs on the Ubuntu workstation to install k3s and
deploy the application inside that VM. The single-node cluster runs in the
VirtualBox VM defined by
[`Vagrantfile`](./Vagrantfile). It deploys the frontend, gateway, user, travel,
booking, and payment services, plus PostgreSQL, Redis, Neo4j, Kafka,
Elasticsearch, Traefik ingress, and CPU-based HPAs.

### 1. Prepare local tools, HTTPS, and secrets

The Bash scripts and Ansible commands below are intended for an Ubuntu
workstation. Run all commands from the repository root. Install VirtualBox
and the script prerequisites first:

```bash
sudo apt update
sudo apt install -y virtualbox curl unzip openssl python3 python3-venv libnss3-tools
```

The Vagrant helper installs Vagrant for Linux x86_64. If using a different
Ubuntu architecture or a preinstalled Vagrant, skip that helper.

Install the local Ansible and Vagrant helpers if they are not already
installed, then add the user-local tools to the current shell's path:

```bash
bash scripts/install-ansible.sh
bash scripts/install-vagrant.sh
export PATH="$HOME/.local/bin:$PATH"
ansible --version
vagrant --version
```

The HTTPS script creates a local development CA and the certificate/key that
Vagrant mounts into the VM. Create these files **before** starting the VM:

```bash
bash scripts/https.sh
```

Map the development hostname to the local machine by adding this line to
`/etc/hosts`:

```text
127.0.0.1 travel-plan.local
```

The script adds the CA to the NSS certificate database when `certutil` is
available. To trust it in Ubuntu's system certificate store as well:

```bash
sudo install -m 0644 "$HOME/.local/share/mkcert/rootCA.pem" \
  /usr/local/share/ca-certificates/travel-plan-local-ca.crt
sudo update-ca-certificates
```

Never share or commit `rootCA-key.pem` or `travel-plan-key.pem`.

Create and edit the ignored local environment file:

```bash
cp .env.example .env
$EDITOR .env
```

Set real, unique local values for `JWT_SECRET`, `POSTGRES_USER`,
`POSTGRES_PASSWORD`, `REDIS_PASSWORD`, `NEO4J_PASSWORD`, and
`BOOKING_PAYMENT_CONFIRMATION_SECRET`. The deploy playbook requires all six.
Set `PAYPAL_CLIENT_ID` and `PAYPAL_CLIENT_SECRET` for PayPal sandbox checkout,
and/or `STRIPE_SECRET_KEY` for Stripe. Keep `.env` private.

### 2. Create the VM and install k3s

Keep these exports in the same Bash session for every Ansible command.
`PROJECT_ROOT` must be the absolute path to this checkout: the inventory uses
it to find Vagrant's SSH private key.

```bash
export PROJECT_ROOT="$(pwd)"
export ANSIBLE_CONFIG="$PROJECT_ROOT/ansible.cfg"
ansible-galaxy collection install -r "$PROJECT_ROOT/infrastructure/ansible/requirements.yml"

vagrant up k3s-server
ansible -i "$PROJECT_ROOT/infrastructure/ansible/inventories/dev/hosts.yml" \
  k3s_server -m ping

ansible-playbook -i "$PROJECT_ROOT/infrastructure/ansible/inventories/dev/hosts.yml" \
  "$PROJECT_ROOT/infrastructure/ansible/playbooks/install-k3s.yml"
ansible-playbook -i "$PROJECT_ROOT/infrastructure/ansible/inventories/dev/hosts.yml" \
  "$PROJECT_ROOT/infrastructure/ansible/playbooks/configure-k3s.yml"
```

The install playbook installs Docker for image builds and the configured k3s
version inside the VM, waits for the node to be ready, and sets
`vm.max_map_count=262144` for Elasticsearch. The configure playbook prepares
the Vagrant user's kubectl config and creates the `travel-plan` namespace and
HTTPS Secret from the host-mounted certificate.

### 3. Deploy and validate the application

```bash
ansible-playbook -i "$PROJECT_ROOT/infrastructure/ansible/inventories/dev/hosts.yml" \
  "$PROJECT_ROOT/infrastructure/ansible/playbooks/deploy-app.yml"
ansible-playbook -i "$PROJECT_ROOT/infrastructure/ansible/inventories/dev/hosts.yml" \
  "$PROJECT_ROOT/infrastructure/ansible/playbooks/validate-cluster.yml"

vagrant ssh k3s-server -- sudo k3s kubectl -n travel-plan get pods,services,ingress,pvc
```

`deploy-app.yml` reads the root `.env` on the workstation, applies the
application Secret without writing its values to the VM, builds/imports the
frontend and service images, applies `k8s/overlays/dev`, creates the
application PostgreSQL databases, and waits for database, broker, search, and
application workloads to become ready. `validate-cluster.yml` checks the node,
namespace resources, and Ingress. When they are ready, open
[`https://travel-plan.local:8443`](https://travel-plan.local:8443).

To stop the VM while preserving its data, run `vagrant halt k3s-server`; start
it again with `vagrant up k3s-server`. `vagrant destroy k3s-server` deletes
the VM and its cluster data. For Jenkins and SonarQube setup, see the
[CI platform guide](./infrastructure/ci-platform/README.md). For additional
Kubernetes details, see the [Ansible guide](./infrastructure/ansible/README.md)
and [Kubernetes guide](./k8s/README.md).

## Service endpoints

| Service | Local address |
| --- | --- |
| Angular client | http://127.0.0.1:4200 |
| User service | http://localhost:8081 |
| Travel service | http://localhost:8082 |
| API gateway | http://localhost:8089 |
| Gateway health | http://localhost:8090/actuator/health |
| PostgreSQL | localhost:5433 |
| Redis | localhost:6379 |
| Neo4j browser | http://localhost:7474 |

The gateway and backend services expose health and Prometheus endpoints through
Spring Boot Actuator. The gateway health endpoint is published on port `8090`.

## Security notes

- Treat `.env`, JWT signing secrets, and deployment credentials as secrets; do
  not commit them.
- The default administrator credentials and example environment values are
  only for local development. Replace them before using a shared environment.
- The supplied Vagrant, Kubernetes, and CI setup is a development environment,
  not a production-hardened deployment. Review its credentials, network
  exposure, storage, and TLS configuration before adapting it for production.

## Copyright

Copyright © Louhab Ali && Ismail Ichi.