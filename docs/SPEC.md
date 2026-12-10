# Online Chat Server — Specification

Derived from `docs/REQUIREMENTS.md`. Where the brief was ambiguous, contradictory or
silent, a decision was taken and recorded here; `§x.y.z` references point back to the
original brief.

---

## 1. How to read this document

Every requirement has an id (`R<group>.<n>`), a priority label, a source reference, a
one-sentence statement, and acceptance criteria written so that each criterion maps to
one automated test.

| Label | Meaning |
|---|---|
| **[MUST]** | Must-have. The project is not complete without it. Derived from §1–§5 of the brief. |
| **[POLISH]** | Built only after every MUST is done. Not in the brief; improves the result. |
| **[STRETCH]** | §6 of the brief (Jabber/XMPP). Attempted only if the core finishes early. |

Acceptance criteria avoid adjectives. Where the brief says "fast" or "low latency", this
document substitutes the numeric budget from §3.2. Values that recur (60 s, 15 s,
3072 bytes, 50/page, 20 MB, 3 MB, 30 days) are defined once in section 4 and referenced
by name.

---

## 2. Decisions and contradiction log

The brief contains four direct contradictions and several gaps. Each is resolved once,
here, and the resolution is reflected in every requirement that depends on it.

| # | Issue in the brief | Resolution | Rationale |
|---|---|---|---|
| **D1** | §4.1.1 says rooms+contacts are on the **right** and that members are on the **right**; the wireframe draws rooms+contacts in the **left** column (while labelling it "RIGHT SIDEBAR") and members on the right. | Follow the wireframe: rooms+contacts **left**, chat **centre**, members/room info **right**. | Both panels cannot occupy the same side. The drawn layout is unambiguous and conventional; "right" in §4.1.1 is treated as an editing error. |
| **D2** | §2.4.8 states that removing a user from a room **is** a ban; the Manage Room wireframe offers `[Ban]` and `[Remove from room]` as separate buttons. | One operation only. Removal and ban are the same action: drop membership + insert into the ban list. The UI exposes a single `[Ban]` action. | §2.4.8 is explicit prose; two buttons would imply a soft-kick state that the brief never defines anywhere else. |
| **D3** | The sign-in wireframe shows "[ ] Keep me signed in", but §2.1.3 requires persistent login and §3.5 forbids idle logout. | The checkbox is real and opt-in. Checked → persistent cookie, `SESSION_TTL` absolute expiry, sliding on use. Unchecked → browser-session cookie. Neither expires through inactivity. | Persistence stays available per §2.1.3 and the user chooses; no idle timeout in either case, satisfying §3.5. |
| **D4** | §6 requires an "admin" connection dashboard, but §1–§5 define only *room* admins. | A minimal server-wide `SYSADMIN` role exists (R10.x), seeded from environment variables. Powers limited to server stats, session administration and the §6 dashboards. | §6 needs a role to protect its screens. Deliberately **not** granted read access to rooms or private messages, which §1–§5 never authorise. |
| **G1** | §2.3.5 says a banned user "cannot contact in any way" without defining the boundary. | Blocking is **DM-level only** (R4.8): it blocks direct messages, friend requests and room invitations. Shared rooms are unaffected. | Per-viewer filtering of room history makes conversations incoherent for third parties and makes every history query viewer-dependent. |
| **G2** | §2.1.5 defines what happens to rooms the deleted user **owned**, and is silent about their messages elsewhere. | The author is anonymised to a tombstone user; messages in rooms they did not own **remain** (R1.11). | Purging them would tear holes in other people's conversations and leave every reply dangling. |
| **G3** | §2.1.4 requires password reset, but the system has no mail infrastructure and §2.1.2 waives email verification. | A **Mailpit** container is part of `docker compose`; Spring sends real SMTP to it and the reset link is read from its web inbox on port 8025 (R1.9). | The flow is realistic and testable by a reviewer out of the box, with no external credentials or accounts. |
| **G4** | §2.2.2/§2.2.3 define AFK and offline in terms of "interaction" and "tabs closed" without any mechanism. | Per-tab heartbeat with server-side aggregation; AFK at `AFK_THRESHOLD`; offline after `OFFLINE_GRACE` from losing the last connection (R3.2–R3.5). | Makes the three states observable and testable, and stops offline flicker on refresh, laptop sleep and network blips. |
| **G5** | §2.7.1 says the unread indicator clears "when the user opens the chat", which a stale background tab would satisfy forever. | Clears when the chat is open **and** the tab is visible **and** the view is scrolled to the bottom (R8.3). | Prevents a forgotten background tab from silently swallowing every unread signal for that chat. |
| **G6** | §3.4 allows 20 MB files but only 3 MB images, without saying what happens to an oversized image. | Oversized images are **rejected** with an explicit error; the type is determined by content sniffing, not by file extension (R7.2). | Honours both limits literally; sniffing prevents bypassing the image limit by renaming `.png` to `.bin`. |
| **G7** | Uniqueness of email, username and room name does not state case sensitivity. | Case-insensitive, enforced by unique indexes on `lower(value)`; the display case is preserved (R1.2, R1.3, R5.2). | Case-sensitive uniqueness is a free impersonation vector (`Alice` vs `alice`). |
| **G8** | §2.4.3 says public rooms may be joined freely, but never says whether a non-member may read one first. | Joining is required to read anything; the catalog exposes only name, description and member count (R5.5). | Keeps membership as the single uniform access check behind every message and attachment query, which is what makes §2.6.4 enforceable. |

---

## 3. Technology and architecture

| Area | Decision |
|---|---|
| Backend | Java 21, Spring Boot 3 (Web, Security, Validation, Messaging, Mail, Data JPA) |
| Database | PostgreSQL 16 — the only datastore |
| Migrations | Flyway, versioned SQL |
| Frontend | React 18 + TypeScript, built with Vite, served by nginx |
| Realtime | STOMP over WebSocket (`spring-websocket`, in-memory simple broker) |
| Mail | Spring Mail → Mailpit (SMTP 1025, web inbox 8025) |
| File storage | Local filesystem on a Docker volume, opaque UUID paths |
| Password hashing | BCrypt via Spring Security `PasswordEncoder` |
| Tests | JUnit 5, Testcontainers (real Postgres), MockMvc, STOMP integration client |

**Deliberately excluded:** Redis, external message brokers, object storage. The brief's
ceiling is 300 concurrent users and 1000 members per room, which a single JVM serves
comfortably. Consequences accepted and recorded: the application runs as a **single
instance**, and presence lives in JVM memory, rebuilt from client reconnects after a
restart.

```
                    +------------+
  browser --------->|  nginx     |   static SPA; proxies /api and /ws
   (N tabs)         |  (web)     |
                    +-----+------+
                          | HTTP + WebSocket
                    +-----v------------------------------+
                    |  app (Spring Boot)                 |
                    |  REST . STOMP broker . presence    |
                    |  registry (in-memory) . file store |
                    +-----+---------------+--------------+
                          | JDBC          | SMTP
                    +-----v-----+   +-----v-----+
                    | postgres  |   |  mailpit  |
                    +-----------+   +-----------+
                          |
                    +-----v---------------+
                    | volume: /data/files |
                    +---------------------+
```

---

## 4. Shared constants

Referenced by name throughout the acceptance criteria.

| Constant | Value | Source |
|---|---|---|
| `AFK_THRESHOLD` | 60 s with no interaction in any tab | §2.2.2 |
| `HEARTBEAT_INTERVAL` | 15 s | G4 |
| `OFFLINE_GRACE` | 15 s after the last connection closes | G4 |
| `MESSAGE_MAX_BYTES` | 3072 bytes, UTF-8 encoded | §2.5.2 |
| `HISTORY_PAGE_SIZE` | 50 messages | §3.3 |
| `MAX_FILE_BYTES` | 20 MB | §3.4 |
| `MAX_IMAGE_BYTES` | 3 MB | §3.4 |
| `ROOM_MEMBER_CAP` | 1000 | §3.1 |
| `SESSION_TTL` | 30 days (persistent sessions) | D3 |
| `RESET_TOKEN_TTL` | 60 minutes | G3 |
| `UNREAD_BADGE_CAP` | counts above 99 display as `99+` | G5 |
| `DELIVERY_BUDGET` | 3 s from send to receipt | §3.2 |
| `PRESENCE_BUDGET` | 2 s from state change to observers | §3.2 |
| `LOGIN_THROTTLE` | 10 failed attempts per email+IP per 15 min | R1.6 |
| `SEND_RATE_LIMIT` | 20 messages per 10 s per user | R6.11 |

---

## 5. Requirements

### R1 — Accounts and authentication

#### R1.1 Self-registration — [MUST]
*Source: §2.1.1*
A visitor can create an account with email, unique username and password.

- **AC1** Posting a valid email, unused username and password creates the account and returns 201.
- **AC2** The response never contains the password or its hash.
- **AC3** Registration with a missing or malformed email is rejected with 400 and a field-level error.
- **AC4** The registration form requires password confirmation client-side; a mismatch blocks submission.
- **AC5** No email verification step is required — the account is immediately usable for sign-in.

#### R1.2 Email uniqueness, case-insensitive — [MUST]
*Source: §2.1.2, G7*
Email addresses are unique irrespective of case.

- **AC1** Registering `A@example.com` after `a@example.com` exists fails with 409.
- **AC2** The stored email is lowercased; a unique index on `lower(email)` exists in the schema.
- **AC3** Sign-in succeeds with any capitalisation of the registered address.

#### R1.3 Username uniqueness, format and immutability — [MUST]
*Source: §2.1.2, G7*
Usernames are unique case-insensitively, constrained in format, and can never be changed.

