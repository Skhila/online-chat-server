# Online Chat Server — Architecture

Companion to `docs/SPEC.md`. The spec says **what** the system must do and how it will be
verified; this document says **how** it is built. Every design choice here is traceable to
a requirement id (`R6.8`, `R3.3`, …) or is listed in section 14 as a trade-off.

Scale target (§3.1–§3.2 of the brief): **300 concurrent users**, 1000 members per room,
10,000+ messages per room, 3 s delivery, 2 s presence propagation.

> **Two deliberate refinements to `SPEC.md` section 6.** The data model below unifies the
> spec's `chat`/`room`/`dm_participant` into one **`conversation`** table with 1:1
> extension tables, and folds `chat_read_state` into the `participant` row. Both reduce the
> number of code paths without changing a single acceptance criterion. `SPEC.md` section 6
> should be read as superseded by section 4 here.

---

## 1. Design principles

Five rules that the rest of the document follows. They exist because the brief's hardest
requirements are not features — they are *consistency* requirements (§3.6).

1. **One authority per rule.** Every authorization question is answered by one module
   (section 6). REST, WebSocket and file downloads call it; none of them re-implements it.
2. **Authorization is evaluated per request, never cached across requests.** `R7.5 AC3`
   requires a ban to take effect on the banned user's *next* request. No signed URLs, no
   TTL grants.
3. **Rooms and DMs are the same thing.** A DM is a conversation with two participants and
   no roles (`R6.13`). One table, one message pipeline, one pagination implementation.
4. **Ordering is explicit, not inferred from clocks.** Each conversation owns a gapless
   monotonic sequence (section 4.3). This makes pagination race-free and unread counting
   O(1).
5. **The client is never trusted and never authoritative.** It renders optimistically and
   reconciles; the server assigns ids, sequence numbers and timestamps.

---

## 2. System context and deployment

```
                    ┌──────────────────────────────────────────┐
  Browser           │ nginx  (service: web)                    │
  N tabs  ─────────▶│  • serves the built SPA                  │
                    │  • proxies /api/** and /ws → app         │
                    └───────────────────┬──────────────────────┘
                                        │ HTTP/1.1 + WebSocket upgrade
                    ┌───────────────────▼──────────────────────┐
                    │ Spring Boot  (service: app)              │
                    │  ┌────────────────────────────────────┐  │
                    │  │ REST controllers │ STOMP endpoints │  │
                    │  ├────────────────────────────────────┤  │
                    │  │     Access Policy (section 6)      │  │ ← single authority
                    │  ├──────────┬───────────┬─────────────┤  │
                    │  │ services │ presence  │ file store  │  │
                    │  │          │ registry  │             │  │
                    │  └──────────┴───────────┴─────────────┘  │
                    └──────┬─────────────────────┬─────────────┘
                           │ JDBC                │ SMTP
                  ┌────────▼────────┐   ┌────────▼────────┐
                  │ postgres        │   │ mailpit         │
                  │ volume: pgdata  │   │ web UI :8025    │
                  └─────────────────┘   └─────────────────┘
                           │
                  ┌────────▼────────────────┐
                  │ volume: filedata        │
                  │ /data/files/yyyy/mm/... │
                  └─────────────────────────┘
```

**Single application instance.** Presence lives in JVM memory and STOMP fan-out uses the
in-memory simple broker. This is a deliberate consequence of the Postgres-only decision
(`SPEC.md` section 3) and is sized correctly: 300 WebSocket connections and ~20 messages/s
is a fraction of what one JVM handles. Section 14.5 records what breaks if a second
instance is ever added.

---

## 3. Runtime shape of a request

Three paths exist. All three converge on the same policy module.

| Path | Entry | Authentication | Authorization |
|---|---|---|---|
| REST | `DispatcherServlet` → controller | `SessionAuthFilter` resolves cookie → `Principal` | service calls `AccessPolicy` |
| WebSocket | STOMP frame → `@MessageMapping` | handshake interceptor copies the HTTP `Principal` onto the WS session | inbound `ChannelInterceptor` calls `AccessPolicy` on `SUBSCRIBE` and `SEND` |
| File download | `AttachmentController` | same `SessionAuthFilter` | controller calls `AccessPolicy.canRead(conversation)` before opening the stream |

---

## 4. Data model

PostgreSQL 16. Primary keys are **UUIDv7** for everything addressable from outside
(time-ordered, so index locality is close to a bigint, while not being enumerable — see
14.9). Message ordering uses a separate per-conversation `seq`, not the id.

### 4.1 Entity overview

```
 app_user ──< user_session
     │  │
     │  └──< password_reset_token
     │
     ├──< friendship >── app_user          (one row per pair, ordered)
     ├──< friend_request >── app_user
     ├──< user_block >── app_user          (directional)
     │
     └──< participant >── conversation ──┬── room          (1:1, type = ROOM)
                                          └── direct_pair  (1:1, type = DM)
                              │
                              ├──< message ──< attachment
                              ├──< conversation_ban
                              └──< room_invitation
```

### 4.2 Tables

#### `app_user`
| Column | Type | Notes |
|---|---|---|
| `id` | uuid PK | UUIDv7 |
| `email` | citext NULL | NULL once deleted (`R1.11`) |
| `username` | text NOT NULL | immutable (`R1.3 AC4`) |
| `password_hash` | text NULL | BCrypt cost 10; NULL once deleted |
| `is_system_admin` | bool NOT NULL default false | `R10.1` |
| `status` | enum `ACTIVE`/`DELETED` | tombstone, never removed (`R1.12`) |
| `created_at`, `deleted_at` | timestamptz | |

```
CREATE UNIQUE INDEX ux_user_email ON app_user (lower(email)) WHERE status = 'ACTIVE';
CREATE UNIQUE INDEX ux_user_username ON app_user (lower(username)) WHERE status = 'ACTIVE';
```
Partial indexes are what make `R1.12 AC3` work: a deleted account stops occupying its
username, while the tombstone row survives to keep old messages attributable.

