# 🔄 Skill Swap

> **Learn • Share • Exchange**

Skill Swap is a peer-to-peer Android application designed to connect people who want to **teach their skills, learn new skills, and exchange knowledge with others**.

Users can create profiles, add skills, upload learning resources, discover other users, exchange skills through a full trade-request workflow, communicate through real-time chat, share skill videos and live sessions, create playlists, buy credits, provide ratings and feedback, and receive push notifications and scheduled reminders. Admins manage users, trades, reports, bans, appeals and the credit economy from a dedicated admin panel.

---

## ✨ Key Features

* 🔐 User Authentication
* 👤 User Profiles
* 🎯 Skill Management
* 📦 Multi-Type Resource Uploads (Video, Notes, PDF, Document, Course, Live Session)
* 🔄 Skill Exchange / Trade Requests with Scheduling & Counter-Scheduling
* 🔁 **Trade Change Requests** (reschedule, session cancel, trade cancel, early end) with mutual approval
* 🗂️ 5-Tab Trade Dashboard (Incoming, Sent, Active, Completed, Closed)
* ⏰ Meeting Reminders & Notifications (WorkManager, with server-side scheduled reminders)
* 💬 Real-Time Chat
* 🛡️ Encrypted Chat with 3-Stage Ban Escalation (24h → 48h → Permanent) & Admin Unban
* ⚖️ User Appeal System for Banned Users
* 🎥 Skill Video Sharing
* 📑 Skill Playlists
* ⭐ Ratings & Feedback
* 🔔 **Server-Side OneSignal Push Notifications** (chat, trade events, files, requests, reminders, chat expiry)
* 📍 Location Support
* 🔎 Skill Discovery
* 🌐 Multi-Language Support
* 🌙 Dark Mode
* 💳 Credit Purchase System (simulated)
* 🪙 **Admin Credit Management** (history, status, per-user add/deduct, packages, PDF reports)
* 🔔 **Push notification to the user on every admin credit bonus / deduction**

---

# 📱 User Features

## 🔐 Authentication

Users can securely access Skill Swap through the authentication system.

### Features

* User Registration
* User Login
* Firebase Authentication
* Google Sign-In
* OTP Verification
* Forgot Password
* Password Reset
* Change Password
* Account Management

---

## 👤 User Profile

Users can create and manage their personal profiles.

### Profile Information

* Name
* Email
* Profile Picture
* Location
* Skills Offered
* Skills Requested
* Rating
* Points
* Number of Trades
* Number of Skills

Users can update their profile information whenever required, and can add new **resources** (notes, PDFs, courses, live sessions, etc.) directly from the **+ Add Resource** button on their Profile screen, which opens `AddResourceActivity`.

---

## 🎯 Skill Management

Users can add and manage the skills they want to teach or share.

### Skill Features

* Add a New Skill
* View Skills
* Explore Skills
* Browse Skill Categories
* View Skill Details
* Upload Skill Videos
* Discover Skills Offered by Other Users

### Skill Categories

* 💻 Technology
* 🎨 Arts
* ⚽ Sports
* 🏠 Home
* 📚 Education
* 🌱 Lifestyle

---

## 📦 Resource Upload

In addition to skill videos, users can upload multiple types of learning resources from their profile via `AddResourceActivity`:

* 🎥 Videos
* 📝 Notes (text-based)
* 📄 PDFs
* 📃 Documents
* 🎓 Courses
* 🖥️ Live Teaching Sessions
* 📦 Other Resources

### Resource Upload Features

* Resource type selection
* Title, category, and description fields
* Credit value assignment
* File picker with **25 MB size limit validation**
* Supabase file upload + Firestore resource saving
* Loading and error handling

### Live Teaching Session Support

Live session resources carry extra metadata, stored via `LiveSessionInfo.kt`:

* Platform (e.g. Google Meet, Zoom)
* Online or offline mode
* Duration (minutes)
* Meeting link
* Physical location (for offline sessions)

---

# 🔄 Skill Exchange / Trading

The core functionality of Skill Swap is exchanging knowledge and resources between users through a complete trade-management system.

### Trade Process

```text
Browse Skill / Resource
        ↓
Select Resource to Offer
        ↓
Propose Date & Time
        ↓
Send Trade Request
        ↓
Receiver: Accept / Reject / Counter-Schedule
        ↓
Requester Accepts Counter-Schedule (if any)
        ↓
Schedule Finalized
        ↓
Reschedule / Cancel Session / End Early (mutual approval)
        ↓
Complete / Cancel Trade
        ↓
Rating & Feedback
```

### Trade Status Lifecycle

```text
Pending → Counter Proposed → Accepted → Schedule Finalized → Completed
                                              ↓
                                   Cancelled / Rejected / Expired
```

### My Trades — 5 Sections

| Tab | Description |
|---|---|
| **Incoming** | Trade requests received from other users |
| **Sent** | Trade requests sent by the current user |
| **Active** | Pending and currently active trades |
| **Completed** | Successfully completed trades |
| **Closed** | Cancelled, rejected, or expired trades |

Active and Completed tabs load trades for both requester and receiver roles, merge and deduplicate results via real-time Firestore listeners, sort client-side, and show empty states when there are no trades.

### Resource Selection for Trades

Before sending a trade request, users pick which of their own resources to offer via `SelectResourceActivity`, which shows resource title, description, type, duration, and thumbnail, with empty/error states and a retry option.

### Trade Data Includes

* Requester & Receiver
* Requested Resource & Offered Resource details
* Proposed schedule / counter-schedule
* Finalized sessions (`finalizedSessions`) and chat closing deadline (`chatClosingDeadline`)
* Trade status
* Completion & cancellation timestamps
* Live session data (if applicable)

### Main Trade Components

```text
TradeRequestActivity.kt
TradeDetailActivity.kt
TradeManager.kt
Trade.kt
TradeStatus.kt
TradeValidator.kt
SelectResourceActivity.kt
MyTradesActivity.kt
```

---

## 🔁 Trade Change Requests

Once a trade is accepted, its schedule can only be changed through a **mutual-approval request**. The original schedule stays valid until the other participant accepts. Requests are processed by the `chat-gateway` Edge Function, which is the only component that edits `finalizedSessions`, the post-acceptance `status`, and `chatClosingDeadline`.

> **Status:** Backend routes and Firestore rules are written (Phase 3, Step A). The Android screens (session actions sheet, pending-requests card, request row layout) are **not yet built** (Phase 3, Step B). `TradeManager.kt` already contains the gateway calls (`createTradeRequest`, `respondTradeRequest`, `withdrawTradeRequest`, `listenToTradeRequests`).

### Request Types

| Type | Effect when accepted |
|---|---|
| `reschedule` | Session start and duration change; may be countered |
| `session_cancel` | Session is marked `cancelled`; the trade stays active |
| `trade_cancel` | Trade becomes `cancelled`; chat becomes read-only |
| `early_end` | Session is marked `completed` with a server-recorded end time |

### Request Lifecycle

```text
pending → accepted | rejected | countered | withdrawn
```

A counter creates a new `pending` request addressed to the original proposer (only for reschedules). Users may counter back and forth until someone accepts or rejects.

### Data Structure

```text
trades
└── {tradeId}
    └── requests
        └── {requestId}
            ├── type, status, sessionId, fromStart
            ├── proposerId, responderId
            ├── newStart, newDuration   (reschedule)
            ├── endMillis               (early end, server time)
            ├── reason, counterOf
            └── createdAt, respondedAt
```

### Gateway Routes

| Route | Purpose |
|---|---|
| `POST /trade-request/create` | Create a request (validated against the current session state) |
| `POST /trade-request/respond` | Accept, reject, or counter (only the responder) |
| `POST /trade-request/withdraw` | Proposer withdraws a pending request |

### Validation Rules

* The new time must be in the future and the duration must be 15–240 minutes.
* A new time must not overlap another live session of the same trade.
* Neither participant may have another active trade within ±30 minutes of the new time.
* Only one pending request per session (and one pending trade cancellation).
* A request is rejected as stale if the session changed since it was created.
* Accept uses optimistic concurrency (`updateTime` preconditions), so a double tap or two devices cannot apply the same request twice. A repeated response returns `duplicate`.
* After every accepted request the server recomputes `chatClosingDeadline`. If all sessions are cancelled the trade stays active and the chat stays open (deadline `0`).
* Single-session legacy trades are converted to a one-session list on the first accepted change.

### Firestore Rules

Once a trade is `accepted` or `schedule_finalized`, clients cannot write `finalizedSessions`, `finalizedSchedule`, `sessions`, `chatClosingDeadline`, `cancelledAt`, `cancellationReason`, or `scheduleChangedAt`, and cannot move the trade to `cancelled`, `rejected`, `expired`, `pending` or `counter_proposed`. The `requests` subcollection is readable by the two participants and admins, and **never writable by clients**.

### Known Limitations

* The first accept (pending → schedule finalized) and trade completion are still written by the phone. They move to the gateway in Phase 4 together with automatic completion and the points transfer.
* Points move only at completion, so cancellation creates no refund or deduction.