- **AC1** Registering `Alice` when `alice` exists fails with 409.
- **AC2** Usernames shorter than 3 or longer than 32 characters, or containing anything outside `[a-zA-Z0-9_.-]`, are rejected with 400.
- **AC3** The original capitalisation is preserved and shown everywhere the user appears.
- **AC4** No API endpoint accepts a username change; the profile screen renders the username as read-only text.

#### R1.4 Secure password storage — [MUST]
*Source: §2.1.4*
Passwords are stored only as BCrypt hashes.

- **AC1** After registration, the `app_user.password_hash` column starts with `$2` and does not contain the plaintext.
- **AC2** Two accounts registered with the identical password have different hashes (distinct salts).
- **AC3** No log line, API response or error message contains a plaintext password.

#### R1.5 Sign in with email and password — [MUST]
*Source: §2.1.3*
Registered users authenticate with email and password and receive a session.

- **AC1** Correct credentials return 200, set the session cookie, and the response body identifies the current user.
- **AC2** A wrong password returns 401 with a message that does not reveal whether the email exists.
- **AC3** An unknown email returns the same 401 message and takes comparable time (no user enumeration by timing or wording).
- **AC4** Signing in creates exactly one new row in `user_session`.

#### R1.6 Failed-login throttling — [MUST]
*Source: new (interview)*
Repeated failed sign-ins for the same email+IP are throttled.

- **AC1** After `LOGIN_THROTTLE` failures, further attempts for that email+IP return 429 with a `Retry-After` header, even if the password is now correct.
- **AC2** A successful sign-in resets the counter for that email+IP.
- **AC3** The throttle is per email+IP, so one attacker cannot lock out an unrelated user from a different address.

#### R1.7 Sign out affects only the current session — [MUST]
*Source: §2.1.3, §2.2.4*
Signing out invalidates the current browser session and nothing else.

- **AC1** With sessions open in browsers A and B, signing out in A returns 204, deletes only A's `user_session` row, and clears A's cookie.
- **AC2** Browser B continues to make authenticated requests successfully.
- **AC3** A's WebSocket connections are closed; B's remain open.
- **AC4** Reusing A's old cookie value returns 401.

#### R1.8 Password change for signed-in users — [MUST]
*Source: §2.1.4*
A signed-in user changes their password by supplying the current one.

- **AC1** Supplying the correct current password and a valid new one returns 204 and the new password works on next sign-in.
- **AC2** A wrong current password returns 400 and leaves the stored hash unchanged.
- **AC3** Other active sessions of the same user **remain valid** after a voluntary change (contrast R1.10 AC4).
- **AC4** No periodic forced password change exists anywhere in the system.

#### R1.9 Password reset by emailed link — [MUST]
*Source: §2.1.4, G3*
"Forgot password" sends a reset link by email, deliverable and verifiable in the default Docker environment.

- **AC1** Submitting a registered email enqueues an SMTP message containing a single-use reset URL; the message is visible in the Mailpit inbox on port 8025.
- **AC2** Submitting an unregistered email returns the same success response and sends nothing (no account enumeration).
- **AC3** Opening the link shows a set-new-password form; submitting it updates the hash and signs the user in.

#### R1.10 Reset token properties — [MUST]
*Source: §2.1.4, interview*
Reset tokens are single-use, time-limited, and invalidate other sessions.

- **AC1** A token used once cannot be used again — the second attempt returns 400.
- **AC2** A token older than `RESET_TOKEN_TTL` is rejected with 400.
- **AC3** Requesting a new reset link invalidates any previously issued, unused token for that account.
- **AC4** Completing a reset deletes **all** of that user's `user_session` rows except the one created by the reset itself, and closes their other WebSocket connections.

#### R1.11 Delete account — [MUST]
*Source: §2.1.5, G2*
A user can delete their account; owned rooms are destroyed, other content is preserved under an anonymous identity.

- **AC1** After deletion, sign-in with those credentials fails and all of the user's sessions are gone.
- **AC2** Every room the user **owned** is deleted, together with all of its messages and all of its attachment files on disk.
- **AC3** Memberships in rooms owned by others are removed, and the member count of those rooms decreases by one.
- **AC4** Messages the user wrote in rooms they did not own **remain visible**, attributed to a tombstone user.
- **AC5** Files they uploaded to rooms they did not own remain on disk and remain downloadable by that room's members (§2.6.5).
- **AC6** Existing DM threads with the deleted user remain visible to the other party and are frozen read-only.
- **AC7** The action requires an explicit confirmation modal that states the owned rooms will be destroyed and names them.

#### R1.12 Deleted-user identity and name release — [MUST]
*Source: §2.1.5, G2, interview*
A deleted account leaves a neutral tombstone, and its username and email become available again.

- **AC1** Messages from a deleted account display as `deleted user` with no avatar, no profile link and no presence dot.
- **AC2** The tombstone row retains no email, no password hash and no session rows.
- **AC3** The freed username can be registered by a different person afterwards, and doing so does **not** re-attribute any historical message to the new owner.

---

### R2 — Sessions

#### R2.1 Server-side sessions with an opaque cookie — [MUST]
*Source: §2.1.3, §2.2.4, interview*
Authentication state is a database row referenced by an opaque token in an HttpOnly cookie.

- **AC1** Each sign-in inserts a `user_session` row holding user id, user agent, IP, created-at, last-seen-at and expires-at.
- **AC2** The cookie is `HttpOnly`, `SameSite=Lax`, `Path=/`, and `Secure` when served over HTTPS.
- **AC3** The cookie value is a cryptographically random token of at least 128 bits and carries no user data.
- **AC4** Deleting the row makes the next request with that cookie return 401 — with no further delay or token lifetime involved.
- **AC5** The same cookie authenticates the WebSocket handshake; no separate token is passed in the STOMP CONNECT frame.

#### R2.2 "Keep me signed in" — [MUST]
*Source: §2.1.3, §3.5, D3*
Login persistence across browser restart is opt-in via the sign-in checkbox.

- **AC1** With the box checked, the cookie has `Max-Age` equal to `SESSION_TTL` and the session survives a browser restart.
- **AC2** With the box unchecked, the cookie is a session cookie and is gone after the browser is fully closed and reopened.
- **AC3** A persistent session expires `SESSION_TTL` after its last use; `last_seen_at` is refreshed on authenticated requests, sliding the expiry.
- **AC4** A request bearing an expired session's cookie returns 401 and the row is removed.

#### R2.3 No inactivity logout — [MUST]
*Source: §3.5*
Sessions are never terminated for idleness.

- **AC1** A session that has made no request for longer than `AFK_THRESHOLD` or any other idle period still authenticates successfully, up to `SESSION_TTL`.
- **AC2** Being AFK or offline (R3) has no effect whatsoever on session validity.

#### R2.4 Active sessions list — [MUST]
*Source: §2.2.4*
A user can see all of their own active sessions with identifying details.

- **AC1** The Sessions screen lists one entry per active session showing browser/OS (parsed from the user agent), IP address, creation time and last-seen time.
- **AC2** The entry corresponding to the requesting browser is marked "This device".
- **AC3** The list contains only the requesting user's sessions; no endpoint exposes another user's sessions (except R10.3 for `SYSADMIN`).

#### R2.5 Remote logout of a selected session — [MUST]
*Source: §2.2.4*
A user can terminate any of their own sessions from the Sessions screen.

- **AC1** Revoking a listed session deletes that row and the targeted browser's next request returns 401.
- **AC2** The revoked browser's WebSocket connections are closed within `PRESENCE_BUDGET`, and presence is recalculated per R3.3.
- **AC3** The requesting session and all other sessions are unaffected.
- **AC4** A "Sign out all other sessions" action revokes every session except the current one.

#### R2.6 Expired session cleanup — [MUST]
*Source: §2.2.4, D3*
Expired session rows do not accumulate indefinitely.

- **AC1** A scheduled job deletes rows whose `expires_at` has passed, at least daily.
- **AC2** Expiry is enforced at authentication time regardless of whether the job has run, so a stale row is never usable.

---

### R3 — Presence and multi-tab behaviour

#### R3.1 Three presence states — [MUST]
*Source: §2.2.1*
Every user is in exactly one of `online`, `afk`, `offline`.

- **AC1** Contact lists and room member lists render a distinct indicator per state (filled, half, hollow) with an accessible text label.
- **AC2** No fourth state is ever emitted by the API.

#### R3.2 Per-tab activity heartbeat — [MUST]
*Source: §2.2.2, G4*
Each open tab holds its own connection and reports its own last-interaction time.

- **AC1** Every tab opens its own WebSocket connection on load and registers it against the user's session.
- **AC2** Each tab sends a heartbeat every `HEARTBEAT_INTERVAL` carrying the time of its most recent interaction.
- **AC3** Interaction means any of: keypress, pointer input, scroll, touch, or the tab gaining focus. Passive receipt of messages is **not** interaction.
- **AC4** Heartbeats continue while the tab is in the background, reporting the unchanged last-interaction time.

#### R3.3 Server-side aggregation across tabs — [MUST]
*Source: §2.2.3, G4*
The server derives one presence state per user by taking the most recent activity across all of that user's connections.

- **AC1** With two tabs open, one active and one idle for 5 minutes, the user is reported `online`.
- **AC2** Presence is aggregated across **all** of the user's sessions and devices, not just one browser.
- **AC3** Closing one of two tabs does not change the user's state if the remaining tab is active.

#### R3.4 AFK threshold — [MUST]
*Source: §2.2.2, §2.2.3*
A user becomes AFK only when every one of their tabs has been idle beyond the threshold.

