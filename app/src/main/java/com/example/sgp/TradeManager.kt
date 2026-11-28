package com.example.sgp

import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.util.UUID

/**
 * Single source of truth for trade mutations, availability checks, state
 * transitions, notifications, and meeting-reminder scheduling.
 *
 * Phase 3 additions:
 *   • Change requests (reschedule / session_cancel / trade_cancel / early_end)
 *     are created / responded to / withdrawn via the chat-gateway.
 *   • cancelTrade() on an accepted or schedule_finalized trade becomes a
 *     mutual-cancel request rather than an immediate write — see [CancelResult].
 *   • listenToTradeRequests() exposes the pending request list to the UI.
 *
 * All writes that must be atomic (accept / counter / points transfer) still
 * happen in a single Firestore transaction.
 */
object TradeManager {

    private const val TAG = "TradeManager"

    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }

    // ─────────────────────────────────────────────────────────────
    // CANCEL OUTCOME
    // ─────────────────────────────────────────────────────────────

    /** The trade either went straight to CANCELLED, or a mutual-cancel request is pending. */
    sealed class CancelResult {
        data object CancelledImmediately : CancelResult()
        data class RequestSent(val requestId: String) : CancelResult()
    }

    // ═════════════════════════════════════════════════════════════
    // CREATE
    // ═════════════════════════════════════════════════════════════

    suspend fun createTrade(trade: Trade): Result<String> = runCatching {
        require(trade.requesterId.isNotBlank()) { "Missing requester" }
        require(trade.receiverId.isNotBlank()) { "Missing receiver" }
        require(!trade.requesterId.equals(trade.receiverId, ignoreCase = true)) {
            "You cannot trade with your own resource"
        }
        require(trade.requestedResourceId.isNotBlank()) { "Missing requested resource" }

        val sessionsToSave = if (trade.sessions.isNotEmpty()) {
            trade.sessions.mapIndexed { idx, s ->
                val sid = if (s.id.isBlank()) "sess_${idx + 1}_${System.currentTimeMillis()}" else s.id
                s.copy(id = sid, status = TradeSessionStatus.PROPOSED.value)
            }
        } else if (trade.proposedSchedule > 0L) {
            listOf(
                TradeSession(
                    id = "sess_1_${System.currentTimeMillis()}",
                    startMillis = trade.proposedSchedule,
                    durationMinutes = 60,
                    endMillis = trade.proposedSchedule + 3600000L,
                    status = TradeSessionStatus.PROPOSED.value
                )
            )
        } else emptyList()

        TradeValidator.validateSessions(sessionsToSave)?.let { throw IllegalArgumentException(it) }

        for (sess in sessionsToSave) {
            require(isUserAvailable(trade.requesterId, sess.startMillis)) {
                "You already have another trade at that time (${sess.formattedTimeRange})"
            }
        }
        val firstSchedule = sessionsToSave.first().startMillis

        TradeValidator.validateExchangeMethod(trade)?.let { throw IllegalStateException(it) }

        if (trade.exchangeMethod == ExchangeMethod.POINTS.value && trade.offeredPoints > 0) {
            val requesterSnap = db.collection("users")
                .whereEqualTo("email", trade.requesterId)
                .limit(1)
                .get()
                .await()
            val credits = requesterSnap.documents.firstOrNull()
                ?.getLong("credits")?.toInt() ?: 0
            require(credits >= trade.offeredPoints) {
                "You don't have enough points for this offer (you have $credits)"
            }
        }

        val existing = db.collection("trades")
            .whereEqualTo("requesterId", trade.requesterId)
            .whereEqualTo("receiverId", trade.receiverId)
            .whereEqualTo("requestedResourceId", trade.requestedResourceId)
            .whereIn(
                "status",
                listOf(
                    TradeStatus.PENDING.value,
                    TradeStatus.COUNTER_PROPOSED.value,
                    TradeStatus.ACCEPTED.value,
                    TradeStatus.SCHEDULE_FINALIZED.value
                )
            )
            .limit(1)
            .get()
            .await()

        if (!existing.isEmpty) {
            throw IllegalStateException(
                "You already have an active trade request for this resource with this user"
            )
        }

        val docRef = db.collection("trades").document()
        val now = System.currentTimeMillis()

        val legacyOfferedText =
            if (trade.exchangeMethod == ExchangeMethod.POINTS.value)
                "${trade.offeredPoints} points"
            else trade.offeredResourceTitle

        val payload = trade.copy(
            id = docRef.id,
            status = TradeStatus.PENDING.value,
            createdAt = java.util.Date(now),
            updatedAt = java.util.Date(now),
            proposedSchedule = firstSchedule,
            sessions = sessionsToSave,
            requesterSkill = legacyOfferedText,
            receiverSkill = trade.requestedResourceTitle,
            skillOffered = legacyOfferedText,
            skillRequested = trade.requestedResourceTitle,
            timestamp = now,
            isActive = true
        )

        docRef.set(payload).await()

        pushTradeEvent(docRef.id, "created") // NEW

        sendTradeNotification(
            userId = trade.receiverId,
            title = "New Skill Trade Request",
            message = "${trade.requesterName.ifBlank { "Someone" }} wants to exchange resources with you.",
            type = "trade_request",
            tradeId = docRef.id
        )

        docRef.id
    }

    // ═════════════════════════════════════════════════════════════
    // ACCEPT
    // ═════════════════════════════════════════════════════════════

    suspend fun acceptTrade(tradeId: String, currentUserEmail: String): Result<Unit> = runCatching {
        val snap = db.collection("trades").document(tradeId).get().await()
        require(snap.exists()) { "Trade not found" }
        val preTrade = snap.toObject(Trade::class.java)
            ?: throw IllegalStateException("Invalid trade")
        val sessionsToFinalize = if (preTrade.counterSessions.isNotEmpty()) {
            preTrade.counterSessions.map { it.copy(status = TradeSessionStatus.CONFIRMED.value) }
        } else {
            preTrade.effectiveProposedSessions.map { it.copy(status = TradeSessionStatus.CONFIRMED.value) }
        }
        val schedule = sessionsToFinalize.firstOrNull()?.startMillis ?:
        if (preTrade.counterSchedule > 0L) preTrade.counterSchedule else preTrade.proposedSchedule

        require(schedule > System.currentTimeMillis()) { "Scheduled time has already passed" }

        for (sess in sessionsToFinalize) {
            require(isUserAvailable(preTrade.requesterId, sess.startMillis, excludeTradeId = tradeId)) {
                "The requester has a conflict at that time (${sess.formattedTimeRange})"
            }
            require(isUserAvailable(preTrade.receiverId, sess.startMillis, excludeTradeId = tradeId)) {
                "You already have a trade at that time (${sess.formattedTimeRange})"
            }
        }

        var requesterEmail = ""
        var receiverName = ""

        db.runTransaction { tx ->
            val ref = db.collection("trades").document(tradeId)
            val txSnap = tx.get(ref)
            require(txSnap.exists()) { "Trade not found" }

            val trade = txSnap.toObject(Trade::class.java)
                ?: throw IllegalStateException("Invalid trade")

            require(trade.receiverId.equals(currentUserEmail, ignoreCase = true)) {
                "Only the receiver can accept"
            }
            require(TradeStatus.isValidTransition(trade.statusEnum, TradeStatus.ACCEPTED)) {
                "Trade can no longer be accepted (status=${trade.status})"
            }

            requesterEmail = trade.requesterId
            receiverName = trade.receiverName

            val finalMethod = when {
                trade.isPointsExchange -> ExchangeMethod.POINTS.value
                else -> ExchangeMethod.MATERIAL.value
            }
            val finalPts = if (trade.isPointsExchange) trade.offeredPoints else 0

            val now = System.currentTimeMillis()
            val deadline = TradeChatManager.calculateChatClosingDeadline(
                trade.copy(
                    finalizedSchedule = schedule,
                    finalizedSessions = sessionsToFinalize,
                    status = TradeStatus.SCHEDULE_FINALIZED.value,
                    respondedAt = now
                )
            )
            tx.update(
                ref,
                mapOf(
                    "status" to TradeStatus.SCHEDULE_FINALIZED.value,
                    "finalizedSchedule" to schedule,
                    "finalizedSessions" to sessionsToFinalize,
                    "finalExchangeMethod" to finalMethod,
                    "finalPoints" to finalPts,
                    "respondedAt" to now,
                    "updatedAt" to Timestamp(now / 1000, 0),
                    "isActive" to true,
                    "chatClosingDeadline" to deadline
                )
            )
        }.await()

        initTradeChat(tradeId, requesterEmail, currentUserEmail)

        pushTradeEvent(tradeId, "accepted") // NEW

        sendTradeNotification(
            userId = requesterEmail,
            title = "Trade Accepted",
            message = "Your trade request has been accepted by ${receiverName.ifBlank { "your partner" }}.",
            type = "trade_accepted",
            tradeId = tradeId
        )
    }

    // ═════════════════════════════════════════════════════════════
    // COUNTER
    // ═════════════════════════════════════════════════════════════

    suspend fun counterTrade(
        tradeId: String,
        currentUserEmail: String,
        newSchedule: Long,
        counterExchangeMethod: String,
        counterPoints: Int = 0,
        counterRequestedResourceId: String = "",
        counterRequestedResourceType: String = "",
        counterRequestedResourceTitle: String = "",
        counterOfferedResourceId: String = "",
        counterOfferedResourceType: String = "",
        counterOfferedResourceTitle: String = "",
        counterSessions: List<TradeSession> = emptyList(),
        message: String = ""
    ): Result<Unit> = runCatching {
        TradeValidator.validateCounterOffer(
            counterExchangeMethod, counterPoints,
            counterRequestedResourceId, counterOfferedResourceId,
            counterSessions, newSchedule
        )?.let { throw IllegalArgumentException(it) }

        if (counterSessions.isNotEmpty()) {
            TradeValidator.validateCounterSessions(counterSessions)?.let { throw IllegalArgumentException(it) }
            for (sess in counterSessions) {
                require(isUserAvailable(currentUserEmail, sess.startMillis, excludeTradeId = tradeId)) {
                    "You already have a trade at that time (${sess.formattedTimeRange})"
                }
            }
        } else if (newSchedule > 0) {
            require(newSchedule > System.currentTimeMillis()) {
                "Counter schedule must be in the future"
            }
            require(isUserAvailable(currentUserEmail, newSchedule, excludeTradeId = tradeId)) {
                "You already have a trade at that time"
            }
        }

        var counterpartEmail = ""
        var senderName = ""

        db.runTransaction { tx ->
            val ref = db.collection("trades").document(tradeId)
            val snap = tx.get(ref)
            require(snap.exists()) { "Trade not found" }

            val trade = snap.toObject(Trade::class.java)
                ?: throw IllegalStateException("Invalid trade")

            val isReceiver = trade.receiverId.equals(currentUserEmail, ignoreCase = true)
            val isRequester = trade.requesterId.equals(currentUserEmail, ignoreCase = true)
            val canCounter = (trade.statusEnum == TradeStatus.PENDING && isReceiver) ||
                    (trade.statusEnum == TradeStatus.COUNTER_PROPOSED && isRequester)

            require(canCounter) {
                "You cannot counter this trade in its current state"
            }

            counterpartEmail = if (isReceiver) trade.requesterId else trade.receiverId
            senderName = if (isReceiver) trade.receiverName else trade.requesterName

            val now = System.currentTimeMillis()
            val updates = mutableMapOf<String, Any>(
                "status" to TradeStatus.COUNTER_PROPOSED.value,
                "respondedAt" to now,
                "updatedAt" to Timestamp(now / 1000, 0)
            )
            if (counterExchangeMethod.isNotBlank()) {
                updates["counterExchangeMethod"] = counterExchangeMethod
                if (counterExchangeMethod == ExchangeMethod.POINTS.value) {
                    updates["counterOfferedPoints"] = counterPoints
                } else {
                    updates["counterRequestedResourceId"] = counterRequestedResourceId
                    updates["counterRequestedResourceType"] = counterRequestedResourceType
                    updates["counterRequestedResourceTitle"] = counterRequestedResourceTitle
                    updates["counterOfferedResourceId"] = counterOfferedResourceId
                    updates["counterOfferedResourceType"] = counterOfferedResourceType
                    updates["counterOfferedResourceTitle"] = counterOfferedResourceTitle
                }
            }
            if (counterSessions.isNotEmpty()) {
                val markedSessions = counterSessions.mapIndexed { idx, s ->
                    val sid = if (s.id.isBlank()) "sess_c_${idx + 1}_$now" else s.id
                    s.copy(id = sid, status = TradeSessionStatus.COUNTERED.value)
                }
                updates["counterSessions"] = markedSessions
                updates["counterSchedule"] = markedSessions.first().startMillis
            } else if (newSchedule > 0) {
                updates["counterSchedule"] = newSchedule
            }
            if (message.isNotBlank()) updates["counterMessage"] = message

            tx.update(ref, updates)
        }.await()

        pushTradeEvent(tradeId, "counter") // NEW

        sendTradeNotification(
            userId = counterpartEmail,
            title = "Counter Offer Received",
            message = "${senderName.ifBlank { "Your partner" }} proposed a counter offer.",
            type = "trade_counter",
            tradeId = tradeId
        )
    }

    @Deprecated("Use counterTrade()")
    suspend fun counterSchedule(
        tradeId: String,
        newSchedule: Long,
        optionalMessage: String,
        currentUserEmail: String
    ): Result<Unit> = runCatching {
        val trade = db.collection("trades").document(tradeId).get().await()
            .toObject(Trade::class.java) ?: throw IllegalStateException("Trade not found")
        counterTrade(
            tradeId = tradeId,
            currentUserEmail = currentUserEmail,
            newSchedule = newSchedule,
            counterExchangeMethod = trade.exchangeMethod,
            counterPoints = trade.offeredPoints,
            counterRequestedResourceId = trade.requestedResourceId,
            counterRequestedResourceType = trade.requestedResourceType,
            counterRequestedResourceTitle = trade.requestedResourceTitle,
            counterOfferedResourceId = trade.offeredResourceId,
            counterOfferedResourceType = trade.offeredResourceType,
            counterOfferedResourceTitle = trade.offeredResourceTitle,
            message = optionalMessage
        )
    }

    // ═════════════════════════════════════════════════════════════
    // ACCEPT COUNTER
    // ═════════════════════════════════════════════════════════════

    suspend fun acceptCounterSchedule(
        tradeId: String,
        currentUserEmail: String
    ): Result<Unit> = runCatching {
        val snap = db.collection("trades").document(tradeId).get().await()
        require(snap.exists()) { "Trade not found" }
        val preTrade = snap.toObject(Trade::class.java)
            ?: throw IllegalStateException("Invalid trade")
        val sessionsToFinalize = if (preTrade.counterSessions.isNotEmpty()) {
            preTrade.counterSessions.map { it.copy(status = TradeSessionStatus.CONFIRMED.value) }
        } else {
            preTrade.effectiveCounterSessions.map { it.copy(status = TradeSessionStatus.CONFIRMED.value) }
        }
        val schedule = sessionsToFinalize.firstOrNull()?.startMillis ?:
        if (preTrade.counterSchedule > 0L) preTrade.counterSchedule else preTrade.proposedSchedule

        require(schedule > System.currentTimeMillis()) { "Counter time has already passed" }

        for (sess in sessionsToFinalize) {
            require(isUserAvailable(preTrade.requesterId, sess.startMillis, excludeTradeId = tradeId)) {
                "You have a conflict at that time (${sess.formattedTimeRange})"
            }
            require(isUserAvailable(preTrade.receiverId, sess.startMillis, excludeTradeId = tradeId)) {
                "The receiver has a conflict at that time (${sess.formattedTimeRange})"
            }
        }

        var receiverEmail = ""

        db.runTransaction { tx ->
            val ref = db.collection("trades").document(tradeId)
            val txSnap = tx.get(ref)
            require(txSnap.exists()) { "Trade not found" }

            val trade = txSnap.toObject(Trade::class.java)
                ?: throw IllegalStateException("Invalid trade")

            require(trade.requesterId.equals(currentUserEmail, ignoreCase = true)) {
                "Only the requester can accept the counter"
            }
            require(trade.statusEnum == TradeStatus.COUNTER_PROPOSED) {
                "No counter-schedule to accept"
            }

            receiverEmail = trade.receiverId

            val finalMethod = when {
                trade.counterExchangeMethod.isNotBlank() ->
                    if (trade.isCounterPoints) ExchangeMethod.POINTS.value else ExchangeMethod.MATERIAL.value
                trade.exchangeMethod.isNotBlank() -> trade.exchangeMethod
                else -> ExchangeMethod.MATERIAL.value
            }
            val finalPts = if (finalMethod == ExchangeMethod.POINTS.value) {
                if (trade.counterExchangeMethod.isNotBlank()) trade.counterOfferedPoints else trade.offeredPoints
            } else 0

            val now = System.currentTimeMillis()
            val deadline = TradeChatManager.calculateChatClosingDeadline(
                trade.copy(
                    finalizedSchedule = schedule,
                    finalizedSessions = sessionsToFinalize,
                    status = TradeStatus.SCHEDULE_FINALIZED.value,
                    respondedAt = now
                )
            )
            tx.update(
                ref,
                mapOf(
                    "status" to TradeStatus.SCHEDULE_FINALIZED.value,
                    "finalizedSchedule" to schedule,
                    "finalizedSessions" to sessionsToFinalize,
                    "finalExchangeMethod" to finalMethod,
                    "finalPoints" to finalPts,
                    "respondedAt" to now,
                    "updatedAt" to Timestamp(now / 1000, 0),
                    "isActive" to true,
                    "chatClosingDeadline" to deadline
                )
            )
        }.await()

        initTradeChat(tradeId, currentUserEmail, receiverEmail)

        pushTradeEvent(tradeId, "accepted") // NEW

        sendTradeNotification(
            userId = receiverEmail,
            title = "Trade Scheduled",
            message = "Your skill trade is confirmed. The counter-offer was accepted.",
            type = "trade_finalized",
            tradeId = tradeId
        )
    }

    // ═════════════════════════════════════════════════════════════
    // REJECT / CANCEL / COMPLETE
    // ═════════════════════════════════════════════════════════════

    suspend fun rejectTrade(
        tradeId: String,
        currentUserEmail: String,
        reason: String = ""
    ): Result<Unit> = updateStatus(
        tradeId = tradeId,
        currentUserEmail = currentUserEmail,
        newStatus = TradeStatus.REJECTED,
        reason = reason,
        allowFrom = listOf(TradeStatus.PENDING, TradeStatus.COUNTER_PROPOSED),
        notifyCounterpart = true
    )

    /**
     * Phase 3: cancellation flow depends on the trade's current status.
     *   • PENDING / COUNTER_PROPOSED → immediate (as before)
     *   • ACCEPTED / SCHEDULE_FINALIZED → mutual request via the gateway;
     *     returns [CancelResult.RequestSent].
     */
    suspend fun cancelTrade(
        tradeId: String,
        currentUserEmail: String,
        reason: String = ""
    ): Result<CancelResult> = runCatching {
        val snap = db.collection("trades").document(tradeId).get().await()
        require(snap.exists()) { "Trade not found" }
        val trade = snap.toObject(Trade::class.java)
            ?: throw IllegalStateException("Invalid trade")
        require(trade.hasParticipant(currentUserEmail)) { "Not your trade" }

        val status = trade.statusEnum
        when (status) {
            TradeStatus.ACCEPTED, TradeStatus.SCHEDULE_FINALIZED -> {
                val requestId = createTradeRequest(
                    tradeId = tradeId,
                    currentUserEmail = currentUserEmail,
                    type = "trade_cancel",
                    reason = reason
                ).getOrThrow()
                CancelResult.RequestSent(requestId)
            }
            TradeStatus.PENDING, TradeStatus.COUNTER_PROPOSED -> {
                updateStatus(
                    tradeId = tradeId,
                    currentUserEmail = currentUserEmail,
                    newStatus = TradeStatus.CANCELLED,
                    reason = reason,
                    allowFrom = listOf(TradeStatus.PENDING, TradeStatus.COUNTER_PROPOSED),
                    notifyCounterpart = true
                ).getOrThrow()
                CancelResult.CancelledImmediately
            }
            else -> throw IllegalStateException("This trade can no longer be cancelled (status=${trade.status})")
        }
    }

    suspend fun completeTrade(
        tradeId: String,
        currentUserEmail: String
    ): Result<Unit> = runCatching {
        val pre = db.collection("trades").document(tradeId).get().await()
            .toObject(Trade::class.java)
            ?: throw IllegalStateException("Trade not found")
        if (pre.agreedPoints > 0 &&
            !pre.requesterId.equals(currentUserEmail, ignoreCase = true)
        ) {
            throw IllegalStateException(
                "Only the requester can complete a points trade"
            )
        }
        updateStatus(
            tradeId = tradeId,
            currentUserEmail = currentUserEmail,
            newStatus = TradeStatus.COMPLETED,
            reason = "",
            allowFrom = listOf(TradeStatus.SCHEDULE_FINALIZED, TradeStatus.ACCEPTED),
            notifyCounterpart = true,
            isCompletion = true
        ).getOrThrow()
    }

    private suspend fun updateStatus(
        tradeId: String,
        currentUserEmail: String,
        newStatus: TradeStatus,
        reason: String,
        allowFrom: List<TradeStatus>,
        notifyCounterpart: Boolean,
        isCompletion: Boolean = false
    ): Result<Unit> = runCatching {

        var requesterRef: DocumentReference? = null
        var receiverRef: DocumentReference? = null
        if (isCompletion) {
            val pre = db.collection("trades").document(tradeId).get().await()
                .toObject(Trade::class.java)
            if (pre != null && pre.agreedPoints > 0) {
                requesterRef = db.collection("users")
                    .whereEqualTo("email", pre.requesterId).limit(1).get().await()
                    .documents.firstOrNull()?.reference
                receiverRef = db.collection("users")
                    .whereEqualTo("email", pre.receiverId).limit(1).get().await()
                    .documents.firstOrNull()?.reference
                if (requesterRef == null || receiverRef == null) {
                    throw IllegalStateException(
                        "Unable to resolve user references for point transfer"
                    )
                }
            }
        }

        var counterpartEmail = ""
        var actorName = ""
        var transferApplied = false
        var transferPoints = 0

        db.runTransaction { tx ->
            val ref = db.collection("trades").document(tradeId)
            val snap = tx.get(ref)
            require(snap.exists()) { "Trade not found" }

            val trade = snap.toObject(Trade::class.java)
                ?: throw IllegalStateException("Invalid trade")

            require(trade.hasParticipant(currentUserEmail)) {
                "You are not part of this trade"
            }
            require(trade.statusEnum in allowFrom) {
                "Trade can no longer be ${newStatus.value}"
            }

            val isRequester = trade.requesterId.equals(currentUserEmail, ignoreCase = true)
            counterpartEmail = if (isRequester) trade.receiverId else trade.requesterId
            actorName = if (isRequester) trade.requesterName else trade.receiverName

            val now = System.currentTimeMillis()
            val update = hashMapOf<String, Any>(
                "status" to newStatus.value,
                "updatedAt" to Timestamp(now / 1000, 0)
            )

            if (newStatus == TradeStatus.COMPLETED && trade.agreedPoints > 0) {
                val rr = requesterRef ?: throw IllegalStateException("Requester ref missing")
                val rc = receiverRef ?: throw IllegalStateException("Receiver ref missing")

                val requesterCredits = tx.get(rr).getLong("credits")?.toInt() ?: 0
                if (requesterCredits < trade.agreedPoints) {
                    throw IllegalStateException(
                        "Requester has insufficient credits for this trade"
                    )
                }
                val receiverCredits = tx.get(rc).getLong("credits")?.toInt() ?: 0

                tx.update(rr, "credits", requesterCredits - trade.agreedPoints)
                tx.update(rc, "credits", receiverCredits + trade.agreedPoints)

                transferApplied = true
                transferPoints = trade.agreedPoints
            }

            when (newStatus) {
                TradeStatus.COMPLETED -> {
                    update["completedAt"] = now
                    update["completionTimestamp"] = now
                    update["isActive"] = false
                }
                TradeStatus.CANCELLED -> {
                    update["cancelledAt"] = now
                    update["cancellationReason"] = reason
                    update["isActive"] = false
                }
                TradeStatus.REJECTED -> {
                    update["respondedAt"] = now
                    update["cancellationReason"] = reason
                    update["isActive"] = false
                }
                else -> { /* no extra fields */ }
            }

            tx.update(ref, update)
        }.await()

        if (transferApplied) {
            try {
                val trade = db.collection("trades").document(tradeId).get().await()
                    .toObject(Trade::class.java)
                if (trade != null) {
                    PointsLedger.recordSpent(
                        userId = trade.requesterId,
                        points = transferPoints,
                        title = "Paid ${transferPoints} pts for: ${trade.requestedResourceTitle}",
                        refId = tradeId
                    )
                    PointsLedger.recordEarned(
                        userId = trade.receiverId,
                        points = transferPoints,
                        title = "Received ${transferPoints} pts for: ${trade.requestedResourceTitle}",
                        refId = tradeId
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Ledger write failed for trade $tradeId", e)
            }
        }

        if (isCompletion) {
            try {
                val trade = db.collection("trades").document(tradeId).get().await()
                    .toObject(Trade::class.java)
                if (trade != null) {
                    listOf(trade.requesterId, trade.receiverId).forEach { email ->
                        db.collection("users")
                            .whereEqualTo("email", email).limit(1).get().await()
                            .documents.firstOrNull()?.reference
                            ?.update("completedTrades", FieldValue.increment(1))
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to bump completedTrades for $tradeId", e)
            }
            cancelRemindersForTrade(tradeId)
        }

        if (notifyCounterpart) {
            // NEW: server push for the status change
            val ev = when (newStatus) {
                TradeStatus.REJECTED -> "rejected"
                TradeStatus.CANCELLED -> "cancelled"
                TradeStatus.COMPLETED -> "completed"
                else -> null
            }
            if (ev != null) pushTradeEvent(tradeId, ev)

            val title = when (newStatus) {
                TradeStatus.REJECTED -> "Trade Cancelled"
                TradeStatus.CANCELLED -> "Trade Cancelled"
                TradeStatus.COMPLETED -> "Trade Completed"
                else -> "Trade Updated"
            }
            val body = when (newStatus) {
                TradeStatus.COMPLETED ->
                    "Your skill exchange with ${actorName.ifBlank { "your partner" }} has been successfully completed."
                TradeStatus.CANCELLED ->
                    "The skill trade has been cancelled." +
                            if (reason.isNotBlank()) " Reason: $reason" else ""
                TradeStatus.REJECTED ->
                    "The skill trade has been cancelled."
                else -> "Trade status updated."
            }
            sendTradeNotification(
                userId = counterpartEmail,
                title = title,
                message = body,
                type = "trade_${newStatus.value}",
                tradeId = tradeId
            )
        }
    }

    // ═════════════════════════════════════════════════════════════
    // TRADE CHANGE REQUESTS (Phase 3)
    // ═════════════════════════════════════════════════════════════

    suspend fun createTradeRequest(
        tradeId: String,
        currentUserEmail: String,
        type: String,
        sessionId: String = "",
        newStart: Long = 0L,
        newDuration: Int = 0,
        reason: String = ""
    ): Result<String> = runCatching {
        val requestId = "req_" + UUID.randomUUID().toString().replace("-", "").take(20)
        val payload = JSONObject()
            .put("tradeId", tradeId)
            .put("requestId", requestId)
            .put("type", type)
            .put("reason", reason)
        if (sessionId.isNotBlank()) payload.put("sessionId", sessionId)
        if (type == "reschedule") {
            payload.put("newStart", newStart)
            payload.put("newDuration", newDuration)
        }

        val r = ChatGateway.call("trade-request/create", payload)
        if (!r.ok) throw IllegalStateException(r.errorText())
        requestId
    }

    suspend fun respondTradeRequest(
        tradeId: String,
        requestId: String,
        action: String, // "accept" | "reject" | "counter"
        counterRequestId: String = "",
        newStart: Long = 0L,
        newDuration: Int = 0
    ): Result<Unit> = runCatching {
        val payload = JSONObject()
            .put("tradeId", tradeId)
            .put("requestId", requestId)
            .put("action", action)
        if (action == "counter") {
            payload.put("counterRequestId", counterRequestId)
            payload.put("newStart", newStart)
            payload.put("newDuration", newDuration)
        }
        val r = ChatGateway.call("trade-request/respond", payload)
        if (!r.ok) throw IllegalStateException(r.errorText())
    }

    suspend fun withdrawTradeRequest(
        tradeId: String,
        requestId: String
    ): Result<Unit> = runCatching {
        val r = ChatGateway.call(
            "trade-request/withdraw",
            JSONObject().put("tradeId", tradeId).put("requestId", requestId)
        )
        if (!r.ok) throw IllegalStateException(r.errorText())
    }

    fun listenToTradeRequests(
        tradeId: String,
        onUpdate: (List<PendingRequest>) -> Unit,
        onError: (Exception) -> Unit
    ): ListenerRegistration =
        db.collection("trades").document(tradeId).collection("requests")
            .whereEqualTo("status", "pending")
            .addSnapshotListener { snap, err ->
                if (err != null) { onError(err); return@addSnapshotListener }
                val list = snap?.documents?.mapNotNull { d ->
                    d.toObject(PendingRequest::class.java)?.copy(id = d.id)
                } ?: emptyList()
                onUpdate(list)
            }

    // ═════════════════════════════════════════════════════════════
    // AVAILABILITY
    // ═════════════════════════════════════════════════════════════

    suspend fun isUserAvailable(
        userId: String,
        timestamp: Long,
        excludeTradeId: String? = null
    ): Boolean {
        if (userId.isBlank() || timestamp <= 0L) return true
        val window = 30L * 60 * 1000

        val activeStatuses = listOf(
            TradeStatus.PENDING.value,
            TradeStatus.COUNTER_PROPOSED.value,
            TradeStatus.ACCEPTED.value,
            TradeStatus.SCHEDULE_FINALIZED.value
        )

        return try {
            val asRequester = db.collection("trades")
                .whereEqualTo("requesterId", userId)
                .whereIn("status", activeStatuses)
                .get().await()
            val asReceiver = db.collection("trades")
                .whereEqualTo("receiverId", userId)
                .whereIn("status", activeStatuses)
                .get().await()

            val allDocs = asRequester.documents + asReceiver.documents
            val all = allDocs
                .filter { doc -> excludeTradeId == null || doc.id != excludeTradeId }
                .mapNotNull { doc -> doc.toObject(Trade::class.java)?.copy(id = doc.id) }

            all.none { t ->
                val sessionsToCheck = t.effectiveSessions
                if (sessionsToCheck.isNotEmpty()) {
                    sessionsToCheck.any { sess ->
                        sess.startMillis > 0L && kotlin.math.abs(sess.startMillis - timestamp) < window
                    }
                } else {
                    val s = t.effectiveSchedule
                    s > 0L && kotlin.math.abs(s - timestamp) < window
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "isUserAvailable failed — defaulting to available", e)
            true
        }
    }

    // ═════════════════════════════════════════════════════════════
    // LIVE LISTENERS
    // ═════════════════════════════════════════════════════════════

    fun listenToTrade(
        tradeId: String,
        onUpdate: (Trade?) -> Unit,
        onError: (Exception) -> Unit
    ): ListenerRegistration =
        db.collection("trades").document(tradeId)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    onError(err)
                    return@addSnapshotListener
                }
                onUpdate(snap?.toObject(Trade::class.java)?.copy(id = tradeId))
            }

    // ═════════════════════════════════════════════════════════════
    // REMINDERS
    // ═════════════════════════════════════════════════════════════

    suspend fun scheduleRemindersAfterFinalize(context: android.content.Context, tradeId: String) {
        try {
            val doc = db.collection("trades").document(tradeId).get().await()
            val trade = doc.toObject(Trade::class.java)?.copy(id = tradeId)
            if (trade == null) {
                Log.w(TAG, "Cannot schedule reminders — trade not found: $tradeId")
                return
            }
            MeetingReminderScheduler.scheduleForTrade(context.applicationContext, trade)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to schedule reminders for $tradeId", e)
        }
    }

    fun cancelReminders(context: android.content.Context, tradeId: String) {
        try {
            MeetingReminderScheduler.cancelForTrade(context.applicationContext, tradeId)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to cancel reminders for $tradeId", e)
        }
    }

    private fun cancelRemindersForTrade(tradeId: String) {
        try {
            val ctx = AppContext.get()
            if (ctx != null) {
                MeetingReminderScheduler.cancelForTrade(ctx.applicationContext, tradeId)
            }
        } catch (e: Exception) {
            Log.e(TAG, "cancelRemindersForTrade failed for $tradeId", e)
        }
    }

    // ═════════════════════════════════════════════════════════════
    // NOTIFICATIONS
    // ═════════════════════════════════════════════════════════════

    // NEW: asks the server to send the push for a trade event
    private suspend fun pushTradeEvent(tradeId: String, event: String) {
        runCatching {
            ChatGateway.call("trade-event/notify", JSONObject().put("tradeId", tradeId).put("event", event))
        }
    }

    private fun sendTradeNotification(
        userId: String,
        title: String,
        message: String,
        type: String,
        tradeId: String
    ) {
        if (userId.isBlank()) return
        val payload = hashMapOf<String, Any>(
            "userId" to userId,
            "title" to title,
            "message" to message,
            "type" to type,
            "tradeId" to tradeId,
            "timestamp" to System.currentTimeMillis(),
            "read" to false
        )
        db.collection("notifications").add(payload)
            .addOnFailureListener { e -> Log.e(TAG, "Notification write failed", e) }
    }

    private suspend fun initTradeChat(tradeId: String, userA: String, userB: String) {
        try {
            val messagesRef = db.collection("trades").document(tradeId).collection("messages")
            val existing = messagesRef.limit(1).get().await()
            if (existing.isEmpty) {
                val sysMsg = TradeChatMessage(
                    id = messagesRef.document().id,
                    tradeId = tradeId,
                    senderId = "system",
                    senderName = "SkillSwap",
                    text = "Trade accepted! This is your dedicated space to discuss sessions and share learning materials or meeting links.",
                    timestamp = System.currentTimeMillis(),
                    messageType = TradeChatMessage.TYPE_SYSTEM
                )
                messagesRef.document(sysMsg.id).set(sysMsg).await()
                Log.d(TAG, "initTradeChat initialized $tradeId")
            }
        } catch (e: Exception) {
            Log.e(TAG, "initTradeChat failed for $tradeId", e)
        }
    }
}

/** Friendly message from a gateway error response. File-private. */
private fun GatewayResponse.errorText(): String =
    json?.optString("message")?.takeIf { it.isNotBlank() } ?: when (httpStatus) {
        401 -> "Please sign in again."
        403 -> "You don't have access to this trade."
        409 -> "This trade changed. Please refresh and try again."
        412 -> "This trade is not in a valid state for that action."
        else -> "Something went wrong. Please try again."
    }