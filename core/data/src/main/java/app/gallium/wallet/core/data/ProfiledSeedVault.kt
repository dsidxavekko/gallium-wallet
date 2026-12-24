package app.gallium.wallet.core.data

import android.content.Context
import android.util.AtomicFile
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.crypto.Cipher
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject
import uniffi.duress_ffi.Admin
import uniffi.duress_ffi.CreateConfig
import uniffi.duress_ffi.DuressException
import uniffi.duress_ffi.KdfConfig
import uniffi.duress_ffi.Profile
import uniffi.duress_ffi.ProfileKind
import uniffi.duress_ffi.Session
import uniffi.duress_ffi.Vault
import uniffi.duress_ffi.VaultConfig

/**
 * The app's [SeedVault] and [DecoyWallet], on top of the duress vault (duress-vault; the file `s/c7` under
 * noBackupFilesDir): one file with four equal slots that hold the PINs of both wallets. A PIN opens whichever wallet it
 * belongs to; the file never shows how many wallets there are, and every unlock takes the same time (at least 750 ms,
 * Argon2id) whether the PIN is the real one, the decoy's or a wrong one.
 *
 * - **Real wallet.** Its slot holds the 32-byte wallet key; the seed phrase stays in `wallet/seed.enc`, encrypted with
 *   that key, next to the sealed address and the optional biometric slot ([KeystoreSeedVault]). Its other files keep
 *   their fixed names, because the widget, alerts and scheduled sends read them while the app is locked.
 * - **Decoy.** Its slot holds the phrase itself and its address. Its other files are named and encrypted with keys
 *   from its vault session ([DecoyStorage]), so nothing on disk can be tied to it without its PIN.
 *
 * Each slot's settings say which wallet it is (`"k": "r"` or `"d"`), and the real wallet's settings say whether a
 * decoy exists: the app learns that only from inside the encrypted slot, never from a file of its own.
 *
 * Wallets made before the vault (Gallium 0.8.x) are moved into it on the first PIN unlock. A decoy of that format
 * cannot be moved (that would need both PINs at once): it is deleted then, and the real wallet's decoy screen asks the
 * person to set one up again ([decoyNeedsSetupAgain]).
 *
 * Not used (yet): panic PINs. After a panic the real wallet's files outside the vault (address, history, contacts)
 * would still be readable, because the locked app needs them.
 */