#### `user_session` — `R2.1`
| Column | Type | Notes |
|---|---|---|
| `id` | uuid PK | the value the sessions screen shows |
| `user_id` | uuid FK | |
| `token_hash` | bytea NOT NULL | **SHA-256 of the cookie token.** The plaintext never touches the database, so a DB dump does not yield live sessions |
| `user_agent`, `ip` | text, inet | `R2.4 AC1` |
| `created_at`, `last_seen_at`, `expires_at` | timestamptz | |
| `persistent` | bool | "Keep me signed in" (`R2.2`) |

```
CREATE UNIQUE INDEX ux_session_token ON user_session (token_hash);
CREATE INDEX ix_session_user ON user_session (user_id);
CREATE INDEX ix_session_expiry ON user_session (expires_at);
```

#### `conversation` — the unified table
| Column | Type | Notes |
|---|---|---|
| `id` | uuid PK | |
| `type` | enum `ROOM` / `DM` | |
| `last_seq` | bigint NOT NULL default 0 | the sequence allocator **and** the unread denominator (4.3) |
| `last_message_at` | timestamptz NULL | sidebar ordering without touching `message` |
| `created_at` | timestamptz | |

#### `room` — 1:1 extension, present only for `type = ROOM`
| Column | Type | Notes |
|---|---|---|
| `conversation_id` | uuid PK FK | |
| `name` | text NOT NULL | |
| `description` | text NULL | |
| `visibility` | enum `PUBLIC`/`PRIVATE` | `R5.16` |
| `owner_id` | uuid FK NOT NULL | `R5.9 AC1` |
| `member_count` | int NOT NULL default 0 | maintained in the same transaction as membership changes (14.8) |

```
CREATE UNIQUE INDEX ux_room_name ON room (lower(name));                 -- R5.2
CREATE INDEX ix_room_catalog ON room (visibility, member_count DESC);   -- R5.3
CREATE INDEX ix_room_search ON room
  USING gin (to_tsvector('simple', name || ' ' || coalesce(description,'')));
```

#### `direct_pair` — 1:1 extension, present only for `type = DM`
| Column | Type | Notes |
|---|---|---|
| `conversation_id` | uuid PK FK | |
| `user_lo_id`, `user_hi_id` | uuid FK | ordered so the pair is canonical |

```
CREATE UNIQUE INDEX ux_direct_pair ON direct_pair (user_lo_id, user_hi_id);
```
This is what makes "open the DM with Bob" idempotent: one lookup, no chance of two threads
for the same pair under a race.

#### `participant` — membership **and** read state in one row
| Column | Type | Notes |
|---|---|---|
| `conversation_id` | uuid FK | |
| `user_id` | uuid FK | |
| `role` | enum `OWNER`/`ADMIN`/`MEMBER` | always `MEMBER` for DMs (`R6.13 AC3`) |
| `joined_at` | timestamptz | |
| `joined_at_seq` | bigint NOT NULL | sequence at join time — `R8.1 AC4` |
| `last_read_seq` | bigint NOT NULL default 0 | `R8.1` |
| `last_read_at` | timestamptz | |

```
ALTER TABLE participant ADD PRIMARY KEY (conversation_id, user_id);
CREATE INDEX ix_participant_user ON participant (user_id);  -- sidebar: all my conversations
```
Folding read state into the membership row removes a table, removes a join from the
sidebar query, and makes "leave a room" drop the unread state atomically with the
membership.

#### `message`
| Column | Type | Notes |
|---|---|---|
| `id` | uuid PK | stable external id |
| `conversation_id` | uuid FK | |
| `seq` | bigint NOT NULL | gapless, per conversation (4.3) |
| `author_id` | uuid FK | tombstone user survives deletion |
| `body` | text NULL | NULL once deleted (`R6.5 AC1`) |
| `reply_to_id` | uuid NULL FK | same conversation, enforced in service (`R6.3 AC3`) |
| `client_msg_id` | uuid NULL | send deduplication (`R6.12 AC3`) |
| `created_at`, `edited_at`, `deleted_at` | timestamptz | |
| `deleted_by_id` | uuid NULL FK | drives "deleted by an admin" (`R6.5 AC2`) |

```
CREATE UNIQUE INDEX ux_message_seq ON message (conversation_id, seq);        -- R6.8 cursor
CREATE UNIQUE INDEX ux_message_client ON message (conversation_id, client_msg_id)
  WHERE client_msg_id IS NOT NULL;                                            -- R6.12
CREATE INDEX ix_message_search ON message                                     -- R6.14 polish
  USING gin (to_tsvector('simple', body)) WHERE deleted_at IS NULL;
```
`ux_message_seq` is the only index the history path needs: it is the cursor, the sort order
and the uniqueness guarantee at once.

#### `attachment`
| Column | Type | Notes |
|---|---|---|
| `id` | uuid PK | the download URL |
| `message_id` | uuid NULL FK | NULL while still a draft (section 9.1) |
| `uploader_id` | uuid FK | |
| `original_name` | text | preserved verbatim (`R7.4`) |
| `content_type` | text | **sniffed**, not taken from the client (`R7.2 AC3`) |
| `size_bytes` | bigint | |
| `storage_key` | text | relative path under the files root |
| `comment` | text NULL | `R7.3 AC2` |
| `created_at` | timestamptz | |

```
CREATE UNIQUE INDEX ux_attachment_message ON attachment (message_id)
  WHERE message_id IS NOT NULL;                       -- R7.3 AC1: at most one per message
CREATE INDEX ix_attachment_drafts ON attachment (created_at) WHERE message_id IS NULL;
```

