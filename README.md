# VyaparSetu Backend

Spring Boot REST backend for a multi-admin, multi-retailer application.

## Stack
- Java 21, Spring Boot 3.5.7, Maven
- PostgreSQL + Flyway migrations, accessed through Hibernate/JPA
- Spring Security + JWT access tokens
- BCrypt password hashing
- SHA-256 hashed, rotating opaque refresh tokens
- Firebase Admin SDK with a transactional notification outbox and retrying worker

## Implemented API endpoints

| Method | Endpoint | Access |
|---|---|---|
| POST | `/api/v1/setup/bootstrap-admin` | One-time bootstrap secret |
| POST | `/api/v1/admin/admins` | ADMIN |
| POST | `/api/v1/auth/login` | Public |
| POST | `/api/v1/auth/refresh` | Public |
| POST | `/api/v1/auth/logout` | Public |
| POST | `/api/v1/devices/tokens` | Authenticated |
| GET | `/api/v1/devices/tokens` | Authenticated |
| DELETE | `/api/v1/devices/tokens/{id}` | Authenticated |
| GET | `/api/v1/notifications?limit=&offset=&unreadOnly=` | ADMIN, RETAILER |
| PATCH | `/api/v1/notifications/{notificationId}/read` | ADMIN, RETAILER |
| PATCH | `/api/v1/notifications/read-all` | ADMIN, RETAILER |
| POST | `/api/v1/admin/announcements` | ADMIN |
| GET | `/api/v1/categories` | Authenticated |
| GET | `/api/v1/products` | Authenticated |
| GET | `/api/v1/admin/categories` | ADMIN |
| POST | `/api/v1/admin/categories` | ADMIN |
| PUT | `/api/v1/admin/categories/{id}` | ADMIN |
| DELETE | `/api/v1/admin/categories/{id}` | ADMIN |
| POST | `/api/v1/admin/products` | ADMIN |
| PUT | `/api/v1/admin/products/{id}` | ADMIN |
| DELETE | `/api/v1/admin/products/{id}` | ADMIN |
| POST | `/api/v1/admin/retailers` | ADMIN |
| GET | `/api/v1/admin/retailers` | ADMIN |
| PUT | `/api/v1/admin/retailers/{retailerId}` | ADMIN |
| DELETE | `/api/v1/admin/retailers/{retailerId}` | ADMIN |
| PATCH | `/api/v1/admin/retailers/{retailerId}/reactivate` | ADMIN |
| POST | `/api/v1/retailer/orders` | RETAILER |
| GET | `/api/v1/retailer/orders` | RETAILER |
| GET | `/api/v1/admin/orders` | ADMIN |
| PATCH | `/api/v1/admin/orders/{id}/status` | ADMIN |
| POST | `/api/v1/admin/orders/{id}/payments` | ADMIN |
| GET | `/api/v1/admin/payments?retailerId=&from=&to=` | ADMIN |
| GET | `/api/v1/admin/payments/dues` | ADMIN |
| GET | `/api/v1/admin/retailers/{retailerId}/payments` | ADMIN |
| GET | `/api/v1/admin/retailers/{retailerId}/payments/dues` | ADMIN |
| POST | `/api/v1/admin/retailers/{retailerId}/payments` | ADMIN |
| GET | `/api/v1/retailer/payments?from=&to=` | RETAILER |
| GET | `/api/v1/retailer/payments/dues` | RETAILER |

## Run locally
1. Install JDK 21, Maven 3.9+ and PostgreSQL 14+.
2. Create an empty database named `vyaparsetu`.
3. Copy `.env.example` to `.env`, set strong secrets and export the values into your shell / IDE run configuration.
4. Generate JWT secret: `openssl rand -base64 48`.
5. Place the Firebase service-account JSON at
   `src/main/resources/secret/vyaparsetu-cfd59-firebase-adminsdk-fbsvc-eae7bb382c.json`
   and set `GOOGLE_APPLICATION_CREDENTIALS` to its filesystem path.
6. Run `mvn spring-boot:run`. Flyway applies the database migrations automatically.

For Render, add the JSON as a Secret File at
`/etc/secrets/firebase-service-account.json` and set the
`GOOGLE_APPLICATION_CREDENTIALS` environment variable to that exact path.

