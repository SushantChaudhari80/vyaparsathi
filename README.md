# VyaparSetu Backend

Spring Boot REST backend for the single-distributor / multiple-retailer application.

## Stack
- Java 21, Spring Boot 3.5.7, Maven
- PostgreSQL + Flyway migrations, accessed through Hibernate/JPA
- Spring Security + JWT access tokens
- BCrypt password hashing
- SHA-256 hashed, rotating opaque refresh tokens
- Notification outbox table for Firebase Cloud Messaging worker integration

## Implemented API endpoints

| Method | Endpoint | Access |
|---|---|---|
| POST | `/api/v1/setup/bootstrap-admin` | One-time bootstrap secret |
| POST | `/api/v1/auth/login` | Public |
| POST | `/api/v1/auth/refresh` | Public |
| POST | `/api/v1/auth/logout` | Public |
| POST | `/api/v1/devices/tokens` | Authenticated |
| GET | `/api/v1/devices/tokens` | Authenticated |
| DELETE | `/api/v1/devices/tokens/{id}` | Authenticated |
| GET | `/api/v1/categories` | Authenticated |
| GET | `/api/v1/products` | Authenticated |
| POST | `/api/v1/admin/categories` | ADMIN |
| POST | `/api/v1/admin/products` | ADMIN |
| PUT | `/api/v1/admin/products/{id}` | ADMIN |
| DELETE | `/api/v1/admin/products/{id}` | ADMIN |
| POST | `/api/v1/admin/retailers` | ADMIN |
| GET | `/api/v1/admin/retailers` | ADMIN |
| POST | `/api/v1/retailer/orders` | RETAILER |
| GET | `/api/v1/retailer/orders` | RETAILER |
| GET | `/api/v1/admin/orders` | ADMIN |
| PATCH | `/api/v1/admin/orders/{id}/status` | ADMIN |
| POST | `/api/v1/admin/orders/{id}/payments` | ADMIN |

## Run locally
1. Install JDK 21, Maven 3.9+ and PostgreSQL 14+.
2. Create an empty database named `vyaparsetu`.
3. Copy `.env.example` to `.env`, set strong secrets and export the values into your shell / IDE run configuration.
4. Generate JWT secret: `openssl rand -base64 48`.
5. Run `mvn spring-boot:run`. Flyway applies `V1__initial_schema.sql` automatically.

### Docker
Set `DB_PASSWORD`, `JWT_SECRET` and `APP_BOOTSTRAP_SECRET` in your environment, then run `docker compose up --build`.

## Create initial distributor admin
Set `APP_BOOTSTRAP_SECRET` before starting the service. Then call:

```bash
curl -X POST http://localhost:8080/api/v1/setup/bootstrap-admin \
 -H 'Content-Type: application/json' \
 -H 'X-Bootstrap-Secret: YOUR_BOOTSTRAP_SECRET' \
 -d '{"mobileNumber":"9999999999","fullName":"Distributor Admin","password":"ChangeMe123!"}'
```

The endpoint refuses to create another admin once one exists. Remove the bootstrap secret from the environment after setup. Login:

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

## Create retailer (ADMIN token required)

```bash
curl -X POST http://localhost:8080/api/v1/admin/retailers \
 -H 'Authorization: Bearer ADMIN_ACCESS_TOKEN' -H 'Content-Type: application/json' \
 -d '{"businessName":"Shree Hardware & Cattle Feed","mobileNumber":"9888888888","contactName":"Retailer Name","villageCity":"Ahmednagar","district":"Ahilyanagar","addressLine1":"Main Road","password":"RetailerPass123!"}'
```

Create categories using `/api/v1/admin/categories`, then create products using `/api/v1/admin/products`. Unit IDs are seeded by migration: 1 kg, 2 bag, 3 piece, 4 packet, 5 litre, 6 metric tonne. Suggested categories include Hardware, Cattle Feed, Shengdana Pend, Goli Pend and Sarki.

## Business rules
- One distributor; multiple retailer accounts.
- Device tokens are managed under the authenticated user's identity.
- Common selling price for every retailer.
- COD only; no inventory or stock deduction module.
- Retailer identity is taken from JWT, not a client-supplied retailer ID.
- Product prices and taxes are recalculated on the server at order placement.
- Order state changes are validated in the service layer.
- Order placement writes a `NEW_ORDER` event to `notification_outbox` in the same transaction.

## Production readiness checklist
This is a working starter backend, not a fully audited production deployment. Before public launch:
- Add integration tests and load/security testing.
- Implement a scheduled/background outbox worker using Firebase Admin SDK, with retry/backoff and invalid-token cleanup. The database outbox is created, but actual FCM delivery is not yet wired.
- Add password reset/change, login throttling and account lockout enforcement.
- Add retailer profile/address CRUD, pagination, dashboard/reporting and audit-event writes.
- Configure TLS, reverse proxy, firewall, least-privilege DB account, secret manager, backups and restore drills.
- Validate GST/tax/invoice rules with the business accountant.
- Restrict bootstrap endpoint during initial setup and remove its secret immediately afterward.
