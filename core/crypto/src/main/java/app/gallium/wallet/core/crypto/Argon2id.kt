package app.gallium.wallet.core.crypto

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

/** Argon2id (RFC 9106, version 1.3): a password hash that needs memory as well as time, so guessing in bulk is costly. */
object Argon2id {
    /** [memoryKib] in KiB. The caller wipes [password] and the result. */
    data class Cost(val memoryKib: Int, val passes: Int, val lanes: Int)

    fun derive(
        password: ByteArray,
        salt: ByteArray,
        cost: Cost,
        bytes: Int = 32,
        secret: ByteArray = ByteArray(0),
        additional: ByteArray = ByteArray(0),
    ): ByteArray {
        val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(cost.memoryKib)
            .withIterations(cost.passes)
            .withParallelism(cost.lanes)
            .withSalt(salt)
            .withSecret(secret)
            .withAdditional(additional)
            .build()
        val out = ByteArray(bytes)
        Argon2BytesGenerator().apply { init(parameters) }.generateBytes(password, out)
        return out
    }
}