- **AC1** When all tabs have reported no interaction for `AFK_THRESHOLD`, observers see `afk` within `PRESENCE_BUDGET` of the threshold being crossed.
- **AC2** Any interaction in any tab returns the user to `online` within `PRESENCE_BUDGET`.
- **AC3** A user with exactly one tab, idle for 59 s, is still `online`.

#### R3.5 Offline detection with grace period — [MUST]
*Source: §2.2.3, G4*
A user goes offline only after losing their last connection and not returning within the grace period.

- **AC1** Closing the last tab makes observers see `offline` after `OFFLINE_GRACE`, and not before.
- **AC2** A page refresh that reconnects within `OFFLINE_GRACE` produces no `offline` broadcast at all.
- **AC3** A user who had been AFK and closes their last tab transitions to `offline`, not back to `online`.
- **AC4** A dropped connection (network loss) behaves identically to a closed tab — the grace period applies and the client retries.

#### R3.6 Presence propagation latency — [MUST]
*Source: §2.7.2, §3.2*
Presence changes reach interested clients quickly.

- **AC1** With a test harness observing a second user, each state change is received within `PRESENCE_BUDGET` of the triggering event.
- **AC2** Presence changes are pushed over the existing WebSocket; clients never poll an endpoint for them.

#### R3.7 Presence visibility scope — [MUST]
*Source: §2.2.1 (assumption A1)*
Presence is disclosed only to users with a relationship to the subject.

- **AC1** A user receives presence updates for their friends and for members of rooms they belong to.
- **AC2** A user with no shared room and no friendship receives no presence information about another user, and the API returns none when queried directly.
- **AC3** Leaving a room stops the former member from receiving presence for that room's other members (unless a friendship or another shared room remains).

#### R3.8 Cross-tab UI consistency — [MUST]
*Source: §2.2.3, §3.5*
A user's tabs show consistent state without interfering with each other.

- **AC1** A message sent in one tab appears in the other tab's open view within `DELIVERY_BUDGET`.
- **AC2** Clearing unread in one tab clears the badge in the other tab (R8.4).
- **AC3** Two tabs may have different chats open simultaneously, each behaving independently.
- **AC4** Opening a second tab never disconnects or degrades the first.

#### R3.9 Reconnection — [MUST]
*Source: §3.6*
Clients recover automatically from connection loss.

- **AC1** After the server is restarted, each open tab reconnects automatically with exponential backoff, capped at 30 s.
- **AC2** On reconnect the client refetches the current state of the open chat and any messages missed while disconnected, with no duplicate rows rendered.
- **AC3** While disconnected the UI shows a non-blocking "reconnecting" indicator and disables the send button.

---

### R4 — Contacts, friends and blocking

#### R4.1 Friend list — [MUST]
*Source: §2.3.1*
Each user has a personal contact list.

- **AC1** The contacts panel lists confirmed friends with their presence indicator and unread badge.
- **AC2** Friendship is mutual: once confirmed, each party appears in the other's list.

#### R4.2 Send a friend request by username — [MUST]
*Source: §2.3.2*
Users can request friendship by typing an exact username, with optional text.

- **AC1** A request to an existing username creates a pending request visible to the recipient and returns 201.
- **AC2** An unknown username returns 404 with a clear message.
- **AC3** An optional free-text note up to 500 characters is stored and shown to the recipient.
- **AC4** Requesting friendship with yourself, or with an existing friend, returns 400.
- **AC5** A second request to the same person while one is pending returns 409 rather than creating a duplicate.

#### R4.3 Send a friend request from a room member list — [MUST]
*Source: §2.3.2*
Users can start a friend request from the members panel of a room.

- **AC1** The member list offers "Add friend" for any member who is not already a friend and not blocked.
- **AC2** The action produces the same pending request as R4.2 and the entry immediately shows "Request sent".

#### R4.4 Confirmation required — [MUST]
*Source: §2.3.3*
Friendship exists only after the recipient accepts.

- **AC1** While a request is pending, neither party appears in the other's friend list.
- **AC2** Accepting creates the friendship for both parties and both lists update live within `DELIVERY_BUDGET`.
- **AC3** Declining removes the request and sends no notification to the sender beyond the request disappearing.
- **AC4** Until acceptance, DMs between the two are refused (R4.11).
- **AC5** If B requests A while A's request to B is already pending, the two are joined as friends immediately and both requests are consumed (assumption A3).

#### R4.5 Requests inbox — [MUST]
*Source: §2.3.2, §2.4.9*
Pending friend requests and room invitations share one inbox.

- **AC1** The top menu shows a badge with the count of pending items.
- **AC2** The inbox lists friend requests (with their note) and room invitations, each with accept and decline actions.
- **AC3** Accepting or declining removes the item and updates the badge live in all of the user's tabs.

#### R4.6 Remove a friend — [MUST]
*Source: §2.3.4, interview*
Removing a friend is one-sided in effect on the lists and freezes the DM thread.

- **AC1** Removing B from A's friends also removes A from B's friends (friendship is a single mutual record).
- **AC2** The existing DM thread stays visible to both, with full history, and neither can send a new message.
- **AC3** The composer is replaced by an explanatory line stating that you must be friends to exchange messages.
- **AC4** If the two become friends again, the same thread becomes writable and retains its entire history.
- **AC5** No messages or attachments are deleted by unfriending.

#### R4.7 Block a user — [MUST]
*Source: §2.3.5*
A user can block another user, which also terminates any friendship.

- **AC1** Blocking B removes any friendship between A and B and cancels any pending request in either direction.
- **AC2** The block is recorded with its direction and timestamp.
- **AC3** A blocks B and B blocks A are independent records; unblocking by one does not clear the other's block.

#### R4.8 Effect of a block — [MUST]
*Source: §2.3.5, §2.3.6, G1*
A block prevents all direct contact between the pair while leaving shared rooms untouched.

- **AC1** Neither party can send a DM to the other; attempts return 403.
- **AC2** Friend requests in either direction are refused with 403.
- **AC3** Room invitations in either direction are refused with 403.
- **AC4** The existing DM history remains visible to both parties and is read-only.
- **AC5** In a room both belong to, both remain members, and each continues to see the other's messages and presence — no message is hidden or filtered.
- **AC6** Neither party is removed from any room as a result of the block.

#### R4.9 Block disclosure — [MUST]
*Source: §2.3.5, interview*
The blocked party is not told that they were blocked.

- **AC1** The blocker's view of the thread shows "You blocked <username>" with an `[Unblock]` action.
- **AC2** The blocked party's composer is disabled with the neutral text "You can no longer message this user", which does not mention a block or name who initiated it.
- **AC3** No API response, error message or payload field reveals to the blocked party that a block record exists.

#### R4.10 Unblock — [MUST]
*Source: §2.3.5*
A block can be lifted by the user who created it.

- **AC1** Unblocking restores the ability to send friend requests and invitations between the pair.
- **AC2** Friendship is **not** restored automatically; the DM thread stays frozen until they are friends again (R4.11).
- **AC3** Only the blocker can lift their own block; no other user, including a `SYSADMIN`, has an endpoint to do so.

#### R4.11 Direct messages require friendship — [MUST]
*Source: §2.3.6*
A DM can be sent only between friends with no block in either direction.

- **AC1** Sending to a non-friend returns 403 and no message row is created.
- **AC2** Sending where either side has blocked the other returns 403.
- **AC3** Sending between friends with no block succeeds and is delivered per R6.9.
- **AC4** The rule is enforced server-side on every send, not only by hiding the composer.

---

### R5 — Rooms, roles, bans and invitations

#### R5.1 Create a room — [MUST]
*Source: §2.4.1, §2.4.2*
Any authenticated user can create a room and becomes its owner.

- **AC1** Creating a room with a name, description and visibility returns 201 and the creator is recorded as owner.
- **AC2** The creator is simultaneously a member and an admin of the new room.
- **AC3** The room appears immediately in the creator's room list in all their tabs.

#### R5.2 Room properties and unique names — [MUST]
*Source: §2.4.2, G7*
Rooms carry name, description, visibility, owner, admins, members and a ban list, with globally unique names.

- **AC1** Creating a room whose name differs only by case from an existing one fails with 409.
- **AC2** A unique index on `lower(name)` exists in the schema.
- **AC3** Names are trimmed and must be 3–50 characters; descriptions are optional, maximum 500 characters.
- **AC4** The room detail response exposes owner, admin list, member count and (for admins) the ban list.

#### R5.3 Public catalog with search — [MUST]
*Source: §2.4.3*
Public rooms are discoverable through a searchable catalog.

- **AC1** The catalog lists every public room with its name, description and current member count.
- **AC2** No private room appears in the catalog under any query (R5.7).
- **AC3** Search matches a case-insensitive substring of the name or description (assumption A2) and returns results within 1 s for 1000 rooms.
- **AC4** The member count shown equals the number of current members, excluding banned users.

#### R5.4 Join a public room — [MUST]
*Source: §2.4.3, §2.4.5*
Any authenticated user may join any public room unless banned from it.

- **AC1** Joining returns 200, adds membership, and the room appears in the user's room list.
- **AC2** A user on that room's ban list receives 403 and no membership is created (R5.12).
- **AC3** Joining a room at `ROOM_MEMBER_CAP` returns 409 with a "room is full" message (R5.18).
- **AC4** On joining, the user can read the room's **entire** history, including messages sent before they joined.

#### R5.5 Reading requires membership — [MUST]
*Source: §2.4.3, G8*
Nothing inside a room is readable to a non-member.

- **AC1** Requesting messages of a room the caller is not a member of returns 403, whether the room is public or private.
- **AC2** The catalog entry exposes only name, description and member count — never messages, members or attachments.
- **AC3** Attachment downloads from a room the caller does not belong to return 403 (R7.5).

