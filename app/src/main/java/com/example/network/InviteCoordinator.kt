package com.example.network

import com.example.model.AuthorizedSession
import com.example.model.ConnectionInvite
import com.example.model.InviteStatus
import com.example.model.TransportProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates real-time Accept/Decline connection invitations and issued session tokens
 * across both Wi-Fi LAN HTTP and Bluetooth RFCOMM servers.
 */
class InviteCoordinator(
    private val inviteTimeoutMs: Long = 60_000L,
    private val onInviteChanged: () -> Unit = {}
) {
    private val invites = ConcurrentHashMap<String, ConnectionInvite>()
    private val waiters = ConcurrentHashMap<String, CompletableDeferred<ConnectionInvite>>()
    private val sessions = ConcurrentHashMap<String, AuthorizedSession>()

    @Volatile
    var requirePinAfterAccept: Boolean = true

    private val _pendingInvites = MutableStateFlow<List<ConnectionInvite>>(emptyList())
    val pendingInvites: StateFlow<List<ConnectionInvite>> = _pendingInvites.asStateFlow()

    private val _authorizedSessions = MutableStateFlow<List<AuthorizedSession>>(emptyList())
    val authorizedSessions: StateFlow<List<AuthorizedSession>> = _authorizedSessions.asStateFlow()

    fun createOrGetInvite(
        requestId: String,
        requesterName: String,
        requesterAddress: String,
        protocol: TransportProtocol
    ): ConnectionInvite {
        expireOldInvites()
        val existing = invites[requestId]
        if (existing != null) return existing

        val invite = ConnectionInvite(
            requestId = requestId,
            requesterName = requesterName.ifBlank { "Dispositivo Android" }.take(64),
            requesterAddress = requesterAddress,
            protocol = protocol,
            status = InviteStatus.PENDING,
            createdAt = System.currentTimeMillis()
        )
        invites[requestId] = invite
        waiters[requestId] = CompletableDeferred()
        publishState()
        return invite
    }

    fun getInvite(requestId: String): ConnectionInvite? {
        expireOldInvites()
        return invites[requestId]
    }

    fun respondToInvite(requestId: String, accept: Boolean): ConnectionInvite? {
        val current = invites[requestId] ?: return null
        if (current.status != InviteStatus.PENDING) return current

        val updated = if (accept) {
            if (requirePinAfterAccept) {
                current.copy(status = InviteStatus.ACCEPTED, sessionToken = null, pinRequired = true)
            } else {
                val token = UUID.randomUUID().toString().replace("-", "")
                sessions[token] = AuthorizedSession(
                    token = token,
                    deviceName = current.requesterName,
                    address = current.requesterAddress,
                    protocol = current.protocol
                )
                current.copy(status = InviteStatus.ACCEPTED, sessionToken = token, pinRequired = false)
            }
        } else {
            current.copy(status = InviteStatus.DECLINED, sessionToken = null, pinRequired = false)
        }
        invites[requestId] = updated
        waiters.remove(requestId)?.complete(updated)
        publishState()
        return updated
    }

    fun cancelInvite(requestId: String) {
        val current = invites[requestId] ?: return
        if (current.status != InviteStatus.PENDING) return
        val updated = current.copy(status = InviteStatus.CANCELLED)
        invites[requestId] = updated
        waiters.remove(requestId)?.complete(updated)
        publishState()
    }

    suspend fun awaitDecision(requestId: String): ConnectionInvite {
        val existing = invites[requestId]
        if (existing != null && existing.status != InviteStatus.PENDING) return existing
        val deferred = waiters[requestId] ?: return (existing ?: ConnectionInvite(
            requestId = requestId,
            requesterName = "",
            requesterAddress = "",
            protocol = TransportProtocol.BLUETOOTH,
            status = InviteStatus.EXPIRED
        ))
        val decided = withTimeoutOrNull(inviteTimeoutMs) { deferred.await() }
        if (decided != null) return decided

        val current = invites[requestId]
        val expired = (current ?: ConnectionInvite(
            requestId = requestId,
            requesterName = "",
            requesterAddress = "",
            protocol = TransportProtocol.BLUETOOTH
        )).copy(status = InviteStatus.EXPIRED)
        invites[requestId] = expired
        waiters.remove(requestId)
        publishState()
        return expired
    }

    fun isTokenValid(token: String): Boolean = token.isNotBlank() && sessions.containsKey(token)

    fun revokeSession(token: String) {
        sessions.remove(token)
        publishState()
    }

    fun clearAll() {
        waiters.values.forEach { it.cancel() }
        waiters.clear()
        invites.clear()
        sessions.clear()
        publishState()
    }

    private fun expireOldInvites() {
        val now = System.currentTimeMillis()
        var changed = false
        invites.forEach { (id, inv) ->
            if (inv.status == InviteStatus.PENDING && now - inv.createdAt >= inviteTimeoutMs) {
                val expired = inv.copy(status = InviteStatus.EXPIRED)
                invites[id] = expired
                waiters.remove(id)?.complete(expired)
                changed = true
            }
        }
        if (changed) publishState()
    }

    private fun publishState() {
        _pendingInvites.value = invites.values
            .filter { it.status == InviteStatus.PENDING }
            .sortedByDescending { it.createdAt }
        _authorizedSessions.value = sessions.values
            .sortedByDescending { it.authorizedAt }
        onInviteChanged()
    }
}