### Docker
Place the service-account JSON at the path above, set `DB_PASSWORD`,
`JWT_SECRET` and `APP_BOOTSTRAP_SECRET`, then run
`docker compose up --build`. Compose mounts the credential read-only into the
backend container and sets `GOOGLE_APPLICATION_CREDENTIALS` to that path. The
credential is excluded from Git and the packaged JAR.

The Docker build uses the Google Maven Central mirror and retries the complete
Maven package step five times with increasing delays for transient HTTP 429
responses. Maven HTTP retries are also enabled.

## Create initial distributor admin
Set `APP_BOOTSTRAP_SECRET` before starting the service. Then call:

```bash
curl -X POST http://localhost:8080/api/v1/setup/bootstrap-admin \
 -H 'Content-Type: application/json' \
 -H 'X-Bootstrap-Secret: YOUR_BOOTSTRAP_SECRET' \
 -d '{"mobileNumber":"9999999999","fullName":"Distributor Admin","password":"ChangeMe123!"}'
```

The endpoint creates only the first admin. That admin can create additional admin accounts with `POST /api/v1/admin/admins`; the request body uses the same `mobileNumber`, `fullName`, and `password` fields. Remove the bootstrap secret from the environment after initial setup. Login remains unchanged:

```bash
curl -X POST http://localhost:8080/api/v1/auth/login \
 -H 'Content-Type: application/json' \
 -d '{"mobileNumber":"9999999999","password":"ChangeMe123!"}'
```

Use the returned access token as `Authorization: Bearer <token>`.

All application API routes require a valid JWT except login, refresh, the
one-time bootstrap endpoint, and the health check. Swagger UI and its OpenAPI
document are public. Authorization roles are enforced on administrator and
retailer operations. Flyway owns schema changes; Hibernate does not create or
alter database tables. Database operations use Hibernate's
JPA `EntityManager` with native PostgreSQL queries to preserve the existing
schema and PostgreSQL-specific behavior.

## API documentation

Start the application and open Swagger UI at
`http://localhost:8080/swagger-ui/index.html`. The OpenAPI document is available
at `http://localhost:8080/v3/api-docs`. Use the **Authorize** button in Swagger
UI to enter an access token returned by `/api/v1/auth/login`; protected
operations are documented with JWT bearer authentication.

## Manage FCM device tokens

Register or refresh the current device token with a JWT. The user ID is taken
from the JWT, and the token is not included in list responses:

```bash
curl -X POST http://localhost:8080/api/v1/devices/tokens \
 -H 'Authorization: Bearer ACCESS_TOKEN' \
 -H 'Content-Type: application/json' \
 -d '{"fcmToken":"FCM_REGISTRATION_TOKEN","platform":"ANDROID","deviceName":"My phone"}'
```

Use `GET /api/v1/devices/tokens` to list the signed-in user's active devices.
Deactivate a device using the returned `id` with
`DELETE /api/v1/devices/tokens/{id}`. Registering an existing FCM token again
refreshes its metadata and associates it with the currently authenticated user.

## Firebase order notifications

The backend sends an Android push to active admin devices when a retailer places
an order, and sends pushes to the specific retailer account that placed the
order when an admin changes its status or adds a payment. Devices must register
their FCM token through the endpoint above. These events are written to the
notification outbox as part of the order transaction. Order placement and
status-change pushes are dispatched asynchronously immediately after commit;
the scheduled outbox worker remains as a recovery path. Failed sends are retried
up to five times. Delivery outcomes, including missing device tokens, are logged
in the backend console without printing FCM tokens or credential contents.

## Notification inbox and announcements

`GET /api/v1/notifications?limit=20&offset=0&unreadOnly=false` returns the
authenticated user's inbox, newest first, with `total` and `unreadCount`.
Inbox records are scoped to the authenticated user; admins receive retailer
order-placement notifications and retailers receive notifications for their
own order status and collected payments. Product price updates are also stored
for retailers. Use `PATCH /api/v1/notifications/{notificationId}/read` to mark
one item read, or `PATCH /api/v1/notifications/read-all` to mark all inbox
items read.

Admins can publish an announcement or offer to active retailers:

```bash
curl -X POST http://localhost:8080/api/v1/admin/announcements \
 -H 'Authorization: Bearer ADMIN_ACCESS_TOKEN' \
 -H 'Content-Type: application/json' \
 -d '{"title":"Weekly offer","body":"Special pricing on selected products this week."}'
```