#### Relationship tables
| Table | Key | Notes |
|---|---|---|
| `friendship` | `(user_lo_id, user_hi_id)` PK | one row per pair; mutual by construction (`R4.6 AC1`) |
| `friend_request` | `id`; unique `(from_id, to_id) WHERE status='PENDING'` | `R4.2 AC5` |
| `user_block` | `(blocker_id, blocked_id)` PK | directional (`R4.7 AC3`) |
| `conversation_ban` | `(conversation_id, user_id)` PK; `banned_by_id`, `created_at` | feeds the Banned Users tab (`R5.13 AC1`) |
| `room_invitation` | `id`; unique `(conversation_id, invited_user_id) WHERE status='PENDING'` | `R5.8 AC6` |
| `audit_log` | `id`, actor, action, target, `created_at` | `R10.3 AC3` |

### 4.3 Sequence allocation and why it is not a timestamp

Each message gets `seq`, allocated inside the insert transaction:

```sql
UPDATE conversation SET last_seq = last_seq + 1, last_message_at = now()
 WHERE id = :cid RETURNING last_seq;
```

This row lock serializes inserts **within one conversation** and does nothing across
conversations. The resulting sequence is strictly increasing and gapless, which buys three
things that `(created_at, id)` cannot:

- **Race-free pagination.** With a timestamp cursor, a transaction that started earlier but
  committed later can insert a message *behind* a cursor the client has already passed —
  silently losing it. A gapless sequence allocated under the lock cannot do that.
- **O(1) unread.** `unread = conversation.last_seq − participant.last_read_seq` (section 10).
  No `COUNT(*)`, at any history size.
- **A natural idempotency anchor.** Clients deduplicate on `seq`, and
  "give me everything after seq N" is the entire reconnect-resync protocol (section 8.4).

Cost: writes to a single conversation serialize. At 1000 members and `SEND_RATE_LIMIT` of
20 msg/s per user, the ceiling is thousands of inserts/s on one row — three orders of
magnitude above the brief's traffic. Accepted.

---

## 5. REST API

JSON over `/api`. Session cookie auth. Errors share one envelope:

```json
{ "error": "ROOM_NAME_TAKEN",
  "message": "A room with this name already exists.",
  "field": "name" }
```

Codes are stable identifiers the UI maps to copy; `message` is for logs and fallback.
`403` never discloses existence (`R4.9 AC3`): a blocked user and a non-existent user
produce identical responses.

### 5.1 Authentication and account

| Method | Path | Body → Response | Req |
|---|---|---|---|
| `POST` | `/api/auth/register` | `{email, username, password}` → `201 {id, username}` | R1.1 |
| `POST` | `/api/auth/login` | `{email, password, keepSignedIn}` → `200 {user, sessionId}` + `Set-Cookie` | R1.5, R2.2 |
| `POST` | `/api/auth/logout` | – → `204`, cookie cleared | R1.7 |
| `POST` | `/api/auth/password/change` | `{currentPassword, newPassword}` → `204` | R1.8 |
| `POST` | `/api/auth/password/reset-request` | `{email}` → `202` (always) | R1.9 |
| `POST` | `/api/auth/password/reset` | `{token, newPassword}` → `204` | R1.10 |
| `GET` | `/api/me` | → `{id, username, email, isSystemAdmin}` | R1.5 |
| `DELETE` | `/api/me` | `{password, confirmation}` → `204` | R1.11 |
| `GET` | `/api/me/sessions` | → `[{id, browser, os, ip, createdAt, lastSeenAt, current}]` | R2.4 |
| `DELETE` | `/api/me/sessions/{id}` | → `204` | R2.5 |
| `DELETE` | `/api/me/sessions` | `?except=current` → `204` | R2.5 AC4 |

### 5.2 Contacts

| Method | Path | Body → Response | Req |
|---|---|---|---|
| `GET` | `/api/contacts` | → `[{user, presence, unread, conversationId}]` | R4.1 |
| `POST` | `/api/contacts/requests` | `{username, note?}` → `201` | R4.2 |
| `GET` | `/api/contacts/requests` | → `{incoming[], outgoing[]}` | R4.5 |
| `POST` | `/api/contacts/requests/{id}/accept` \| `/decline` | → `204` | R4.4 |
| `DELETE` | `/api/contacts/{userId}` | → `204` (unfriend, freezes DM) | R4.6 |
| `POST` | `/api/blocks` | `{userId}` → `204` | R4.7 |
| `DELETE` | `/api/blocks/{userId}` | → `204` | R4.10 |

### 5.3 Rooms

| Method | Path | Body → Response | Req |
|---|---|---|---|
| `GET` | `/api/rooms/catalog?q=&cursor=&limit=` | → `{items:[{id,name,description,memberCount,joined}], nextCursor}` | R5.3 |
| `POST` | `/api/rooms` | `{name, description, visibility}` → `201 {conversationId}` | R5.1 |
| `GET` | `/api/rooms/{id}` | → `{name, description, visibility, owner, admins[], memberCount, myRole}` | R9.4 |
| `PATCH` | `/api/rooms/{id}` | `{name?, description?, visibility?}` → `200` | R5.15, R5.16 |
| `DELETE` | `/api/rooms/{id}` | `{confirmName}` → `204` | R5.17 |
| `POST` | `/api/rooms/{id}/join` | → `200 {conversationId}` | R5.4 |
| `POST` | `/api/rooms/{id}/leave` | → `204` | R5.6 |
| `GET` | `/api/rooms/{id}/members?q=&cursor=` | → `{items:[{user, role, presence}], nextCursor}` | R9.4 |
| `POST` | `/api/rooms/{id}/members/{userId}/ban` | `{reason?}` → `204` | R5.12 |
| `GET` | `/api/rooms/{id}/bans` | → `[{user, bannedBy, createdAt}]` | R5.13 |
| `DELETE` | `/api/rooms/{id}/bans/{userId}` | → `204` | R5.13 AC2 |
| `PUT` \| `DELETE` | `/api/rooms/{id}/admins/{userId}` | → `204` | R5.10, R5.11 |
| `POST` | `/api/rooms/{id}/invitations` | `{username}` → `201` | R5.8 |
| `POST` | `/api/invitations/{id}/accept` \| `/decline` | → `204` | R5.8 AC3 |