---

## ⏰ Meeting Reminders & Notifications

Scheduled reminders for finalized trade meetings can be delivered in two ways.

**1. Local reminders (WorkManager)**

* Reminder **24 hours** before a finalized meeting
* Reminder **1 hour** before a finalized meeting
* Delivered via Android notification channels
* Reminders automatically cancelled if a trade is cancelled or rejected
* Duplicate-reminder prevention using unique WorkManager task names

Limitations: the worker does not re-read the schedule, so a rescheduled session would still fire at the old time, and only the first session of a multi-session trade is scheduled.

**2. Server-side reminders (recommended)**

The `chat-gateway` cron tick (see **Scheduled Jobs**) reads the **current** session times every 5 minutes and sends a push at the 24-hour and 1-hour windows for **every live session**. This handles reschedules and multi-session trades correctly. Once the cron job is running, disable the local scheduler by making `MeetingReminderScheduler.scheduleForTrade` return immediately, otherwise users receive both reminders.

### Main Components

```text
MeetingReminderScheduler.kt
MeetingReminderWorker.kt
chat-gateway  →  cronTick()
```

---

# 💬 Real-Time Chat

Skill Swap provides real-time communication between users.

Users can:

* Start conversations
* Send messages
* Receive messages
* View previous messages
* Track unread conversations
* Communicate about skill exchanges

Chat functionality is implemented using **Cloud Firestore**.

### Chat Structure

```text
chats
└── {conversationId}
    └── messages
        └── {messageId}
```

---

## 🛟 Chat Recovery (Consent-Based)

Skill Swap includes a chat recovery feature that allows users to request administrative assistance with a specific conversation.

- **Recovery Request:** Users can submit a chat recovery request with an optional screenshot.
- **Admin Dashboard:** Administrators can access recovery requests through a dedicated recovery icon.
- **Request Review:** Admins can view submitted requests and review the associated conversation.
- **User Consent:** Temporary chat access is granted only with the user's explicit consent.
- **Temporary Access:** Administrators can access only the specific conversation authorized for recovery.
- **End Chat:** Administrators can end the recovery session to revoke temporary access.

---

## 🛡️ Chat Moderation, Encryption & Ban Escalation

Chat abuse is handled by a Supabase Edge Function, `chat-gateway`. Messages stay in **Firestore**; moderation state lives in **Supabase Postgres**. Enforcement is **server-side** — the Android app only displays state, so a tampered client cannot bypass a ban.

### Escalation Ladder

| Stage | Warnings in stage | Ban | Duration |
| ----- | ----------------- | --- | -------- |
| 1 | 5 | 24-hour temporary | 24h |
| 2 | 3 | 48-hour temporary | 48h |
| 3 | 2 | **Permanent** | Never |

* Each stage's counter restarts at **0** after the previous temporary ban expires.
* Warnings received while already banned are **not counted**.
* Permanent bans can only be removed by an admin.
* Thresholds and durations are configurable in `chat_config`. The legacy 90-day warning expiry is disabled.

### User-Side Behaviour

| Situation | What the user sees |
| --------- | ------------------ |
| Warnings 1–4 (Stage 1) | "Warning N of 5" dialog + **Appeal this decision** |
| 5th warning (Stage 1) | Input disabled, live countdown, "24h left" |
| 3rd warning (Stage 2) | Input disabled, live countdown, "48h left" |
| 2nd warning (Stage 3) | Permanent ban dialog, no countdown, "contact an administrator" |
| Banned (any type) | Can still **read** conversations; cannot send in any chat |

**Report** on another user's message queues it for admin review (recipient only).

### Admin Side

**Admin Dashboard → 🚫 → Banned users** (`AdminBannedUsersActivity.kt`). Each row shows username/uid, total warnings and stage, ban type (None / 24h / 48h / Permanent), ban start, expiry, reason, and an **Unban user** button (any stage). Filter: **Permanent bans** (default) or **+ temporary bans**.

**Unban effect:** user can chat immediately, ladder restarts at Stage 1, ban history is preserved, one audit row is written. Admin status is verified server-side from `users/{uid}.userType` in Firestore, never trusted from the client; unban is idempotent (no second audit row).

### How Enforcement Works

`chat-gateway` → `chat_apply_send` (Postgres):

1. Verifies the Firebase ID token.
2. Applies the escalation rule inside a row lock (`FOR UPDATE`) — parallel messages cannot skip a stage.
3. Encrypts the message (AES-256-GCM) only if allowed.
4. Writes to Firestore with a service account.
5. Sends the push notification to the recipient (server-side, see **Server-Side Push Notifications**).

The client `message_id` is the idempotency key, so retries never add a second warning. Appeals and reports use database tables plus a resolve request from an admin account (`userType == "admin"`).

### Supabase Database

| Table | Purpose |
| ----- | ------- |
| `chat_config` | Policy row (id=1): stage thresholds and durations |
| `chat_moderation` | Per-uid warnings, stage, ban level, blocked-until, reason |
| `chat_events` | One row per violation (`pending` / `appealed` / `overturned` / `confirmed`) |
| `chat_review_queue` | Appeals and reports awaiting admin review |
| `chat_ban_history` | One row per ban, closed on expiry or unban |
| `chat_admin_audit` | One row per admin action (unban) |
| `push_log` | De-duplication log for push notifications (service role only) |

| Function | Role |
| -------- | ---- |
| `chat_apply_send` | Escalation engine (row-locked, idempotent) |
| `chat_submit_appeal` | Marks event appealed, queues for review |
| `chat_resolve_case` | Admin overturns/confirms (cannot remove a permanent ban) |
| `chat_admin_unban` | Resets ladder to Stage 1, writes audit row |
| `chat_list_banned` | Feeds the Banned-users screen |
| `chat_maintenance` | Closes expired temporary bans on schedule |

**Security:** RLS on with no client policies; `REVOKE ALL` on all chat functions from `anon` and `authenticated`. Firestore rules block direct message creation (`allow create: if false`), so the edge function is the only way to send. Clients also cannot write the last-message preview, and delete-for-everyone clears `ciphertext` and `iv`.

### Setup Summary

Full commands are in `SETUP_SUPABASE.md`.

1. Run `001_chat_moderation.sql` in the Supabase SQL Editor.
2. Run `002_chat_bans.sql`.
3. Run the fix-up SQL (adds `event_id` unique constraint on `chat_events`).
4. Enable `pg_cron` and schedule the daily `chat_maintenance` job.
5. Download a Firebase service-account key (**Firebase Console → Project settings → Service accounts**).
6. Set three Supabase secrets:

   * `CHAT_MASTER_KEY` — generate and back it up first.
   * `FIREBASE_PROJECT_ID`
   * `FIREBASE_SERVICE_ACCOUNT`

7. Deploy the function:

   ```bash
   supabase functions deploy chat-gateway --no-verify-jwt
   ```

   `--no-verify-jwt` is required because the app sends Firebase tokens.

8. If using the Supabase Dashboard instead of the CLI:

   * **Edge Functions → Deploy a new function → Via Editor**.
   * Name it exactly `chat-gateway`.
   * Paste `index.ts` into the main file.
   * Add the other 5 files with exact names: `auth.ts`, `crypto.ts`, `firestore.ts`, `moderation.ts`, `policy.ts`.
   * Click **Deploy**, then turn **OFF** “Verify JWT” in Settings / Details.
   * Save the 3 secrets.

9. Rollout order:

   * Deploy the backend first.
   * Release the new app and force-update it.
   * Publish the new Firestore rules **last** (**Firebase Console → Firestore → Rules**). Publishing earlier breaks sending for everyone on an old app version.

### Files

| Type | Files |
|---|---|
| Edge function (`supabase/functions/chat-gateway/`) | `index.ts`, `auth.ts`, `crypto.ts`, `firestore.ts`, `moderation.ts`, `policy.ts` (6 files — do not add a 7th) |
| SQL | `supabase/migrations/001_chat_moderation.sql`, `002_chat_bans.sql` |
| New Android | `ChatCrypto.kt`, `ModerationClient.kt`, `ModerationMessages.kt`, `AdminBannedUsersActivity.kt`, `activity_admin_banned_users.xml`, `item_banned_user.xml` |
| Replaced Android | `Chatmessage.kt`, `ChatActivity.kt`, `ChatListActivity.kt`, `NewChatActivity.kt`, `data_extraction_rules.xml`, `backup_rules.xml` |
| Updated Android (admin entry) | `AdminDashboardActivity.kt` (🚫 entry), `activity_admin_dashboard.xml` (🚫 button), `AndroidManifest.xml` (new activity) |
| Firestore rules | `firestore.rules` (only the `CHATS` section changed; ban state lives entirely in Postgres) |

Optional tests (can be skipped): `ChatCryptoTest.kt`, `ModerationMessagesTest.kt`, `KeystoreKeyWrapperTest.kt`, `sql.test.mjs`, `crypto-interop.test.ts`. The `_alternative_firebase_functions` folder is the old Firebase version and is unused.

### Deployment Check