The announcement and per-retailer inbox entries are stored transactionally;
the existing notification worker sends its Firebase push to active retailer
devices and retries failed delivery.

Each admin owns an independent product catalogue, categories, and retailers.
Retailer accounts and orders are scoped to their owning admin; requests never
choose a tenant ID from client input. Existing records are assigned to the
first existing admin by Flyway migration. If the database had no admin when
the migration ran, the first bootstrap admin claims any unowned legacy records.
Existing API routes and response formats remain unchanged.

## Create retailer (ADMIN token required)

```bash
curl -X POST http://localhost:8080/api/v1/admin/retailers \
 -H 'Authorization: Bearer ADMIN_ACCESS_TOKEN' -H 'Content-Type: application/json' \
 -d '{"businessName":"Shree Hardware & Cattle Feed","mobileNumber":"9888888888","contactName":"Retailer Name","villageCity":"Ahmednagar","district":"Ahilyanagar","addressLine1":"Main Road","password":"RetailerPass123!"}'
```

Update retailer details with `PUT /api/v1/admin/retailers/{retailerId}` and the
same profile fields used during creation, excluding the password. Deactivate a
retailer with `DELETE /api/v1/admin/retailers/{retailerId}`. This is a
soft-delete: the retailer remains in the database and appears in the retailer
list with `active: false`; its linked accounts are deactivated and refresh
tokens are revoked. Historical orders and address activation states remain
intact. Reactivate it with
`PATCH /api/v1/admin/retailers/{retailerId}/reactivate`; this restores the
retailer and linked accounts. The retailer can log in again and obtain new
tokens.

Create, list, update, or delete categories using `/api/v1/admin/categories`, then create products using `/api/v1/admin/products`. Admin category operations are isolated to the authenticated admin's tenant. Categories referenced by products or subcategories cannot be deleted. Unit IDs are seeded by migration: 1 kg, 2 bag, 3 piece, 4 packet, 5 litre, 6 metric tonne. Suggested categories include Hardware, Cattle Feed, Shengdana Pend, Goli Pend and Sarki.

## Business rules
- Multiple isolated admin workspaces; each admin manages only their products,
  categories, retailers, orders, payments, and retailer notifications.
- Device tokens are managed under the authenticated user's identity.
- Common selling price for every retailer.
- COD only; no inventory or stock deduction module.
- Retailer identity is taken from JWT, not a client-supplied retailer ID.
- Product prices and taxes are recalculated on the server at order placement.
- Order state changes are validated in the service layer.
- Payment collections are append-only ledger entries; database triggers reject
  updates and deletes. The existing order-payment endpoint also records each
  collection in this ledger.
- Payment history includes both `PURCHASED` entries derived from placed orders
  and `PAID` entries from collected-payment transactions. Clients can display
  or filter the unified history by `entryType`.
- Retailer-level collections are allocated against oldest outstanding orders
  first, under row locks, and cannot exceed the retailer's current dues.
- Admins can filter payment history by retailer and inclusive `from`/`to`
  payment dates. History endpoints support `limit` (default 100, max 500) and
  `offset`. Retailers can only query history and dues for their JWT-linked
  account.
- Order placement, status changes, and per-order payment updates write
  notification events to `notification_outbox` in the same transaction.
- HikariCP defaults to a 30-connection pool and can be tuned with `DB_POOL_SIZE`.
  Capacity for 100 concurrent users or 100 requests per second must be verified
  against the deployment's PostgreSQL connection limit and infrastructure with
  representative load tests; a pool setting alone is not a throughput guarantee.

Existing order balances are migrated into the payment ledger as one
`OTHER`-method opening entry per order with a non-zero paid amount. The original
individual payment dates and methods are not available in the old schema.

## Production readiness checklist
This is a working starter backend, not a fully audited production deployment. Before public launch:
- Add integration tests and load/security testing.
- Add cleanup for invalid or expired device tokens based on Firebase send results.
- Add password reset/change, login throttling and account lockout enforcement.
- Add retailer profile/address CRUD, pagination, dashboard/reporting and audit-event writes.
- Configure TLS, reverse proxy, firewall, least-privilege DB account, secret manager, backups and restore drills.
- Validate GST/tax/invoice rules with the business accountant.
- Restrict bootstrap endpoint during initial setup and remove its secret immediately afterward.
