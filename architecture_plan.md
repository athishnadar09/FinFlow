# FinFlow — Payment Processing System: Architecture Blueprint

> [!NOTE]
> **Status:** Planning phase only — no application code or project files have been created yet.
> The workspace (`c:\Projects\FinFlow project`) is currently empty, so this document proposes and critically reviews a placement-ready **package-by-feature Modular Monolith** architecture for your approval.

---

## 1. Modular Monolith Architecture Review

### Why Modular Monolith (instead of Layered Monolith or Microservices)?
- **vs. Layered Monolith** (`controller/`, `service/`, `repository/` at root): A layered layout mixes unrelated domains (auth, wallets, ledger, payments) in the same folders and encourages spaghetti dependencies as the project grows.
- **vs. Microservices**: Microservices add distributed transactions (Saga/Outbox), service discovery, message brokers, network failures, and heavy ops overhead — unnecessary complexity when learning Spring Boot core mastery.
- **Modular Monolith Sweet Spot**: Single deployable Spring Boot application and single MySQL database (giving you real ACID transactions), organized by **business domain** with strict module boundaries so any module *could* be extracted later.

### Proposed Package Layout (`com.finflow`)

```text
com.finflow
├── FinFlowApplication.java
├── common/                  # Shared cross-cutting concerns (no business logic)
│   ├── config/              # JPA auditing, clock bean, OpenAPI (later)
│   ├── error/               # Base domain exceptions, @RestControllerAdvice, ApiErrorResponse
│   ├── web/                 # CorrelationIdFilter, shared pagination DTO
│   └── persistence/         # AuditableEntity (@MappedSuperclass)
├── auth/                    # Authentication & JWT infrastructure
│   ├── controller/          # AuthController (/api/v1/auth/register, /login)
│   ├── dto/                 # RegisterRequest, LoginRequest, AuthResponse
│   ├── security/            # SecurityConfig, JwtService, JwtAuthenticationFilter, CustomUserDetailsService
│   └── service/             # AuthService
├── user/                    # User accounts & roles
│   ├── entity/              # User, Role, UserStatus
│   ├── repository/          # UserRepository
│   ├── service/             # UserService (public facade for other modules)
│   ├── controller/          # UserController (/api/v1/users/me)
│   └── dto/                 # UserProfileResponse
├── wallet/                  # Wallet lifecycle & balance ownership
│   ├── entity/              # Wallet, WalletStatus, Currency
│   ├── repository/          # WalletRepository (includes pessimistic lock queries)
│   ├── service/             # WalletService (locked fetch, debit/credit primitives, ownership checks)
│   ├── controller/          # WalletController (/api/v1/wallets)
│   └── dto/                 # WalletResponse, TopUpRequest
├── ledger/                  # Immutable double-entry bookkeeping
│   ├── entity/              # LedgerEntry, EntryType (DEBIT, CREDIT)
│   ├── repository/          # LedgerEntryRepository
│   ├── service/             # LedgerService (append-only posting, reconciliation query)
│   ├── controller/          # LedgerController (/api/v1/wallets/{id}/ledger)
│   └── dto/                 # LedgerEntryResponse
├── payment/                 # Payment orchestration, state machine & idempotency
│   ├── entity/              # Payment, PaymentStatus, IdempotencyRecord, IdempotencyStatus
│   ├── repository/          # PaymentRepository, IdempotencyRecordRepository
│   ├── service/             # PaymentService, IdempotencyService, PaymentFailureRecorder
│   ├── controller/          # PaymentController (/api/v1/payments)
│   └── dto/                 # TransferRequest, PaymentResponse, ReversalRequest
└── audit/                   # (Milestone 8) Append-only security & financial audit trail
    ├── entity/              # AuditLog
    ├── repository/          # AuditLogRepository
    └── service/             # AuditService
```

### Module Dependency Rules (Architectural Guardrails)

```mermaid
flowchart TD
    Auth["auth"] --> User["user"]
    Auth --> Wallet["wallet (provision default wallet)"]
    Payment["payment"] --> Wallet
    Payment --> Ledger["ledger"]
    Payment --> User
    Wallet --> User
    Ledger --> Wallet
    Payment -.-> Audit["audit"]
    Auth -.-> Audit
    Wallet -.-> Audit
```

