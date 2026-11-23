package app.gallium.wallet.core.chain

import java.math.BigDecimal
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** One exchange rate: 1 unit of the base currency costs [rate] of the quote currency, as published on [date]. */
data class FxQuote(val rate: BigDecimal, val date: String)

/**
 * Fiat exchange rates. Only the euro is needed today (EURC → dollars for the total balance).
 * An interface so the source can later move to the user's own server.
 */
interface FxApi {
    /** Dollars per euro. Throws [ChainException] if the rate can't be read. */
    suspend fun eurToUsd(): FxQuote
}

/**
 * Frankfurter: free, keyless, open source, publishes the European Central Bank reference rates
 * (updated once per working day). Nothing about the wallet is sent — the request is the same for everyone.
 */
class FrankfurterApi(private val http: OkHttpClient, private val baseUrl: String = DEFAULT_URL) : FxApi {

    override suspend fun eurToUsd(): FxQuote {
        val request = Request.Builder().url("$baseUrl/v1/latest?base=EUR&symbols=USD").get().build()
        val text = http.newCall(request).awaitAndRead { response ->
            if (!response.isSuccessful) throw ChainException("Exchange rate HTTP ${response.code}")
            response.boundedString()
        }
        val json = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (e: SerializationException) {
            throw ChainException("Malformed exchange rate reply", e)
        } ?: throw ChainException("Malformed exchange rate reply")
        // `as?` rather than `.jsonPrimitive`: an object or array where a value should be is a broken reply, not a crash.
        val rate = ((json["rates"] as? JsonObject)?.get("USD") as? JsonPrimitive)?.contentOrNull?.toBigDecimalOrNull()
        val date = (json["date"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        // A euro has stayed between $0.80 and $1.60 for decades: anything outside a wide band is a broken reply.
        if (rate == null || rate < MIN_SANE || rate > MAX_SANE) throw ChainException("Implausible EUR/USD rate: $rate")
        return FxQuote(rate, date)
    }

    private companion object {
        const val DEFAULT_URL = "https://api.frankfurter.dev"
        val MIN_SANE = BigDecimal("0.5")
        val MAX_SANE = BigDecimal("3")
    }
}