#### R5.6 Leaving rooms; the owner cannot leave — [MUST]
*Source: §2.4.5*
Members may leave freely; the owner may not.

- **AC1** A member leaving returns 204, drops membership, decrements the member count, and does **not** create a ban entry.
- **AC2** A user who left a public room may rejoin freely (they are not banned).
- **AC3** The owner's leave attempt returns 403 and the UI offers "Delete room" instead.
- **AC4** Leaving removes the room from the user's room list live, in all of their tabs.

#### R5.7 Private rooms are invitation-only — [MUST]
*Source: §2.4.4*
Private rooms are invisible and unjoinable without an invitation.

- **AC1** A private room never appears in the catalog or in search results for a non-member.
- **AC2** A direct join request for a private room returns 403 even with a valid room id.
- **AC3** Membership is obtainable only by accepting an invitation (R5.8).

#### R5.8 Room invitations — [MUST]
*Source: §2.4.9, interview*
Owners and admins invite by username; the invitee must accept.

- **AC1** Only the owner or an admin can send an invitation; a plain member attempting it receives 403.
- **AC2** The invitation appears in the invitee's Requests inbox (R4.5); they are not added to the room until they accept.
- **AC3** Accepting grants membership and full history access; declining removes the invitation and notifies no one.
- **AC4** Inviting a user who is on that room's ban list returns 409.
- **AC5** Inviting a user who has blocked the inviter, or whom the inviter has blocked, returns 403 (R4.8 AC3).
- **AC6** A duplicate invitation while one is pending returns 409 rather than creating a second.
- **AC7** Invitations can be sent to private and public rooms alike.

#### R5.9 Owner and admin roles — [MUST]
*Source: §2.4.7*
Each room has exactly one owner, who is permanently an admin.

- **AC1** Every room has exactly one owner at all times; the schema enforces a non-null owner.
- **AC2** The owner is reported as an admin in every API response and cannot be removed from the admin list.
- **AC3** Attempting to demote the owner returns 403 for every caller, including the owner.
- **AC4** Admins can be promoted from members by the owner or by any admin.

#### R5.10 Admin powers — [MUST]
*Source: §2.4.7*
Admins moderate the room.

- **AC1** An admin can delete any message in the room (R6.6).
- **AC2** An admin can ban a member, which removes them (R5.12).
- **AC3** An admin can view the ban list including who banned each user and when (R5.13).
- **AC4** An admin can remove entries from the ban list.
- **AC5** An admin can promote a member to admin and demote a peer admin (R5.11).
- **AC6** A plain member attempting any of the above receives 403, and these controls are absent from their UI.

#### R5.11 Limits on admin-versus-admin actions — [MUST]
*Source: §2.4.7, interview*
Admins may demote peers but not ban or remove them; the owner is immune to everything.

- **AC1** An admin demoting another admin succeeds (per §2.4.7).
- **AC2** An admin attempting to ban or remove a **current admin** receives 403 with a message instructing them to demote first.
- **AC3** After demotion, the same target can be banned normally.
- **AC4** Any attempt by anyone to demote, ban or remove the owner returns 403.
- **AC5** The owner can demote, ban or remove any admin in a single action without demoting first.

#### R5.12 Room ban is a single action that blocks rejoining — [MUST]
*Source: §2.4.8, D2*
Removing a user from a room and banning them are the same operation.

- **AC1** Banning removes the target's membership and creates a ban-list entry recording the target, the actor and the timestamp.
- **AC2** The banned user's attempt to rejoin a public room returns 403 while the ban entry exists.
- **AC3** The room disappears from the banned user's room list live, within `DELIVERY_BUDGET`.
- **AC4** The UI presents exactly one action for this, labelled `[Ban]`, behind a confirmation modal; there is no separate kick that leaves rejoining possible.
- **AC5** After the ban entry is removed (R5.13), the user may join a public room again, or must be re-invited for a private one.

#### R5.13 Ban list management — [MUST]
*Source: §2.4.7, §4.5*
Admins can inspect and clear the room's ban list.

- **AC1** The Banned Users tab lists each banned username, who banned them and the date/time, matching the wireframe columns.
- **AC2** Unbanning removes the entry and returns 204.
- **AC3** Unbanning does not restore membership — the user must join or be invited again.
- **AC4** Non-admin members receive 403 when requesting the ban list, and the tab is not rendered for them.

#### R5.14 Consequences of losing room access — [MUST]
*Source: §2.4.8, §2.6.4*
Losing access to a room removes access to its messages and files immediately.

- **AC1** Immediately after being banned (or leaving), message history requests for that room return 403.
- **AC2** Attachment downloads from that room return 403, including for files the user uploaded themselves (§2.6.5).
- **AC3** Any open view of that room in any of the user's tabs is replaced by an access-lost notice within `DELIVERY_BUDGET`.
- **AC4** The attachment files themselves remain on disk and remain downloadable by current members.

#### R5.15 Room settings are owner-only — [MUST]
*Source: §4.5 Settings, interview*
Name, description and visibility can be changed only by the owner.

- **AC1** The owner can rename the room, subject to the uniqueness rule of R5.2.
- **AC2** An admin attempting to change name, description or visibility receives 403, and the Settings tab is read-only for them.
- **AC3** A rename keeps the room id stable; all memberships, messages and attachments remain attached and no client needs to re-join.

#### R5.16 Changing room visibility — [MUST]
*Source: §2.4.2, §4.5, interview*
Visibility can be switched in both directions, with explicit warning about history exposure.

- **AC1** Public → private removes the room from the catalog; all existing members keep their membership and access; new members require invitations.
- **AC2** Private → public lists the room in the catalog, and any user who subsequently joins can read the **entire** prior history.
- **AC3** The private → public confirmation modal states explicitly that all existing history will become readable by anyone who joins.
- **AC4** Banned users remain banned across a visibility change in either direction.

#### R5.17 Delete a room — [MUST]
*Source: §2.4.5, §2.4.6*
Only the owner can delete a room, which destroys all of its content permanently.

- **AC1** Deletion by the owner returns 204; an admin or member attempting it receives 403.
- **AC2** All messages in the room are deleted from the database.
- **AC3** All attachment files belonging to the room are deleted from disk, verified by their absence from the storage volume.
- **AC4** The room disappears from every member's room list within `DELIVERY_BUDGET`, and open views show a "room deleted" notice.
- **AC5** Deletion requires a confirmation modal in which the owner types or confirms the room name.

#### R5.18 Member cap — [MUST]
*Source: §3.1*
A room holds at most `ROOM_MEMBER_CAP` participants.

- **AC1** Joining or accepting an invitation to a full room returns 409 with a clear message.
- **AC2** The cap is enforced server-side under concurrent joins — a race cannot exceed it.

#### R5.19 Transfer room ownership — [POLISH]
*Source: not in brief (closes the §2.4.5 trap)*
An owner can hand the room to another member instead of deleting it.

- **AC1** The owner can designate any current member as the new owner; the action requires confirmation.
- **AC2** After transfer the former owner becomes a normal admin and may then leave the room (R5.6).
- **AC3** The new owner gains every owner-only power (R5.15, R5.17) and loses none of the admin ones.
- **AC4** Only the current owner can initiate a transfer.

---

### R6 — Messaging and history

#### R6.1 Send a message — [MUST]
*Source: §2.5.2, §4.3*
Users send plain, multiline, UTF-8 text with emoji to rooms and DMs.

- **AC1** A message sent to a room the user belongs to is persisted and delivered to all other members (R6.9).
- **AC2** Multiline input is preserved exactly, including interior blank lines; Enter sends and Shift+Enter inserts a newline.
- **AC3** Emoji and non-Latin scripts round-trip byte-identically through storage and delivery.
- **AC4** An empty or whitespace-only message with no attachment is rejected client-side and server-side.
- **AC5** Message content is rendered as text, never as HTML — a message containing markup appears literally and executes nothing.

#### R6.2 Message size limit — [MUST]
*Source: §2.5.2, interview*
Message text is capped at `MESSAGE_MAX_BYTES` measured in UTF-8 bytes.

- **AC1** A message whose UTF-8 encoding is exactly `MESSAGE_MAX_BYTES` is accepted; one byte more is rejected with 422.
- **AC2** The limit is enforced server-side independently of the client.
- **AC3** The composer shows a remaining-bytes counter once usage passes 90% and prevents exceeding the limit.
- **AC4** A multi-byte character that would straddle the limit is not accepted or truncated mid-character.

#### R6.3 Reply to a message — [MUST]
*Source: §2.5.3, §4.3*
Any message may reference an earlier message in the same chat.

- **AC1** Sending with a reply target stores the reference and the rendered message shows a quoted excerpt of the original with its author.
- **AC2** Clicking the quote scrolls to the original, loading older pages if required.
- **AC3** A reply target from a different chat is rejected with 400.
- **AC4** If the original is later deleted, the quote block renders "Message deleted" and the reply itself is unaffected (R6.5).
- **AC5** The composer shows a dismissible "Replying to <user>" chip, as in the wireframe.

#### R6.4 Edit own messages — [MUST]
*Source: §2.5.4, interview*
Authors can edit their own message text at any time.

- **AC1** The author editing their own message updates the text, sets `edited_at`, and pushes the update to all recipients within `DELIVERY_BUDGET`.
- **AC2** Edited messages display a gray "edited" marker next to the timestamp.
- **AC3** A non-author editing returns 403 — including room admins, who may delete but never edit.
- **AC4** Editing cannot add, replace or remove an attachment; an attachment's comment is separately editable by its author.
- **AC5** No time limit applies, and previous versions are not retained or exposed.
- **AC6** Edits are subject to the same `MESSAGE_MAX_BYTES` validation as sends.