**Architecture review checkpoints:**
1. **No cross-module repository injection**: `PaymentService` never injects `WalletRepository` or `LedgerEntryRepository` directly — it calls `WalletService` and `LedgerService`.
2. **No circular dependencies**: `payment` depends on `wallet` and `ledger`, never the reverse.
3. **No entity leakage**: Controllers accept and return Java `record` DTOs exclusively — `@Entity` classes never cross the controller boundary.
4. **Domain-owned invariants**: `WalletService` enforces non-negative balance & wallet status; `LedgerService` enforces append-only double-entry rules; `PaymentService` orchestrates the transaction and idempotency.
5. **Thin controllers**: Controllers only handle HTTP mapping, `@Valid` triggers, principal extraction, and status codes — zero business logic or `@Transactional` on controllers.

---

## 2. Complete Application Flow

Every HTTP request follows a deterministic pipeline from network edge to MySQL and back:

```mermaid
sequenceDiagram
    actor Client
    participant Filter as CorrelationIdFilter & JwtAuthFilter
    participant Sec as Spring Security
    participant Ctrl as PaymentController
    participant Svc as PaymentService (@Transactional)
    participant Idem as IdempotencyService
    participant Wallet as WalletService
    participant Ledger as LedgerService
    participant DB as MySQL 8+

    Client->>Filter: POST /api/v1/payments (Bearer JWT + Idempotency-Key)
    Filter->>Filter: Attach trace ID (MDC), parse & verify JWT signature/exp
    Filter->>Sec: Populate SecurityContextHolder (userId, role)
    Sec->>Ctrl: Authorized request -> DispatcherServlet
    Ctrl->>Ctrl: @Valid checks TransferRequest DTO
    alt Invalid DTO
        Ctrl-->>Client: 400 Bad Request (ApiErrorResponse via @RestControllerAdvice)
    end
    Ctrl->>Svc: initiateTransfer(currentUserId, idempotencyKey, request)
    Svc->>Idem: Check/claim (userId, idempotencyKey, payloadHash)
    alt Completed replay (same hash)
        Idem-->>Svc: Cached response
        Svc-->>Client: 200 OK (Idempotent-Replay: true)
    else Key reused with different payload OR in-progress
        Idem-->>Client: 409 Conflict
    end
    Svc->>Wallet: Lock both wallets in ascending ID order (FOR UPDATE)
    Wallet->>DB: SELECT ... FROM wallets WHERE id IN (?, ?) ORDER BY id FOR UPDATE
    Svc->>Svc: Verify ownership, ACTIVE status, matching currency, sufficient balance
    alt Business rule failure
        Svc-->>Client: 422 Unprocessable Entity (tx rolled back; failure recorded safely)
    end
    Svc->>Wallet: Debit sender & credit receiver
    Svc->>Ledger: Write DEBIT entry + CREDIT entry (same paymentId, amount)
    Svc->>DB: Save Payment (COMPLETED) + IdempotencyRecord (COMPLETED)
    DB-->>Svc: COMMIT atomic transaction
    Svc-->>Ctrl: PaymentResponse DTO
    Ctrl-->>Client: 201 Created
```

**Flow highlights:**
- **Errors are centralized**: Every validation, security, concurrency, or domain failure is translated into a consistent JSON `ApiErrorResponse` (timestamp, status, error code, message, field errors, `traceId`).
- **Actor identity comes from the JWT**, never from the request body (`senderUserId` is never trusted from JSON).
- **Transactions live in the Service layer** so multiple repository calls (`wallets`, `ledger_entries`, `payments`, `idempotency_records`) succeed or roll back together.

---

## 3. Database Schema & Relationships (MySQL 8+)