* All 6 function files present, none empty, each ending with `}` or `);`.
* Function name is exactly `chat-gateway`.
* Open `https://ghrxltlstncjcizyyqfo.supabase.co/functions/v1/chat-gateway/status` — a browser `GET` should return `{"error":"method-not-allowed", ...}`, proving the function is running. `Invalid JWT` or `404` means check the Verify JWT setting and URL.
* Build and release the Android app; leave Firestore rules for last.

### Test Recipe

1. Send `hello` → delivered.
2. Send abusive messages (e.g. `you are an idiot`) to reach 5 warnings → 24-hour ban.
3. After expiry (or advancing the clock), send 3 more → 48-hour ban.
4. After expiry, send 2 more → permanent ban.
5. As admin: **🚫 → Banned users → Unban** → confirm a row in `chat_admin_audit`.

**Test status:** SQL (warnings, bans, retries, cross-chat blocks, expiry, spam, appeals, overturns), the 35 word-filter cases, and edge-function encryption interop passed. **Not tested:** the edge function itself, Firestore rules in the emulator (bracket balance only), and the uncompiled Kotlin — send build errors if any appear.

**Behavior note:** the restriction banner refreshes when a chat opens and after each send; it is not live like the earlier Firestore-listener version.

---

## ⚖️ Appeal System

Banned users can request reinstatement through the appeal system. Admins review each appeal and either **approve** (unban) or **reject** (ban upheld). Appeals are available from the banned screen and from the ban/warning dialogs (the "Appeal this decision" action).

### Flow

```text
User banned
      ↓
Submit appeal (UserAppealsActivity)
      ↓
Appeal stored — status = pending
      ↓
Admin reviews (AdminAppealsActivity → AdminAppealDetailActivity)
      ↓
Approve → user unbanned, appeal approved, user notified
Reject  → ban upheld,    appeal rejected,  user notified with note
```

### User Side — `UserAppealsActivity`

* Submit an appeal with a written reason
* Only **one open appeal** per user at a time; a new appeal can be filed after the previous one is resolved
* View status: **Pending**, **Approved**, or **Rejected**
* Read the admin's decision note once resolved
* Compose form is hidden if the user is not currently banned

### Admin Side — `AdminAppealsActivity`, `AdminAppealDetailActivity`

* Browse pending appeals (newest first) with the banned user's name and ban reason
* Open a detail view to read the user's appeal text and the ban context
* **Approve** → user unbanned, appeal marked approved, user notified
* **Reject** → ban upheld, appeal marked rejected, user notified with an optional admin note
* Banned directory (`AdminBannedUsersActivity`) remains the source of truth for who is banned; the appeal screen is the review workflow on top of it

### Data & Integrity

* Appeals stored in Firestore with `userId`, `userName`, `banReason`, `reason`, `status`, `submittedAt`, `reviewedAt`, `reviewedBy`, and `adminNote`
* Status lifecycle is one-way: `pending → approved` or `pending → rejected` (terminal states)
* Only admins can set `approved` / `rejected` — enforced in Firestore rules, not just the UI
* Approving runs in a single transaction: **unban the user and resolve the appeal together**, so ban state and appeal status never disagree
* Approve / Reject are **idempotent** — a second attempt on an already-resolved appeal is a no-op
* Notifications: user is notified on approve and on reject (with note); admins are notified when a new pending appeal arrives

### Related Components

```text
UserAppealsActivity.kt
AdminAppealsActivity.kt
AdminAppealDetailActivity.kt
AdminBannedUsersActivity.kt   (entry point / ban context)
```

All appeal screens are `exported="false"` — they are internal navigation targets from the profile and admin dashboard.

---

# 🎥 Skill Videos

Users can share videos related to their skills.

### Video Features

* Upload Skill Videos
* View & Play Videos
* Browse Skill Videos
* Create / View Playlists
* **Trade / Swap button** on another user's video, opening `TradeRequestActivity` (hidden on a user's own videos)
* Playlist progress tracking preserved
* Admin Video Management

### Main Components

```text
UploadVideoActivity.kt
VideoPlayerActivity.kt
PlaylistActivity.kt
Resizablevideoview.kt
```

---

# 📑 Skill Playlists

Skill Swap supports video playlists that bundle related skill videos together.

### Playlist Features

* Create and publish playlists
* Browse playlist details
* View thumbnail, category, creator and description
* View video count and total duration
* Preview playlists using demo videos
* Unlock playlists using credits
* Live credit-balance validation
* Transactional playlist purchases
* Per-user video progress tracking
* Progress percentage tracking
* Progress bar completion indicator
* Free access for playlist owners
* Free access for administrators
* View people who purchased a playlist
* Automatic **500-credit reward** after completing 2 full playlists
* OneSignal notifications for playlist purchases and completion

### Playlist Components

```text
PlaylistActivity.kt
PlaylistManager.kt
PlaylistVideoAdapter.kt
AddPlaylistVideoActivity.kt
```

---

# ⭐ Ratings & Feedback

Users can provide feedback after interacting with or completing skill exchanges.

Users can:

* Submit Feedback
* Rate Users
* View Feedback
* Provide Ratings
* Review Previous Feedback

---

# 🔔 OneSignal Push Notifications

Skill Swap uses **OneSignal** for push notifications.

Notifications can be triggered for events such as:

* 🔄 New Trade Requests
* ✅ Trade Status Updates (accepted, counter offer, rejected, cancelled, completed)
* 🔁 Trade Change Requests (reschedule, cancellation, early end: created, accepted, declined, countered, withdrawn)
* 💬 New Chat Messages (normal and trade chats)
* 📎 Trade Chat Files and Meeting Links
* ⏳ Trade Chat Closing Soon / Chat Closed
* 📑 Playlist Purchases
* 🎓 Playlist Completion
* ⭐ Feedback / Rating Events
* ⏰ Meeting Reminders
* ⚖️ Appeal Submitted / Appeal Resolved
* 🪙 **Admin Credit Bonus / Deduction**
* 📢 Important Application Notifications

### Notification Architecture

```text
Skill Swap Android App  ──(action)──▶  chat-gateway (Supabase Edge Function)
                                              │
                                              ▼
                                   OneSignal REST API (server key)
                                              │
                                              ▼
                                   Android push service (FCM)
                                              │
                                              ▼
                                            User
```

OneSignal provides the notification management and delivery layer. Android push delivery uses Firebase Cloud Messaging (FCM) credentials configured through OneSignal.

Server-triggered pushes (chat, trade events, credit adjustments) are sent from Supabase Edge Functions through the OneSignal REST API, targeting the user's **external ID** (their email — the same value the app passes to `OneSignal.login(...)`).

Firebase Cloud Functions are **not required** for the notification architecture.

Official documentation:

https://documentation.onesignal.com/docs/en/android-sdk-setup

---

# 📲 Server-Side Push Notifications (chat-gateway)

All chat and trade pushes are sent by the `chat-gateway` Edge Function. The app never holds a OneSignal REST key and never decides who receives a push.

> **Status:** Implemented in `chat-gateway/index.ts`. The scheduled job is running (`succeeded` in `cron.job_run_details`). End-to-end tests with two devices are pending.

### Why Server-Side

* The previous `send-chat-notification` function had **no user verification**, so any holder of the public anon key could push arbitrary text to any user. It is replaced and should be deleted once most users have updated.
* A push triggered by the phone can be lost if the app closes or loses connection right after sending.
* The server can enforce rules (never notify the sender, only notify for real state changes, de-duplicate).

### The `notify()` Helper

| Feature | Behaviour |
|---|---|
| Recipient | Always the **other** participant; the sender is never targeted |
| De-duplication | Each event has a unique `key` inserted into `push_log`; a duplicate key is dropped. On failure the key is deleted so a retry is possible |
| Collapse | Chat pushes share a `collapse_id` per conversation, so ten quick messages show as one updated notification |
| In-app list | Optional `inApp` flag writes a document to the Firestore `notifications` collection from the server |
| Idempotency | OneSignal `idempotency_key` derived from the event key |
| Failure handling | Never throws; a failed push never rolls back the underlying action |
| Privacy | Message text is **not** included in pushes (generic body such as "Sent you a message") |

### Events and Triggers

| Event | Trigger | Title / type |
|---|---|---|
| Normal chat message | `POST /send` | `chat_message` |
| Trade text message | `POST /send` (trade chat) | `trade_message` |
| Trade meeting link | `POST /send` (link detected) | `trade_meeting_link` |
| Trade file / video | `POST /trade-file/send` | `trade_file` |
| Change request created / accepted / rejected / countered / withdrawn | `/trade-request/*` | `trade_request_<phase>` |
| Trade created, accepted, counter, rejected, cancelled, completed | `POST /trade-event/notify` | `trade_<event>` |
| Chat closing soon / chat closed | Cron tick | `trade_chat_closing`, `trade_chat_closed` |
| Session reminder (24h / 1h) | Cron tick | `trade_reminder` |

### Trade Event Verification

Trade status changes (accept, counter, reject, cancel, complete) are still written by the phone. The app then calls `POST /trade-event/notify` with `{ tradeId, event }`. The server sends the push only if:

1. The caller is a participant of the trade (and only the requester can trigger `created`).
2. The trade is **actually** in the matching status in Firestore.
3. The matching timestamp is within the last 10 minutes.
4. The event has not already fired (de-duplicated by trade, event and timestamp).

Phase 4 moves these writes to the gateway and removes this verification step.

### Android Behaviour

| Component | Role |
|---|---|
| `ActiveChat.kt` | Holds the key of the chat currently on screen (`<conversationId>` or `trade:<tradeId>`) |
| `ChatActivity.kt`, `TradeChatActivity.kt` | Set `ActiveChat.key` in `onStart()` and clear it in `onStop()` |
| `MyApp.kt` foreground listener | Suppresses a push whose `chat_key` equals `ActiveChat.key` |
| `MyApp.kt` click listener | Routes a tap to `UserAppealsActivity`, `ChatActivity`, `TradeChatActivity` or `TradeDetailActivity` based on `type` and `trade_id` |
| `TradeManager.kt` | `pushTradeEvent(tradeId, event)` calls the gateway after each trade write |

Tapping a push opens the target screen directly, so Back leaves the app.

### Secrets

| Secret | Used for |
|---|---|
| `ONESIGNAL_APP_ID` | OneSignal app ID |
| `TRADE_NOTIFICATION_KEY` | OneSignal REST API key used by `notify()` (falls back to `MY_ONESIGNAL_KEY`) |
| `MY_ONESIGNAL_KEY` | Original key still used by `sendAppealNotification` and `sendTradeLinkPush` |
| `ONESIGNAL_AUTH_SCHEME` | Optional; defaults to `Key` |
| `CRON_SECRET` | Shared secret authorising the scheduled `cron/tick` call |

Secret names are case-sensitive and must match the code exactly. Never place these values in the Android app, in screenshots, or in chat messages.

### Deploy Order

1. Enable the `pg_cron` and `pg_net` extensions (Database → Extensions).
2. Run the `push_log` SQL (see **SQL Security Files**).
3. Set the `CRON_SECRET` and `TRADE_NOTIFICATION_KEY` secrets.
4. Add `queryTradesByStatus` to `firestore.ts`, update `index.ts`, and deploy:

   ```bash
   supabase functions deploy chat-gateway --no-verify-jwt
   ```

5. Schedule the cron job (see **Scheduled Jobs**).
6. Ship the Android app.
7. After most users have updated, remove the old unauthenticated function:

   ```bash
   supabase functions delete send-chat-notification
   ```

   Until then, old app versions send a second push for each normal chat message.

### Test Checklist

1. User A sends a normal message. User B receives one push; A receives none. Ten quick messages leave one updated notification.
2. Tapping the push opens the correct chat. With B already inside that chat, no push is shown.
3. A trade text message, a document and a video each push B. A meeting link pushes once.
4. Trade create, counter, accept, reject, cancel and complete each push the other user once. Calling `trade-event/notify` twice, or with a wrong event, sends nothing.
5. Reschedule create, accept, reject, counter and withdraw each push the correct user. A duplicate call is dropped.
6. A trade with its deadline in 30 minutes triggers "closing soon" once. Running the tick twice still produces one push. After the deadline, "closed" arrives once.
7. A session three hours away produces "about 3 hours". After a reschedule, the new reminder uses the new time.
8. With push switched off in Settings, no pushes arrive. `cron/tick` without the secret returns `401`.

### Known Limits

* Trade status writes are still performed by the phone until Phase 4.
* Completion by schedule or by all sessions finishing needs the Phase 4 trigger.
* `notifications` documents can still be created by any signed-in user. The rule will be tightened after `MeetingReminderWorker` and `TradeManager` stop writing them.
* The cron tick scans up to 500 open trades every 5 minutes, which is adequate at the current scale.

---

# ⏱️ Scheduled Jobs

| Job | Schedule | Purpose |
|---|---|---|
| `chat_maintenance` | Daily | Closes expired temporary chat bans |
| `push-log-cleanup` | Daily at 03:17 | Deletes `push_log` rows older than 30 days |
| `trade-tick` | Every 5 minutes | Calls `POST /chat-gateway/cron/tick` to send chat-closing and session-reminder pushes |

### `trade-tick` Setup

Run in the Supabase SQL Editor after deploying the gateway. Replace the placeholder with the exact value of `CRON_SECRET`, **without** angle brackets and **with** the single quotes kept:

```sql
select cron.schedule('trade-tick', '*/5 * * * *', $$
  select net.http_post(
    url := 'https://ghrxltlstncjcizyyqfo.supabase.co/functions/v1/chat-gateway/cron/tick',
    headers := jsonb_build_object('Content-Type','application/json','x-cron-secret','YOUR_CRON_SECRET'),
    body := '{}'::jsonb);
$$);
```

Running `cron.schedule` again with the same job name **updates** the existing job. Do not commit the SQL containing the real secret to the repository.

### Verification

```sql
select jobid, jobname, schedule from cron.job;
select status, return_message from cron.job_run_details order by start_time desc limit 5;
select status_code, created from net._http_response order by created desc limit 5;
```

`succeeded` only means the request was sent. A status code of `200` in `net._http_response` (or in the gateway logs) confirms the secret matched. A `401` means the secret in the SQL differs from `CRON_SECRET`.

To stop the job: `select cron.unschedule('trade-tick');`

---

# 📍 Location Support

Skill Swap includes Google Places integration for location-related functionality.

Location functionality can be used to:

* Select locations
* Display user locations
* Assist users in finding relevant people based on location

---

# 🌐 Multi-Language Support

Skill Swap supports multiple languages to make the application accessible and easy to use for users from different regions.

## 🗣️ Available Languages

| Language | Code | Status |
| --------------------------- | ---- | ----------- |
| 🇬🇧 **English** | `en` | ✅ Supported |
| 🇮🇳 **Hindi (हिन्दी)** | `hi` | ✅ Supported |
| 🇮🇳 **Gujarati (ગુજરાતી)** | `gu` | ✅ Supported |

## ⚙️ Language Selection

Users can select their preferred language from **two locations**:

### 🔐 Login Page

When a user opens the Skill Swap application and reaches the Login page, the application asks the user to select their preferred language:

**English | हिन्दी | ગુજરાતી**

### 👤 Profile Page

After logging in, users can change their preferred language anytime from **Profile → Language**. The selection is saved and applied automatically across the application.

### 🔧 Implementation

```text
LocaleHelper.kt
```

```text
res/
├── values/
│   └── strings.xml          # English
├── values-hi/
│   └── strings.xml          # Hindi
└── values-gu/
    └── strings.xml          # Gujarati
```

### 🔄 Language Flow

```text
Open Skill Swap → Login Page → Select Language → English / Hindi / Gujarati
        → Login / Continue → Application Opens → Profile → Language
        → Change Language Anytime
```

---

# 🌙 Dark Mode

Skill Swap includes Light and Dark themes.

Users can switch between themes through Settings.

Main components:

```text
SettingsActivity.kt
BaseActivity.kt
```

`BaseActivity` is used to apply theme preferences consistently across application screens.

---

## 💳 Credit Purchase System

SkillSwap includes a simulated credit purchase system that allows users to increase their credit balance by selecting a credit package and completing a demo checkout.

### Features

- **Credit Packages:** Multiple packages with different prices and credit amounts.
- **Custom Checkout:** A dedicated checkout screen displaying the selected package, price, and credits.
- **Simulated Payment Methods:** Users can choose between UPI Simulation and Card Simulation.
- **Instant Credit Updates:** After a successful simulated purchase, the purchased credits are added to the user's existing Firestore balance.
- **Transaction Records:** Purchase details are recorded in Firestore for tracking and administrative review.
- **Purchase Confirmation:** A success screen displays the purchased package, credits added, and updated balance.
- **Idempotent Transactions:** Repeated requests for the same transaction are handled to prevent duplicate credit awards.

> **Note:** Payments are simulated for demonstration purposes only. No real money is charged or transferred.

### Credit Packages

| Package | Price | Credits |
|---|---:|---:|
| Starter | ₹50 | 100 |
| Popular | ₹100 | 220 |
| Value | ₹200 | 500 |
| Pro | ₹500 | 1,400 |

Package information is retrieved from the existing Firestore `creditPackages` collection.

### Payment Workflow

1. The user opens the Credit Store.
2. The user selects a credit package.
3. The app opens the checkout screen.
4. The user selects UPI Simulation or Card Simulation.
5. The app sends the purchase request to the Supabase Edge Function.
6. The backend validates the authenticated user and the selected package.
7. The backend updates the user's existing Firestore credit balance and records the simulated transaction.
8. The app displays the purchase confirmation and updated balance.

### Technology Used

- **Android:** Kotlin and XML
- **Authentication:** Existing SkillSwap authentication system
- **Backend:** Supabase Edge Functions
- **Database:** Firebase Cloud Firestore
- **Payment Processing:** Custom simulated payment flow

### Transaction Records

