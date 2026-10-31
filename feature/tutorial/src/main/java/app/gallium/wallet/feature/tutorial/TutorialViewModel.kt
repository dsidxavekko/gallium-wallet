package app.gallium.wallet.feature.tutorial

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.SeedVault
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigInteger
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface TutorialStep {
    /** What's about to happen, and that test dollars are free and worth nothing. */
    data object Intro : TutorialStep

    /**
     * Get test dollars from the faucet. The balance is watched while the screen is open; any increase moves on.
     * [balance] is null until first read; [offline] means the last check didn't reach the network.
     */
    data class Receive(val address: EvmAddress, val balance: TokenAmount? = null, val offline: Boolean = false) : TutorialStep {
        /** Already enough to send $1: the faucet step can be skipped. */
        val canSkip: Boolean get() = balance != null && balance >= TutorialViewModel.NEEDED
    }

    /** Money came in: [arrived] of it, [balance] in total. */
    data class Received(val arrived: TokenAmount, val balance: TokenAmount) : TutorialStep

    /**
     * Send $1 to yourself through the real Send screen. [ready] once the wallet's transaction count is known
     * (that is how the tutorial notices the transfer went out).
     */
    data class Send(val address: EvmAddress, val balance: TokenAmount, val ready: Boolean = false, val offline: Boolean = false) : TutorialStep {
        val enough: Boolean get() = balance >= TutorialViewModel.NEEDED
    }

    data object Finished : TutorialStep
}

/**
 * The first transfer on testnet: get free test dollars from Circle's faucet, then send $1 (to yourself, so it
 * comes straight back) with tips on every Send step. Nothing here signs anything: sending goes through Send.
 */
@HiltViewModel
class TutorialViewModel internal constructor(
    private val seedVault: SeedVault,
    private val rpc: ChainRpc,
    private val settings: AppSettings?,
    private val io: CoroutineDispatcher,
) : ViewModel() {

    @Inject constructor(seedVault: SeedVault, rpc: ChainRpc, settings: AppSettings) : this(seedVault, rpc, settings, Dispatchers.IO)

    /** Circle's faucet; the tutorial is only offered on networks that have one. */
    val faucetUrl: String? = rpc.network.faucetUrl

    private val _step = MutableStateFlow<TutorialStep>(TutorialStep.Intro)
    val step: StateFlow<TutorialStep> = _step.asStateFlow()

    private var owner: EvmAddress? = null

    /** The balance when watching started: money "arrived" once it goes above this. */
    private var baseline: TokenAmount? = null

    /** The wallet's transaction count before sending; one more means the tutorial transfer went out. */
    private var nonceBefore: BigInteger? = null

    private var resumed = false
    private var watching: Job? = null

    fun onStart() {
        if (_step.value != TutorialStep.Intro) return
        viewModelScope.launch {
            val address = owner() ?: return@launch
            toReceive(address)
        }
    }

    /** The screen is visible again (also after coming back from the browser or from Send). */
    fun onResume() {
        resumed = true
        watch()
    }

    fun onPause() {
        resumed = false
        watching?.cancel()
    }

    /** "I already have test dollars". */
    fun onSkipReceive() {
        val current = _step.value as? TutorialStep.Receive ?: return
        if (current.canSkip) toSend(current.address, current.balance!!)
    }

    fun onContinue() {
        val current = _step.value as? TutorialStep.Received ?: return
        val address = owner ?: return
        toSend(address, current.balance)
    }

    /** Not enough for $1 and the fee: back to the faucet. */
    fun onMoreDollars() {
        val current = _step.value as? TutorialStep.Send ?: return
        toReceive(current.address)
    }

    private fun toReceive(address: EvmAddress) {
        baseline = null
        _step.value = TutorialStep.Receive(address)
        watch()
    }

    private fun toSend(address: EvmAddress, balance: TokenAmount) {
        nonceBefore = null
        _step.value = TutorialStep.Send(address, balance)
        watch()
    }

    /** Whatever the current step waits for, checked only while the screen is visible. */
    private fun watch() {
        if (!resumed) return
        watching?.cancel()
        watching = when (_step.value) {
            is TutorialStep.Receive -> viewModelScope.launch { watchBalance() }
            is TutorialStep.Send -> viewModelScope.launch { watchSend() }
            else -> null
        }
    }

    private suspend fun watchBalance() {
        val address = owner ?: return
        while (currentCoroutineContext().isActive) {
            val balance = try {
                rpc.nativeBalance(address)
            } catch (_: ChainException) {
                null
            }
            val start = baseline
            if (balance != null && start != null && balance > start) {
                _step.value = TutorialStep.Received(TokenAmount(balance.units - start.units, balance.decimals), balance)
                return
            }
            if (balance != null && start == null) baseline = balance
            _step.update { if (it is TutorialStep.Receive) it.copy(balance = balance ?: it.balance, offline = balance == null) else it }
            delay(POLL_MILLIS)
        }
    }

    /**
     * Before sending: learns the transaction count. After (back from Send): one more means it went out.
     * Retries while the network is unreachable.
     */
    private suspend fun watchSend() {
        val address = owner ?: return
        while (currentCoroutineContext().isActive) {
            val nonce = try {
                rpc.nonce(address)
            } catch (_: ChainException) {
                null
            }
            val before = nonceBefore
            when {
                nonce == null -> _step.update { if (it is TutorialStep.Send) it.copy(offline = true) else it }
                before == null -> {
                    nonceBefore = nonce
                    _step.update { if (it is TutorialStep.Send) it.copy(ready = true, offline = false) else it }
                    return
                }
                nonce > before -> {
                    _step.value = TutorialStep.Finished
                    settings?.setTutorialDone(true)
                    return
                }
                else -> {
                    _step.update { if (it is TutorialStep.Send) it.copy(offline = false) else it }
                    return
                }
            }
            delay(POLL_MILLIS)
        }
    }

    private suspend fun owner(): EvmAddress? = owner ?: withContext(io) { seedVault.address() }.also { owner = it }

    companion object {
        /** What the tutorial sends, as typed in Send. */
        const val SEND_AMOUNT = "1"

        /** $1 plus room for the fee (a transfer costs well under a cent on Arc). */
        val NEEDED: TokenAmount = TokenAmount.parse("1.01", Usdc.NATIVE_DECIMALS)!!

        internal const val POLL_MILLIS = 3_000L
    }
}
