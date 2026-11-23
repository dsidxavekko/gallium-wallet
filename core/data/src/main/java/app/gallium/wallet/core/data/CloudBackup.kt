package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.SeedPhrase
import java.security.SecureRandom
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface BackupResult {
    data object Saved : BackupResult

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

    /** Wipes [password]. */
    suspend fun backUp(phrase: SeedPhrase, password: CharArray, accessToken: String): BackupResult = withContext(io) {
        val bytes = phrase.reveal().toByteArray(Charsets.UTF_8)
        try {
            if (!isStrongEnough(password)) return@withContext BackupResult.Failed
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