Simulated purchases are recorded in the Firestore `demoTransactions` collection. These records support purchase tracking and can be used by the Admin Panel to review transaction activity.

Purchase records may include:

- Transaction ID
- User ID and email
- Package ID
- Purchase price
- Credits purchased
- Payment method
- Transaction status
- Purchase timestamp
- Demo transaction indicator

The actual fields depend on the current backend implementation.

### Admin Purchase History

The Admin Panel provides a centralized view of simulated credit purchases (see **Admin Credit Management** below), helping administrators identify who purchased a package, which package was selected, how many credits were awarded, and when the transaction occurred.

Access to purchase records is restricted to authorized administrators.

### Security and Data Integrity

- Package prices and credit amounts are validated on the backend.
- The backend uses the authenticated user's identity rather than trusting a user ID supplied by the client.
- Existing credit balances are updated instead of creating a separate balance for purchased credits.
- Transaction IDs support idempotent processing to prevent duplicate credit awards.
- Simulated payment processing is controlled by a server-side configuration flag (`DEMO_MODE_ENABLED`).
- The demo payment gateway is intended for development and demonstration, not real financial transactions.

### Future Enhancement

Integration with a real payment gateway, such as Razorpay, may be considered in a future version. The current simulated checkout remains separate from the existing Razorpay implementation.

---

# 🪙 Admin Credit Management

A dedicated admin screen (`AdminCreditsActivity`) to monitor purchases and manage every user's credit balance. All writes go through the `admin-credits` Supabase Edge Function — the app never changes balances directly.

### Entry Points

* **Header 🪙 button** on the Admin Dashboard (next to ⚙️ settings, 🎬 videos, 🚫 banned users). Opens the History tab.
* **Credit Management card** on the dashboard with live totals and shortcut rows (Purchase History, Manage User Credits, Manage Credit Packages, Transaction Status, Download PDF Reports).

### Screen Tabs

| Tab | What it does |
|---|---|
| **History** | All credit transactions, newest first; search by email or transaction ID; filter All / Successful / Failed / Pending; tap a row for read-only details |
| **Status** | Counts for Successful / Failed / Pending; tap a card to open History pre-filtered |
| **User Credits** | Find a user by email, see current balance, **Add bonus** or **Deduct** with a required reason |
| **Packages** | Add / edit packages (name, price, credits) and toggle Active / Inactive |
| **PDF Reports** | Export **Purchase History PDF** and **Payment Summary PDF** to Downloads |

### Add Bonus / Deduct Flow

```text
Admin: Find user → enter credits + reason (min 5 chars) → Add bonus / Deduct → confirm
        ↓
App → POST /adjust-credits (Firebase ID token)
        ↓
Edge function: verify token → verify admin (users/{uid}.userType) → Firestore transaction
        ↓
Balance updated · audit rows written · user gets a push notification
        ↓
App shows "Done. Previous X → new Y"
```

### Credit Adjustment Rules

* Amount must be a whole number from 1 to 100,000; reason 5–200 characters
* A deduction can never push a balance below 0
* Runs in a Firestore transaction; `requestId` (UUID) is the idempotency key — a retry never double-applies and never sends a second notification
* Each adjustment writes: `creditAdjustments/{requestId}` (audit), `adminActivityLogs` (activity log), and a `demoTransactions` row (`type: bonus | deduction`, `packageId: admin-adjustment`) so the user sees it in their history

### 🔔 User Notification on Adjustment

After the Firestore commit succeeds, the function sends a OneSignal push to the user:

| Action | Title | Message |
|---|---|---|
| Add bonus | 🪙 Bonus credits added | You received N bonus credits. Reason: … New balance: X. |
| Deduct | 🪙 Credits deducted | N credits were deducted. Reason: … New balance: X. |

* Target: OneSignal external ID = user's email, lower-cased (same as `OneSignal.login(...)` in the app)
* Sent only after a successful commit; a failed push never rolls back the credit change

### Edge Function — `admin-credits`

Base URL: `https://<project>.supabase.co/functions/v1/admin-credits`

| Route | Body from app | Purpose |
|---|---|---|
| `POST /adjust-credits` | `targetUid`, `direction` (`add` / `deduct`), `amount` (> 0), `reason`, `requestId` | Add or deduct credits |
| `POST /upsert-package` | `id?`, `name`, `price`, `credits`, `active` | Create or edit a package (id defaults to the name slug) |
| `POST /set-package-active` | `id`, `active` | Activate / deactivate a package |

**How it works:** verifies the Firebase ID token (`auth.ts`, `jose` + Google JWKS) → checks `userType == "admin"` → talks to Firestore through the **Firestore REST API** with a service-account OAuth token (`firestore.ts`).

> **Why REST and not `firebase-admin`?** The Admin SDK's Firestore client uses gRPC, which can hang inside Supabase's Deno runtime and caused app-side `timeout` errors. The REST version has 8–10 s timeouts and fails fast.

### Function Files (`supabase/functions/admin-credits/`)

| File | Purpose |
|---|---|
| `index.ts` | Router, validation, credit transaction, OneSignal call |
| `auth.ts` | Firebase ID-token verification, `HttpError` |
| `firestore.ts` | Service-account token, Firestore REST helpers (get, query, transaction, commit) |
| `onesignal.ts` | `pushToUser()` — OneSignal REST push by external ID |

### Secrets Used

| Secret | Used for |
|---|---|
| `FIREBASE_PROJECT_ID` | Token verification + Firestore project |
| `FIREBASE_SERVICE_ACCOUNT` | Service-account JSON for Firestore REST |
| `ONESIGNAL_APP_ID` | OneSignal app |
| `admin_payment` | OneSignal REST API key for this function (read in `onesignal.ts`) |

### Setup

1. Add the 4 function files above to `supabase/functions/admin-credits/`.
2. Check the secrets table (**Edge Functions → Secrets**). For `admin_payment`, create a REST API key in OneSignal (**Settings → Keys & IDs → Create API Key**, leave **IP allowlist** off) and paste it as the secret value.
3. Deploy (Verify JWT stays **OFF** — the function verifies the Firebase token itself):

   ```bash
   supabase functions deploy admin-credits --no-verify-jwt
   ```

4. In `AdminCreditApi.kt`, set `FUNCTION_URL` to the base URL (routes are appended).
5. Register the activity in `AndroidManifest.xml`:

   ```xml
   <activity android:name=".AdminCreditsActivity" android:exported="false" />
   ```

### Android Files

| Type | Files |
|---|---|
| Kotlin (`app/src/main/java/com/example/sgp/`) | `CreditModels.kt`, `AdminCreditApi.kt`, `CreditPdfExporter.kt`, `AdminCreditsActivity.kt` |
| Layouts (`res/layout/`) | `activity_admin_credits.xml`, `item_admin_credit_transaction.xml`, `item_admin_credit_package.xml` |
| Updated | `AdminDashboardActivity.kt` (🪙 button + credit card wiring + live stats), `activity_admin_dashboard.xml` (🪙 button + credit card), `AndroidManifest.xml` |

### Firestore Collections & Rules

| Collection | Client access | Written by |
|---|---|---|
| `demoTransactions` | Read: owner or admin · Write: never | Purchase function, `admin-credits` |
| `creditPackages` | Read: signed-in · Write: never | `admin-credits` |
| `creditAdjustments` | Read: admin · Write: never | `admin-credits` |
| `adminActivityLogs` | Read: admin · Write: never | `admin-credits` |

The edge function uses a service account, which bypasses security rules, so the existing rules need no change.

### Test Checklist

1. Dashboard 🪙 button and Credit Management card open the credit screen; totals match History.
2. Search by email / transaction ID; filter chips; open a row → read-only details.
3. User Credits: **Add 10** with a reason → balance changes, user sees a BONUS row and a push notification.
4. **Deduct** more than the balance → blocked.
5. Packages: edit a price → Credit Store reflects it; toggle inactive.
6. Both PDFs land in Downloads (also with zero transactions).

---

# 🏗️ Technology Stack

| Technology | Purpose |
| ------------------------------ | ------------------------------------------------------ |
| **Kotlin** | Primary programming language |
| **Android SDK** | Android application development |
| **AndroidX** | Android components |
| **Material Components** | UI components |
| **Firebase Authentication** | User authentication |
| **Cloud Firestore** | Application data & real-time chat |
| **Firebase Realtime Database** | Real-time data |
| **Firebase Storage** | File / media storage |
| **WorkManager** | Local meeting reminders |
| **OneSignal** | Push notifications (app SDK + server REST API) |
| **Google Sign-In** | Google authentication |
| **Google Places** | Location functionality |
| **Supabase** | Authentication, PostgreSQL backend & security features |
| **Supabase Edge Functions** | `chat-gateway` (moderation, bans, encryption, trade requests, push notifications) and `admin-credits` (credit management) |
| **pg_cron / pg_net** | Scheduled jobs and HTTP calls from the database |
| **Firestore REST API** | Used by the edge functions (service-account auth) |
| **jose** | Firebase ID-token verification in edge functions |
| **Ktor** | Networking |
| **Kotlin Serialization** | JSON serialization |
| **Glide** | Image loading |
| **Gradle Kotlin DSL** | Build configuration |