### Key Financial Modeling Decisions
- **Monetary amounts**: Always `DECIMAL(19, 4)` in MySQL mapped to `BigDecimal` in Java (`precision = 19, scale = 4`). **Never** `FLOAT`, `DOUBLE`, `float`, or `double`.
- **Currency**: `CHAR(3)` ISO-4217 code (`USD`, `INR`, `EUR`). Cross-currency transfers are explicitly rejected in v1 rather than silently corrupting balances.
- **Database safety nets**: Use MySQL 8.0.16+ `CHECK` constraints (`balance >= 0`, `amount > 0`) as defense-in-depth alongside application checks.
- **Immutable ledger**: `ledger_entries` has **no `updated_at` column** and no update/delete methods in the application. Every movement is a permanent `DEBIT` / `CREDIT` pair.
- **Unique scoping of idempotency keys**: `UNIQUE (user_id, idempotency_key)` prevents User A's key from colliding with User B's key.

### Entity-Relationship Diagram

```mermaid
erDiagram
    USERS ||--o{ WALLETS : "owns"
    USERS ||--o{ PAYMENTS : "initiates"
    USERS ||--o{ IDEMPOTENCY_RECORDS : "submits"
    USERS ||--o{ AUDIT_LOGS : "triggers"
    WALLETS ||--o{ PAYMENTS : "sender_wallet"
    WALLETS ||--o{ PAYMENTS : "receiver_wallet"
    WALLETS ||--o{ LEDGER_ENTRIES : "records"
    PAYMENTS ||--|{ LEDGER_ENTRIES : "posts_double_entry"
    PAYMENTS ||--o| IDEMPOTENCY_RECORDS : "linked_to"

    USERS {
        varchar(36) id PK
        varchar(120) full_name
        varchar(255) email UK
        varchar(255) password_hash
        varchar(20) role "ROLE_USER | ROLE_ADMIN"
        varchar(20) status "ACTIVE | SUSPENDED"
        datetime(6) created_at
        datetime(6) updated_at
    }

    WALLETS {
        varchar(36) id PK
        varchar(36) user_id FK
        char(3) currency "UK(user_id, currency)"
        decimal(19_4) balance "CHECK >= 0"
        varchar(20) status "ACTIVE | FROZEN | CLOSED"
        bigint version "Optimistic lock @Version"
        datetime(6) created_at
        datetime(6) updated_at
    }

    PAYMENTS {
        varchar(36) id PK
        varchar(40) reference_id UK "Human-friendly e.g. PAY-..."
        varchar(100) idempotency_key
        varchar(36) initiator_user_id FK
        varchar(36) sender_wallet_id FK
        varchar(36) receiver_wallet_id FK
        decimal(19_4) amount "CHECK > 0"
        char(3) currency
        varchar(20) status "INITIATED | PROCESSING | COMPLETED | FAILED | REVERSED"
        varchar(255) failure_reason
        varchar(255) description
        varchar(36) reversed_payment_id FK "nullable, for reversals"
        datetime(6) created_at
        datetime(6) updated_at
        datetime(6) completed_at
    }

    IDEMPOTENCY_RECORDS {
        varchar(36) id PK
        varchar(36) user_id FK "UK(user_id, idempotency_key)"
        varchar(100) idempotency_key
        char(64) request_hash "SHA-256 of canonical payload"
        varchar(20) status "IN_PROGRESS | COMPLETED | FAILED"
        varchar(36) payment_id FK "nullable"
        int response_status "nullable"
        json response_body "nullable"
        datetime(6) created_at
        datetime(6) expires_at
    }

    LEDGER_ENTRIES {
        varchar(36) id PK
        varchar(36) payment_id FK
        varchar(36) wallet_id FK
        varchar(10) entry_type "DEBIT | CREDIT"
        decimal(19_4) amount "CHECK > 0"
        char(3) currency
        decimal(19_4) balance_before
        decimal(19_4) balance_after
        varchar(255) description
        datetime(6) created_at "Append-only, no updated_at"
    }

    AUDIT_LOGS {
        varchar(36) id PK
        varchar(36) actor_user_id FK "nullable"
        varchar(60) action "e.g. PAYMENT_COMPLETED"
        varchar(40) resource_type
        varchar(36) resource_id
        varchar(20) status "SUCCESS | FAILURE"
        varchar(64) correlation_id
        varchar(45) ip_address
        json metadata
        datetime(6) created_at
    }
```