@Singleton
class ProfiledSeedVault @Inject constructor(
    @ApplicationContext private val context: Context,
    private val active: ActiveProfile,
    private val paths: ProfilePaths,
    walletFactory: HdWalletFactory,
) : SeedVault, DecoyWallet {

    private val now = { KeystoreSeedVault.deviceTime(context) }

    /** App-level pauses after wrong PINs (the vault itself only counts); one counter for both wallets. */
    private val tracker = PinAttemptTracker(
        AtomicFile(File(File(context.noBackupFilesDir, ProfilePaths.REAL_DIR).apply { mkdirs() }, "attempts")),
        now,
    )
    private val real = KeystoreSeedVault(context, now, WalletProfile.REAL, tracker, walletFactory::address)

    /** Throws [WalletUnreadableException] (and is tried again next time) when the device key the vault needs is gone. */
    private val vault: Vault by lazy {
        val file = paths.vaultFile()
        Vault.withFile(file.path, VaultConfig(deviceSecret = DeviceSecret.get(context, vaultExists = file.exists())))
    }

    /** What the real wallet's slot says, cached when it was last opened; null until then. */
    @Volatile
    private var realState: RealState? = null

    /** The open decoy's session (for its file names and keys); null while the real wallet is open. */
    @Volatile
    private var decoySession: Session? = null

    @Volatile
    private var decoyAddress: EvmAddress? = null

    // --- SeedVault ---

    /**
     * Whether the app has a wallet at all: always the real one, so the decoy cannot change what the app shows. Decided by
     * the encrypted phrase and the PIN slot only: a lost address file must never look like "no wallet", or onboarding
     * would offer a fresh start that erases a wallet that can still be opened (the address is rebuilt on unlock).
     */
    override fun hasWallet(): Boolean = real.hasSeedFile() && (paths.vaultFile().exists() || real.hasLegacyPinSlot())

    override fun address(): EvmAddress? = if (active.isDecoy) decoyAddress else real.address()

    override fun save(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) =
        pin.withOwnCopy { own -> saveWallet(phrase, address, own) }

    @Synchronized
    private fun saveWallet(phrase: SeedPhrase, address: EvmAddress, pin: CharArray) {
        check(!active.isDecoy) { "The decoy wallet is created with createDecoy" }
        check(!hasWallet()) { "A wallet already exists" }
        requireStrong(pin)
        // A vault left without its wallet's files (an unfinished setup) has nothing to open any more.
        paths.vaultFile().delete()
        var walletKey: ByteArray? = null
        try {
            walletKey = real.saveWithoutPin(phrase, address)
            val state = RealState()
            pin.asBytes { bytes -> vault.create(CreateConfig(KdfConfig()), bytes, Profile(walletKey.copyOf(), state.encode())).close() }
            realState = state
        } catch (e: Exception) {
            real.erase()
            paths.vaultFile().delete()
            throw e
        } finally {
            walletKey?.fill(0)
        }
    }

    override fun verifyPin(pin: CharArray): PinCheck<Unit> = withOpenWallet(pin) { }

    override fun readPhrase(pin: CharArray): PinCheck<SeedPhrase> = withOpenWallet(pin) { opened ->
        when (opened) {
            is Opened.Real -> real.readPhraseWithKey(opened.walletKey)
            // opened.phrase is wiped when withOpenWallet closes `opened`: only the parsed SeedPhrase leaves this block.
            is Opened.Decoy -> checkNotNull(SeedPhrase.parse(opened.phrase.decodeToString())) { "Stored phrase is corrupted" }
        }
    }

    override fun pinLockoutRemaining(): Long = tracker.remainingLockout()

    /**
     * Replaces the PIN of the real wallet. Inside the decoy this always fails: the vault changes a slot's PIN only with
     * the real PIN, which the decoy must never ask for.
     */
    override fun changePin(oldPin: CharArray, newPin: CharArray): PinCheck<Unit> =
        oldPin.withOwnCopy { old ->
            newPin.withOwnCopy { new ->
                requireStrong(new)
                if (active.isDecoy) throw UnsupportedOperationException("A decoy's PIN is changed from the real wallet")
                tracker.attempt(open = { openAdmin(old) }, use = { admin ->
                    admin.use { new.asBytes(it::changePrimaryPin) }
                })
            }
        }

    // --- Biometrics: only for the real wallet, and only while there is no decoy ---

    /** The biometric slot exists only while there is no decoy: setting one up deletes it. */
    override fun isBiometricsEnabled(): Boolean = !active.isDecoy && realState?.decoyId == null && real.isBiometricsEnabled()

    override fun biometricCipherForEnroll(): Cipher {
        check(!active.isDecoy && realState?.decoyId == null) { "Biometrics are off while a decoy wallet exists" }
        return real.biometricCipherForEnroll()
    }

    override fun disableBiometrics() = real.disableBiometrics()

    override fun enableBiometrics(cipher: Cipher, pin: CharArray): PinCheck<Unit> {
        check(!active.isDecoy) { "Biometrics are off while a decoy wallet exists" }
        return withOpenWallet(pin) { opened ->
            val realOpened = opened as Opened.Real
            check(realOpened.state.decoyId == null) { "Biometrics are off while a decoy wallet exists" }
            real.enableBiometricsWithKey(cipher, realOpened.walletKey)
        }
    }

    override fun biometricCipherForUnlock(): Cipher? = if (isBiometricsEnabled()) real.biometricCipherForUnlock() else null

    override fun unlockWithBiometrics(cipher: Cipher): Boolean {
        if (!isBiometricsEnabled()) return false
        val ok = real.unlockWithBiometrics(cipher)
        if (ok) {
            // A biometric slot exists only while there is no decoy.
            realState = realState ?: RealState()
            enterReal()
        }
        return ok
    }

    override fun readPhraseWithBiometrics(cipher: Cipher): SeedPhrase? =
        if (isBiometricsEnabled()) real.readPhraseWithBiometrics(cipher) else null

    // --- Lock screen ---

    /** Opens whichever wallet [pin] belongs to and makes it the active one: one vault unlock, whatever the PIN. */
    override fun unlock(pin: CharArray): PinCheck<WalletProfile> {
        var unfinished = false
        val result = tracker.attempt(
            open = { openAny(pin) },
            use = { opened ->
                unfinished = opened is Opened.Real && opened.state.unfinished
                enter(opened)
            },
            isReal = { it is Opened.Real },
        )
        // Outside the tracker, which the decoy operations take after their own lock. Best effort: the wallet is open,
        // and whatever goes wrong here is tried again at the next unlock.
        if (unfinished) runCatching { finishDecoyChange(pin) }
        return result
    }

    // --- DecoyWallet ---

    override fun hasDecoy(): Boolean = !active.isDecoy && realState?.decoyId != null

    override fun decoyAddress(): EvmAddress? = if (hasDecoy()) realState?.decoyAddress else null

    override fun decoyNeedsSetupAgain(): Boolean = !active.isDecoy && realState?.decoyId == null && realState?.redoDecoy == true

    /** Counted like any PIN entry (from either wallet), so it cannot be used to guess the other wallet's PIN. */
    override fun checkNewPin(pin: CharArray): NewPinCheck {
        if (!active.isDecoy && !hasDecoy()) return NewPinCheck.Free
        val check = tracker.attempt(
            open = { openAny(pin) },
            use = { opened -> opened.use { it.profile != active.current } },
            isReal = { it is Opened.Real },
        )
        return when (check) {
            is PinCheck.Ok -> if (check.value) NewPinCheck.Taken else NewPinCheck.Free
            is PinCheck.Wrong -> NewPinCheck.Free
            // Nothing could be checked (or this try started the pause): no new PIN meanwhile, but it isn't "taken".
            is PinCheck.LockedOut -> NewPinCheck.Paused(check.retryInMillis)
        }
    }

    override fun createDecoy(phrase: SeedPhrase, address: EvmAddress, realPin: CharArray, decoyPin: CharArray): PinCheck<Unit> =
        realPin.withOwnCopy { real -> decoyPin.withOwnCopy { decoy -> addDecoy(phrase, address, real, decoy) } }

    @Synchronized
    private fun addDecoy(phrase: SeedPhrase, address: EvmAddress, realPin: CharArray, decoyPin: CharArray): PinCheck<Unit> {
        check(!active.isDecoy) { "The decoy wallet is set up from the real one" }
        check(!hasDecoy()) { "A decoy wallet already exists" }
        require(!realPin.contentEquals(decoyPin)) { "The decoy PIN must differ from the real PIN" }
        requireStrong(decoyPin)
        return tracker.attempt(open = { openAdmin(realPin) }, use = { admin ->
            admin.use {
                // A fingerprint can be forced on someone: with a decoy, only PINs unlock the app. Turned off before the
                // decoy exists, so no failure below can leave a decoy next to a working fingerprint.
                real.disableBiometrics()
                // Noted before the slot is taken: if the app is killed before the slot is recorded, the next unlock of
                // the real wallet frees it.
                realState = updateRealState(admin) { it.copy(unfinished = true) }
                dropUnrecordedDecoys(admin)
                val secret = phrase.reveal().encodeToByteArray()
                val id = try {
                    decoyPin.asBytes { bytes -> admin.addDecoy(bytes, Profile(secret, DecoySettings(address).encode())) }
                } finally {
                    secret.fill(0)
                }
                realState = try {
                    updateRealState(admin) {
                        it.copy(decoyId = id, decoyAddress = address, redoDecoy = false, unfinished = false)
                    }
                } catch (e: Exception) {
                    // The real slot doesn't name the decoy: take the slot away again, or it would open a wallet the
                    // app can neither show nor remove.
                    runCatching { admin.remove(id) }
                    throw e
                }
            }
        })
    }

    override fun changeDecoyPin(realPin: CharArray, oldDecoyPin: CharArray, newDecoyPin: CharArray): PinCheck<Unit> =
        realPin.withOwnCopy { real ->
            oldDecoyPin.withOwnCopy { old ->
                newDecoyPin.withOwnCopy { new -> replaceDecoyPin(real, old, new) }
            }
        }

    @Synchronized
    private fun replaceDecoyPin(realPin: CharArray, oldDecoyPin: CharArray, newDecoyPin: CharArray): PinCheck<Unit> {
        check(hasDecoy()) { "There is no decoy wallet to change" }
        require(!realPin.contentEquals(newDecoyPin)) { "The decoy PIN must differ from the real PIN" }
        requireStrong(newDecoyPin)
        val admin = when (val check = tracker.attempt(open = { openAdmin(realPin) }, use = { it })) {
            is PinCheck.Ok -> check.value
            is PinCheck.Wrong -> return check
            is PinCheck.LockedOut -> return check
        }
        admin.use {
            val id = checkNotNull(realState?.decoyId)
            val old = tracker.attempt(
                open = { openAny(oldDecoyPin)?.let { opened -> if (opened is Opened.Decoy) opened else null.also { opened.close() } } },
                use = { it.close() },
                isReal = { false },
            )
            if (old !is PinCheck.Ok) return old
            newDecoyPin.asBytes { bytes -> admin.changeProfilePin(id, bytes) }
            return PinCheck.Ok(Unit)
        }
    }

    override fun removeDecoy(realPin: CharArray): PinCheck<Unit> = realPin.withOwnCopy { own -> dropDecoy(own) }

    @Synchronized
    private fun dropDecoy(realPin: CharArray): PinCheck<Unit> {
        check(hasDecoy()) { "There is no decoy wallet to remove" }
        return tracker.attempt(open = { openAdmin(realPin) }, use = { admin ->
            admin.use {
                val id = checkNotNull(realState?.decoyId)
                val address = realState?.decoyAddress
                // The real slot forgets the decoy first: if that fails, nothing changed and removing can be tried again.
                // If the app is killed after it, the next unlock of the real wallet frees the decoy's slot.
                realState = updateRealState(admin) { it.copy(decoyId = null, decoyAddress = null, unfinished = true) }
                try {
                    admin.remove(id)
                } catch (e: Exception) {
                    // Put the record back, so the decoy can still be managed (and removed) from here.
                    realState = runCatching {
                        updateRealState(admin) { it.copy(decoyId = id, decoyAddress = address, unfinished = false) }
                    }.getOrNull() ?: realState
                    throw e
                }
                // The slot is gone; leftover files can't be opened without it, so deleting them is best effort.
                runCatching { paths.wipeDecoy() }
                runCatching { realState = updateRealState(admin) { it.copy(unfinished = false) } }
            }
        })
    }

    /** Frees every decoy slot the real slot doesn't name: left by a setup or removal that was cut short. */
    private fun dropUnrecordedDecoys(admin: Admin) {
        val profile = admin.profile()
        val recorded = try {
            RealState.decode(JSONObject(profile.settings.decodeToString())).decoyId
        } finally {
            profile.secret.fill(0)
        }
        admin.profiles().filter { it.kind == ProfileKind.DECOY && it.id != recorded }.forEach { admin.remove(it.id) }
    }

    /** Cleans up after a decoy setup or removal that never finished; needs the real PIN, so it runs at unlock. */
    @Synchronized
    private fun finishDecoyChange(realPin: CharArray) {
        openAdmin(realPin)?.use { admin ->
            dropUnrecordedDecoys(admin)
            val state = updateRealState(admin) { it }
            if (state.decoyId == null) paths.wipeDecoy()
            realState = updateRealState(admin) { it.copy(unfinished = false) }
        }
    }

    // --- Opening the vault ---

    /** A wallet that a PIN opened, before it is entered (or only checked). Wipes what it holds when closed. */
    private sealed interface Opened : AutoCloseable {
        val profile: WalletProfile

        class Real(val walletKey: ByteArray, val state: RealState) : Opened {
            override val profile = WalletProfile.REAL

            override fun close() = walletKey.fill(0)
        }

        /**
         * [phrase] is the decoy's phrase as stored in its slot. It is only valid until [close], which wipes it: read it
         * inside the `use` block that owns this object, never keep or return the array itself.
         */
        class Decoy(val session: Session, val phrase: ByteArray, val address: EvmAddress) : Opened {
            override val profile = WalletProfile.DECOY

            /** Set when the decoy becomes the open wallet: its session then lives on for the decoy's files. */
            var keepSession = false

            override fun close() {
                phrase.fill(0)
                if (!keepSession) session.close()
            }
        }
    }

    /**
     * The wallet [pin] opens, or null for a wrong PIN. Moves a wallet of the old format into the vault first.
     * Throws [WalletUnreadableException] when the vault (or the slot the PIN opened) is damaged.
     */
    private fun openAny(pin: CharArray): Opened? {
        if (!PinRules.isWellFormed(pin)) return null
        if (!paths.vaultFile().exists()) return migrate(pin)
        val opened = openVault()
        val session = try {
            pin.asBytes(opened::unlock)
        } catch (_: DuressException.InvalidPin) {
            return null
        } catch (e: DuressException) {
            throw damageOr(e)
        }
        val profile = session.profile()
        return try {
            val settings = JSONObject(profile.settings.decodeToString())
            if (settings.optString(KIND) == KIND_DECOY) {
                Opened.Decoy(session, profile.secret, EvmAddress(settings.getString(ADDRESS)))
            } else {
                val state = RealState.decode(settings)
                session.close()
                Opened.Real(profile.secret, state)
            }
        } catch (e: Exception) {
            // The PIN was right, but what its slot says can't be read.
            profile.secret.fill(0)
            session.close()
            throw WalletUnreadableException(e)
        }
    }

    /** Management of the vault; only the real PIN opens it. Any other PIN behaves exactly as in [openAny]. */
    private fun openAdmin(pin: CharArray): Admin? {
        if (!PinRules.isWellFormed(pin)) return null
        if (!paths.vaultFile().exists()) (migrate(pin) ?: return null).close()
        val opened = openVault()
        return try {
            pin.asBytes(opened::openAdmin)
        } catch (_: DuressException.InvalidPin) {
            null
        } catch (e: DuressException) {
            throw damageOr(e)
        }
    }

    /** The vault, before any PIN is looked at: what fails here is not held against the PIN. */
    private fun openVault(): Vault = try {
        vault
    } catch (e: WalletUnreadableException) {
        throw e
    } catch (e: Exception) {
        throw PinNotCheckedException(e)
    }

    /**
     * A damaged vault file becomes [WalletUnreadableException]. A vault that is busy or can't run its key derivation
     * never got to the PIN. Other errors stay as they are, and the try stays counted: a disk error may come after the
     * PIN was checked.
     */
    private fun damageOr(e: DuressException): Exception = when (e) {
        is DuressException.Corrupt, is DuressException.NotInitialized -> WalletUnreadableException(e)
        is DuressException.InUse, is DuressException.Kdf -> PinNotCheckedException(e)
        else -> e
    }

    /**
     * Moves a wallet made by Gallium 0.8.x into the vault, if [pin] opens its old PIN slot: the wallet key goes into the
     * vault's real slot, the old slot and its Keystore key are deleted. An old decoy is deleted (see the class notes).
     */
    private fun migrate(pin: CharArray): Opened.Real? {
        if (!real.hasLegacyPinSlot()) return null
        val walletKey = real.openWalletKey(pin) ?: return null
        val legacyDecoy = File(context.noBackupFilesDir, ProfilePaths.LEGACY_DECOY_DIR).exists()
        val state = RealState(redoDecoy = legacyDecoy)
        try {
            pin.asBytes { bytes -> vault.create(CreateConfig(KdfConfig()), bytes, Profile(walletKey.copyOf(), state.encode())).close() }
        } catch (e: Exception) {
            walletKey.fill(0)
            paths.vaultFile().delete() // the old slot still works: the move is tried again at the next unlock
            throw e
        }
        real.dropLegacyPinSlot()
        if (legacyDecoy) paths.wipeLegacyDecoy()
        return Opened.Real(walletKey, state)
    }

    /** Makes [opened] the active wallet. */
    private fun enter(opened: Opened): WalletProfile = when (opened) {
        is Opened.Real -> opened.use {
            removeOldFormatLeftovers(it.walletKey)
            real.repairAddress(it.walletKey)
            realState = it.state
            enterReal()
            WalletProfile.REAL
        }
        is Opened.Decoy -> {
            opened.keepSession = true
            opened.use {
                val previous = decoySession
                // File names and keys first: stores switch to the decoy's files as soon as the profile changes.
                paths.openDecoy(DecoyStorage(it.session::blobName, it.session.blobKey(), SessionSettings(it.session)))
                decoySession = it.session
                decoyAddress = it.address
                if (previous !== it.session) previous?.close()
                active.set(WalletProfile.DECOY)
            }
            WalletProfile.DECOY
        }
    }

    /**
     * A move from the 0.8.x format that was cut short leaves the old PIN slot and decoy behind. The vault has just opened
     * the wallet, so they are no longer needed. Best effort: it must never stand between the person and the wallet.
     */
    private fun removeOldFormatLeftovers(walletKey: ByteArray) {
        runCatching { real.dropLeftoverPinSlot(walletKey) }
        runCatching {
            if (File(context.noBackupFilesDir, ProfilePaths.LEGACY_DECOY_DIR).exists()) paths.wipeLegacyDecoy()
        }
    }

    private fun enterReal() {
        active.set(WalletProfile.REAL)
        decoyAddress = null
        decoySession?.close()
        decoySession = null
        // Nothing of the decoy stays in memory once the real wallet is open.
        paths.closeDecoy()
    }

    /** Runs [block] if [pin] opens the wallet that is open now; the other wallet's PIN counts as a wrong one. */
    private fun <T> withOpenWallet(pin: CharArray, block: (Opened) -> T): PinCheck<T> = tracker.attempt(
        open = {
            openAny(pin)?.let { opened -> if (opened.profile == active.current) opened else null.also { opened.close() } }
        },
        use = { opened -> opened.use(block) },
        isReal = { it is Opened.Real },
    )

    /** Rewrites the real wallet's settings in its slot. */
    private fun updateRealState(admin: Admin, change: (RealState) -> RealState): RealState {
        val profile = admin.profile()
        try {
            val state = change(RealState.decode(JSONObject(profile.settings.decodeToString())))
            admin.save(Profile(profile.secret, state.encode()))
            return state
        } finally {
            profile.secret.fill(0)
        }
    }

    /** The real wallet's settings in the vault: its kind, its decoy (if any) and whether an old decoy was dropped. */
    private data class RealState(
        val decoyId: UInt? = null,
        val decoyAddress: EvmAddress? = null,
        val redoDecoy: Boolean = false,
        /** A decoy setup or removal started and may not have finished: a slot may be taken that nothing names. */
        val unfinished: Boolean = false,
    ) {
        fun encode(): ByteArray = JSONObject().apply {
            put(KIND, KIND_REAL)
            if (decoyId != null && decoyAddress != null) {
                put(DECOY, JSONObject().put(ID, decoyId.toLong()).put(ADDRESS, decoyAddress.checksummed))
            }
            if (redoDecoy) put(REDO, true)
            if (unfinished) put(UNFINISHED, true)
        }.toString().encodeToByteArray()

        companion object {
            fun decode(settings: JSONObject): RealState {
                val decoy = settings.optJSONObject(DECOY)
                return RealState(
                    decoyId = decoy?.getLong(ID)?.toUInt(),
                    decoyAddress = decoy?.getString(ADDRESS)?.let { EvmAddress(it) },
                    redoDecoy = settings.optBoolean(REDO),
                    unfinished = settings.optBoolean(UNFINISHED),
                )
            }
        }
    }

    /** A slot's settings through its open session. The secret read along with them is wiped at once. */
    private class SessionSettings(private val session: Session) : ProfileSettings {
        override fun read(): ByteArray {
            val profile = session.profile()
            profile.secret.fill(0)
            return profile.settings
        }

        override fun write(settings: ByteArray) = session.setSettings(settings)
    }

    private class DecoySettings(val address: EvmAddress) {
        fun encode(): ByteArray =
            JSONObject().put(KIND, KIND_DECOY).put(ADDRESS, address.checksummed).toString().encodeToByteArray()
    }

    private companion object {
        const val KIND = "k"
        const val KIND_REAL = "r"
        const val KIND_DECOY = "d"
        const val DECOY = "d"
        const val ID = "i"
        const val ADDRESS = "a"
        const val REDO = "n"
        const val UNFINISHED = "u"
    }
}

private fun requireStrong(pin: CharArray) =
    require(!PinRules.isWeak(pin)) { "PIN must be ${PinRules.LENGTH} digits that are hard to guess" }

/** Runs [block] with a copy of the PIN taken at once, so the caller wiping its own array meanwhile changes nothing. */
private inline fun <T> CharArray.withOwnCopy(block: (CharArray) -> T): T {
    val own = copyOf()
    try {
        return block(own)
    } finally {
        own.fill('\u0000')
    }
}

/** The PIN as ASCII bytes for the vault, wiped after [block]. */
private inline fun <T> CharArray.asBytes(block: (ByteArray) -> T): T {
    val bytes = ByteArray(size) { this[it].code.toByte() }
    try {
        return block(bytes)
    } finally {
        bytes.fill(0)
    }
}