---

# ☁️ Backend Architecture

Skill Swap uses Firebase, Supabase, and OneSignal for different application requirements.

```text
Skill Swap
│
├── Firebase
│   ├── Authentication
│   ├── Cloud Firestore
│   ├── Realtime Database
│   ├── Storage
│   └── Chat (message store)
│
├── Supabase
│   ├── Authentication
│   ├── PostgreSQL
│   ├── Security Functions
│   ├── Chat Moderation (bans, warnings, appeals, audit)
│   ├── Push de-duplication (push_log)
│   ├── Scheduled jobs (pg_cron + pg_net)
│   ├── Edge Function: chat-gateway    (chat, moderation, trade requests, push notifications, cron tick)
│   ├── Edge Function: admin-credits   (credits, packages, notifications)
│   └── Storage
│
└── OneSignal
    └── Push Notifications
```

## 🔥 Firebase

Firebase is used for Authentication, Cloud Firestore, Realtime Database, Firebase Storage, and real-time chat message storage.

## 🟢 Supabase

Supabase Auth handles email/password authentication, while PostgreSQL hosts custom security functions and chat moderation state. The `chat-gateway` edge function is the only path for sending chat messages, for post-acceptance trade schedule changes, and for chat and trade push notifications. The `admin-credits` edge function is the only path for admin credit and package changes.

```text
SupabaseClient.kt
SupabaseImageUploader.kt
ModerationClient.kt
AdminCreditApi.kt
```

## 🔔 OneSignal

OneSignal manages push notifications, notification targeting, user identification, notification data, and notification management. Edge functions call its REST API with keys stored in Supabase secrets.

---

# 🧩 Project Structure

```text
skill-swap/
│
├── app/
│   ├── src/
│   │   ├── androidTest/
│   │   └── main/
│   │       ├── java/com/example/sgp/
│   │       │   ├── Authentication/
│   │       │   ├── User & Profile/
│   │       │   ├── Skills/
│   │       │   ├── Resources/
│   │       │   ├── Trades/
│   │       │   ├── Chat/
│   │       │   ├── Admin/            (dashboard, banned users, credits)
│   │       │   ├── Appeals/
│   │       │   ├── Videos/
│   │       │   ├── Feedback/
│   │       │   ├── Notifications/    (MyApp, ActiveChat, reminders)
│   │       │   ├── Supabase/
│   │       │   ├── Utils/
│   │       │   └── Other Components
│   │       │
│   │       └── res/
│   │
│   ├── build.gradle.kts
│   └── google-services.json
│
├── supabase/
│   ├── migrations/
│   │   ├── 001_chat_moderation.sql
│   │   └── 002_chat_bans.sql
│   └── functions/
│       ├── chat-gateway/
│       └── admin-credits/
│           ├── index.ts
│           ├── auth.ts
│           ├── firestore.ts
│           └── onesignal.ts
│
├── gradle/
├── build.gradle.kts
├── settings.gradle.kts
├── firebase.json
├── gradle.properties
├── gradlew
├── gradlew.bat
└── .gitignore
```

---

# 🗄️ Main Data Structure

```text
users
skills
trades
chats
reports
appeals
notifications
demoTransactions
creditPackages
creditAdjustments
adminActivityLogs
```

### Chat Data

```text
chats
└── {conversationId}
    └── messages
        └── {messageId}
```

### Trade Data

```text
trades
└── {tradeId}
    ├── requesterId, receiverId, status
    ├── sessions / counterSessions / finalizedSessions
    ├── finalizedSchedule, chatClosingDeadline
    ├── messages
    │   └── {messageId}
    └── requests
        └── {requestId}      (change requests; server-written only)
```

### Notification Data

```text
notifications/{id}   userId, title, message, type, tradeId, timestamp, read
```

### Appeal Data

```text
appeals
└── {appealId}
    ├── userId
    ├── userName
    ├── banReason
    ├── reason
    ├── status        (pending / approved / rejected)
    ├── submittedAt
    ├── reviewedAt
    ├── reviewedBy
    └── adminNote
```

### Credit Data

```text
creditPackages/{packageId}      name, price, credits, active, sortOrder, updatedAt, updatedBy
demoTransactions/{txId}         userId, userEmail, packageId, packageName, credits, price,
                                paymentMethod, status, type?, reason?, timestamp
creditAdjustments/{requestId}   adminId, adminEmail, userId, userEmail, amount, reason,
                                previousBalance, newBalance, timestamp
adminActivityLogs/{logId}       adminId, adminEmail, action, targetUserId, amount, reason, timestamp
users/{uid}.credits             current balance
```

Moderation data (warnings, stages, bans, audit) lives in Supabase Postgres — see **Chat Moderation** above. Resolved appeal events are also tracked in `chat_events` (`pending` → `appealed` → `overturned` / `confirmed`). Push de-duplication keys live in `push_log`.

---

# 🔄 Complete Application Workflow

```text
Sign Up / Login
      ↓
Profile Completion
      ↓
Explore Skills / Resources
      ↓
Find a User
      ↓
Select Resource to Offer & Propose Schedule
      ↓
Create Trade  ──▶ push to receiver
      ↓
Accepted / Rejected / Counter-Scheduled  ──▶ push to the other user
      │
      └── Accepted → Schedule Finalized
            ↓
          Chat (moderated: warnings → 24h → 48h → permanent ban) ──▶ message pushes
            ↓
      Reschedule / Cancel / End Early (mutual approval) ──▶ request pushes
            ↓
      Reminders (24h / 1h) and chat-closing alerts (server cron)
            ↓
      Complete Trade ──▶ push to the other user
            ↓
      Rating & Feedback
```

**Ban path:**

```text
Violation → Warnings → Temporary / Permanent Ban
                                ↓
                       User submits appeal
                                ↓
                       Admin approves → Unban
                       Admin rejects  → Ban upheld
```

**Credit path:**

```text
User buys package (simulated) → credits added → demoTransactions row
Admin adds bonus / deducts    → admin-credits → balance updated → push to user
```

---

# ⚙️ Requirements

To build and run Skill Swap, you need:

* Android Studio
* JDK 11
* Android SDK 36
* Android Device or Emulator
* Firebase Project
* Supabase Project
* OneSignal Account / Application

### Android Configuration

```text
Minimum SDK : 27
Compile SDK : 36
Target SDK  : 36
Java        : 11
Kotlin JVM  : 11
```

---

# 🚀 Installation

## 1. Clone the Repository

```bash
git clone https://github.com/pandyaomsanjay/skill-swap.git
cd skill-swap
```

## 2. Open in Android Studio

Open the cloned project using Android Studio and allow Gradle to synchronize and download the required dependencies.

## 3. Configure Firebase

Enable Firebase Authentication, Cloud Firestore, Realtime Database, and Firebase Storage, then add `google-services.json` to the Android project.

## 4. Configure Google Sign-In

Configure Google Sign-In through Firebase Authentication and ensure the required SHA-1/SHA-256 fingerprints are set for the app.

## 5. Configure Supabase

Create a Supabase project and configure Supabase Auth, email/password authentication, PostgreSQL security functions, and required storage. Run the SQL scripts from the `sql/` directory in the **Supabase SQL Editor**. For chat moderation, also run `supabase/migrations/001_chat_moderation.sql` and `002_chat_bans.sql`, then deploy `chat-gateway` (see **Setup Summary** under Chat Moderation) and `admin-credits` (see **Admin Credit Management → Setup**). For push notifications, follow **Server-Side Push Notifications → Deploy Order**.

## 6. Configure OneSignal

Create a OneSignal application, configure Android push notifications, connect FCM credentials through OneSignal, and add the OneSignal App ID to the app. For server pushes, create a REST API key (leave the IP allowlist off) and store it as a Supabase secret.

Documentation: https://documentation.onesignal.com/docs/en/android-sdk-setup

## 7. Build the Application

```text
File → Sync Project with Gradle Files
Build → Make Project
```

## 8. Run the Application

```text
Run → Run 'app'
```

> ⚠️ **Note:** The trade/resource feature set was added in a large single commit (5,036 additions, 567 deletions) touching many Kotlin files and layouts. Run a full Gradle build and manually test the trade, resource-upload, reminder, push-notification and appeal flows after pulling these changes.

---

# 🔑 Supabase Secrets Reference

Set in **Supabase → Edge Functions → Secrets**.

| Secret | Used by | Purpose |
|---|---|---|
| `FIREBASE_PROJECT_ID` | `chat-gateway`, `admin-credits` | Firebase project / token audience |
| `FIREBASE_SERVICE_ACCOUNT` | `chat-gateway`, `admin-credits` | Service-account JSON for Firestore access |
| `CHAT_MASTER_KEY` | `chat-gateway` | AES-256-GCM chat encryption key (back it up) |
| `ONESIGNAL_APP_ID` | `chat-gateway`, `admin-credits` | OneSignal app ID |
| `TRADE_NOTIFICATION_KEY` | `chat-gateway` | OneSignal REST API key for chat and trade pushes |
| `MY_ONESIGNAL_KEY` | `chat-gateway` | OneSignal REST API key for appeal and meeting-link pushes (fallback for the above) |
| `ONESIGNAL_AUTH_SCHEME` | `chat-gateway` | Optional authorization scheme (default `Key`) |
| `CRON_SECRET` | `chat-gateway` | Authorises the scheduled `cron/tick` request |
| `admin_payment` | `admin-credits` | OneSignal REST API key (server pushes) |
| `DEMO_MODE_ENABLED` | purchase function | Enables the simulated payment flow |

