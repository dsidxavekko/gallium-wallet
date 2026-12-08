package app.gallium.wallet.core.chain

import okhttp3.CertificatePinner
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The user's own server. The address comes from `gallium.server` in the developer's Gradle properties (or the
 * `GALLIUM_SERVER` env var) at build time. It is not a secret, but it is per developer (a local server differs
 * from a hosted one). Empty means this build has no server, and the features that need one are hidden.
 *
 * An address that is not a usable absolute URL counts as no server ([ServerAddress.normalise]): the features are
 * hidden rather than shown and then failing (or crashing) on every use.
 */
object GalliumServer {
    val baseUrl: String by lazy {
        ServerAddress.normalise(BuildConfig.GALLIUM_SERVER_URL, cleartextAllowed = BuildConfig.DEBUG).orEmpty()
    }

    val isConfigured: Boolean get() = baseUrl.isNotEmpty()

    /** The server's read-only explorer window for [chainId]; it holds the explorer key, so the app carries none. */
    fun explorerUrl(chainId: Long): String = "$baseUrl/v1/explorer/$chainId"
}

/** Checks the build-time server address once, so a typo cannot reach `Request.Builder().url(...)` and throw there. */
object ServerAddress {

    /**
     * [raw] as a clean base URL without a trailing slash, or null when it is blank, not an absolute URL, carries a
     * query or fragment, or is unencrypted while [cleartextAllowed] is false. Only debug builds allow cleartext (and
     * only to the emulator's host, by their network security config); a release build would block it at runtime anyway.
     */
    fun normalise(raw: String, cleartextAllowed: Boolean): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val url = text.toHttpUrlOrNull() ?: return null
        if (!url.isHttps && !cleartextAllowed) return null
        if (url.query != null || url.fragment != null || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return url.toString().trimEnd('/')
    }
}

/**
 * Certificate pins for the user's own server: the public keys of Let's Encrypt's roots, not of the server's own
 * certificate. The server lives on a bare IP with a short-lived certificate (renewed about every six days), so a pin
 * on that certificate would break every week; the roots stay the same for years. Every Let's Encrypt chain ends in one
 * of these keys whichever root the phone trusts (the newer roots are cross-signed by the older ones), and a certificate
 * from any other authority is refused for the server.
 *
 * Checked on 2026-12-08 against the live chain of the server (YE1 → Root YE → ISRG Root X2 → ISRG Root X1) and the
 * certificates published at letsencrypt.org/certificates. If the server ever gets its certificate from another
 * authority, these pins must change in the same release, or the server features stop working.
 *
 * Only the server is pinned: the RPC nodes and the public explorer belong to other operators who choose (and change)
 * their own authorities, so a pin there could cut the wallet off its network.
 */
object ServerPins {
    /** SHA-256 of the SubjectPublicKeyInfo, as OkHttp writes pins. */
    val LETS_ENCRYPT_ROOTS = listOf(
        // ISRG Root X1 (RSA 4096)
        "sha256/C5+lpZ7tcVwmwQIMcRtPbsQtWLABXhQzejna0wHFr8M=",
        // ISRG Root X2 (ECDSA P-384)
        "sha256/diGVwiVYbubAI3RW4hB9xU8e/CH2GnkuvVFZE8zmgzI=",
        // Root YE (ECDSA, the short-lived "generation Y" hierarchy)
        "sha256/sCkq5UWXjg+7mKu9lMhhYF5bGLsy7VI/UNW3tccdR7w=",
        // Root YR (RSA, the short-lived "generation Y" hierarchy)
        "sha256/fk6IOKit1ild5647BH06ujSIq5XbCgqlbYl6ANhhi88=",
    )

    /** Pins for the server at [baseUrl]; nothing to pin for no server or an unencrypted (debug) one. */
    fun pinner(baseUrl: String): CertificatePinner {
        val url = baseUrl.toHttpUrlOrNull() ?: return CertificatePinner.DEFAULT
        if (!url.isHttps) return CertificatePinner.DEFAULT
        return CertificatePinner.Builder().add(url.host, *LETS_ENCRYPT_ROOTS.toTypedArray()).build()
    }
}
