package com.relgraph.app.domain.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class PinHashResult(
    val hashBase64: String,
    val saltBase64: String
)

data class PinLockoutSnapshot(
    val failedAttempts: Int = 0,
    val lockoutUntilMs: Long = 0L
) {
    fun isLockedOut(nowMs: Long): Boolean = nowMs < lockoutUntilMs

    fun remainingLockoutSeconds(nowMs: Long): Int {
        val remainingMs = lockoutUntilMs - nowMs
        if (remainingMs <= 0L) return 0
        return ((remainingMs + 999L) / 1000L).toInt()
    }
}

object PinSecurity {
    const val SALT_BYTES = 16
    const val MAX_FAILED_ATTEMPTS = 5
    const val LOCKOUT_DURATION_MS = 30_000L
    const val MIN_PIN_LENGTH = 4
    const val MAX_PIN_LENGTH = 12

    private val secureRandom = SecureRandom()

    fun generateSalt(): ByteArray {
        val salt = ByteArray(SALT_BYTES)
        secureRandom.nextBytes(salt)
        return salt
    }

    fun isValidPinFormat(pin: String): Boolean {
        return pin.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && pin.all { it.isDigit() }
    }

    fun hashPin(pin: String, salt: ByteArray = generateSalt()): PinHashResult {
        require(pin.isNotEmpty()) { "PIN must not be empty." }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        val hashed = digest.digest(pin.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return PinHashResult(
            hashBase64 = encoder.encodeToString(hashed),
            saltBase64 = encoder.encodeToString(salt)
        )
    }

    fun verifyPin(pin: String, storedHashBase64: String?, storedSaltBase64: String?): Boolean {
        if (pin.isEmpty() || storedHashBase64.isNullOrBlank() || storedSaltBase64.isNullOrBlank()) {
            return false
        }
        return try {
            val decoder = Base64.getDecoder()
            val salt = decoder.decode(storedSaltBase64)
            val expectedHash = decoder.decode(storedHashBase64)
            val candidate = MessageDigest.getInstance("SHA-256").run {
                update(salt)
                digest(pin.toByteArray(Charsets.UTF_8))
            }
            MessageDigest.isEqual(candidate, expectedHash)
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}

/**
 * Tracks failed PIN attempts and enforces a 30-second cooldown after 5 consecutive failures.
 * Pure Kotlin with injectable clock for deterministic unit testing.
 */
class PinLockoutTracker(
    private val maxAttempts: Int = PinSecurity.MAX_FAILED_ATTEMPTS,
    private val lockoutDurationMs: Long = PinSecurity.LOCKOUT_DURATION_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val states = mutableMapOf<String, PinLockoutSnapshot>()

    fun getSnapshot(profileId: String): PinLockoutSnapshot {
        val current = states[profileId] ?: PinLockoutSnapshot()
        val now = clockMs()
        return if (current.lockoutUntilMs > 0L && now >= current.lockoutUntilMs) {
            val reset = PinLockoutSnapshot(failedAttempts = 0, lockoutUntilMs = 0L)
            states[profileId] = reset
            reset
        } else {
            current
        }
    }

    fun restore(profileId: String, snapshot: PinLockoutSnapshot) {
        states[profileId] = snapshot
    }

    fun isLockedOut(profileId: String): Boolean = getSnapshot(profileId).isLockedOut(clockMs())

    fun remainingLockoutSeconds(profileId: String): Int =
        getSnapshot(profileId).remainingLockoutSeconds(clockMs())

    fun recordFailure(profileId: String): PinLockoutSnapshot {
        val now = clockMs()
        val current = getSnapshot(profileId)
        if (current.isLockedOut(now)) {
            return current
        }
        val nextFailures = current.failedAttempts + 1
        val next = if (nextFailures >= maxAttempts) {
            PinLockoutSnapshot(
                failedAttempts = nextFailures,
                lockoutUntilMs = now + lockoutDurationMs
            )
        } else {
            PinLockoutSnapshot(
                failedAttempts = nextFailures,
                lockoutUntilMs = 0L
            )
        }
        states[profileId] = next
        return next
    }

    fun recordSuccess(profileId: String) {
        states.remove(profileId)
    }

    fun clear(profileId: String) {
        states.remove(profileId)
    }
}