Edge functions that verify Firebase tokens themselves must be deployed with **Verify JWT OFF** (`--no-verify-jwt`).

---

# 🔐 Security

## ✅ Implemented Security Controls

| Requirement | Implementation |
| ------------------------------------------ | ---------------------------------------------------------------------- |
| **No Password Reuse** | Enforced during password change |
| **Password Complexity** | Uppercase + lowercase + number + special character |
| **Account Lockout / Throttling** | 5 failed attempts → 15-minute lock; second lockout → 24-hour lock |
| **No Clear-Text Password Storage** | Supabase Auth stores password hashes rather than plaintext passwords |
| **Random Salt** | Bcrypt generates a unique salt for stored password hashes |
| **Dictionary / Weak Password Protection** | Common and weak password patterns are rejected |
| **Server-Side Chat Ban Enforcement** | Row-locked, idempotent escalation in Postgres; clients cannot bypass |
| **Chat Message Encryption** | AES-256-GCM via `chat-gateway`; direct Firestore message creation blocked |
| **Admin Action Validation & Audit** | `userType` verified server-side; every unban logged in `chat_admin_audit` |
| **Appeal Resolution Restricted to Admins** | Firestore rules block client writes of `approved` / `rejected`; unban and appeal resolution are transactional |
| **Server-Side Credit Changes** | Balances change only via `admin-credits`: Firebase token verified, admin checked server-side, amounts and reasons validated, no negative balances |
| **Credit Audit Trail** | Every adjustment stored in `creditAdjustments` + `adminActivityLogs`; clients cannot write to either |
| **Idempotent Credit Operations** | `requestId` prevents double-applied adjustments and duplicate notifications |
| **Server-Side Push Notifications** | Pushes are sent only by `chat-gateway` after verifying the caller; the sender is never targeted; message text is never placed in a push |
| **Push De-duplication** | Unique event keys in `push_log` and OneSignal idempotency keys prevent duplicate pushes |
| **Cron Endpoint Protection** | `cron/tick` requires the `x-cron-secret` header; otherwise returns `401` |
| **Mutual-Approval Schedule Changes** | After acceptance, schedule, deadline and cancellation fields are writable only by the gateway; the `requests` subcollection is never client-writable |
| **No Secrets in the App** | OneSignal REST keys and the cron secret exist only in Supabase secrets |

### Account Lockout

```text
5 Failed Attempts → 15-Minute Lock → Repeated Lockout → 24-Hour Lock
```

### Weak Password Protection

Rejects patterns such as: `aaaaaa`, `abab`, `123123`, `qwerty`, `asdf`, `zxcv`, `P@ssw0rd`

---

# 🗂️ SQL Security Files

```text
sql/
├── login_lockout.sql
├── common_passwords.sql
├── password_reset_otps.sql
└── verification_queries.sql

supabase/migrations/
├── 001_chat_moderation.sql
├── 002_chat_bans.sql
└── 003_push_log.sql            (suggested name for the push_log script below)
```

| SQL File | Purpose |
| --------------------------- | ------------------------------------------ |
| `login_lockout.sql` | Account lockout and failed-login tracking |
| `common_passwords.sql` | Weak/dictionary password detection |
| `password_reset_otps.sql` | Password-reset OTP functionality |
| `verification_queries.sql` | Security verification queries |
| `001_chat_moderation.sql` | Chat warnings, events, review queue |
| `002_chat_bans.sql` | 3-stage ban escalation, ban history, admin unban & audit |
| `003_push_log.sql` | Push de-duplication table and daily clean-up job |

### `push_log` Script

Requires the `pg_cron` extension. The table has no policies, so only the service role can use it.

```sql
create table if not exists public.push_log (
  key text primary key,
  to_email text not null,
  type text not null,
  created_at timestamptz not null default now()
);
alter table public.push_log enable row level security;
create index if not exists push_log_created_idx on public.push_log (created_at);

select cron.schedule('push-log-cleanup', '17 3 * * *',
  $$ delete from public.push_log where created_at < now() - interval '30 days' $$);
```

---

# 🛡️ Security Best Practices

* Never expose private API keys.
* Do not commit service-account credentials.
* Configure proper Firebase Security Rules.
* Configure appropriate Supabase Row Level Security (RLS).
* Keep production secrets (including `CHAT_MASTER_KEY` and `CRON_SECRET`) outside the Git repository.
* Never place OneSignal REST/API keys inside the Android application.
* Do not paste secrets into chat messages, screenshots or SQL files that are committed. If a secret is exposed, generate a new value, update the Supabase secret, and re-run the scheduling SQL with the new value.
* Do not store passwords in plaintext.

---

# 🧰 Troubleshooting

| Problem | Cause / Fix |
|---|---|
| `Failed: timeout` on Add bonus / Deduct | Edge function hung. Use the REST-based `firestore.ts` (not `firebase-admin`); check **Edge Functions → admin-credits → Logs**. Check the user's balance before retrying — the request may have applied late |
| Deduct added credits / package edits failed | App/server field mismatch. App sends `targetUid` + `direction` and package `id`; the function accepts these |
| `Invalid JWT` / `401` from the function | Turn **Verify JWT OFF** (`--no-verify-jwt`); the function checks the Firebase token itself |
| `403 Admins only` | `users/{uid}.userType` must equal `"admin"` |
| Push not received | Logs show `onesignal push failed: 401/403` → wrong REST key or wrong secret name (`TRADE_NOTIFICATION_KEY`, `admin_payment`); no log lines → new gateway code not deployed or the message did not pass through the gateway; "no subscribed users" → the user must call `OneSignal.login(email)` and allow notifications (Android 13+ asks at first launch) |
| `notify failed` in gateway logs | Missing `push_log` table, missing `ONESIGNAL_APP_ID`, or a Firestore error. Check each in turn |
| Cron job returns `401` | The secret in the scheduling SQL differs from `CRON_SECRET`. Common causes: placeholder text left in the SQL, or `<` `>` characters kept around the value. Re-run the schedule SQL with the exact value (no angle brackets, single quotes kept) |
| Duplicate cron jobs | `cron.schedule` with the same name updates the job. If extra rows exist in `cron.job`, remove them with `select cron.unschedule(<jobid>);` |
| Cron shows `succeeded` but nothing is sent | `succeeded` only means the HTTP request was sent. Check the gateway logs for a `cron/tick` request with status `200`, and `net._http_response` for the status code |
| Gateway deploy fails with a TypeScript error | `queryTradesByStatus` missing from `firestore.ts` or not imported in `index.ts` |
| Two pushes for one chat message | An old app version still calls `send-chat-notification`. Delete that function after most users update |
| Two reminders for one session | WorkManager reminders and server reminders both active. Make `MeetingReminderScheduler.scheduleForTrade` return immediately |
| Notification appears while viewing the same chat | `ActiveChat.key` not set in `onStart()` or not matching the push `chat_key` |
| Cancel button stops working on an accepted trade | Expected after the new Firestore rules; use the cancel **request** flow (Android UI pending) |
| Unit test: `Unresolved reference 'editMessageForbidden'` | The function was removed when trade chat moved to the gateway. Delete the obsolete test |
| `google_auth` / Firestore `403` | Give the service account the **Cloud Datastore User** role and check `FIREBASE_SERVICE_ACCOUNT` / `FIREBASE_PROJECT_ID` |
| Admin adjustments count in purchase totals | Adjustments are stored in `demoTransactions` so the user sees them in history. Move them to the `transactions` collection if you want them excluded |
| Credit screen crashes after removing the dashboard credit card | Also remove `setupCreditSection()`, the `creditTxnHandle` field and its `remove()` call, or the code reads missing views |

---

# 🧪 Testing

The project includes Android testing configuration using JUnit, AndroidX JUnit, and Espresso, run through Android Studio's built-in unit and instrumentation testing tools. See **Test Recipe** under Chat Moderation for the ban-escalation walkthrough, **Test Checklist** under Admin Credit Management for the credit flows, and **Test Checklist** under Server-Side Push Notifications for the push flows.

### Trade Change Request Tests (run after deploying the gateway)

1. A creates a reschedule request; the original session is unchanged.
2. B accepts; the session moves and `chatClosingDeadline` changes.
3. B counters; the old request is `countered` and a new pending request exists for A.
4. A third user calling respond receives `403`; A accepting their own request receives `403`.
5. Accepting the same request twice returns `duplicate`.
6. A reschedule that overlaps another session returns `409 overlap`; one that conflicts with another trade returns `409 schedule-conflict`.
7. Cancelling one of three sessions keeps the trade active; cancelling all sessions keeps the trade active with the chat open.
8. A trade cancellation requires approval; rejecting keeps the trade active.
9. A direct client write to `finalizedSessions`, or to `status: cancelled` on an accepted trade, is denied.
10. A legacy single-session trade accepts a reschedule correctly.