### 5.4 Conversations, messages, attachments

| Method | Path | Body → Response | Req |
|---|---|---|---|
| `GET` | `/api/conversations` | → sidebar: `[{id, type, title, unread, lastMessageAt, frozen}]` | R8.2 |
| `GET` | `/api/conversations/dm/{userId}` | → `{conversationId}` (creates on first use) | R6.13 |
| `GET` | `/api/conversations/{id}/messages?before=&after=&limit=50` | → page (section 10) | R6.8 |
| `POST` | `/api/conversations/{id}/messages` | `{clientMsgId, body, replyToId?, attachmentId?}` → `201 {id, seq, createdAt}` | R6.1, R6.12 |
| `PATCH` | `/api/messages/{id}` | `{body}` → `200` | R6.4 |
| `DELETE` | `/api/messages/{id}` | → `204` | R6.5, R6.6 |
| `POST` | `/api/conversations/{id}/read` | `{seq}` → `200 {unread}` | R8.3 |
| `POST` | `/api/attachments` | multipart `{file, comment?}` → `201 {id, name, size, contentType, kind}` | R7.1 |
| `GET` | `/api/attachments/{id}` | → bytes (section 9.2) | R7.5 |

### 5.5 Administration

| Method | Path | Req |
|---|---|---|
| `GET` | `/api/admin/stats` | R10.2 |
| `GET` | `/api/admin/users/{id}/sessions` | R10.3 |
| `DELETE` | `/api/admin/sessions/{id}` | R10.3 |

---

## 6. The access policy module

One module, `policy`, is the single authority for every authorization question
(`R11.8 AC5`). It is the architectural centrepiece: the brief's consistency requirement
(§3.6) is really a demand that membership, bans and roles cannot be interpreted two
different ways in two different places.

### 6.1 Shape

```
policy/
  Action.java            enum: all verbs
  Decision.java          ALLOW | DENY(reason) — value type, no exceptions in the core
  PolicyContext.java     immutable snapshot of the facts a decision needs
  PolicyContextLoader    loads that snapshot in ONE query
  AccessPolicy.java      pure functions: (PolicyContext, Action, Subject) -> Decision
```

`AccessPolicy` has **no** Spring, HTTP or STOMP types in its signature. It takes facts and
returns a decision. That is what lets the same code serve three transports — and what makes
`R12.5 AC3` ("every permission rule tested from both sides") a matter of plain unit tests
with no web layer at all.

```java
enum Action {
  READ_CONVERSATION, POST_MESSAGE, EDIT_MESSAGE, DELETE_MESSAGE,
  DOWNLOAD_ATTACHMENT, INVITE_USER, BAN_MEMBER, MANAGE_ADMINS,
  EDIT_ROOM, DELETE_ROOM, VIEW_BANS, VIEW_PRESENCE_OF, SEND_FRIEND_REQUEST
}
```

`PolicyContext` is loaded once per request and memoized **for that request only** — never
across requests, which is precisely what makes `R7.5 AC3` true (a user banned one second
ago is refused on their very next download):

```java
record PolicyContext(
    UUID actorId, boolean systemAdmin,
    ConversationType type, boolean frozen,          // DM frozen by unfriend/block
    Optional<Role> role,                            // OWNER/ADMIN/MEMBER, empty = not a member
    boolean banned, Visibility visibility,
    Set<UUID> blockedByActor, Set<UUID> blockingActor) {}
```

### 6.2 Decision table

| Action | Rule | Req |
|---|---|---|
| `READ_CONVERSATION` | `role.isPresent()` — membership is the only key, for public and private alike | R5.5 |
| `POST_MESSAGE` | member **and** not `frozen` **and** not rate-limited | R4.11, R6.11 |
| `EDIT_MESSAGE` | `author == actor` — admins excluded by design | R6.4 AC3 |
| `DELETE_MESSAGE` | `author == actor` **or** (`type == ROOM` and actor is ADMIN/OWNER) | R6.5, R6.6 AC3 |
| `DOWNLOAD_ATTACHMENT` | `READ_CONVERSATION` on the attachment's conversation — same rule, no second mechanism | R7.5 AC1 |
| `BAN_MEMBER` | OWNER → anyone but self; ADMIN → MEMBERs only, never a peer ADMIN | R5.11 |
| `MANAGE_ADMINS` | ADMIN may promote a MEMBER and demote a peer ADMIN; nobody may touch the OWNER | R5.9, R5.11 |
| `EDIT_ROOM`, `DELETE_ROOM` | OWNER only | R5.15, R5.17 |
| `INVITE_USER` | OWNER/ADMIN, target not banned, no block in either direction | R5.8 |
| `VIEW_PRESENCE_OF` | friend **or** shares at least one conversation | R3.7 |
| `SEND_FRIEND_REQUEST` | no block in either direction, not already friends | R4.8 |

Every `DENY` carries a reason code. Transports map it: REST → `403` with the envelope,
STOMP → an `error` frame on `/user/queue/errors`, file download → `403` with no body.

### 6.3 Freezing

`frozen` collapses three different situations into one flag the composer and the policy
both read — unfriended (`R4.6`), blocked (`R4.8`), or the other party deleted their account
(`R1.11 AC6`). This is why the UI has one disabled-composer state instead of three, and why
`R4.9 AC2`'s neutral wording is structurally guaranteed: the blocked user's client is told
`frozen: true` and a generic reason, never which of the three applies.

