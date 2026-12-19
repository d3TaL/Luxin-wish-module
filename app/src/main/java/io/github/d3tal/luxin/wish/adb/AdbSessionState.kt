package io.github.d3tal.luxin.wish.adb

import io.github.d3tal.luxin.wish.parser.ParsedWishUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class AdbEndpoint(
    val host: String,
    val port: Int
)

sealed interface AdbPhase {
    data object Idle : AdbPhase
    data object SearchingPairingService : AdbPhase
    data class PairingServiceFound(val endpoint: AdbEndpoint) : AdbPhase
    data class PairingInProgress(val endpoint: AdbEndpoint) : AdbPhase
    data object PairedSuccess : AdbPhase
    data class Connecting(val detail: String) : AdbPhase
    data object ScanningExistingLogs : AdbPhase
    data class WaitingForWishHistory(
        val endpoint: AdbEndpoint?,
        val candidateLines: Int,
        val startedAtMs: Long = System.currentTimeMillis()
    ) : AdbPhase
    data class Captured(
        val parsed: ParsedWishUrl,
        val capturedAtMs: Long,
        val fromExistingLog: Boolean
    ) : AdbPhase
    data class Error(
        val message: String,
        val requiresPairing: Boolean = false
    ) : AdbPhase
}

data class AdbSessionState(
    val isPaired: Boolean = false,
    val phase: AdbPhase = AdbPhase.Idle,
    val discoveredPairing: AdbEndpoint? = null,
    val discoveredConnect: AdbEndpoint? = null
) {
    val isBusy: Boolean
        get() = phase is AdbPhase.SearchingPairingService ||
            phase is AdbPhase.PairingServiceFound ||
            phase is AdbPhase.PairingInProgress ||
            phase is AdbPhase.Connecting ||
            phase is AdbPhase.ScanningExistingLogs ||
            phase is AdbPhase.WaitingForWishHistory
}

/**
 * Shared state holder between [AdbForegroundService] and the Compose UI.
 */
object AdbSessionRepository {
    private val _state = MutableStateFlow(AdbSessionState())
    val state: StateFlow<AdbSessionState> = _state.asStateFlow()

    fun update(transform: (AdbSessionState) -> AdbSessionState) {
        _state.update(transform)
    }

    fun setPhase(phase: AdbPhase) {
        _state.update { it.copy(phase = phase) }
    }

    fun setPaired(paired: Boolean) {
        _state.update { it.copy(isPaired = paired) }
    }

    fun clearResult() {
        _state.update {
            if (it.phase is AdbPhase.Captured || it.phase is AdbPhase.Error || it.phase is AdbPhase.PairedSuccess) {
                it.copy(phase = AdbPhase.Idle)
            } else {
                it
            }
        }
    }
}