**Test status:** not yet run end to end.

---

# 📂 Important Application Components

## Authentication

```text
AuthRepository.kt
Login.kt
Createaccount.kt
OtpActivity.kt
OtpVerificationActivity.kt
ForgotPasswordEmailActivity.kt
ResetPasswordActivity.kt
```

## Skills

```text
Skill.kt
AddSkillActivity.kt
ExploreActivity.kt
```

## Resources

```text
AddResourceActivity.kt
SelectResourceActivity.kt
LiveSessionInfo.kt
```

## Trades

```text
Trade.kt
TradeStatus.kt
TradeValidator.kt
TradeManager.kt
TradeChatManager.kt
TradeRequestActivity.kt
TradeDetailActivity.kt
TradeChatActivity.kt
MyTradesActivity.kt
ActiveTradesFragment.kt
CompletedTradesFragment.kt
```

## Reminders & Notifications

```text
MyApp.kt                      (OneSignal init, tap routing, foreground suppression)
ActiveChat.kt                 (chat currently on screen)
MeetingReminderScheduler.kt
MeetingReminderWorker.kt
```

## Chat & Moderation

```text
ChatActivity.kt
ChatListActivity.kt
NewChatActivity.kt
Chatmessage.kt
ChatCrypto.kt
ModerationClient.kt
ModerationMessages.kt
```

## Appeals

```text
UserAppealsActivity.kt
AdminAppealsActivity.kt
AdminAppealDetailActivity.kt
```

## Admin

```text
AdminDashboardActivity.kt
AdminBannedUsersActivity.kt
activity_admin_banned_users.xml
item_banned_user.xml
```

## Admin Credits

```text
AdminCreditsActivity.kt
AdminCreditApi.kt
CreditModels.kt
CreditPdfExporter.kt
activity_admin_credits.xml
item_admin_credit_transaction.xml
item_admin_credit_package.xml
```

## Videos & Playlists

```text
UploadVideoActivity.kt
VideoPlayerActivity.kt
PlaylistActivity.kt
PlaylistManager.kt
PlaylistVideoAdapter.kt
AddPlaylistVideoActivity.kt
Resizablevideoview.kt
```

## Feedback

```text
FeedbackModels.kt
FeedbackAdapter.kt
SubmitFeedbackActivit.kt
RateUsActivity.kt
```

## Utilities

```text
LocaleHelper.kt
BaseActivity.kt
SettingsActivity.kt
```

## Supabase

```text
SupabaseClient.kt
SupabaseImageUploader.kt
supabase/functions/chat-gateway/   (index.ts, auth.ts, crypto.ts, firestore.ts, moderation.ts, policy.ts)
supabase/functions/admin-credits/  (index.ts, auth.ts, firestore.ts, onesignal.ts)
```

### `chat-gateway` Routes

```text
POST /send  /key  /status  /appeal  /report  /resolve
POST /admin/list-banned  /admin/unban  /admin/appeals  /admin/appeal-detail  /admin/appeal-decide
POST /recovery/*  /appeal/mine
POST /trade-file/*  /trade-chat/*
POST /trade-request/create  /trade-request/respond  /trade-request/withdraw
POST /trade-event/notify
POST /cron/tick                (requires x-cron-secret header)
```

## SQL

```text
login_lockout.sql
common_passwords.sql
password_reset_otps.sql
verification_queries.sql
001_chat_moderation.sql
002_chat_bans.sql
003_push_log.sql
```

---

# 🗺️ Development Roadmap (Trade Lifecycle & Notifications)

| Item | Status |
|---|---|
| Backend chat expiry (Phase 1) | Written; testing pending |
| Secure uploads, private storage, file deletion, read-only mode (Phase 2) | Written; testing pending |
| Trade change requests: gateway routes and Firestore rules (Phase 3, Step A) | Written; testing pending |
| Trade change requests: Android UI and XML (Phase 3, Step B) | Not started |
| Reminders for every session, rescheduling-aware | Server cron written; WorkManager scheduler to be disabled |
| Server-side push notifications for chat, trade events, requests, files, reminders (Phase 5) | Implemented; two-device testing pending |
| Server-side accept, automatic completion, points transfer (Phase 4) | Not started |
| Active / Completed categorisation update (Phase 4) | Not started |
| End-to-end, security and regression tests (Phase 6) | Not started |

---

# 🔮 Future Improvements

## 🔴 High Priority

1. **Teaching Limit** – Limit each user to teaching a maximum of 10 other users simultaneously.

2. **Points Transaction History** – Maintain a complete log of point credits and deductions, including the reason and timestamp, so users can review how their points were earned or spent. *(Admin adjustments already appear as BONUS / DEDUCTION rows.)*

3. **Trade/Swap from Demo Video** – Add a **Trade/Swap** option directly to individual demo videos, allowing users to send a trade request along with their preferred schedule.

4. **Playlist Completion Reward** – After successfully completing **2 entire playlists**, award the user a **500-point reward/discount** that can be used for future learning or trade activities.

5. **Notifications** – Server-side pushes for trade requests, status changes, files, reminders and chat expiry are implemented (see **Server-Side Push Notifications**). Remaining: completion pushes for automatic trade completion (Phase 4), a tap in the in-app notification list that opens the related trade, and a back stack that returns to Home from a push.

6. **Tighten Firestore Rules** – `users` is currently readable by anyone (`allow read: if true`) and any signed-in user can raise another user's `credits`. Restrict reads and move peer credit transfers to a server function. Also restrict creation of `notifications` documents once all writers are server-side.

7. **Server-Side Trade Lifecycle** – Move trade accept, counter, cancel, completion and points transfer from the phone to the gateway.

8. **Trade Change Request Screens** – Build the session actions sheet, pending-requests card and request row layout in `TradeDetailActivity`.

## 🟡 Low Priority

1. **Playlist Purchase Time Limit** – After a defined period, prevent users from purchasing playlists that are no longer available for purchase.

2. **Playlist Sharing Across Platforms** – Allow users to share playlist links with others, with an option to make the shared playlist **public or private**.

3. **Low-Points Warning** – Notify users when their point balance is insufficient to access a playlist and provide suggestions for earning more points.

4. **Certificate System** – Provide users with a certificate after successfully completing a skill, course, or playlist.

5. **Appeal History** – Give users a read-only history of past appeals (status, decision note, timestamps) alongside the current open appeal.

6. **Credit Adjustment Separation** – Store admin adjustments outside `demoTransactions` so they don't count in purchase totals.

7. **Real Payment Gateway** – Replace the simulated checkout with Razorpay or similar.

8. **Readable Cancelled Trade Chat** – Keep the chat of a trade cancelled after acceptance readable (read-only).

---

# 📸 Screenshots

Add screenshots of the application inside the `screenshots/` directory.

Recommended screenshots: Login, Home, Explore Skills, Skill Details, Add Resource, Create Trade, My Trades (5 tabs), Trade Detail, Trade Chat, Chat, Chat Ban Dialog, Push Notification, Admin Banned Users, User Appeals, Admin Appeals, Admin Credit Management (User Credits tab), Profile, Videos, Settings, Language Selection, Dark Mode.

```markdown
## 📸 Screenshots

| Login | Home |
|---|---|
| ![Login](screenshots/login.png) | ![Home](screenshots/home.png) |

| Explore | Trade |
|---|---|
| ![Explore](screenshots/explore.png) | ![Trade](screenshots/trade.png) |

| Chat | Profile |
|---|---|
| ![Chat](screenshots/chat.png) | ![Profile](screenshots/profile.png) |

| Settings | Language Selection |
|---|---|
| ![Settings](screenshots/settings.png) | ![Language](screenshots/language.png) |

| Admin Dashboard | Admin Credits |
|---|---|
| ![Admin](screenshots/admin_dashboard.png) | ![Credits](screenshots/admin_credits.png) |
```

---

# 🌐 Repository

**GitHub Repository:** https://github.com/pandyaomsanjay/skill-swap

**Latest major commit (Sep 26, 2026 — Trade & Resource System):**
https://github.com/pandyaomsanjay/skill-swap/commit/0d611ae2a28c767f558c5a0f8fbcbbde5359967c

---

# 👨‍💻 Project

## Skill Swap

### Learn • Share • Exchange

Skill Swap is designed to make knowledge exchange easier by connecting people who want to **teach their skills with people who want to learn them**.

---

# 📄 License

No explicit open-source license is currently included in the repository. If this project is intended for public distribution or open-source use, add an appropriate `LICENSE` file.

---

# ⭐ Support

If you find **Skill Swap** useful or interesting, consider giving the repository a ⭐ on GitHub.

---

**Built with Kotlin, Firebase, Supabase & OneSignal.**
