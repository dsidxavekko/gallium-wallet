package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.SeedPhrase
import java.security.SecureRandom
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface BackupResult {
    data object Saved : BackupResult

    /**
     * Nothing was saved: a backup is already there that this password does not open to this phrase. Saving over it
     * needs the person's explicit yes.
     */
    data object OtherBackup : BackupResult

    /** Google refused the token: ask for access again. */
    data object NeedsGoogle : BackupResult

    data object Failed : BackupResult
}

sealed interface RestoreResult {
    class Found(val phrase: SeedPhrase) : RestoreResult

    data object NoBackup : RestoreResult

    data object WrongPassword : RestoreResult

    data object Damaged : RestoreResult

    data object NeedsGoogle : RestoreResult

    data object Failed : RestoreResult
}

/**
 * Backs the recovery phrase up to the cloud, encrypted with a password only the person knows, and brings it back.
 * The cloud never sees the phrase or the password. A backup counts as saved only after it was read back and opened.
 */
class CloudBackup(
    private val store: CloudBackupStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val iterations: Int = BackupCipher.ITERATIONS,
) {
    fun isLongEnough(password: CharArray): Boolean = BackupCipher.isLongEnough(password)

    fun isStrongEnough(password: CharArray): Boolean = BackupCipher.isStrongEnough(password)

    /**
     * The account holds one file, so a backup that is already there is only overwritten when it opens with
     * [password] to this very phrase, or when [replace] says the person chose to delete it. Wipes [password].
     */
    suspend fun backUp(
        phrase: SeedPhrase,
        password: CharArray,
        accessToken: String,
        replace: Boolean = false,
    ): BackupResult = withContext(io) {
        val bytes = phrase.reveal().toByteArray(Charsets.UTF_8)
        try {
            if (!isStrongEnough(password)) return@withContext BackupResult.Failed
            if (!replace && holdsAnotherBackup(accessToken, password, bytes)) return@withContext BackupResult.OtherBackup
            val file = BackupCipher.seal(bytes, password, SecureRandom(), iterations)
            store.put(accessToken, file)
            val stored = store.get(accessToken) ?: return@withContext BackupResult.Failed
            when (val check = BackupCipher.open(stored, password)) {
                is BackupCipher.Opened.Phrase -> {
                    val same = check.bytes.contentEquals(bytes)
                    check.bytes.fill(0)
                    if (same) BackupResult.Saved else BackupResult.Failed
                }
                else -> BackupResult.Failed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudBackupException) {
            if (e.unauthorized) BackupResult.NeedsGoogle else BackupResult.Failed
        } catch (_: Exception) {
            BackupResult.Failed
        } finally {
            bytes.fill(0)
            password.fill('0')
        }
    }

    /** True also for a file that cannot be read at all (damaged, or a newer format): it may be someone's only copy. */
    private suspend fun holdsAnotherBackup(accessToken: String, password: CharArray, phrase: ByteArray): Boolean {
        val existing = try {
            store.get(accessToken) ?: return false
        } catch (e: CloudBackupException) {
            if (e.oversized) return true
            throw e
        }
        val opened = BackupCipher.open(existing, password) as? BackupCipher.Opened.Phrase ?: return true
        val other = !opened.bytes.contentEquals(phrase)
        opened.bytes.fill(0)
        return other
    }

    /** Wipes [password]. */
    suspend fun restore(password: CharArray, accessToken: String): RestoreResult = withContext(io) {
        try {
            val file = store.get(accessToken) ?: return@withContext RestoreResult.NoBackup
            when (val opened = BackupCipher.open(file, password)) {
                is BackupCipher.Opened.Phrase -> {
                    val text = String(opened.bytes, Charsets.UTF_8)
                    opened.bytes.fill(0)
                    SeedPhrase.parse(text)?.let { RestoreResult.Found(it) } ?: RestoreResult.Damaged
                }
                BackupCipher.Opened.WrongPassword -> RestoreResult.WrongPassword
                BackupCipher.Opened.Damaged, BackupCipher.Opened.NoPasswordSlot -> RestoreResult.Damaged
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudBackupException) {
            if (e.unauthorized) RestoreResult.NeedsGoogle else RestoreResult.Failed
        } catch (_: Exception) {
            RestoreResult.Failed
        } finally {
            password.fill('0')
        }
    }
}