#### R6.5 Delete messages, leaving a tombstone — [MUST]
*Source: §2.5.5, interview*
Deletion destroys content but preserves the position in the conversation.

- **AC1** The author deleting their own message clears its text and detaches its attachment, keeping the row.
- **AC2** The deleted message renders as gray italic "Message deleted"; when deleted by an admin, it reads "Message deleted by an admin".
- **AC3** The attachment file, if any, is removed from disk.
- **AC4** Replies that quoted the message keep their quote block, now showing "Message deleted".
- **AC5** No endpoint returns the original text after deletion; recovery is not supported.
- **AC6** The tombstone is pushed to all participants within `DELIVERY_BUDGET`.

#### R6.6 Admin message deletion in rooms — [MUST]
*Source: §2.5.5, §4.5*
Room admins can delete any message in their room.

- **AC1** An admin deleting another user's message in their room succeeds and produces the admin-attributed tombstone of R6.5 AC2.
- **AC2** A non-admin deleting another user's message receives 403.
- **AC3** DMs have no admins: neither participant can delete the other's message, and no moderation endpoint applies to a DM (§2.5.1).

#### R6.7 Chronological persistent history — [MUST]
*Source: §2.5.6, §3.3*
Messages are stored durably and always displayed in send order.

- **AC1** Messages render strictly ordered by `(created_at, id)`, which is stable across reloads and clients.
- **AC2** History survives a full restart of the application and database containers.
- **AC3** Two messages sent in the same millisecond have a deterministic, identical order for every viewer.

#### R6.8 Infinite scroll over large history — [MUST]
*Source: §2.5.6, §3.2, §3.3, §4.2*
Older history loads progressively and stays usable at 10,000+ messages.

- **AC1** Opening a chat loads the newest `HISTORY_PAGE_SIZE` messages.
- **AC2** Scrolling to the top loads the previous page using a keyset cursor on `(created_at, id)`; the query plan uses an index and contains no OFFSET.
- **AC3** After a page is prepended, the viewport stays anchored on the message the user was reading — the view does not jump.
- **AC4** In a seeded room of 10,000+ messages, each page request returns within 500 ms and scrolling back through 20 pages does not grow renderer memory without bound (older pages are unmounted).
- **AC5** Reaching the beginning of history shows an end-of-history marker and issues no further requests.

#### R6.9 Delivery and offline persistence — [MUST]
*Source: §2.5.6, §3.2*
Messages reach online recipients promptly and wait for offline ones.

- **AC1** A message reaches every connected recipient within `DELIVERY_BUDGET`.
- **AC2** A message addressed to an offline user is persisted and present when they next open the application, with its unread badge (R8).
- **AC3** Delivery reaches all of the recipient's tabs, not only the most recent one.
- **AC4** The sender's own other tabs also receive the message.

#### R6.10 Scroll behaviour on new messages — [MUST]
*Source: §4.2*
Autoscroll follows the user's reading position.

- **AC1** When the view is at the bottom, an incoming message scrolls it into view automatically.
- **AC2** When the user has scrolled up, an incoming message does **not** move the viewport.
- **AC3** In that case a "new messages" affordance appears and returns the user to the bottom when clicked.
- **AC4** Sending a message always scrolls the sender to the bottom.

#### R6.11 Send rate limiting — [MUST]
*Source: new (interview)*
A single user cannot flood a chat.

- **AC1** Exceeding `SEND_RATE_LIMIT` returns 429 and the message is not persisted.
- **AC2** The UI surfaces the rejection with a retry hint rather than silently dropping the message.
- **AC3** The limit is per user across all their tabs and sessions combined.

#### R6.12 Optimistic send and reconnect replay — [MUST]
*Source: §3.6 (assumption A4)*
A send in progress is never silently lost.

- **AC1** The message appears immediately in the sender's view in a pending state carrying a client-generated id.
- **AC2** On server acknowledgement the pending message is reconciled by client id into the confirmed message — never duplicated.
- **AC3** If the connection drops before acknowledgement, the message is retried on reconnect, and the server deduplicates by client id so no double post occurs.
- **AC4** A permanently failed send is shown as failed with a retry action, not removed.

#### R6.13 DMs behave like rooms — [MUST]
*Source: §2.5.1*
A direct message thread is a chat with exactly two fixed participants.

- **AC1** DMs support text, multiline, emoji, attachments, replies, editing, deletion, unread badges and infinite scroll identically to rooms.
- **AC2** A DM has exactly two participants for its entire life; no endpoint can add a third.
- **AC3** DMs have no roles, no admins, no ban list and no invitations.
- **AC4** Messages and attachments share the same storage, validation and access-check code paths as rooms, differing only in the membership rule.

#### R6.14 Message search — [POLISH]
*Source: not in brief*
Users can search message text in chats they belong to.

- **AC1** Search returns only messages from rooms the caller currently belongs to and DMs they participate in.
- **AC2** A room the caller was banned from yields no results, including messages they themselves wrote there.
- **AC3** Results link to the message in context, loading the surrounding page of history.
- **AC4** Search is backed by a Postgres full-text index and returns within 1 s over 100,000 messages.

#### R6.15 Typing indicators — [POLISH]
*Source: not in brief*
Participants see when someone is composing.

- **AC1** Typing in the composer publishes an ephemeral event to the chat's other participants within 1 s.
- **AC2** The indicator disappears within 5 s of the last keystroke, and immediately on send.
- **AC3** Typing events are never persisted to the database.
- **AC4** Typing events are not sent to users who have blocked the typist or whom the typist has blocked.

---

### R7 — Attachments

#### R7.1 Upload by button and by paste — [MUST]
*Source: §2.6.1, §2.6.2, §4.3*
Images and arbitrary files can be attached from the composer.

- **AC1** The attach button opens a file picker and accepts any file type.
- **AC2** Pasting an image from the clipboard into the composer attaches it.
- **AC3** Upload progress is shown, and the operation can be cancelled before it completes.
- **AC4** A cancelled or failed upload leaves no row in the database and no orphan file on disk.

#### R7.2 Size limits with content-based type detection — [MUST]
*Source: §3.4, G6*
Images are capped at `MAX_IMAGE_BYTES`, other files at `MAX_FILE_BYTES`.

- **AC1** A 2.9 MB PNG uploads successfully; a 3.1 MB PNG is rejected with 413 and a message naming the 3 MB image limit.
- **AC2** A 19 MB ZIP uploads successfully; a 21 MB ZIP is rejected with 413 naming the 20 MB limit.
- **AC3** A 5 MB image renamed to `.bin` is still detected as an image by content sniffing and rejected.
- **AC4** Limits are enforced server-side; a client that skips its own check cannot exceed them.

#### R7.3 One attachment per message, with an optional comment — [MUST]
*Source: §2.6.3, interview*
A message carries at most one attachment, optionally commented.

- **AC1** A message may have zero or one attachment; attempting two returns 400.
- **AC2** An optional comment up to 500 characters can accompany the attachment and renders inside the attachment card, matching the wireframe.
- **AC3** A message consisting solely of an attachment, with no text, is valid.
- **AC4** The attachment's comment can be edited by the message author (R6.4 AC4).

#### R7.4 Original filename preserved — [MUST]
*Source: §2.6.3*
The uploaded filename is retained for display and download.

- **AC1** The original filename, including Unicode characters, is stored and displayed in the attachment card.
- **AC2** Downloading returns that filename in `Content-Disposition`, correctly encoded.
- **AC3** The on-disk path is an opaque UUID that does not embed the original name, and no user-supplied string ever reaches the filesystem path (no path traversal).

#### R7.5 Access control checked per request — [MUST]
*Source: §2.6.4, interview*
Every download re-verifies current membership.

- **AC1** `GET /api/attachments/{id}` returns the bytes only if the caller is currently a member of the owning room, or a participant of the owning DM.
- **AC2** An unauthenticated request returns 401; a non-member returns 403.
- **AC3** A user banned from the room one second ago receives 403 on their very next download request — no cached grant, no signed URL window.
- **AC4** Inline image rendering uses the same authenticated endpoint, so the same check applies to previews.
- **AC5** Attachment ids are unguessable (UUIDs), but guessing one still yields 403 without the membership.

#### R7.6 Files persist beyond the uploader's access — [MUST]
*Source: §2.6.5*
Losing room access does not delete what the user uploaded.

- **AC1** After the uploader is banned, the file remains on disk and current members can still download it.
- **AC2** The uploader receives 403 on download and has no endpoint to delete or manage it.
- **AC3** The file's message remains in the room's history attributed to the uploader.

#### R7.7 File deletion follows content deletion — [MUST]
*Source: §2.4.6, §2.1.5, §2.5.5*
Files are removed from disk exactly when their owning content is destroyed.

- **AC1** Deleting a room removes all of its attachment files from the storage volume.
- **AC2** Deleting an account removes all attachment files in the rooms that account owned.
- **AC3** Deleting a message removes its attachment file.
- **AC4** No other operation deletes files — leaving, being banned and unfriending all leave files intact.

#### R7.8 Image rendering — [MUST]
*Source: §2.6.1, §4.3*
Images display inline; other files display as download cards.

- **AC1** An image attachment renders inline, bounded to the message column width, without distorting its aspect ratio.
- **AC2** A non-image attachment renders as a card showing filename, size and a download action, as in the wireframe.
- **AC3** Clicking an inline image opens it full size.
- **AC4** A broken or missing file renders a placeholder rather than breaking the message list.

---

### R8 — Notifications and unread state

#### R8.1 Unread watermark — [MUST]
*Source: §2.7.1*
Unread state is tracked per user per chat.

- **AC1** The server stores a `last_read_message_id` per (user, chat).
- **AC2** The unread count is the number of messages newer than that watermark.
- **AC3** A user's own messages never count as unread for themselves.
- **AC4** Messages that arrived before the user joined a room do not count as unread on joining.

