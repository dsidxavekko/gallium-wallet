package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase

/**
 * The decoy wallet: a second, separate wallet with its own phrase, address and PIN that opens instead of the real one
 * when its PIN is typed on the lock screen. Everything here works only while the real wallet is open; while the decoy is
 * open [hasDecoy] is false and the rest fails, so nothing in the decoy reveals that the feature exists.
 *
 * While a decoy exists biometrics are off (a fingerprint can be forced), and the wrong-PIN counter is shared.
 */
interface DecoyWallet {
    /** True when a decoy wallet is set up and the real wallet is open. Always false inside the decoy. */
    fun hasDecoy(): Boolean

    /** The decoy's address, for the real wallet's settings; null when there is none or the decoy is open. */
    fun decoyAddress(): EvmAddress?

    /**
     * True when a decoy made by an older version of the app had to be deleted while moving the wallets into the duress
     * vault, and the person should set it up again. Only in the real wallet, until a new decoy is created.
     */
    fun decoyNeedsSetupAgain(): Boolean = false

    /**
     * True if [pin] already opens the other wallet (the decoy while the real one is open, the real one while the decoy
     * is). Does not count as a wrong try. Both PINs have to differ, so a new PIN is checked with this first.
     */
    fun pinUsedByOtherWallet(pin: CharArray): Boolean

    /**
     * Stores a new decoy wallet. [realPin] is checked (and counted) like any PIN entry; [decoyPin] must differ from it.
     * Turns real biometrics off. Fails if a decoy already exists or the decoy is the open wallet.
     */
    fun createDecoy(phrase: SeedPhrase, address: EvmAddress, realPin: CharArray, decoyPin: CharArray): PinCheck<Unit>

    /** Replaces the decoy's PIN. [realPin] and [oldDecoyPin] are both checked (and counted). */
    fun changeDecoyPin(realPin: CharArray, oldDecoyPin: CharArray, newDecoyPin: CharArray): PinCheck<Unit>

    /** Deletes the decoy wallet with all its data. [realPin] is checked (and counted). */
    fun removeDecoy(realPin: CharArray): PinCheck<Unit>
}