---

## 7. Presence

The hardest requirement in the brief (`R3.2`–`R3.6`), because it must aggregate across
tabs, devices and sessions, and settle within `PRESENCE_BUDGET` = 2 s.

### 7.1 State

In-memory, no database writes at all:

```java
ConcurrentHashMap<UUID /*userId*/, UserPresence>

final class UserPresence {
  Map<String /*wsSessionId*/, Long /*lastActivityEpochMs*/> connections;
  State published;        // ONLINE | AFK | OFFLINE — last value broadcast
  long disconnectedAt;    // set when connections becomes empty; 0 otherwise
}
```

### 7.2 Inputs

- **Connect.** The handshake resolves the user; the WS session id is added with
  `lastActivity = now`.
- **Heartbeat.** `/app/presence.heartbeat` carries the tab's own last-interaction time.
  Sent every `HEARTBEAT_INTERVAL` (15 s), **and immediately** on the first interaction after
  idleness, so an AFK→online transition does not wait for the next tick (`R3.4 AC2`).
- **Disconnect.** The session id is removed. If none remain, `disconnectedAt = now`.

Interaction is keypress, pointer, scroll, touch or focus — explicitly not the arrival of a
message (`R3.2 AC3`).

### 7.3 Derivation

```
derive(user, now):
    if connections.isEmpty():
        return (now - disconnectedAt >= OFFLINE_GRACE) ? OFFLINE : published   // hold
    maxActivity = max(connections.values())                                     // R3.3
    return (now - maxActivity < AFK_THRESHOLD) ? ONLINE : AFK
```

Taking the **max** across all connections is the whole of `R3.3`: one active tab among ten
idle ones keeps the user online, and because connections are keyed by WS session (not by
browser session), the aggregation spans devices for free (`R3.3 AC2`).

Holding `published` during the grace window is what prevents refresh flicker
(`R3.5 AC2`): the state is not recomputed to OFFLINE until the window actually elapses.

### 7.4 Scheduling and fan-out

A **1 s sweep** evaluates every user (300 entries — microseconds) and broadcasts only on
*change*. Two latency sources add up: threshold crossing is exact, sweep adds ≤1 s, fan-out
is sub-millisecond in-process. Worst case ~1 s, inside the 2 s budget with margin. Activity
events bypass the sweep and broadcast immediately.

Observers come from `AccessPolicy.VIEW_PRESENCE_OF` (`R3.7`): friends ∪ co-participants.
That set is cached per user and invalidated on friendship, block and membership changes.
Worst case — a user with 50 contacts and 20 rooms — is a few hundred recipients per
transition, pushed to `/user/{id}/queue/presence`.

### 7.5 Restart

The registry starts empty. Clients reconnect (`R3.9`) and re-register, so presence
converges within one `HEARTBEAT_INTERVAL`. Nothing is persisted and nothing needs to be:
presence is a derived, ephemeral fact.

---

## 8. WebSocket layer

STOMP over `/ws`, Spring's in-memory simple broker.

### 8.1 Handshake and authentication

`HttpSessionHandshakeInterceptor` resolves the same session cookie used by REST
(`R2.1 AC5`) and attaches the `Principal`. No token is passed in the `CONNECT` frame; there
is exactly one authentication mechanism in the system.

A `sessionId → Set<wsSessionId>` registry lets session revocation (`R2.5 AC2`) and account
deletion close the right sockets immediately.

### 8.2 Destinations

| Destination | Dir | Payload |
|---|---|---|
| `/app/presence.heartbeat` | C→S | `{tabId, lastActivityAt, visible}` |
| `/app/conversation.typing` | C→S | `{conversationId}` *(polish, R6.15)* |
| `/topic/conversation.{id}` | S→C | conversation events (8.3) |
| `/user/queue/presence` | S→C | `{userId, state, changedAt}` |
| `/user/queue/conversations` | S→C | membership + unread events |
| `/user/queue/requests` | S→C | friend requests and invitations (`R8.5`) |
| `/user/queue/session` | S→C | `{type:"session.revoked", sessionId}` |
| `/user/queue/errors` | S→C | `{error, message, correlationId}` |

### 8.3 Event envelope and catalogue

Every server event shares one envelope so the client has a single reducer:

```json
{ "type": "message.created",
  "conversationId": "018f…",
  "seq": 10431,
  "serverTime": "2026-12-10T10:21:33.412Z",
  "data": { }
}
```

| `type` | `data` | Req |
|---|---|---|
| `message.created` | `{id, seq, authorId, body, replyTo?, attachment?, createdAt, clientMsgId?}` | R6.9 |
| `message.updated` | `{id, body, editedAt}` | R6.4 AC1 |
| `message.deleted` | `{id, deletedByRole}` → renders the tombstone | R6.5 AC6 |
| `conversation.updated` | `{name?, description?, visibility?}` | R5.15 |
| `conversation.deleted` | `{conversationId}` | R5.17 AC4 |
| `membership.granted` | `{conversation}` — appears in the sidebar live | R5.8 |
| `membership.revoked` | `{conversationId, reason: LEFT\|BANNED\|ROOM_DELETED}` | R5.12 AC3 |
| `member.updated` | `{userId, role}` | R5.10 |
| `unread.updated` | `{conversationId, unread, lastReadSeq}` | R8.4 |
| `presence.changed` | `{userId, state}` | R3.6 |
| `request.created` / `request.resolved` | friend request or invitation | R8.5 |

`clientMsgId` is echoed back so the sender's optimistic row reconciles instead of
duplicating (`R6.12 AC2`).

### 8.4 Subscription authorization and revocation

`SUBSCRIBE` to `/topic/conversation.{id}` is checked once through `AccessPolicy`. A
once-checked subscription is a real hole — a banned user's socket would keep receiving
messages — so two mechanisms close it:

1. **Outbound filter.** A `ChannelInterceptor` on the outbound channel carries a
   per-conversation *membership epoch*, bumped on every membership change. Subscriptions
   established before the current epoch are re-validated against the policy before a frame
   is delivered, and dropped if the check now fails.
2. **Explicit eviction.** Banning, leaving or deleting emits `membership.revoked` to the
   affected user and removes their subscription from the registry.

This keeps `/topic` fan-out (one send per conversation, not one per member — which matters
at `ROOM_MEMBER_CAP` = 1000) while making revocation effective on the next frame. Section
14.4 records the alternative that was rejected.

### 8.5 Reconnect resynchronisation

The client stores the highest `seq` it has per open conversation. On reconnect it calls
`GET /api/conversations/{id}/messages?after={seq}` and replays. Delivery is therefore
*at-most-once over the socket plus a catch-up fetch* rather than a durable per-user queue —
see 14.6.

---

## 9. Files

### 9.1 Upload (two-phase)

1. `POST /api/attachments` (multipart) validates and stores a **draft** — `message_id`
   NULL, owned by the uploader.
2. Validation: size against `MAX_IMAGE_BYTES` / `MAX_FILE_BYTES` *after* sniffing the real
   content type from magic bytes, never from the extension or the client's
   `Content-Type` (`R7.2 AC3`).
3. The send call references `attachmentId`; the service binds it to the message in the same
   transaction. Binding requires the actor to be the uploader and the draft to be unbound.
4. A nightly sweeper deletes drafts older than 24 h (`R7.1 AC4`).

Storage key: `/data/files/{yyyy}/{mm}/{uuid}` — no user-controlled component anywhere in the
path (`R7.4 AC3`). Date sharding keeps directory sizes sane over years of history.

### 9.2 Download

```
GET /api/attachments/{id}
  → load attachment + its conversation id              (1 query)
  → AccessPolicy.check(ctx, DOWNLOAD_ATTACHMENT)       (same rule as READ_CONVERSATION)
  → stream from disk
```

Headers:
- `Content-Disposition: attachment; filename*=UTF-8''<pct-encoded original>` — or `inline`
  for the image allowlist (`image/png|jpeg|gif|webp`).
- **SVG is never served inline.** It is an active content type and would execute script in
  the application's origin; it is forced to `attachment` disposition.
- `X-Content-Type-Options: nosniff`, and the sniffed type is echoed, never the client's.
- `Cache-Control: private, no-store`. Caching is deliberately sacrificed so that a ban
  revokes access on the very next request with no window at all (`R7.5 AC3`).

Deletion of files follows content deletion only — room deleted, account's owned rooms
deleted, message deleted (`R7.7`). Leaving, being banned and unfriending never delete
anything (`R7.6`).

---

## 10. History pagination and unread counters

### 10.1 Cursor pagination

The cursor is the opaque base64 of a conversation-scoped `seq` — a single bigint, not a
composite timestamp.

```
GET /api/conversations/{id}/messages?before=<cursor>&limit=50
```

```sql
SELECT ... FROM message
 WHERE conversation_id = :cid AND seq < :beforeSeq
 ORDER BY seq DESC
 LIMIT :limit + 1;        -- the +1 row answers hasMore without a second query
```

```json
{ "items": [ /* ascending after reversal, newest page first */ ],
  "nextCursor": "c2VxOjEwMzgx",
  "hasMore": true }
```

This is an index-only range scan on `ux_message_seq`. Cost is identical at message 10 and
message 100,000 — the property `R6.8 AC2` demands and the reason `OFFSET` is banned (14.3).
`after=<cursor>` with `ORDER BY seq ASC` serves reconnect catch-up (8.5).

### 10.2 Unread counters

```
unread(user, conversation) = conversation.last_seq − participant.last_read_seq
```

Arithmetic on two columns already in the sidebar query — no `COUNT(*)`, no scan, constant
cost at any history size. The whole sidebar is one query:

```sql
SELECT c.id, c.type, c.last_message_at,
       c.last_seq - p.last_read_seq AS unread
  FROM participant p JOIN conversation c ON c.id = p.conversation_id
 WHERE p.user_id = :me
 ORDER BY c.last_message_at DESC NULLS LAST;
```

`joined_at_seq` initialises `last_read_seq` at join time, so history predating the join is
not counted as unread (`R8.1 AC4`). The author's own send advances their own
`last_read_seq` in the same transaction (`R8.1 AC3`).

Clearing is monotonic and idempotent (`R8.3 AC4`):

```sql
UPDATE participant SET last_read_seq = GREATEST(last_read_seq, :seq), last_read_at = now()
 WHERE conversation_id = :cid AND user_id = :me;
```

The client calls it only when the chat is open **and** `document.visibilityState ===
'visible'` **and** the scroll container is at the bottom — the three conditions of
`R8.3`. The resulting `unread.updated` event is pushed to the user's other tabs
(`R8.4 AC1`).

---

## 11. Sessions

| Concern | Mechanism | Req |
|---|---|---|
| Token | 256-bit random, base64url, in cookie `sid` | R2.1 AC3 |
| At rest | SHA-256 hash only; plaintext never stored | hardening beyond R2.1 |
| Cookie | `HttpOnly`, `SameSite=Lax`, `Path=/`, `Secure` under HTTPS | R11.8 AC1 |
| Persistence | `keepSignedIn` → `Max-Age = SESSION_TTL`; otherwise a session cookie | R2.2 |
| Sliding expiry | `last_seen_at` refreshed at most once per minute (not per request) to avoid a write on every call | R2.2 AC3 |
| Revocation | `DELETE` the row + close that session's WebSockets via the registry (8.1) | R2.5 |
| Password reset | deletes all rows but the current one | R1.10 AC4 |
| Password change | deletes nothing | R1.8 AC3 |
| Cleanup | nightly job on `ix_session_expiry`; expiry also enforced at auth time | R2.6 |