### Recommended Indexes
- `users`: unique index on `email`
- `wallets`: unique composite `(user_id, currency)`
- `payments`: unique `(reference_id)`, unique `(initiator_user_id, idempotency_key)`, plus composite `(sender_wallet_id, created_at DESC)` and `(receiver_wallet_id, created_at DESC)` for fast paginated history
- `idempotency_records`: unique composite `(user_id, idempotency_key)`, index on `expires_at` (for cleanup jobs later)
- `ledger_entries`: `(wallet_id, created_at DESC)` and `(payment_id)`
- `audit_logs`: `(actor_user_id, created_at DESC)` and `(correlation_id)`

---

## 4. Payment Processing Lifecycle

### State Machine

```mermaid
stateDiagram-v2
    [*] --> INITIATED: Request validated & idempotency key claimed
    INITIATED --> PROCESSING: Wallets locked in deterministic order
    INITIATED --> FAILED: Pre-check failure (ownership / status / currency)
    PROCESSING --> COMPLETED: Debit + Credit + 2 Ledger Entries committed
    PROCESSING --> FAILED: Insufficient funds / constraint error
    COMPLETED --> REVERSED: Compensating transfer posted (Milestone 6)
    FAILED --> [*]
    REVERSED --> [*]
```

### Exact 10-Step Atomic Transfer Algorithm
1. **Authenticate & validate input**: Verify JWT principal; validate `amount > 0` (max 4 decimal places), non-blank `Idempotency-Key`, and `senderWalletId != receiverWalletId`.
2. **Compute request hash & check idempotency**: Build a SHA-256 hash of `{senderWalletId, receiverWalletId, amount, currency}`:
   - Key exists + same hash + `COMPLETED` → return stored response immediately (`200 OK`, `Idempotent-Replay: true`).
   - Key exists + **different** hash → reject with `409 Conflict` (prevents reusing a key for a modified transfer).
   - Key exists + `IN_PROGRESS` → reject with `409 Conflict` (concurrent duplicate request).
   - Key does not exist → insert `idempotency_records` with `status = IN_PROGRESS` (DB unique constraint acts as the final arbiter under race conditions).
3. **Verify sender ownership**: Confirm `senderWallet.userId == currentUserId` (blocks IDOR).
4. **Acquire pessimistic locks in canonical ID order**: Sort the two UUIDs lexicographically (`first = min(senderId, receiverId)`, `second = max(senderId, receiverId)`) and execute `SELECT ... FOR UPDATE` (`@Lock(LockModeType.PESSIMISTIC_WRITE)`) with a bounded lock timeout.
5. **Re-verify business invariants *inside* the lock** (prevents TOCTOU races):
   - Both wallets exist and are `ACTIVE`.
   - Sender and receiver currencies match request currency.
   - `sender.balance.compareTo(amount) >= 0`.
6. **Capture snapshots**: Record `senderBefore`, `receiverBefore`; compute `senderAfter = senderBefore.subtract(amount)` and `receiverAfter = receiverBefore.add(amount)`.
7. **Mutate wallet balances**: Update both wallet entities.
8. **Post immutable double-entry ledger rows**:
   - Row 1: `DEBIT` on `senderWalletId`, `amount`, `balance_before = senderBefore`, `balance_after = senderAfter`.
   - Row 2: `CREDIT` on `receiverWalletId`, `amount`, `balance_before = receiverBefore`, `balance_after = receiverAfter`.
   - **Invariant**: For every `payment_id`, $\sum \text{DEBIT} = \sum \text{CREDIT}$.
9. **Finalize records**: Mark `payments.status = COMPLETED` with `completed_at`; update `idempotency_records` to `COMPLETED` with the serialized JSON response and status code.
10. **Commit atomically**: All writes in Steps 7–9 commit in a single MySQL transaction.

> [!IMPORTANT]
> **Critical Spring Boot Mentoring Point — The Rollback Trap:**
> If you mark a payment `FAILED` and then throw a `RuntimeException` inside the same `@Transactional` method, Spring rolls back the entire transaction — erasing the `FAILED` payment record too. In Milestone 6, we will solve this cleanly using a dedicated `PaymentFailureRecorder` with `Propagation.REQUIRES_NEW` so wallet/ledger changes roll back cleanly while the failure audit record persists safely.

