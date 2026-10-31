package app.gallium.wallet.feature.receive

import app.gallium.wallet.core.crypto.EvmAddress

/**
 * "0x9858EfFD232B…" → "0x9858 EfFD 232B …": groups of 4 so a person can compare it piece by piece.
 * Display only — copy and QR always use the plain address.
 */
internal fun EvmAddress.grouped(): String =
    "0x" + checksummed.removePrefix("0x").chunked(4).joinToString(" ")