CSRF: `SameSite=Lax` plus a double-submit token on state-changing requests. The WebSocket
handshake carries an `Origin` check.

---

## 12. Docker Compose

```yaml
services:
  postgres:    # 16-alpine, volume pgdata, healthcheck pg_isready
  mailpit:     # SMTP 1025, web UI 8025 — password-reset catcher (R1.9)
  app:         # Spring Boot; depends_on postgres healthy; volume filedata:/data/files
  web:         # nginx; serves the built SPA; proxies /api and /ws (Upgrade headers)
volumes: [pgdata, filedata]
```

| Service | Purpose | Ports | Why it exists |
|---|---|---|---|
| `postgres` | all persistent state | internal | R12.2 |
| `app` | API, WebSocket, presence, files | internal | |
| `web` | SPA + reverse proxy, single public origin (no CORS, cookies "same-site") | 8080 | R12.1 |
| `mailpit` | catches reset mail; its inbox **is** the test fixture for `R1.9 AC1` | 8025 | G3 |

Mailpit is the reason password reset is demonstrable at all: with no real SMTP, the
alternative was logging the link (`R1.9` would then be unverifiable by a reviewer without
reading container logs). Flyway runs at startup (`R12.3`); the seed profile (`R12.4`)
populates demo users and the 10k-message room.

---

## 13. Repository layout

```
.
├── docker-compose.yml
├── README.md
├── docs/
│   ├── REQUIREMENTS.md          # the original brief
│   ├── SPEC.md                  # numbered requirements + acceptance criteria
│   └── ARCHITECTURE.md          # this document
├── server/
│   ├── build.gradle.kts
│   ├── Dockerfile               # multi-stage: gradle build → JRE
│   └── src/
│       ├── main/java/com/chat/
│       │   ├── ChatApplication.java
│       │   ├── common/          # error envelope, UUIDv7, clock, cursor codec
│       │   ├── config/          # security, websocket, jackson, async, flyway
│       │   ├── policy/          # Action, Decision, PolicyContext, AccessPolicy  ← section 6
│       │   ├── auth/            # register/login/logout, reset tokens, throttle
│       │   ├── session/         # user_session, cookie, handshake resolution
│       │   ├── user/            # profile, account deletion, tombstoning
│       │   ├── contact/         # friendships, requests, blocks
│       │   ├── conversation/    # conversation + room + direct_pair, participants,
│       │   │                    #   bans, invitations, catalog
│       │   ├── message/         # send/edit/delete, seq allocation, pagination
│       │   ├── attachment/      # upload, sniffing, storage, download controller
│       │   ├── presence/        # registry, sweep, observer sets                ← section 7
│       │   ├── realtime/        # STOMP config, interceptors, event envelope    ← section 8
│       │   ├── unread/          # read-state updates and projections
│       │   ├── admin/           # stats, session administration
│       │   └── seed/            # demo dataset (R12.4)
│       ├── main/resources/db/migration/   # V1__core.sql, V2__indexes.sql, …
│       └── test/java/com/chat/
│           ├── policy/          # pure unit tests, both sides of every rule
│           ├── integration/     # Testcontainers: auth, rooms, bans, files
│           └── realtime/        # STOMP client: fan-out, presence, unread
├── web/
│   ├── Dockerfile               # node build → nginx
│   ├── nginx.conf               # SPA fallback + /api, /ws proxying
│   └── src/
│       ├── app/                 # router, providers, layout shell
│       ├── features/            # auth, contacts, rooms, chat, sessions, admin
│       ├── realtime/            # STOMP client, reconnect, event reducer
│       ├── presence/            # activity tracking, heartbeat
│       ├── components/          # design-system primitives, modals
│       └── lib/                 # api client, cursor handling, formatting
└── load/                        # k6/Gatling scripts for R11.1–R11.4
```

The server packages are **by feature, not by layer** — `message/` holds its controller,
service, repository and DTOs together. The exception is `policy/`, which is shared
deliberately, because it is the one thing that must not be duplicated per feature.

---

## 14. Trade-offs considered and rejected

### 14.1 One `conversation` table vs separate room and DM tables — **chose unified**
Separate tables would mean two message tables (or a polymorphic FK), two pagination
implementations, two unread mechanisms and two permission paths. `R6.13` demands DMs behave
identically to rooms; the cheapest way to guarantee identical behaviour is identical code.
Cost: `conversation` needs 1:1 extension tables and a type discriminator, and a few queries
join one level deeper. Also considered: one wide table with nullable room columns —
rejected because `owner_id`/`name` being nullable removes exactly the constraints worth
having.

### 14.2 Per-conversation `seq` vs `(created_at, id)` vs global `BIGSERIAL` — **chose per-conversation `seq`**
`(created_at, id)` loses messages under a commit-order race (4.3). A global `BIGSERIAL` has
the same flaw across conversations plus gaps from rolled-back transactions. The row lock
that `seq` requires serializes writes within one conversation — acceptable at three orders
of magnitude above the brief's traffic, and it is what makes unread O(1).

### 14.3 `OFFSET` pagination — **rejected outright**
`OFFSET 10000` reads and discards 10,000 rows, and shifts results when a message is
inserted mid-scroll (showing duplicates or holes). `R6.8 AC2` names this explicitly. Keyset
has one real cost — no "jump to page 7" — which a chat does not need.

### 14.4 Per-user queue fan-out vs `/topic` + outbound filter — **chose `/topic` + filter**
Computing recipients per message from current membership makes revocation trivially correct
but costs one send per member: 1000 sends for a single message in a full room, 20k/s under
the rate limit. `/topic` is one send per conversation; the membership-epoch filter (8.4)
recovers correctness at the cost of a cheap check per delivered frame. Rejected the third
option, checking only at `SUBSCRIBE`, as an actual security hole.

