package online.codyuhi.copypastetool.data.model

import kotlinx.serialization.Serializable

/** How often a snippet was copied, and when last (Unix milliseconds). */
@Serializable
data class Usage(val count: Long, val last: Long)

@Serializable
data class UsageItem(val snippetId: String, val count: Long, val lastCopiedAt: Long)

@Serializable
data class UsageUpload(val deviceId: String, val epoch: Long?, val items: List<UsageItem>)

@Serializable
data class UsageTotals(val epoch: Long, val items: List<UsageItem>)

/**
 * Copies per snippet ID. [own] holds this phone's running totals, which are sent as
 * they are: repeating an upload changes nothing. [others] holds what the other devices
 * add to them. [epoch] changes when the user clears their usage on any device.
 */
@Serializable
data class UsageState(
    val deviceId: String,
    val userId: String = "",
    val epoch: Long? = null,
    val own: Map<String, Usage> = emptyMap(),
    val others: Map<String, Usage> = emptyMap(),
) {
    val totals: Map<String, Usage>
        get() = (own.keys + others.keys).associateWith { id ->
            val parts = listOfNotNull(own[id], others[id])
            Usage(parts.sumOf { it.count }, parts.maxOf { it.last })
        }

    fun recorded(snippetId: String, now: Long): UsageState {
        val previous = own[snippetId] ?: Usage(0, 0)
        return copy(own = own + (snippetId to Usage(previous.count + 1, maxOf(previous.last, now))))
    }

    /** Copies made before signing in go to the first account; another account starts empty. */
    fun forUser(userId: String, newDeviceId: () -> String): UsageState = when (this.userId) {
        userId -> this
        "" -> copy(userId = userId)
        else -> UsageState(deviceId = newDeviceId(), userId = userId)
    }

    fun toUpload() = UsageUpload(deviceId, epoch, own.map { (id, usage) -> UsageItem(id, usage.count, usage.last) })

    /** Takes over the server's [answer] to [sent]. Copies counted in the meantime are kept. */
    fun synced(sent: UsageState, answer: UsageTotals): UsageState {
        if (deviceId != sent.deviceId || epoch != sent.epoch) return this
        val accepted = sent.epoch == null || sent.epoch == answer.epoch
        fun sentCount(id: String) = sent.own[id]?.count ?: 0
        return copy(
            epoch = answer.epoch,
            // Cleared on another device: keep only what was copied since the upload.
            own = if (accepted) own else own.mapValues { (id, usage) -> usage.copy(count = usage.count - sentCount(id)) }.filterValues { it.count > 0 },
            others = answer.items.associate {
                it.snippetId to Usage((it.count - if (accepted) sentCount(it.snippetId) else 0).coerceAtLeast(0), it.lastCopiedAt)
            }
        )
    }
}