#### R8.2 Unread indicators in the UI — [MUST]
*Source: §2.7.1, §4.4*
Rooms and contacts show unread badges.

- **AC1** A badge with the count appears next to the room name in the rooms list and next to the contact name in the contacts list, as in the wireframe.
- **AC2** Counts above 99 display as `UNREAD_BADGE_CAP` (`99+`).
- **AC3** Badges appear within `DELIVERY_BUDGET` of the message arriving, with no page reload.
- **AC4** A collapsed accordion section shows the aggregate unread count of the rooms it hides.

#### R8.3 Clearing unread — [MUST]
*Source: §2.7.1, G5*
Unread clears on genuine viewing, not merely on having a chat open.

- **AC1** Opening a chat in a visible tab, scrolled to the bottom, advances the watermark to the newest message and clears the badge.
- **AC2** A chat open in a **hidden** (background) tab does **not** clear unread when new messages arrive.
- **AC3** A chat open but scrolled up in history does not clear newly arrived unread until the user returns to the bottom.
- **AC4** The watermark never moves backwards.

#### R8.4 Cross-tab unread synchronisation — [MUST]
*Source: §2.2.3, §2.7.1*
Unread state is consistent across the user's tabs.

- **AC1** Clearing unread in one tab clears the same badge in another tab within `DELIVERY_BUDGET`.
- **AC2** Two tabs showing the same chat both reflect the same counts at all times.

#### R8.5 Requests badge — [MUST]
*Source: §2.3.2, §2.4.9*
Pending friend requests and invitations are surfaced in the top menu.

- **AC1** The badge count equals pending friend requests plus pending room invitations.
- **AC2** It updates live in all of the user's tabs as items arrive or are resolved.

#### R8.6 Browser notifications — [POLISH]
*Source: not in brief*
Background tabs can raise desktop notifications.

- **AC1** A per-user setting enables notifications and triggers the browser permission prompt only on explicit opt-in.
- **AC2** Notifications fire only when no tab is visible, and never for the user's own messages.
- **AC3** Exactly one notification appears per message even with several tabs open.
- **AC4** Clicking a notification focuses a tab and opens the relevant chat.

---

### R9 — User interface and layout

#### R9.1 Top menu — [MUST]
*Source: §4.1, wireframe*
A persistent top bar provides global navigation.

- **AC1** The bar contains: logo, Public Rooms, Private Rooms, Contacts, Sessions, Profile menu, Sign out.
- **AC2** The Profile menu contains password change and delete account.
- **AC3** The Requests badge (R8.5) is visible in the bar from every screen.

#### R9.2 Three-column layout — [MUST]
*Source: §4.1, §4.1.1, D1*
The chat screen uses the layout drawn in the wireframe.

- **AC1** Rooms and contacts occupy the **left** sidebar; the message area is centre; members and room info are on the **right**.
- **AC2** The left sidebar is collapsible and its state persists across reloads.
- **AC3** The left sidebar contains a search field, a Rooms section split into Public and Private, a Contacts section, and a "Create room" action.
- **AC4** The composer sits at the bottom of the centre column, below the message area.

#### R9.3 Accordion compaction — [MUST]
*Source: §4.1.1*
Entering a room compacts the room list.

- **AC1** On entering a room, the rooms list collapses into accordion sections rather than a flat expanded list.
- **AC2** The active room remains visible and highlighted while its section is collapsed.
- **AC3** Sections expand and collapse on click, and the state persists across reloads.

#### R9.4 Members and room-info panel — [MUST]
*Source: §4.1.1, wireframe*
The right panel describes the current room.

- **AC1** It shows room name, description, visibility, owner and admin list.
- **AC2** It lists members with presence indicators and a total count, matching the wireframe.
- **AC3** It exposes "Invite user" and "Manage room" to those permitted, and hides them otherwise.
- **AC4** Presence indicators in this panel update live within `PRESENCE_BUDGET`.
- **AC5** For a DM, the panel shows the other participant with their presence and the block/unblock action.

#### R9.5 Composer — [MUST]
*Source: §4.3*
The input area supports the required composition features.

- **AC1** It provides multiline entry that grows to a bounded height and then scrolls.
- **AC2** It provides an emoji picker, an attach control, and the "Replying to …" chip with a dismiss action.
- **AC3** It shows the byte counter of R6.2 past 90% usage.
- **AC4** It is disabled with an explanatory line in frozen threads (R4.6, R4.8) and in rooms where access was lost (R5.14).

#### R9.6 Emoji — [MUST]
*Source: §2.5.2, §4.3 (assumption A5)*
Unicode emoji are enterable and render correctly.

- **AC1** The picker inserts emoji at the cursor position.
- **AC2** Emoji survive storage and delivery unchanged, including multi-codepoint sequences such as skin-tone and ZWJ family emoji.
- **AC3** Custom or uploaded emoji are not supported.

#### R9.7 Administrative modals — [MUST]
*Source: §4.5, wireframe*
Moderation happens in a Manage Room dialog.

- **AC1** "Manage room" opens a modal with tabs: Members, Admins, Banned users, Invitations, Settings.
- **AC2** The Members tab lists username, status, role and the permitted actions per row, with a member search field.
- **AC3** Actions unavailable to the caller are hidden, and the server independently rejects them (R5.10 AC6).
- **AC4** Destructive actions — ban, remove admin, delete room, delete message — each require a confirmation step.

#### R9.8 Authentication screens — [MUST]
*Source: §4 wireframes*
Sign in, register and forgot password match the wireframes.

- **AC1** Sign in has email, password, "Keep me signed in" and a "Forgot password?" link.
- **AC2** Register has email, username, password and confirm password, with inline validation of each rule in R1.1–R1.3.
- **AC3** Forgot password takes an email and confirms that a link was sent, without disclosing whether the address exists.
- **AC4** An authenticated visitor hitting these routes is redirected into the application.

#### R9.9 Layout resilience — [MUST]
*Source: §4.1*
The layout remains usable on smaller viewports.

- **AC1** At widths below 1024 px the side panels collapse behind toggles while the chat remains fully usable.
- **AC2** Long words, URLs and filenames wrap rather than causing horizontal page scroll.
- **AC3** No panel can be resized or collapsed into an unrecoverable state.

---

### R10 — System administration

#### R10.1 SYSADMIN role and seeding — [MUST]
*Source: §6, D4*
A server-wide administrator role exists and is available on a fresh deployment.

- **AC1** `app_user` carries an `is_system_admin` flag, false by default for all registrations.
- **AC2** On first start, an account is created from `ADMIN_EMAIL` and `ADMIN_PASSWORD` with the flag set.
- **AC3** If the variables are absent, no admin is seeded and the application still starts normally.
- **AC4** No API allows a user to grant themselves or another user the flag.

#### R10.2 Server statistics — [MUST]
*Source: §6, D4*
System admins can see the live state of the server.

- **AC1** An admin screen shows connected users, open WebSocket connections, total users, rooms and messages.
- **AC2** A non-admin requesting these endpoints receives 403 and sees no link to them.

#### R10.3 Session administration — [MUST]
*Source: §2.2.4, D4*
System admins can inspect and terminate any session.

- **AC1** An admin can list any user's active sessions with the same fields as R2.4.
- **AC2** An admin can revoke any session, with the effects of R2.5.
- **AC3** Each such action is written to an audit log recording actor, target and timestamp.

#### R10.4 Limits of system admin power — [MUST]
*Source: D4*
System administration does not extend to private content.

- **AC1** A system admin has no endpoint granting them membership of, or message access to, a room they do not belong to.
- **AC2** A system admin cannot read any DM they are not a participant of.
- **AC3** Within rooms they do belong to, a system admin holds exactly the rights their room role gives them.

---

### R11 — Non-functional requirements

#### R11.1 Concurrency — [MUST]
*Source: §3.1*
The server supports 300 simultaneous connected users.

- **AC1** A load test with 300 concurrent WebSocket clients sustains the `DELIVERY_BUDGET` and `PRESENCE_BUDGET` for the test duration.
- **AC2** No connection is dropped by the server during the run other than by explicit client action.

#### R11.2 Room size — [MUST]
*Source: §3.1*
A room supports 1000 participants.

- **AC1** A seeded room with 1000 members loads its member list within 2 s.
- **AC2** A message sent to that room reaches all connected members within `DELIVERY_BUDGET`.

#### R11.3 Message delivery latency — [MUST]
*Source: §3.2*
Messages arrive within the budget.

- **AC1** Measured at the 95th percentile under the R11.1 load, send-to-receive stays within `DELIVERY_BUDGET`.

#### R11.4 Presence latency — [MUST]
*Source: §3.2, §2.7.2*
Presence changes arrive within the budget.

- **AC1** Measured at the 95th percentile under the R11.1 load, state-change-to-observer stays within `PRESENCE_BUDGET`.

#### R11.5 Large history usability — [MUST]
*Source: §3.2*
Rooms with very large history remain responsive.

- **AC1** With a seeded room of 10,000+ messages, opening it renders the latest page within 2 s.
- **AC2** Each subsequent page request returns within 500 ms (R6.8 AC4).

#### R11.6 Durability — [MUST]
*Source: §3.3*
Messages persist indefinitely.

- **AC1** Messages and attachments survive restarts of every container and are stored on named Docker volumes, not container layers.
- **AC2** No scheduled job deletes or archives messages by age.

#### R11.7 Consistency — [MUST]
*Source: §3.6*
State transitions are atomic.

