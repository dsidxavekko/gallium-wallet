package app.gallium.wallet.feature.send

import app.gallium.wallet.core.chain.AddressRisk
import app.gallium.wallet.core.chain.AddressRiskApi
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.ReceiptStatus
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.ContactBook
import app.gallium.wallet.core.data.PaymentNotes
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.data.ScheduledTransfers
import app.gallium.wallet.core.data.SeedVault
import java.math.BigInteger
import javax.crypto.Cipher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Hand-written fakes for [SendViewModel]'s dependencies. Anything a test doesn't expect to be called fails loudly. */

/** The chain is never reachable: every read fails like a lost connection. Only the network is real. */
internal class OfflineRpc(override val network: ArcNetwork) : ChainRpc {
    private fun offline(): Nothing = throw ChainException("offline")

    override suspend fun nativeBalance(address: EvmAddress): TokenAmount = offline()
    override suspend fun gasPrice(): BigInteger = offline()
    override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = offline()
    override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray = offline()
    override suspend fun code(address: EvmAddress): ByteArray = offline()
    override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = offline()
    override suspend fun feeSuggestion(): FeeSuggestion = offline()
    override suspend fun nonce(address: EvmAddress): BigInteger = offline()
    override suspend fun sendRawTransaction(raw: ByteArray): String = offline()
    override suspend fun receiptStatus(hash: String): ReceiptStatus? = offline()
}

internal class FakeVault(private val address: EvmAddress?) : SeedVault {
    override fun hasWallet() = address != null
    override fun address() = address
    override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) = error("unused")
    override fun verifyPin(pin: CharArray): PinCheck<Unit> = error("unused")
    override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = error("unused")
    override fun pinLockoutRemaining(): Long = error("unused")
    override fun isBiometricsEnabled(): Boolean = error("unused")
    override fun biometricCipherForEnroll(): Cipher = error("unused")
    override fun disableBiometrics() = Unit
    override fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit> = error("unused")
    override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> = error("unused")
    override fun biometricCipherForUnlock(): Cipher? = error("unused")
    override fun unlockWithBiometrics(cipher: Cipher): Boolean = error("unused")
    override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? = error("unused")
}

internal class FakeContacts(initial: List<Contact> = emptyList()) : ContactBook {
    override val contacts: StateFlow<List<Contact>> = MutableStateFlow(initial)
    override suspend fun save(name: String, address: EvmAddress): SaveContact = error("unused")
    override suspend fun remove(address: EvmAddress) = error("unused")
    override suspend fun markUsed(address: EvmAddress) = Unit
}

internal class FakeScheduled : ScheduledTransfers {
    override val transfers: StateFlow<List<ScheduledTransfer>> = MutableStateFlow(emptyList())
    override suspend fun awaitLoaded() = Unit
    override suspend fun get(id: String): ScheduledTransfer? = null
    override suspend fun add(transfer: ScheduledTransfer) = error("unused")
    override suspend fun remove(id: String) = error("unused")
}

internal class FakeNotes : PaymentNotes {
    override val notes: StateFlow<Map<String, String>> = MutableStateFlow(emptyMap())
    override suspend fun awaitLoaded() = Unit
    override suspend fun save(hash: String, text: String) = Unit
}

/**
 * The server, under the test's control: each call is recorded and waits for the test to answer it, so a slow reply
 * can be completed late (after the person has moved on).
 */
internal class ControlledRiskApi(override val isAvailable: Boolean = true) : AddressRiskApi {
    class Call(val address: EvmAddress, val chainId: Long) {
        val answer = CompletableDeferred<AddressRisk>()
    }

    val calls = mutableListOf<Call>()

    override suspend fun check(address: EvmAddress, chainId: Long): AddressRisk {
        val call = Call(address, chainId).also(calls::add)
        return call.answer.await()
    }
}
