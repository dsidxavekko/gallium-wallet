package app.gallium.wallet.core.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.KeyStore
import javax.inject.Inject
import javax.inject.Singleton

/** Where the wallet keeps its files: a folder that is never backed up. */
@Singleton
class WalletFiles @Inject constructor(@ApplicationContext private val context: Context) {

    fun file(name: String): File = File(File(context.noBackupFilesDir, DIR).apply { mkdirs() }, name)

    companion object {
        const val DIR = "wallet"
    }
}

/**
 * The PIN storage of Gallium 0.9.0 to 0.11.0: one vault file that held the PINs of the wallet and of an optional second
 * ("decoy") wallet. This version can't open it. It is only recognised, so the person is asked for the recovery phrase
 * instead of being told their PIN is wrong, and deleted once a wallet has been saved in its place.
 */
internal class OldPinStorage(private val context: Context) {

    private val vaultDir get() = File(context.noBackupFilesDir, "s")

    fun exists(): Boolean = File(vaultDir, "c7").exists()

    /**
     * Best effort: each step runs even if an earlier one failed. Nothing deleted here can be opened any more. The
     * vault file goes last: while it [exists], the rest may still be there.
     */
    fun delete() {
        // The second wallet of Gallium 0.8.x.
        runCatching { File(context.noBackupFilesDir, "w2").deleteRecursively() }
        runCatching { WalletFiles(context).file("device").delete() }
        runCatching { File(context.filesDir, "datastore").listFiles { file -> SECOND_WALLET_STORE.matches(file.name) }?.forEach { it.delete() } }
        runCatching {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            keyStore.aliases().toList().filter { it == "gallium_device" || (it.startsWith("gallium_") && it.endsWith("_2")) }
                .forEach(keyStore::deleteEntry)
        }
        runCatching { vaultDir.deleteRecursively() }
    }

    private companion object {
        val SECOND_WALLET_STORE = Regex("([0-9a-f]{32}|.*_2)\\.preferences_pb")
    }
}