### Reversals & Refunds
Never `UPDATE` balance directly or `DELETE` historical rows. A reversal creates a **new** compensating transaction referencing `reversed_payment_id` with reversed `DEBIT`/`CREDIT` ledger entries, and transitions the original payment from `COMPLETED` → `REVERSED`.

---

## 5. Security & Concurrency Risks and Mitigations

### Security Threat Matrix

| Risk | How It Happens in Payment Apps | FinFlow Mitigation |
| :--- | :--- | :--- |
| **Hardcoded secrets** | DB password or JWT signing key committed to Git / `application.yml` | Use `${DB_PASSWORD}`, `${JWT_SECRET}` env var placeholders + `.env.example`; validate JWT key length (≥ 256 bits) at startup |
| **IDOR (Broken Object-Level Auth)** | Attacker calls `POST /payments` with victim's `senderWalletId` or `GET /payments/{otherId}` | Always read `userId` from `SecurityContextHolder`; enforce wallet ownership on debits and participant ownership (sender, receiver, or `ROLE_ADMIN`) on reads |
| **Role escalation on signup** | Client sends `"role": "ROLE_ADMIN"` in registration JSON | Registration DTO has no `role` field; server hardcodes `ROLE_USER` |
| **Weak password storage** | Plaintext or unsalted MD5/SHA-256 hashes | `BCryptPasswordEncoder` via Spring Security |
| **JWT misconfiguration** | Weak key, `alg: none`, missing expiry, storing sensitive data in claims, stateful sessions | `SessionCreationPolicy.STATELESS`, `jjwt` strict parser verifying signature & `exp`, minimal claims (`sub`, `role`, `iat`, `exp`) |
| **Entity exposure / mass assignment** | Returning `@Entity` directly leaks `passwordHash`, `version`, internal fields | Strict Java `record` request/response DTOs and explicit mappers |
| **SQL Injection** | String concatenation in dynamic queries | Parameterized Spring Data JPA / JPQL queries only |
| **Information leakage** | Stack traces or raw SQL errors returned to clients; passwords/tokens logged | `@RestControllerAdvice` returns sanitized error messages + `traceId`; never log credentials or `Authorization` headers |
| **CSRF nuance** | Misunderstanding why CSRF is disabled in REST APIs | Safe to disable CSRF **only** because JWT travels in the `Authorization` header (not browser-attached cookies); document this explicitly |
| **Abuse / brute force** | Unlimited login or payment retry calls | Mentioned as production hardening (Bucket4j / API gateway rate limiting) in Milestone 8 |

### Concurrency & Financial Integrity Matrix