- **AC1** Ban, leave, delete-room, delete-account and ownership changes each execute in a single transaction — a failure mid-way leaves no partial state.
- **AC2** Foreign keys and uniqueness are enforced by database constraints, not application code alone.
- **AC3** Concurrent conflicting actions (two admins banning the same user; a join racing a ban) converge to one consistent outcome without error rows or duplicates.

#### R11.8 Security baseline — [MUST]
*Source: §2.1.4, §2.6.4, §3.6*
Standard web protections are in place.

- **AC1** Session cookies are `HttpOnly` and `SameSite=Lax`; state-changing endpoints are CSRF-protected.
- **AC2** All database access is parameterised; a username or search term containing SQL metacharacters is handled as literal text.
- **AC3** Message content is never rendered as HTML (R6.1 AC5).
- **AC4** Upload filenames cannot escape the storage directory (R7.4 AC3).
- **AC5** Authorisation is enforced server-side on every endpoint; hiding a control in the UI is never the only check.

#### R11.9 UTF-8 throughout — [MUST]
*Source: §2.5.2*
Text is UTF-8 end to end.

- **AC1** Database, connection, API responses and file metadata all use UTF-8.
- **AC2** Usernames, room names, messages, attachment names and comments round-trip non-Latin text and emoji unchanged.

---

### R12 — Build, deployment and verification

#### R12.1 One-command start — [MUST]
*Source: §7*
`docker compose up` in the repository root brings up a working application.

- **AC1** From a clean clone with no prior build, `docker compose up` completes and serves the application on a documented port.
- **AC2** No manual migration, seeding or configuration step is required beforehand.
- **AC3** The README names the URL, the Mailpit inbox URL, and the demo credentials.

#### R12.2 Compose topology — [MUST]
*Source: §7, section 3*
The stack consists of the agreed services.

- **AC1** Services: `postgres`, `app`, `web`, `mailpit`.
- **AC2** Database data and uploaded files are on named volumes and survive `docker compose down` without `-v`.
- **AC3** `app` waits for `postgres` to be ready before serving.

#### R12.3 Schema migrations — [MUST]
*Source: §3.3*
Schema is created and evolved by versioned migrations.

- **AC1** Flyway runs automatically at startup and is idempotent across restarts.
- **AC2** The schema is never generated from entity classes at runtime (`ddl-auto` is off).
- **AC3** All indexes required by R6.8, R1.2, R1.3 and R5.2 are created by migrations.

#### R12.4 Seed data — [MUST]
*Source: verification of §3.2 (interview)*
A demo dataset makes every major requirement inspectable immediately.

- **AC1** A seed profile, on by default in compose, creates demo users `alice`, `bob`, `carol` with password `password`.
- **AC2** Seeded state includes public and private rooms, a friendship, a pending friend request, a DM thread, a banned user, and an uploaded image and file.
- **AC3** One seeded room contains 10,000+ messages, demonstrating R6.8 and R11.5.
- **AC4** Seeding is idempotent and does not run twice on restart.

#### R12.5 Backend integration tests — [MUST]
*Source: verification (interview)*
Core rules are covered by tests against a real database.

- **AC1** Tests run against PostgreSQL via Testcontainers, not an in-memory substitute.
- **AC2** Coverage includes: registration and uniqueness rules; sign-in and throttling; session revocation; password reset and its session invalidation; friend and block rules; room role and ban rules; attachment access control; message size, edit and delete rules.
- **AC3** Every permission rule is tested from both the permitted and the forbidden side.
- **AC4** The suite runs with a single command and passes from a clean checkout.

#### R12.6 Realtime tests — [MUST]
*Source: verification (interview)*
WebSocket behaviour is covered automatically.

- **AC1** A STOMP test client verifies message fan-out to room members and DM participants.
- **AC2** Presence aggregation is tested with multiple simulated tabs covering online, AFK and offline transitions, including the grace period.
- **AC3** Unread badge emission and clearing are verified over the socket.

#### R12.7 Configuration — [MUST]
*Source: §7*
Deployment settings come from the environment.

- **AC1** Database URL and credentials, SMTP host, file storage path, seed toggle and admin seed credentials are all environment variables with documented defaults.
- **AC2** No secret is hard-coded in the image or committed to the repository.

---

### R13 — Jabber / XMPP — [STRETCH]

All of section R13 is stretch work, attempted only after every MUST is complete. The core
data model is nevertheless shaped to accommodate it from the start, so no migration is
needed later: users are addressable as `username@DOMAIN`, rooms map to MUC-style JIDs, and
the server domain is a single configuration value.

#### R13.1 XMPP client connectivity — [STRETCH]
*Source: §6.1*
A standard XMPP client can connect and chat.

- **AC1** Gajim or Pidgin authenticates against the server using the same credentials as the web UI.
- **AC2** A 1:1 message sent from the XMPP client reaches the web client, and vice versa.
- **AC3** Presence published by the XMPP client is reflected in the web UI, and vice versa.
- **AC4** The friendship requirement of R4.11 is enforced for XMPP-originated messages too.

#### R13.2 Room ↔ MUC mapping — [STRETCH]
*Source: §6.1*
Rooms are reachable as multi-user chats.

- **AC1** A room is joinable from an XMPP client as a MUC at a deterministic JID.
- **AC2** Room membership and ban rules (R5.4, R5.12) are enforced on MUC join.
- **AC3** Messages are exchanged in both directions between MUC occupants and web clients.

#### R13.3 Server-to-server federation — [STRETCH]
*Source: §6.2*
Two instances exchange messages.

- **AC1** A user on server A can message a user on server B using their full JID.
- **AC2** Replies traverse back from B to A.
- **AC3** Federation uses the standard s2s mechanism of the chosen library, not a private protocol.

#### R13.4 Two-server compose topology — [STRETCH]
*Source: §6.2*
The federated setup is reproducible in one command.

- **AC1** A dedicated compose file starts two complete, independently configured servers with distinct domains.
- **AC2** Each has its own database and file volume.
- **AC3** Name resolution between them works inside the compose network with no host configuration.

#### R13.5 Federation load test — [STRETCH]
*Source: §6, "most advanced"*
Federation is proven under load.

- **AC1** A scripted test connects 50+ clients to server A and 50+ to server B.
- **AC2** Messages flow A→B and B→A for the duration of the run.
- **AC3** The test reports delivered counts, failures and latency percentiles.
- **AC4** No message is lost and the run completes without disconnections.

#### R13.6 Connection dashboard — [STRETCH]
*Source: §6, admin UI 1*
System admins can see XMPP connections.

- **AC1** A screen lists current c2s connections with JID, resource, connected-at and transport.
- **AC2** It lists current s2s sessions with the peer domain and direction.
- **AC3** It is restricted to `SYSADMIN` (R10.1) and refreshes live.

#### R13.7 Federation traffic statistics — [STRETCH]
*Source: §6, admin UI 2*
Federation traffic is measurable.

- **AC1** A screen shows per-peer-domain counters: messages in, messages out, errors, bytes.
- **AC2** It shows a time series over at least the last hour.
- **AC3** Counters visibly reflect the R13.5 load test while it runs.

---

## 6. Data model

Tables and the constraints the requirements depend on.

| Table | Key columns | Constraints and indexes |
|---|---|---|
| `app_user` | id, email, username, password_hash, is_system_admin, is_deleted, created_at | unique `lower(email)`, unique `lower(username)`; deleted users keep the row with credentials nulled (R1.12) |
| `user_session` | id, user_id, token_hash, user_agent, ip, created_at, last_seen_at, expires_at | index on user_id; index on expires_at for cleanup (R2.6) |
| `password_reset_token` | id, user_id, token_hash, expires_at, used_at | single-use enforced by `used_at` (R1.10) |
| `friendship` | id, user_a_id, user_b_id, created_at | one row per pair, ordered ids, unique `(user_a_id, user_b_id)` |
| `friend_request` | id, from_user_id, to_user_id, note, status, created_at | unique pending per direction (R4.2 AC5) |
| `user_block` | id, blocker_id, blocked_id, created_at | unique `(blocker_id, blocked_id)`; directional (R4.7 AC3) |
| `chat` | id, type (`room`/`dm`), created_at | DMs and rooms share message storage (R6.13) |
| `room` | chat_id, name, description, visibility, owner_id | unique `lower(name)` (R5.2) |
| `room_member` | chat_id, user_id, role (`owner`/`admin`/`member`), joined_at | unique `(chat_id, user_id)`; index on user_id for room lists |
| `room_ban` | chat_id, user_id, banned_by_id, created_at | unique `(chat_id, user_id)`; supplies the Banned Users tab (R5.13) |
| `room_invitation` | id, chat_id, invited_user_id, invited_by_id, status, created_at | unique pending per `(chat_id, invited_user_id)` |
| `dm_participant` | chat_id, user_id | exactly two rows per DM chat (R6.13 AC2) |
| `message` | id, chat_id, author_id, body, reply_to_id, created_at, edited_at, deleted_at, deleted_by_id, client_id | **index `(chat_id, created_at, id)`** for keyset paging (R6.8); unique `(chat_id, client_id)` for send dedup (R6.12) |
| `attachment` | id, message_id, original_name, content_type, size_bytes, storage_path, comment | one row per message maximum (R7.3) |
| `chat_read_state` | chat_id, user_id, last_read_message_id, updated_at | primary key `(chat_id, user_id)` (R8.1) |
| `audit_log` | id, actor_id, action, target, created_at | written by R10.3 |

Presence is **not** a table — it is held in JVM memory, keyed by user id, holding the set
of live connections and each connection's last-interaction timestamp (R3.3).

---

## 7. API surface

REST under `/api`, realtime over `/ws`. Each entry names the requirement it serves.

