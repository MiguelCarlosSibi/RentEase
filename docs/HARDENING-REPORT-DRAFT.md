# RentEase Hardening Report: DRAFT TEXT (paste into the official template, do not remove any template section)

Save the final file as: RentEase-Sibi-Miguel-<Section>-Hardening.pdf  (check the exact order of Lastname-Firstname in your template)

## 1. Fixed previous issues (from Increment 3 report)
| ID | Status | What was done |
|----|--------|---------------|
| ISS-01 | Cannot be fully fixed in code | Semaphore needs a real API key supplied by the owner of the account. The app now handles the missing/failed provider safely: tenant is still saved, SMS is logged as FAILED in `sms_log`, and the owner sees the temporary password once (covered by test `addTenant_whenSemaphoreIsDown_...`). |
| ISS-02 | Not changed (design decision) | Self-registered tenants have no owner by design: a tenant account is linked to an owner only when that owner adds them (FR013). Linking would need an invitation feature, which this activity forbids ("do NOT add new features"). |
| ISS-03 | Fixed | `LeaseExpiryJob` (`@Scheduled`, daily 00:05 Asia/Manila) ends leases past their end date and frees the room place. Test: `expiryJob_endsOverdueLeases_andFreesTheRoom`. |
| ISS-04 | Not changed | Password reset by SMS code needs the Semaphore key (see ISS-01) and is a feature change, not hardening. Email reset link is single-use, hashed in DB, 15 min expiry. |
| ISS-05 | Fixed | 18 automated backend tests (JUnit 5, Spring Boot Test, MockMvc), `mvn test`. |

## 2. Validation and error handling
- Bean Validation (`@Valid`, `@NotBlank`, `@Size`, `@Email`, `@Pattern`, `@Min/@Max`, `@DecimalMin`, `@Digits`) on all request DTOs.
- Service-layer rules: no duplicate room number per owner (409), room capacity never exceeded (409, row locked with PESSIMISTIC_WRITE), no lease in archived/maintenance room, no duplicate active lease, end date after start date, cannot lower capacity below active leases.
- `GlobalExceptionHandler` (`@RestControllerAdvice`): one JSON shape `{message, errors}`; 400, 401, 403, 404, 405, 409, 415, 500; stack traces are logged, never returned.
- React: loading text, error/success messages, disabled submit buttons while saving, `window.confirm` before archive/deactivate/end lease, `NotFound` page for unknown routes, redirect to login on 401 (`auth:expired` event).

## 3. Security and access control
- Spring Security protects every endpoint except register/login/forgot/reset; `/api/owner/**` = OWNER, `/api/tenant/**` = TENANT (enforced in backend).
- Every owner query filters by the logged-in owner's id (`findOneForOwner(id, ownerId)`): changing an ID in the URL returns 404. Tests: `owner_cannotReadAnotherOwnersRoom_returns404`, `owner_cannotEditAnotherOwnersRoom_returns404`.
- Profile endpoints take no user id.
- BCrypt (strength 10). JWT expires after 60 min, revoked on logout, invalidated on password change/deactivation (token version). Account lockout after 5 failed logins.
- CORS limited to `CORS_ORIGINS` (default http://localhost:5173), no `*`.
- Secrets only in environment variables: `DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`, `SEMAPHORE_API_KEY`; `.env` and `application-local.properties` are git-ignored.
- Responses use DTOs; `User` entity / password hash is never returned (test `register_withValidData_...`).

## 4. Data integrity
- Column constraints: `nullable=false`, `unique`, `length`, `precision/scale`; unique `(owner_id, room_number)`.
- `@Transactional` on all multi-step services (lease create/end, tenant create, expiry job).
- No hard deletes: rooms are archived, tenants deactivated, leases ended, so no orphaned records.
- Pagination: `page` and `size` (default 100, max 200) on rooms, tenants, leases; total in `X-Total-Count` header.

## 5. External integration resilience
| System | Called from | Timeouts | Failure behavior | Logging | Key |
|--------|-------------|----------|------------------|---------|-----|
| Semaphore SMS | `SemaphoreClient` via `SmsService` | connect 5 s, read 10 s | Tenant saved, SMS logged FAILED, owner gets fallback password | `log.warn` | `SEMAPHORE_API_KEY` env var, backend only |
| SMTP email (reset link) | `MailService` | connect 5 s, read 5 s | Error logged, API still answers the same generic message (no crash, no email enumeration) | `log.error` | `application-local.properties` / env, git-ignored |
| Supabase PostgreSQL | Hikari/JPA | (add `spring.datasource.hikari.connection-timeout=10000` if not present) | Global handler returns 500 JSON without details | `log.error` | `DB_USERNAME` / `DB_PASSWORD` env |

## 6. Automated tests
List of the 18 tests in `RentEaseHardeningTests` mapped to: valid request, 400, 401, 403, other user's record, external failure.
Paste the final `mvn test` output screenshot here (Tests run: 18, Failures: 0).
