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
 * Fiat exchange rates: the euro (EURC → dollars for the total balance) and the dollar in the other currencies the
 * total can be shown in. An interface so the source can later move to the user's own server.
 */
interface FxApi {
    /** Dollars per euro. Throws [ChainException] if the rate can't be read. */
    suspend fun eurToUsd(): FxQuote

    /** Units of [currency] per dollar, for a currency without a token of its own. Throws [ChainException] if unreadable. */
    suspend fun perUsd(currency: Fiat): FxQuote = throw ChainException("No exchange rate for ${currency.name}")
}

/**
 * Frankfurter v2, scoped to one central bank (`providers=ecb`, the hryvnia from the National Bank of Ukraine):
 * free, keyless, open source, official reference rates updated once per working day. Nothing about the wallet is sent: the request names only two
 * currencies and is the same for everyone.
 */
class FrankfurterApi(private val http: OkHttpClient, private val baseUrl: String = DEFAULT_URL) : FxApi {

    override suspend fun eurToUsd(): FxQuote = fetch("eur", "usd", EUR_USD_BAND, ECB)

    override suspend fun perUsd(currency: Fiat): FxQuote {
        val band = bandPerUsd(currency) ?: throw ChainException("No exchange rate for ${currency.name}")
        return fetch("usd", currency.name.lowercase(), band, if (currency == Fiat.UAH) NBU else ECB)
    }

    private suspend fun fetch(base: String, quote: String, band: ClosedRange<BigDecimal>, provider: String): FxQuote {
        val request = Request.Builder().url("$baseUrl/v2/rate/$base/$quote?providers=$provider").get().build()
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
        fun text(key: String) = (json[key] as? JsonPrimitive)?.contentOrNull
        // A reply about another pair is not an answer to this question.
        if (!text("base").equals(base, ignoreCase = true) || !text("quote").equals(quote, ignoreCase = true)) {
            throw ChainException("Exchange rate reply for another pair")
        }
        val rate = text("rate")?.toBigDecimalOrNull()
        // Each pair has stayed inside a wide band for decades: anything outside it is a broken reply.
        if (rate == null || rate !in band) throw ChainException("Implausible $base/$quote rate: $rate")
        return FxQuote(rate, text("date").orEmpty())
    }

    private companion object {
        const val DEFAULT_URL = "https://api.frankfurter.dev"

        /** The European Central Bank publishes every currency here but the hryvnia, which comes from the National Bank of Ukraine. */
        const val ECB = "ecb"
        const val NBU = "nbu"

        /** A euro has stayed between $0.80 and $1.60 for decades. */
        val EUR_USD_BAND = BigDecimal("0.5")..BigDecimal("3")

        /** Wide bands (several times either side of today's rate) for the units of each currency per dollar. */
        fun bandPerUsd(currency: Fiat): ClosedRange<BigDecimal>? = when (currency) {
            Fiat.CZK -> BigDecimal("8")..BigDecimal("80")
            Fiat.DKK -> BigDecimal("3")..BigDecimal("20")
            Fiat.HUF -> BigDecimal("100")..BigDecimal("1000")
            Fiat.PLN -> BigDecimal("1.5")..BigDecimal("12")
            Fiat.RON -> BigDecimal("1.5")..BigDecimal("12")
            Fiat.SEK -> BigDecimal("4")..BigDecimal("25")
            Fiat.UAH -> BigDecimal("15")..BigDecimal("150")
            Fiat.USD, Fiat.EUR -> null
        }
    }
}