| Method | Path | Requirement |
|---|---|---|
| POST | `/api/auth/register` | R1.1 |
| POST | `/api/auth/login` | R1.5, R1.6, R2.2 |
| POST | `/api/auth/logout` | R1.7 |
| POST | `/api/auth/password/change` | R1.8 |
| POST | `/api/auth/password/reset-request` | R1.9 |
| POST | `/api/auth/password/reset` | R1.10 |
| GET | `/api/me` | R1.5 |
| DELETE | `/api/me` | R1.11 |
| GET | `/api/me/sessions` | R2.4 |
| DELETE | `/api/me/sessions/{id}` | R2.5 |
| DELETE | `/api/me/sessions/others` | R2.5 AC4 |
| GET | `/api/contacts` | R4.1 |
| POST | `/api/contacts/requests` | R4.2, R4.3 |
| GET | `/api/contacts/requests` | R4.5 |
| POST | `/api/contacts/requests/{id}/accept` `/decline` | R4.4 |
| DELETE | `/api/contacts/{userId}` | R4.6 |
| POST | `/api/blocks` / DELETE `/api/blocks/{userId}` | R4.7, R4.10 |
| GET | `/api/rooms/catalog?q=` | R5.3 |
| POST | `/api/rooms` | R5.1 |
| GET | `/api/rooms/{id}` | R5.2, R9.4 |
| PATCH | `/api/rooms/{id}` | R5.15, R5.16 |
| DELETE | `/api/rooms/{id}` | R5.17 |
| POST | `/api/rooms/{id}/join` / `/leave` | R5.4, R5.6 |
| GET | `/api/rooms/{id}/members` | R9.4 |
| POST | `/api/rooms/{id}/members/{userId}/ban` | R5.12 |
| GET | `/api/rooms/{id}/bans` / DELETE `/api/rooms/{id}/bans/{userId}` | R5.13 |
| POST | `/api/rooms/{id}/admins/{userId}` / DELETE | R5.10, R5.11 |
| POST | `/api/rooms/{id}/invitations` | R5.8 |
| POST | `/api/invitations/{id}/accept` `/decline` | R5.8 |
| GET | `/api/chats/{chatId}/messages?before=<cursor>&limit=50` | R6.8 |
| POST | `/api/chats/{chatId}/messages` | R6.1, R6.2, R6.11, R6.12 |
| PATCH | `/api/messages/{id}` | R6.4 |
| DELETE | `/api/messages/{id}` | R6.5, R6.6 |
| POST | `/api/chats/{chatId}/read` | R8.3 |
| POST | `/api/attachments` | R7.1, R7.2, R7.3 |
| GET | `/api/attachments/{id}` | R7.5, R7.8 |
| GET | `/api/dms/{userId}` | R4.11, R6.13 |
| GET | `/api/admin/stats` | R10.2 |
| GET | `/api/admin/users/{id}/sessions` | R10.3 |

| STOMP destination | Direction | Requirement |
|---|---|---|
| `/app/heartbeat` | client → server | R3.2 |
| `/user/queue/presence` | server → client | R3.6, R3.7 |
| `/topic/chat.{chatId}` | server → client | R6.9 |
| `/user/queue/unread` | server → client | R8.2, R8.4 |
| `/user/queue/requests` | server → client | R8.5 |
| `/user/queue/membership` | server → client | R5.12 AC3, R5.17 AC4 |
| `/app/chat.{chatId}.typing` | both | R6.15 (polish) |

---

## 8. Assumptions

Not stated in the brief and not separately confirmed. Each is cheap to reverse; they are
listed here so they can be overruled deliberately rather than discovered late.

- **A1** Presence is visible to friends and to members of shared rooms only — not server-wide (R3.7).
- **A2** Catalog search is case-insensitive substring matching over room name and description (R5.3 AC3).
- **A3** A friend request sent to someone who already has a pending request in the opposite direction immediately creates the friendship; declining is silent (R4.4 AC5).
- **A4** Message ordering is by server-assigned `(created_at, id)`; clients send optimistically with a client id and reconcile on acknowledgement (R6.12).
- **A5** "Emoji" means Unicode emoji plus a picker; custom or uploaded emoji are out of scope (R9.6 AC3).
- **A6** The 1000-member cap is enforced on join and on invitation acceptance (R5.18).
- **A7** Attachment comments are limited to 500 characters, friend-request notes likewise.
- **A8** Timestamps are stored in UTC and rendered in the viewer's local timezone.
- **A9** The application is single-instance; horizontal scaling is explicitly not a requirement at 300 users.

## 9. Explicitly out of scope

Not required by the brief and deliberately not built: message reactions, threads, read
receipts, voice or video, message forwarding, user avatars and profile editing beyond
password, room categories or tags, group DMs (DMs are strictly two-party), email
verification (waived by §2.1.2), moderation appeals, message retention or archival
policies, and internationalisation of the UI.

---

## 10. Traceability

Every section of the brief maps to at least one requirement.

| Brief | Requirements |
|---|---|
| §2.1.1 Registration | R1.1 |
| §2.1.2 Registration rules | R1.2, R1.3 |
| §2.1.3 Authentication | R1.5, R1.7, R2.1, R2.2 |
| §2.1.4 Password management | R1.4, R1.8, R1.9, R1.10 |
| §2.1.5 Account removal | R1.11, R1.12, R7.7 |
| §2.2.1 Presence states | R3.1 |
| §2.2.2 AFK rule | R3.2, R3.4 |
| §2.2.3 Multi-tab support | R3.3, R3.4, R3.5, R3.8 |
| §2.2.4 Active sessions | R2.4, R2.5, R2.6, R10.3 |
| §2.3.1 Friend list | R4.1 |
| §2.3.2 Sending friend requests | R4.2, R4.3, R4.5 |
| §2.3.3 Friendship confirmation | R4.4 |
| §2.3.4 Removing friends | R4.6 |
| §2.3.5 User-to-user ban | R4.7, R4.8, R4.9, R4.10 |
| §2.3.6 Personal messaging rule | R4.11 |
| §2.4.1 Room creation | R5.1 |
| §2.4.2 Room properties | R5.2, R5.16 |
| §2.4.3 Public rooms | R5.3, R5.4, R5.5 |
| §2.4.4 Private rooms | R5.7 |
| §2.4.5 Joining and leaving | R5.4, R5.6, R5.17 |
| §2.4.6 Room deletion | R5.17, R7.7 |
| §2.4.7 Owner and admin roles | R5.9, R5.10, R5.11, R5.13 |
| §2.4.8 Room ban rules | R5.12, R5.14 |
| §2.4.9 Room invitations | R5.8, R4.5 |
| §2.5.1 Room and personal chat model | R6.13, R6.6 AC3 |
| §2.5.2 Message content | R6.1, R6.2, R9.6, R11.9 |
| §2.5.3 Message replies | R6.3 |
| §2.5.4 Message editing | R6.4 |
| §2.5.5 Message deletion | R6.5, R6.6 |
| §2.5.6 Ordering and history | R6.7, R6.8, R6.9 |
| §2.6.1 Supported attachments | R7.1, R7.8 |
| §2.6.2 Upload methods | R7.1 |
| §2.6.3 Attachment metadata | R7.3, R7.4 |
| §2.6.4 Access control | R7.5, R5.14 |
| §2.6.5 Persistence of attachments | R7.6, R7.7 |
| §2.7.1 Unread indicators | R8.1, R8.2, R8.3, R8.4 |
| §2.7.2 Presence update speed | R3.6, R11.4 |
| §3.1 Capacity and scale | R11.1, R11.2, R5.18 |
| §3.2 Performance | R11.3, R11.4, R11.5, R6.8 |
| §3.3 Persistence | R11.6, R6.7, R6.8, R12.3 |
| §3.4 File storage | R7.2 |
| §3.5 Session behaviour | R2.2, R2.3, R3.8 |
| §3.6 Reliability | R11.7, R3.9, R6.12 |
| §4.1 General layout | R9.1, R9.2 |
| §4.1.1 Side layout | R9.2, R9.3, R9.4 |
| §4.2 Chat window behaviour | R6.10, R6.8 |
| §4.3 Message composition | R9.5, R6.1, R6.3, R7.1 |
| §4.4 Notifications in UI | R8.2 |
| §4.5 Admin UI | R9.7, R5.10, R5.13, R5.15, R5.16 |
| §5 Notes and clarifications | covered by the above and by section 2 of this document |
| §6 Jabber support | R13.1–R13.7, R10.1 |
| §7 Submission | R12.1, R12.2 |
| Appendix A Wireframes | R9.1–R9.8 |

Requirements with **no source in the brief**, added during the interview and listed here
so the additions are visible rather than smuggled in:

| Requirement | Why it exists |
|---|---|
| R1.6 Login throttling, R6.11 send rate limiting | Nothing in the brief protects a public registration + WebSocket surface against credential stuffing or a runaway client. |
| R3.7 Presence visibility scope | The brief says presence is shown for "contacts" but the wireframe also shows it for room members; the boundary had to be drawn. |
| R5.15 Owner-only settings, R5.16 visibility change | The wireframe exposes a Settings tab the prose never describes. |
| R5.19 Ownership transfer **[POLISH]** | §2.4.5 otherwise traps an owner in their own room forever. |
| R6.14 Message search, R6.15 Typing indicators, R8.6 Browser notifications **[POLISH]** | Agreed additions, built only after every MUST. |
| R9.9 Layout resilience | The brief specifies no viewport behaviour at all. |
| R10.1–R10.4 System administration | §6 presumes an "admin" that §1–§5 never define (D4). |
| R11.8 Security baseline | Only password hashing and file access control are specified; the rest of the baseline is implied, not stated. |
| R12.3–R12.7 Migrations, seed data, tests, configuration | §7 requires a one-command runnable project; these make it reviewable and verifiable. |
