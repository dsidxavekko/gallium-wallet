package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenCheckTest {

    // --- Bytecode ---

    @Test
    fun selectorsMatchKnownValues() {
        assertEquals("0xa9059cbb", Bytecode.selector("transfer(address,uint256)"))
        assertEquals("0x40c10f19", Bytecode.selector("mint(address,uint256)"))
        assertEquals("0x8456cb59", Bytecode.selector("pause()"))
        assertEquals("0xf9f92be4", Bytecode.selector("blacklist(address)"))
        assertEquals("0x2f2ff15d", Bytecode.selector("grantRole(bytes32,address)"))
    }

    @Test
    fun push4ValuesAreFoundButPushDataIsSkipped() {
        // PUSH32 whose data happens to contain "63 40c10f19", then a real PUSH4 of transfer().
        val hidden = Hex.decode("0x7f" + "6340c10f19" + "00".repeat(27))
        val real = code("transfer(address,uint256)")
        val selectors = Bytecode.pushedSelectors(hidden + real)
        assertEquals(setOf("0xa9059cbb"), selectors)
    }

    @Test
    fun truncatedPushAtTheEndIsIgnored() {
        assertEquals(emptySet<String>(), Bytecode.pushedSelectors(Hex.decode("0x6340c10f")))
    }

    @Test
    fun powersFromSelectors() {
        val selectors = Bytecode.pushedSelectors(code("mint(address,uint256)", "blacklist(address)", "pause()", "setTaxFee(uint256)", "grantRole(bytes32,address)"))
        assertEquals(TokenPower.entries.toSet(), Bytecode.powers(selectors))
        assertEquals(emptySet<TokenPower>(), Bytecode.powers(Bytecode.pushedSelectors(code("transfer(address,uint256)", "balanceOf(address)"))))
    }

    @Test
    fun minimalProxyTargetIsRead() {
        val target = "bebebebebebebebebebebebebebebebebebebebe"
        val clone = Hex.decode("0x363d3d373d3d3d363d73${target}5af43d82803e903d91602b57fd5bf3")
        assertEquals(EvmAddress.fromAnyCase("0x$target"), Bytecode.minimalProxyTarget(clone))
        assertNull(Bytecode.minimalProxyTarget(clone.copyOf(44)))
        assertNull(Bytecode.minimalProxyTarget(code("transfer(address,uint256)")))
    }

    // --- Names ---

    @Test
    fun lookAlikeLettersFoldToLatin() {
        assertEquals("USDC", TokenRisk.fold("UЅDС")) // Cyrillic Ѕ and С
        assertEquals("USDC", TokenRisk.fold("U.S.D.C"))
        assertEquals("USDC", TokenRisk.fold("ＵＳＤＣ")) // full-width
        assertEquals("EUROCOIN", TokenRisk.fold("Euro Coin"))
    }

    @Test
    fun imitationsOfCircleTokens() {
        assertTrue(TokenRisk.imitatesCircle("USD Coin", "USDC"))
        assertTrue(TokenRisk.imitatesCircle(null, "uѕdc"))
        assertTrue(TokenRisk.imitatesCircle("EURC", null))
        assertFalse(TokenRisk.imitatesCircle("Wrapped USDC", "WUSDC"))
        // The names Home shows for Circle's own tokens.
        assertTrue(TokenRisk.imitatesCircle("US Dollar", "USD"))
        assertTrue(TokenRisk.imitatesCircle("Euro", "EUR"))
        // Mathematical bold and circled letters.
        assertTrue(TokenRisk.imitatesCircle(null, "\uD835\uDC14\uD835\uDC12\uD835\uDC03\uD835\uDC02"))
        assertTrue(TokenRisk.imitatesCircle(null, "ⓊⓈⒹⒸ"))
        assertTrue(TokenRisk.mentionsCircle("Wrapped USDC", "WUSDC"))
        assertTrue(TokenRisk.mentionsCircle("Circle Wrapped Bitcoin", "cirBTC"))
        assertFalse(TokenRisk.mentionsCircle("Moon Token", "MOON"))
    }

    @Test
    fun accentsSmallCapitalsAndBoxedLettersDoNotHideAnImitation() {
        assertTrue(TokenRisk.imitatesCircle(null, "\u016ASDC")) // U with a macron
        assertTrue(TokenRisk.imitatesCircle(null, "E\u00DBRC")) // U with a circumflex
        assertTrue(TokenRisk.imitatesCircle(null, "EU\u0308RC")) // a separate combining mark
        assertTrue(TokenRisk.imitatesCircle(null, "\u1D1C\uA731\u1D05\u1D04")) // small capitals
        assertTrue(TokenRisk.imitatesCircle(null, "US\u0110C")) // D with a stroke
        assertTrue(TokenRisk.imitatesCircle(null, "\uD83C\uDD64\uD83C\uDD62\uD83C\uDD53\uD83C\uDD52")) // letters on dark circles
        assertTrue(TokenRisk.imitatesCircle(null, "USDC\u3164")) // an invisible filler letter
        assertTrue(TokenRisk.mentionsCircle("Wrapped \u016ASDC", null))
    }

    @Test
    fun aLetterWithoutALookAlikeStaysInTheName() {
        assertEquals("USD\u0416", TokenRisk.fold("USD\u0436"))
        assertFalse(TokenRisk.imitatesCircle("Euro\u0436", "USD\u65E5"))
    }

    @Test
    fun honestNamesAreNotTakenForCircles() {
        val names = listOf(
            "Moon Token", "Synthra", "Wrapped Ether", "XyloNet", "Caf\u00E9 Cr\u00E8me", "Z\u0142oty Coin", "\u0110\u1ED3ng", "\u014Ckami",
            "\u00D8re", "Dollarydoo", "Europa League", "\u0423\u043A\u0440\u0430\u0457\u043D\u0441\u044C\u043A\u0430 \u0433\u0440\u0438\u0432\u043D\u044F",
            "\u0420\u0443\u0431\u043B\u044C", "\u65E5\u672C\u5186\u30B3\u30A4\u30F3", "\u0391\u03B8\u03AE\u03BD\u03B1",
        )
        for (name in names) {
            assertFalse(name, TokenRisk.imitatesCircle(name, null))
            assertFalse(name, TokenRisk.mentionsCircle(name, null))
        }
    }

    @Test
    fun contactNamesWithStruckLettersStayApart() {
        assertFalse(TokenRisk.lookAlikeKey("\u0141ukasz") == TokenRisk.lookAlikeKey("Lukasz"))
    }

    @Test
    fun scamNames() {
        assertTrue(TokenRisk.isScamName("Visit usdc-bonus.com to claim"))
        assertTrue(TokenRisk.isScamName("https://x.y"))
        assertTrue(TokenRisk.isScamName("t.me/airdrops"))
        assertTrue(TokenRisk.isScamName("\$500 Reward"))
        assertFalse(TokenRisk.isScamName("Synthra"))
        assertFalse(TokenRisk.isScamName("XyloNet USDC-EURC LP"))
    }

    // --- Verdicts ---

    private fun facts(
        official: Asset? = null,
        hasCode: Boolean = true,
        token: Boolean = true,
        name: String? = "Moon Token",
        symbol: String? = "MOON",
        powers: Set<TokenPower> = emptySet(),
        upgradeable: Boolean = false,
        owner: Boolean = false,
        verified: Boolean? = true,
        transfer: TransferTest = TransferTest.Works,
    ) = TokenFacts(TOKEN, official, hasCode, token, name, symbol, powers, upgradeable, owner, verified, transfer)

    @Test
    fun cleanTokenHasNoRedFlags() {
        val report = TokenRisk.assess(facts())
        assertEquals(TokenReport.Verdict.NoRedFlags, report.verdict)
        assertEquals(emptyList<TokenFinding>(), report.findings)
    }

    @Test
    fun unpublishedSourceAloneIsOnlyInfo() {
        val report = TokenRisk.assess(facts(verified = false, transfer = TransferTest.Unchecked))
        assertEquals(TokenReport.Verdict.NoRedFlags, report.verdict)
        assertEquals(listOf(TokenFinding.SourceNotPublished, TokenFinding.TransferUnchecked), report.findings)
    }

    @Test
    fun ownerPowersAreCaution() {
        val report = TokenRisk.assess(facts(powers = setOf(TokenPower.Mint), owner = true, upgradeable = true))
        assertEquals(TokenReport.Verdict.Caution, report.verdict)
        assertEquals(listOf(TokenFinding.CanMint, TokenFinding.Upgradeable, TokenFinding.HasOwner), report.findings)
    }

    @Test
    fun fakeUsdcIsDangerAndComesFirst() {
        val report = TokenRisk.assess(facts(name = "USD Coin", symbol = "USDC", powers = setOf(TokenPower.Mint, TokenPower.Roles)))
        assertEquals(TokenReport.Verdict.Danger, report.verdict)
        assertEquals(TokenFinding.ImitatesCircle, report.findings.first())
        assertTrue(TokenFinding.HasOwner in report.findings)
    }

    @Test
    fun honeypotIsDanger() {
        val report = TokenRisk.assess(facts(transfer = TransferTest.Blocked))
        assertEquals(TokenReport.Verdict.Danger, report.verdict)
        assertEquals(listOf(TokenFinding.TransferBlocked), report.findings)
    }

    @Test
    fun walletAddressIsNotAToken() {
        val report = TokenRisk.assess(facts(hasCode = false, official = null))
        assertEquals(TokenReport.Verdict.Danger, report.verdict)
        assertEquals(listOf(TokenFinding.NotAContract), report.findings)
    }

    @Test
    fun circleTokenIsOfficialEvenWithItsPowers() {
        val report = TokenRisk.assess(
            facts(official = Asset.EURC, name = "EURC", symbol = "EURC", powers = setOf(TokenPower.Mint, TokenPower.Blacklist, TokenPower.Pause), upgradeable = true, owner = true),
        )
        assertEquals(TokenReport.Verdict.Official, report.verdict)
        // Its own name isn't held against it.
        assertFalse(TokenFinding.ImitatesCircle in report.findings)
        assertTrue(TokenFinding.CanBlockAddresses in report.findings)
    }

    // --- Inspector over a fake chain ---

    private class Chain(
        val codes: Map<EvmAddress, ByteArray>,
        val slots: Map<Pair<EvmAddress, String>, EvmAddress> = emptyMap(),
        val owner: EvmAddress? = null,
        val name: String = "Moon Token",
        val symbol: String = "MOON",
        val balances: Map<EvmAddress, BigInteger> = emptyMap(),
        val transfer: (from: EvmAddress?) -> ByteArray = { Abi.word(true) },
        /** Thrown instead of answering a call with this selector. */
        val failing: MutableMap<String, ChainException> = HashMap(),
    ) : FakeChainRpc() {
        val transfersFrom = ArrayList<EvmAddress?>()

        override suspend fun code(address: EvmAddress) = codes[address] ?: ByteArray(0)

        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray =
            slots[address to Hex.encode(slot)]?.let(Abi::word) ?: ByteArray(32)

        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
            failing[Abi.selector(data)]?.let { throw it } ?: when (Abi.selector(data)) {
                "0x18160ddd" -> Abi.word(BigInteger.valueOf(1_000_000))
                Erc20.BALANCE_OF -> Abi.word(balances[Abi.address(Abi.argument(data, 0))] ?: BigInteger.ZERO)
                "0x06fdde03" -> abiString(name)
                Erc20.SYMBOL -> abiString(symbol)
                "0x8da5cb5b" -> owner?.let(Abi::word) ?: throw ChainException("execution reverted", rejectedByNode = true, revertData = ByteArray(0))
                Erc20.TRANSFER -> { transfersFrom += from; transfer(from) }
                else -> throw ChainException("execution reverted", rejectedByNode = true, revertData = ByteArray(0))
            }
    }

    private class Explorer(val holders: List<TokenHolder> = emptyList(), val verified: Boolean = true, val down: Boolean = false) : ExplorerApi {
        override suspend fun approvalEvents(owner: EvmAddress) = error("unused")
        override suspend fun contractName(address: EvmAddress) = error("unused")
        override suspend fun transactions(address: EvmAddress) = error("unused")
        override suspend fun tokenTransfers(address: EvmAddress) = error("unused")
        override suspend fun tokenHolders(token: EvmAddress) = if (down) throw ChainException("Explorer is busy (HTTP 429)", rateLimited = true) else holders
        override suspend fun isVerified(contract: EvmAddress) = if (down) throw ChainException("Explorer is busy (HTTP 429)", rateLimited = true) else verified
        override suspend fun tokenBalances(owner: EvmAddress): List<app.gallium.wallet.core.chain.ExplorerTokenBalance> = error("unused")
    }

    private fun inspector(chain: Chain, explorer: ExplorerApi = Explorer()) = TokenInspector(ArcNetwork.TESTNET, chain, explorer)

    @Test
    fun proxyIsFollowedToItsImplementation() = runTest {
        val proxyCode = code("upgradeTo(address)")
        val chain = Chain(
            codes = mapOf(TOKEN to proxyCode, IMPL to code("transfer(address,uint256)", "mint(address,uint256)")),
            slots = mapOf((TOKEN to EIP1967) to IMPL),
            owner = OWNER,
            balances = mapOf(HOLDER to BigInteger.TEN),
        )
        val report = inspector(chain, Explorer(listOf(TokenHolder(HOLDER, false, BigInteger.TEN)))).inspect(TOKEN)
        assertEquals(TokenReport.Verdict.Caution, report.verdict)
        assertEquals(listOf(TokenFinding.CanMint, TokenFinding.Upgradeable, TokenFinding.HasOwner), report.findings)
        assertEquals("Moon Token", report.name)
    }

    @Test
    fun circleProxySlotIsRecognised() = runTest {
        val zos = "0x7050c9e0f4ca769c69bd3a8ef740bc37934f8e2c036e5a723fd8ee048ed3f8c3"
        val chain = Chain(
            codes = mapOf(TOKEN to code("admin()"), IMPL to code("blacklist(address)")),
            slots = mapOf((TOKEN to zos) to IMPL),
        )
        val report = inspector(chain).inspect(TOKEN)
        assertTrue(TokenFinding.Upgradeable in report.findings)
        assertTrue(TokenFinding.CanBlockAddresses in report.findings)
    }

    @Test
    fun renouncedOwnerIsNoOwner() = runTest {
        val chain = Chain(codes = mapOf(TOKEN to code("transfer(address,uint256)")), owner = EvmAddress.fromAnyCase("0x" + "00".repeat(20)))
        val report = inspector(chain, Explorer(listOf(TokenHolder(HOLDER, false, BigInteger.ONE)))).inspect(TOKEN)
        assertEquals(TokenReport.Verdict.NoRedFlags, report.verdict)
    }

    @Test
    fun theAskingWalletIsTestedFirstAndContractsAreSkipped() = runTest {
        val pool = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
        val chain = Chain(codes = mapOf(TOKEN to code("transfer(address,uint256)")), balances = mapOf(ME to BigInteger.ONE))
        inspector(chain, Explorer(listOf(TokenHolder(pool, true, BigInteger.TEN), TokenHolder(HOLDER, false, BigInteger.ONE)))).inspect(TOKEN, holder = ME)
        assertEquals(listOf<EvmAddress?>(ME, HOLDER), chain.transfersFrom)
    }

    @Test
    fun revertingTransferIsAHoneypot() = runTest {
        val chain = Chain(
            codes = mapOf(TOKEN to code("transfer(address,uint256)")),
            transfer = { throw ChainException("RPC error in eth_call: execution reverted", rejectedByNode = true) },
        )
        val report = inspector(chain, Explorer(listOf(TokenHolder(HOLDER, false, BigInteger.ONE)))).inspect(TOKEN)
        assertEquals(TokenReport.Verdict.Danger, report.verdict)
        assertEquals(TokenFinding.TransferBlocked, report.findings.first())
    }

    @Test
    fun transferReturningFalseIsAHoneypot() = runTest {
        val chain = Chain(codes = mapOf(TOKEN to code("transfer(address,uint256)")), transfer = { Abi.word(false) })
        val report = inspector(chain, Explorer(listOf(TokenHolder(HOLDER, false, BigInteger.ONE)))).inspect(TOKEN)
        assertTrue(TokenFinding.TransferBlocked in report.findings)
    }

    @Test
    fun nodeRefusingTheSenderIsNotAHoneypot() = runTest {
        val chain = Chain(
            codes = mapOf(TOKEN to code("transfer(address,uint256)")),
            transfer = { throw ChainException("RPC error in eth_call: Blocked address", rejectedByNode = true) },
        )
        val report = inspector(chain, Explorer(listOf(TokenHolder(HOLDER, false, BigInteger.ONE)))).inspect(TOKEN)
        assertEquals(listOf(TokenFinding.TransferUnchecked), report.findings)
    }

    @Test
    fun busyExplorerOnlyMakesTheReportLessComplete() = runTest {
        val chain = Chain(codes = mapOf(TOKEN to code("transfer(address,uint256)")))
        val report = inspector(chain, Explorer(down = true)).inspect(TOKEN)
        assertEquals(TokenReport.Verdict.NoRedFlags, report.verdict)
        assertEquals(listOf(TokenFinding.TransferUnchecked), report.findings)
    }

    @Test
    fun aProxyBehindAProxyIsFollowed() = runTest {
        val chain = Chain(
            codes = mapOf(TOKEN to code("upgradeTo(address)"), IMPL to DELEGATES, IMPL2 to code("transfer(address,uint256)", "mint(address,uint256)")),
            slots = mapOf((TOKEN to EIP1967) to IMPL, (TOKEN to ZOS) to IMPL2),
        )
        val report = inspector(chain).inspect(TOKEN)
        assertTrue(TokenFinding.CanMint in report.findings)
        assertTrue(TokenFinding.Upgradeable in report.findings)
        assertFalse(TokenFinding.HiddenCode in report.findings)
    }

    @Test
    fun aCloneOfAProxyIsFollowed() = runTest {
        val chain = Chain(
            codes = mapOf(TOKEN to clone(IMPL), IMPL to DELEGATES, IMPL2 to code("transfer(address,uint256)", "blacklist(address)")),
            slots = mapOf((TOKEN to EIP1967) to IMPL2),
        )
        val report = inspector(chain).inspect(TOKEN)
        assertTrue(TokenFinding.CanBlockAddresses in report.findings)
        assertFalse(TokenFinding.HiddenCode in report.findings)
    }

    @Test
    fun codeThatCannotBeFoundIsNeverNoRedFlags() = runTest {
        val cases = listOf(
            // Delegates to somewhere the check doesn't know about.
            Chain(codes = mapOf(TOKEN to DELEGATES)),
            // The slot names an address without code.
            Chain(codes = mapOf(TOKEN to DELEGATES), slots = mapOf((TOKEN to EIP1967) to IMPL)),
            // Clones of clones, deeper than the check follows.
            Chain(codes = mapOf(TOKEN to clone(IMPL), IMPL to clone(IMPL2), IMPL2 to clone(HOLDER), HOLDER to clone(ME), ME to code("transfer(address,uint256)"))),
            // Two clones pointing at each other.
            Chain(codes = mapOf(TOKEN to clone(IMPL), IMPL to clone(TOKEN))),
        )
        for (chain in cases) {
            val report = inspector(chain).inspect(TOKEN)
            assertEquals(TokenReport.Verdict.Caution, report.verdict)
            assertTrue(TokenFinding.HiddenCode in report.findings)
        }
    }

    @Test
    fun aNodeErrorIsNotAnAnswerAndIsNotCached() = runTest {
        val chain = Chain(codes = mapOf(TOKEN to code("transfer(address,uint256)")))
        chain.failing["0x8da5cb5b"] = ChainException("RPC error in eth_call: internal error", rejectedByNode = true)
        val inspector = inspector(chain)
        val first = inspector.inspect(TOKEN, nowMillis = 0)
        assertEquals(TokenReport.Verdict.Caution, first.verdict)
        assertTrue(TokenFinding.CheckIncomplete in first.findings)

        chain.failing.clear()
        assertEquals(TokenReport.Verdict.NoRedFlags, inspector.inspect(TOKEN, nowMillis = 1_000).verdict)
    }

    @Test
    fun aNodeErrorDoesNotMakeATokenNotAToken() = runTest {
        val chain = Chain(codes = mapOf(TOKEN to code("transfer(address,uint256)")))
        chain.failing["0x18160ddd"] = ChainException("RPC error in eth_call: rate limit exceeded", rejectedByNode = true)
        val report = inspector(chain).inspect(TOKEN)
        assertFalse(TokenFinding.NotAToken in report.findings)
        assertTrue(TokenFinding.CheckIncomplete in report.findings)
    }

    @Test
    fun aTransferTestTheNodeFailedIsTriedAgain() = runTest {
        var down = true
        val chain = Chain(
            codes = mapOf(TOKEN to code("transfer(address,uint256)")),
            transfer = { if (down) throw ChainException("RPC error in eth_call: internal error", rejectedByNode = true) else Abi.word(true) },
        )
        val inspector = inspector(chain, Explorer(listOf(TokenHolder(HOLDER, false, BigInteger.ONE))))
        assertEquals(listOf(TokenFinding.TransferUnchecked), inspector.inspect(TOKEN, nowMillis = 0).findings)

        down = false
        assertEquals(emptyList<TokenFinding>(), inspector.inspect(TOKEN, nowMillis = 1_000).findings)
    }

    @Test
    fun walletAddressHasNoCode() = runTest {
        val report = inspector(Chain(codes = emptyMap())).inspect(TOKEN)
        assertEquals(listOf(TokenFinding.NotAContract), report.findings)
    }

    @Test
    fun reportsAreCachedForAFewMinutes() = runTest {
        val chain = Chain(codes = mapOf(TOKEN to code("transfer(address,uint256)")))
        val inspector = inspector(chain)
        inspector.inspect(TOKEN, nowMillis = 0)
        val callsBefore = chain.transfersFrom.size
        inspector.inspect(TOKEN, nowMillis = 60_000)
        assertEquals(callsBefore, chain.transfersFrom.size)
    }

    private companion object {
        val TOKEN = EvmAddress("0x4F3b8005d6b3F4994a791D971bcD153E114D20c2")
        val IMPL = EvmAddress("0x8626f6940E2eb28930eFb4CeF49B2d1F2C9C1199")
        val OWNER = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
        val HOLDER = EvmAddress("0x3C44CdDdB6a900fa2b585dd299e03d12FA4293BC")
        val ME = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
        const val EIP1967 = "0x360894a13ba1a3210667c828492db98dca3e2076cc3735a920a3ca505d382bbc"

        val IMPL2 = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
        const val ZOS = "0x7050c9e0f4ca769c69bd3a8ef740bc37934f8e2c036e5a723fd8ee048ed3f8c3"

        /** Code that only passes calls on: it has a DELEGATECALL and no transfer() of its own. */
        val DELEGATES = byteArrayOf(0x36, 0xf4.toByte())

        /** An EIP-1167 clone of [target]. */
        fun clone(target: EvmAddress): ByteArray =
            Hex.decode("0x363d3d373d3d3d363d73" + target.checksummed.drop(2).lowercase() + "5af43d82803e903d91602b57fd5bf3")

        /** Bytecode that PUSH4es the selectors of [signatures] (enough for the scanner). */
        fun code(vararg signatures: String): ByteArray =
            signatures.fold(ByteArray(0)) { acc, s -> acc + byteArrayOf(0x63) + Hex.decode(Bytecode.selector(s)) + byteArrayOf(0x14) }

        fun abiString(text: String): ByteArray {
            val bytes = text.encodeToByteArray()
            return Abi.word(BigInteger.valueOf(32)) + Abi.word(BigInteger.valueOf(bytes.size.toLong())) + bytes.copyOf(32)
        }
    }
}