| Risk | How It Happens | FinFlow Mitigation |
| :--- | :--- | :--- |
| **Double-spending / Lost updates** | Two concurrent \$80 transfers against a \$100 balance both read `100` and succeed | `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) serializes balance mutations per wallet + MySQL `CHECK (balance >= 0)` + `@Version` |
| **Database deadlocks** | Transfer A→B locks A then waits for B; simultaneous B→A locks B then waits for A | **Deterministic lock ordering**: always lock the smaller wallet ID first (`minId`, then `maxId`) + bounded lock wait timeout |
| **Duplicate payments (network retries)** | Client times out after server commits and retries `POST /payments` | Mandatory `Idempotency-Key` header + `UNIQUE (user_id, idempotency_key)` + SHA-256 payload hash check |
| **TOCTOU race** | Balance checked *before* acquiring the lock, then changed before debit | All status/balance checks execute strictly *after* acquiring row locks |
| **Floating-point rounding drift** | Using `double` causes `0.1 + 0.2 = 0.30000000000000004` | `BigDecimal` (constructed from `String`, never `double`) + `DECIMAL(19, 4)` |
| **Self-transfer bugs** | `senderWalletId == receiverWalletId` corrupts balance or locks same row twice | Explicitly reject self-transfers before locking |
| **Partial debit/credit** | App crashes after debiting sender and before crediting receiver | Single `@Transactional` boundary wraps both wallet updates + both ledger rows + payment status |
| **Corrupted ledger drift** | Code updates `wallet.balance` without writing ledger rows | Centralize mutations in `WalletService` / `PaymentService` and include a reconciliation invariant check (`sum(debits) == sum(credits)`) in tests |

---

## 6. Proposed Maven Dependencies (Explained Before Adding)

> **Version note:** Before creating `pom.xml` in Milestone 1, we will confirm the exact current stable **Spring Boot 3.x** version (Java 21 compatible) and matching `jjwt` version.

| Group / Artifact | Scope | Why FinFlow Needs It |
| :--- | :--- | :--- |
| `spring-boot-starter-web` | compile | Embedded Tomcat server, Spring MVC (`@RestController`), Jackson JSON serialization/deserialization |
| `spring-boot-starter-data-jpa` | compile | Spring Data repositories, Hibernate ORM, transaction management, HikariCP connection pool |
| `spring-boot-starter-security` | compile | Security filter chain, authentication manager, authorization rules, `BCryptPasswordEncoder` |
| `spring-boot-starter-validation` | compile | Jakarta Bean Validation (`@Valid`, `@NotNull`, `@DecimalMin`, `@Email`, `@Size`) with Hibernate Validator |
| `com.mysql:mysql-connector-j` | runtime | Official MySQL JDBC driver (runtime-only so code stays decoupled from vendor classes) |
| `io.jsonwebtoken:jjwt-api` | compile | Clean public interfaces for building and parsing JWTs |
| `io.jsonwebtoken:jjwt-impl` | runtime | Internal implementation of `jjwt` (kept runtime-only to enforce clean API usage) |
| `io.jsonwebtoken:jjwt-jackson` | runtime | Uses Jackson (already provided by Spring Boot) to serialize/deserialize JWT claims |
| `org.flywaydb:flyway-core` & `flyway-mysql` | compile | *(Recommended)* Versioned SQL schema migrations — far safer and more placement-ready than Hibernate `ddl-auto=update` |
| `org.springframework.boot:spring-boot-starter-actuator` | compile | *(Milestone 8)* Health checks (`/actuator/health`) and basic operational endpoints |
| `org.springdoc:springdoc-openapi-starter-webmvc-ui` | compile | *(Milestone 8)* Interactive Swagger UI documentation with Bearer JWT support for demos & interviews |
| `org.springframework.boot:spring-boot-starter-test` | test | JUnit 5, Mockito, AssertJ, `MockMvc`, Spring Test context utilities |
| `org.springframework.security:spring-security-test` | test | Mock authentication & security filter testing in `MockMvc` |
| `org.testcontainers:junit-jupiter` & `mysql` *(or `com.h2database:h2`)* | test | Integration test database — **see open question #2 below** |

**What we intentionally omit (at least initially):**
- **Lombok** — Java 21 `record`s handle DTO boilerplate natively; writing explicit constructors/getters on JPA entities avoids subtle Hibernate `equals`/`hashCode`/`@Data` pitfalls while learning. (Happy to add if you strongly prefer it — see open question #3.)
- **MapStruct** — explicit static/component mapper methods are easier to read, debug, and explain in interviews while learning.

---

## 7. Milestone-Wise Implementation Plan & Learning Roadmap

Each milestone ends with runnable code, tests, a code walkthrough, and **waiting for your approval** before starting the next.

| # | Milestone | What We Build | Spring Boot Concepts You'll Learn |
| :-: | :--- | :--- | :--- |
| **1** | **Project Setup & Foundation** | Maven `pom.xml`, package skeleton, `application.yml` + dev/test profiles, `.env.example`, MySQL connection, `CorrelationIdFilter`, `ApiErrorResponse` + `@RestControllerAdvice`, basic `/api/v1/health` check | Auto-configuration, IoC/DI, `@SpringBootApplication`, externalized config & profiles, servlet filters, centralized exception handling |
| **2** | **Schema & Persistence Modeling** | Flyway SQL migrations (if chosen) + JPA entities & repositories (`User`, `Wallet`, `Payment`, `IdempotencyRecord`, `LedgerEntry`), JPA auditing | Hibernate ORM mapping, `BigDecimal` precision, `@Enumerated(STRING)`, `@Version`, `@MappedSuperclass`, `ddl-auto=validate`, DB constraints & indexes |
| **3** | **Authentication & JWT Security** | Registration & login endpoints, `BCryptPasswordEncoder`, `JwtService`, `JwtAuthenticationFilter`, stateless `SecurityFilterChain`, `/api/v1/users/me`, `ROLE_USER` / `ROLE_ADMIN` | Spring Security 6 architecture, `OncePerRequestFilter`, `UserDetailsService`, `AuthenticationManager`, `SecurityContextHolder`, `401` vs `403` |
| **4** | **Wallet Management & Top-Up** | Auto-provision wallet on signup (or create wallet endpoint), get balance/details, admin-only or controlled simulated top-up (also writing a ledger credit or opening entry), strict ownership checks | Java `record` DTOs, Bean Validation (`@Valid`), custom JPQL queries, service-layer authorization, clean HTTP status semantics |
| **5** | **Core Payment Engine & Double-Entry Ledger** | Wallet-to-wallet transfer, `PESSIMISTIC_WRITE` locking, canonical lock ordering, `LedgerService` double-entry posting, paginated payment & ledger history endpoints | `@Transactional` proxy & rollback rules, ACID transactions, pessimistic vs optimistic locking, deadlock prevention, `Pageable`/`Page<T>` |
| **6** | **Idempotency, Failure Recording & Reversals** | `Idempotency-Key` header + SHA-256 request hash, replay/conflict handling, `PaymentFailureRecorder` (`REQUIRES_NEW`), payment reversal endpoint with compensating ledger entries | Idempotent API design, `DataIntegrityViolationException` handling, transaction propagation (`REQUIRED` vs `REQUIRES_NEW`), compensating transactions |
| **7** | **Comprehensive Test Suite** | JUnit 5 + Mockito unit tests, `@WebMvcTest` controller/security slice tests, `@DataJpaTest` repository tests, **multithreaded double-spend & deadlock-prevention integration tests** (`ExecutorService` + `CountDownLatch`) | Test pyramid strategy, Mockito (`@Mock`, `@InjectMocks`, `ArgumentCaptor`), `MockMvc`, concurrent testing in Java, verifying reconciliation invariants |
| **8** | **Audit Logs, Observability & Interview Polish** | `AuditService` & `audit_logs` table, structured MDC logs, Actuator health endpoints, OpenAPI/Swagger UI with JWT button, polished `README.md` (diagrams + interview Q&A guide) | Observability basics, MDC logging, Actuator, OpenAPI 3 configuration, documenting architecture decisions for recruiters |

---

## 8. Placement Interview Readiness Bonus

Once completed, you'll be able to confidently answer senior-level follow-up questions with real code you built yourself:
- *How do you prevent double-spending when two requests hit at the exact same millisecond?*
- *Why do you sort wallet IDs before locking them?*
- *What happens if a payment request times out after committing and the client retries?*
- *Why double-entry ledger entries instead of just updating a `balance` column?*
- *Why `BigDecimal` instead of `double`, and what happens to a failed payment status inside `@Transactional`?*
- *Why is disabling CSRF acceptable for Bearer-token JWT APIs?*

---

## Decisions Needed Before Milestone 1

Please review this plan and reply with your preferences on the following (or approve the defaults) so we can start **Milestone 1**:

1. **Schema migrations**: Use **Flyway** (`ddl-auto: validate`) *(recommended)*, or let Hibernate manage tables (`ddl-auto: update`) initially?
2. **Integration test database**: Do you have **Docker** installed for **Testcontainers (real MySQL)** *(best for verifying real row locking & `CHECK` constraints)*, or prefer **H2 in-memory** for simpler local testing?
3. **Boilerplate style**: **Pure Java 21** (explicit constructors/getters on entities + `record`s for DTOs) *(recommended while learning)*, or add **Lombok**?
4. **Primary key format**: **`VARCHAR(36)` UUID** *(readable in MySQL Workbench, avoids exposing sequential IDs)*, or `BIGINT AUTO_INCREMENT` internal PK + public `reference_id`?
5. **Local MySQL setup**: Is MySQL 8+ already installed and running locally on your machine?

> Reply with your answers (or simply **"Approved with defaults"**) and I will begin **Milestone 1: Project Setup & Foundation**.
