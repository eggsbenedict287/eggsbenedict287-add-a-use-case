# Students (STU) Design

> Realizes: UC-STU-deactivate-student (and the active-teammate change it forces in UC-EVA-submit-evaluation step 2)
> Depends on: FR-SEC-active-account, FR-SEC-authorization, FR-SEC-deny-unauthorized, BR-student-lifecycle, BR-deactivated-student, BR-submission-owed, BR-section-scoped-access, BR-evaluation-editable-until-close
> See: [use cases](../requirements/use-cases.md#student), [business rules](../requirements/business-rules.md), [architectural-design.md](architectural-design.md#shared-foundation-components) (shared-foundation component view; Crosscutting Concepts → Security & Compliance)
> Designed against `main` at `59f0267` (2026-12-13).

## Overview

The `student` slice of the shared foundation holds the student account: registration, search, view, edit, delete, and now deactivation. It sits in the REST API container and follows the binding conventions of the architecture-of-record (`Result` envelope, controller → service → repository, `Converter` DTOs, route rules in `SecurityConfiguration` backed by an `AuthorizationManager` + `*SecurityService` pair).

Before this design a student was deactivated by flipping the `enabled` flag through the general edit (`PUT /students/{studentId}`), with no warning and no confirmation; the flag was checked only at sign-in, so a token already issued stayed valid for up to two hours; teammates could still evaluate her; and a course admin not assigned to her course section was refused although BR-student-lifecycle admits her. This design gives deactivation its own route and authorization rule, enforces FR-SEC-active-account on every request, and applies BR-deactivated-student in the `evaluation` slice. Reminders already apply BR-submission-owed and need no change ([not.md](not.md)).

## Components & classes

```mermaid
classDiagram
    direction LR
    class StudentController {
        <<changed, student>>
        +deactivateStudent(studentId) Result
    }
    class StudentService {
        <<changed, student>>
        +deactivateStudent(studentId) Student
        +updateStudent(studentId, update) Student
    }
    class StudentSecurityService {
        <<changed, student>>
        +isCurrentUserInstructorOfStudentSection(studentId) boolean
        +isCurrentUserAdminOfStudentCourse(studentId) boolean
    }
    class StudentLifecycleAuthorizationManager {
        <<new, security>>
    }
    class ActiveAccountJwtAuthenticationConverter {
        <<new, security>>
        +convert(Jwt) AbstractAuthenticationToken
    }
    class StudentAlreadyDeactivatedException {
        <<new, system.exception>>
    }
    class EvaluationService {
        <<changed, evaluation>>
        +addPeerEvaluation(PeerEvaluation)
        +generateWeeklyPeerEvaluationReportForSection(sectionId, week)
    }
    class UserRepository {
        <<reused, user>>
    }
    class JwtAuthenticationConverter {
        <<reused, Spring Security>>
    }
    StudentController --> StudentService
    StudentLifecycleAuthorizationManager --> StudentSecurityService
    StudentService ..> StudentAlreadyDeactivatedException : throws (3a)
    ActiveAccountJwtAuthenticationConverter --> JwtAuthenticationConverter : delegates
    ActiveAccountJwtAuthenticationConverter --> UserRepository : findById(userId)
```

| Component | Status | File |
|---|---|---|
| `StudentController.deactivateStudent` | changed | [`student/StudentController.java`](../../backend/src/main/java/team/projectpulse/student/StudentController.java) |
| `StudentService.deactivateStudent`; `updateStudent` honors `enabled` only false → true | changed | [`student/StudentService.java`](../../backend/src/main/java/team/projectpulse/student/StudentService.java) |
| `StudentSecurityService.isCurrentUserAdminOfStudentCourse` (fails closed, modeled on `SectionSecurityService.isSectionOwner`) | changed | [`student/StudentSecurityService.java`](../../backend/src/main/java/team/projectpulse/student/StudentSecurityService.java) |
| `StudentLifecycleAuthorizationManager` + its route rule | new (trunk) | `security/authorizationmanagers/`, [`security/SecurityConfiguration.java`](../../backend/src/main/java/team/projectpulse/security/SecurityConfiguration.java) |
| `ActiveAccountJwtAuthenticationConverter`, replacing the `jwtAuthenticationConverter()` bean it wraps | new (trunk) | `security/` |
| `StudentAlreadyDeactivatedException` → 409 in `ExceptionHandlerAdvice` | new | `system/exception/` |
| `EvaluationService.addPeerEvaluation` (rejects a deactivated evaluatee); `generateWeeklyPeerEvaluationReportForSection` (keeps a deactivated student only for a week with evaluations of her, through `PeerEvaluationRepository.existsByWeekAndEvaluateeId`) | changed | [`evaluation/EvaluationService.java`](../../backend/src/main/java/team/projectpulse/evaluation/EvaluationService.java) |
| `deactivateStudent(id)` | new | [`frontend/src/apis/student/index.ts`](../../frontend/src/apis/student/index.ts) |
| Deactivate row action (active rows only) + step-4 consequences confirmation; the Status tag reads Active / Deactivated | changed | [`frontend/src/pages/students/Students.vue`](../../frontend/src/pages/students/Students.vue) |
| Status control shown only for a deactivated student (re-enable only) | changed | [`frontend/src/pages/students/EditStudentForm.vue`](../../frontend/src/pages/students/EditStudentForm.vue) |
| Peer evaluation form lists only teammates whose account is active (UC-EVA-submit-evaluation step 2, BR-deactivated-student); the server's 400 is the backstop, and when it refuses some rows the form keeps the rest saved and rebuilds from the server so a retry updates rather than resubmits, keeps what was typed in each row that failed, and sends the submission confirmation email once no row is left unsaved; with no teammate to evaluate it offers no save | changed | [`frontend/src/pages/evaluations/SubmitTeamsEvaluations.vue`](../../frontend/src/pages/evaluations/SubmitTeamsEvaluations.vue) |
| `SubmissionStatusService` (already excludes a deactivated student) | reused, unchanged | [`notification/SubmissionStatusService.java`](../../backend/src/main/java/team/projectpulse/notification/SubmissionStatusService.java) |

## Sequence

### UC-STU-deactivate-student: deactivate a student

```mermaid
sequenceDiagram
    actor U as Course admin / instructor
    participant V as Students.vue
    participant SC as SecurityConfiguration +<br/>StudentLifecycleAuthorizationManager
    participant C as StudentController
    participant S as StudentService
    participant R as StudentRepository
    U->>V: steps 1-3: find the student, choose Deactivate<br/>(offered only for an active student, 3a1)
    V->>U: step 4: consequences per BR-deactivated-student, confirm?
    alt 5a: cancel
        U->>V: decline
        V-->>U: close the warning; no request sent
    else step 5: confirm
        V->>SC: POST /students/{studentId}/deactivation
        alt 3b: not admin of her course, not assigned to her course section, or no such student
            SC-->>V: 403
        else allowed
            SC->>C: deactivateStudent(studentId)
            C->>S: deactivateStudent(studentId)
            S->>R: findById
            alt 3a2: already deactivated
                S-->>C: StudentAlreadyDeactivatedException
                C-->>V: 409
            else active
                S->>R: save(enabled = false)<br/>(team, WARs, peer evaluations untouched)
                C-->>V: 200 Result(StudentDto)
                V-->>U: step 6: "deactivated" message, refresh the list
            end
        end
    end
```

### FR-SEC-active-account: the deactivated student's next request

```mermaid
sequenceDiagram
    actor St as Deactivated student (token still unexpired)
    participant F as BearerTokenAuthenticationFilter
    participant A as ActiveAccountJwtAuthenticationConverter
    participant D as JwtAuthenticationConverter
    participant R as UserRepository
    St->>F: any authenticated API request
    F->>A: convert(jwt) (signature and expiry already verified)
    A->>R: findById(userId claim)
    alt missing or enabled = false
        A-->>F: DisabledException
        F-->>St: 401 via CustomBearerTokenAuthenticationEntryPoint
    else enabled
        A->>D: convert(jwt)
        D-->>F: authentication with authorities
    end
```

## API contract

| Endpoint | Caller (who may) | Request | Success | Errors, by extension |
|---|---|---|---|---|
| `POST /api/v1/students/{studentId}/deactivation` | the course admin of the course that owns her course section, or an instructor assigned to that course section | path `studentId` only; no body | 200 `Result` carrying the `StudentDto`, `enabled` false | 3a2 already deactivated → 409; 3b caller not permitted, or unknown id → 403; caller's own account deactivated → 401 |
| `PUT /api/v1/students/{studentId}` (changed) | unchanged | unchanged; `enabled` is honored only to change false → true | unchanged | — (an `enabled` false is ignored, not an error) |
| `POST /api/v1/evaluations` (changed) | unchanged | unchanged | unchanged | evaluatee deactivated → 400 naming the condition |
| `GET /api/v1/evaluations/sections/{sectionId}/week/{week}` (changed) | unchanged | unchanged | a deactivated student appears only if at least one evaluation of her exists for that week | — |
| every authenticated API route (changed) | — | — | — | the token's account is deactivated or gone → 401 |

Contract details both sides rely on:

- **Route rule.** `.requestMatchers(HttpMethod.POST, baseUrl + "/students/{studentId}/deactivation").access(studentLifecycleAuthorizationManager)`, placed with the other `/students/**` rules and before the deny-by-default `.denyAll()`. The pattern is exact, so neither `POST /students` (`permitAll`) nor any other rule matches it. The rule is the manager alone, with no extra role check.
- **Who passes the manager.** `isCurrentUserInstructorOfStudentSection` uses the course section's instructors (`Section.instructors`), not the team's instructor. `isCurrentUserAdminOfStudentCourse` compares the caller with `section.course.courseAdmin`. Both load through `StudentRepository`, so an id that names an instructor or no user is not a `Student`: both return false and the request gets 403 (BR-instructor-lifecycle stays out of reach). Neither may throw.
- **Bodies.** The 409 is `Result(false, StatusCode.CONFLICT, "<first> <last> is already deactivated.")`. The SPA shows it as an error message and refreshes the list (3a2). The 403 takes the shared Axios path to the forbidden page, which is acceptable for a denial (3b). The 401 for a deactivated account is the existing `AccountStatusException` mapping in `ExceptionHandlerAdvice` (`CustomBearerTokenAuthenticationEntryPoint` resolves through it), which already says "User account is abnormal."
- **Peer evaluations.** There is one record per evaluator, evaluatee, and week. The form posts one per teammate (`addPeerEvaluation`) and edits through `PUT /evaluations/{evaluationId}` (`updatePeerEvaluation`). So the 400 rejects only a *new* evaluation of a deactivated teammate, and an edit never hits it. The form lists active teammates plus any teammate the student already evaluated that week, so an existing evaluation of a deactivated teammate stays editable (BR-evaluation-editable-until-close).
- **Where Deactivate lives.** UC-STU-view-student is realized today by the `Students.vue` list and its edit dialog, so the row action is step 2's view. The search DTO already carries `enabled` (the Status tag), which drives 3a1.
- **Step-4 warning text** names every consequence BR-deactivated-student lists:
  - she can no longer sign in, and any session she has open stops working;
  - she stays on her team, and her weekly activity reports and peer evaluations are kept;
  - she owes nothing, and nobody owes a peer evaluation of her;
  - no new peer evaluation of her can be submitted, and the weekly report shows her only for weeks in which she was evaluated;
  - she can be reactivated later;
  - unlike deletion, nothing is removed.

## Key decisions

- **A dedicated `POST …/deactivation` route, not the general edit's `enabled` flag.** The flag path carries no warning or confirmation and shares the general edit's authorization rule, which also admits the student herself. Rejected: keeping the flag and adding a confirmation only in the browser, which leaves a server path that skips step 4. POST, not PUT, because a repeat is an error (3a2), not a no-op.
- **The general edit may re-enable but never deactivate.** Re-enabling stays as the interim path for UC-STU-reactivate-student, which is not built yet (its Associated Information records this). Rejected: removing `enabled` from the general edit entirely, which would leave no way to reactivate a student until that use case is built. The general edit's `GET` and `PUT` route rules therefore also admit `StudentLifecycleAuthorizationManager`, so a course admin not assigned to her course section, who may deactivate her, can also open the edit and reactivate her (BR-student-lifecycle).
- **Account status checked on every authenticated request, in the JWT authentication converter.** FR-SEC-active-account denies access "regardless of otherwise-valid credentials"; sign-in alone left an unexpired token working for up to two hours. Rejected: a token blocklist or a token-version claim (new persistent state for a two-hour token), and accepting the two-hour window (contradicts the FR). Cost: one primary-key lookup per request. It also covers a deactivated instructor (BR-instructor-lifecycle), so it is a trunk change with its own commit.
- **Authorization: admin of her course or an instructor assigned to her course section, by route rule.** BR-student-lifecycle with BR-section-scoped-access. Rejected: reusing `UserOwnershipAuthorizationManager`, which admits the student herself and does not admit an unassigned course admin.
- **An unknown student id is 403, not 404.** The authorization manager runs before the controller and fails closed, as `StudentSecurityService` documents, so the response never reveals which ids exist. Extension 3b covers both cases.
- **The report keeps a deactivated student only for weeks with at least one evaluation of her.** Since no new evaluation of her can be submitted, this shows her for the weeks before she left and omits her after. Rejected: a `deactivatedAt` column, which needs a migration and loses the history when reactivation clears it. The check is one `existsByWeekAndEvaluateeId` query, run only for a deactivated student, so an all-active course section pays nothing. Rejected: reading the count off `getPeerEvaluationAverage`'s result, which saves that query only by reshaping a method other reports share.
- **She stays on her team.** BR-deactivated-student. Rejected: unassigning her team, which detaches her records from their team and makes reactivation need a team re-assignment.

## Data model

No change. Deactivation sets the existing `enabled` column on the user (`PeerEvaluationUser`); see the SRS's Business Domain Model.

## Reuse & cross-cutting

- **Security:** the existing `SecurityConfiguration` deny-by-default rule set, the `AuthorizationManager` + `*SecurityService` pattern, and `CustomBearerTokenAuthenticationEntryPoint` for the 401.
- **Notifications:** `SubmissionStatusService` already applies BR-submission-owed, so reminders and "has not submitted" lists skip a deactivated student with no change ([not.md](not.md)).
- **Peer evaluation:** `PeerEvaluationIllegalArgumentException` (400, names the unmet condition) for the deactivated-evaluatee rejection; `updatePeerEvaluation` is unchanged, so an existing evaluation of her stays editable while its window is open (BR-evaluation-editable-until-close).

## Tests

| Flow | Level | Asserts |
|---|---|---|
| Main: an instructor assigned to her course section deactivates her | integration | 200; she reads `enabled` false; her team, weekly activity reports, and peer evaluations are unchanged |
| Main: the course admin of her course, not assigned to her course section, deactivates her | integration | 200; `enabled` false |
| Main step 4: the warning before deactivating | manual (no automated frontend tests) | the warning lists each consequence from BR-deactivated-student and asks for confirmation; no request is sent until she confirms |
| Main step 6: the confirmation after deactivating | manual (no automated frontend tests) | after the 200, the system alerts that this student has been deactivated, and her row shows her as deactivated |
| 3a1: the action is not offered for a student who is already deactivated | manual (no automated frontend tests) | a deactivated student's row offers no deactivate action; the 409 below is the automated guard |
| 3a2: she is already deactivated | unit and integration | 409; nothing saved |
| 3b: an instructor of another course section; the course admin of another course, not assigned to her course section; a student (another student and herself); an unknown id | integration | 403 for each; she stays active |
| 5a: cancel at the warning | manual (the repo has no automated frontend tests) | no request is sent; she stays active. Not automated: the trace names it untested |
| Consequence: her unexpired token, and her sign-in | integration | her next request with the old token is 401; sign-in with her password is 401 |
| Consequence: a teammate submits a new evaluation of her; a teammate edits an existing one in its open window | unit and integration | 400 naming the condition; 200 |
| Consequence: the weekly peer evaluation report | unit | a week with an evaluation of her lists her; a week without omits her |
| UC-EVA-submit-evaluation step 2: the form omits a deactivated teammate | manual (no automated frontend tests) | the form for her teammate lists only active teammates; the server-side 400 above is the automated guard |
| General edit | unit | `enabled` false is ignored (she stays active); `enabled` true re-enables a deactivated student |
| Trunk: a deactivated instructor's unexpired token | integration | 401 |

## Open questions / risks

- **Accepted races.** If a student is deleted between the guard and the service, the request gets 404 instead of 403; it is still denied. Two simultaneous deactivations can both return 200 because there is no optimistic lock; the end state is the same and 3a2 only concerns a request made after she is deactivated.
- **The per-request check runs wherever a bearer token is sent**, so a stale token on a public route also gets 401. The SPA signs in with HTTP Basic, so its sign-in is unaffected.
- **Test data.** The dev seed (`seed/DataInitializer.java`) has an instructor of another course section and a course admin of another course, but no course admin left unassigned from her own course's course section. `StudentDeactivationIntegrationTest` removes the course admin from the student's course section inside the test's own rolled-back transaction rather than changing the seed, so no existing integration test's data moves.

- The per-request lookup adds one primary-key read to every authenticated request. At this deployment's scale that is acceptable; if it ever is not, a short-lived cache is the next step, at the cost of a bounded delay before deactivation takes effect.