### 14.5 In-memory presence vs Postgres vs Redis — **chose in-memory**
Postgres would absorb 300 users × a heartbeat every 15 s = 20 writes/s of pure churn on a
hot row set, plus polling or `LISTEN/NOTIFY` to propagate — all to persist a fact that is
meaningless after a restart. Redis was excluded by the Postgres-only decision and would add
a service to operate for the same result. Cost of the choice, recorded honestly: presence is
lost on restart (converges within one heartbeat) and **a second app instance would see only
its own connections** — the first thing to change if horizontal scaling is ever needed.

### 14.6 Durable per-user delivery queues vs push + catch-up fetch — **chose push + fetch**
A durable outbox with per-user acknowledgement would give exactly-once delivery and
multi-instance fan-out. It also doubles the write path for every message and introduces
queue pruning. Since every message is already durably in `message` and the client knows its
highest `seq`, a catch-up fetch on reconnect (8.5) achieves the same user-visible guarantee
— `R6.9 AC2` — for a fraction of the machinery.

### 14.7 Policy as a module vs `@PreAuthorize` SpEL vs Spring Security ACLs — **chose the module**
SpEL expressions in annotations cannot be unit-tested without a web context, cannot be
reused from a STOMP `ChannelInterceptor`, and scatter the rules across controllers. Spring's
ACL module is built for per-object ACL tables, which is a heavier model than the
role+ban+block logic here. A plain module of pure functions is testable in isolation and
callable identically from all three transports.

### 14.8 Denormalized `member_count` vs `COUNT(*)` — **chose the counter**
The catalog shows member counts for every room (`R5.3 AC1`); counting per row makes the
listing O(rooms × members). The counter is maintained in the same transaction as the
membership change, so `R11.7 AC1` keeps it honest. Cost: one more thing that can drift,
mitigated by a consistency check in the test suite.

### 14.9 UUIDv7 vs bigint primary keys — **chose UUIDv7 for external ids**
Sequential bigints are smaller and faster but enumerable: `/api/attachments/4812` invites
scanning. UUIDv7 keeps time-ordered insert locality (unlike UUIDv4, which fragments
B-trees) while remaining unguessable (`R7.5 AC5`). Messages carry both — a UUID identity and
the bigint `seq` for ordering — because each is good at a different job.

### 14.10 Serving files through nginx `X-Accel-Redirect` — **rejected**
Offloading the byte-pushing to nginx is measurably more efficient. It also splits the
authorization decision across two systems and makes `R7.5 AC3` depend on nginx
configuration being right. At 20 MB maximum and this concurrency, streaming through Spring
is not a bottleneck; keeping one authorization path is worth more.

### 14.11 Caching attachments in the browser — **rejected**
`Cache-Control: private, max-age=3600` would make image-heavy rooms noticeably faster, but
a cached image remains readable after a ban. `R7.5 AC3` is explicit, so `no-store` wins and
the cost is accepted. (This is the same reasoning that rejected signed URLs in `SPEC.md` —
any form of time-boxed grant contradicts instant revocation.)

### 14.12 Hard delete vs tombstones for messages — **tombstones** (`R6.5`)
Hard deletion leaves dangling `reply_to_id` references and makes admin moderation invisible.
The tombstone keeps the conversation and its reply chains coherent at the cost of one row
per deleted message, with the content genuinely purged (and the attachment file removed) so
"not recoverable" remains true.

### 14.13 Per-viewer filtering of blocked users' room messages — **rejected** (G1)
Makes every history query viewer-dependent, destroys the shared `/topic` fan-out of 14.4,
and leaves third parties reading half a conversation. Blocking stays DM-level.

### 14.14 Leader-tab election (BroadcastChannel) vs one socket per tab — **chose per-tab sockets**
Electing a leader would cut 300 users × 3 tabs down to 300 connections. It also makes
presence correctness depend on re-election when the leader tab closes — a classic source of
intermittent bugs — for a saving the connection budget does not need. Per-tab sockets also
make `R3.3`'s max-across-tabs aggregation fall out naturally on the server.

### 14.15 Hibernate `ddl-auto` vs Flyway — **Flyway** (`R12.3 AC2`)
Schema generated from entities is unreviewable, cannot express partial or GIN indexes
(`ux_user_email`, `ix_room_search`) and is not reproducible across environments. The
indexes in section 4 are load-bearing for `R6.8` and `R11.5`; they belong in reviewed SQL.

### 14.16 Soft-deleting accounts vs anonymised tombstone — **tombstone** (`R1.11`)
A 30-day recoverable soft delete adds a "deleted but existing" state that every query and
every permission check must then handle. The tombstone purges credentials immediately,
frees the username, and keeps other users' conversations intact — which is what `R1.11` and
`R1.12` actually ask for.

---

## 15. Known limits

Stated plainly so they are chosen rather than discovered:

1. **Single instance.** Presence (7.1) and the simple broker are per-JVM. Scaling out needs
   a shared presence store and a broker relay — the two changes are localized to
   `presence/` and `realtime/` by design.
2. **Presence resets on restart**, converging within one `HEARTBEAT_INTERVAL`.
3. **Write serialization per conversation** from `seq` allocation (4.3) — a deliberate
   ceiling far above the brief's traffic.
4. **No attachment caching**, traded away for instant revocation (14.11).
5. **Delivery is at-most-once on the socket**, made whole by the reconnect fetch (8.5).
   A client that never reconnects never catches up — acceptable because history is durable
   and fetched on next open.
6. **XMPP (`R13`) is not accommodated beyond addressing.** Users are addressable as
   `username@DOMAIN` and conversations map to MUC-style JIDs, so the stretch goal needs no
   migration — but no XMPP component exists in this architecture.
