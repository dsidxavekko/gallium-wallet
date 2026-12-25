package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ExplorerAndScannerTest {

    private val server = MockWebServer()
    private lateinit var api: ArcscanApi
    private val owner = EvmAddress("0xE8DF59a37373608a64E77b94B1979dacb8ff8A33")
    private val spender = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")
    private val other = EvmAddress("0xC5567a5E3370d4DBfB0540025078e283e36A363d")

    @Before
    fun start() {
        server.start()
        api = ArcscanApi(OkHttpClient(), server.url("/").toString().trimEnd('/'))
    }

    @After
    fun stop() = server.close()

    private fun reply(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun topic(address: EvmAddress) = Hex.encode(Abi.word(address))

    private fun log(spender: EvmAddress, tx: String, block: String, extraTopic: Boolean = false) = """
        {"address":"0x3600000000000000000000000000000000000000","blockNumber":"$block","logIndex":"0x1",
         "transactionHash":"$tx","timeStamp":"0x6720a000","data":"0x${"00".repeat(31)}05",
         "topics":["${Erc20.APPROVAL_TOPIC}","${topic(owner)}","${topic(spender)}"${if (extraTopic) ",\"0x01\"" else ""}]}
    """.trimIndent()

    @Test
    fun sendsNoAuthorizationHeaderWithoutAKey() = runTest {
        reply("""{"status":"0","message":"No logs found","result":[]}""")
        api.approvalEvents(owner)
        assertNull(server.takeRequest().headers["Authorization"])
    }

    @Test
    fun readsApprovalEventsAndSkipsNftApprovals() = runTest {
        reply("""{"status":"1","message":"OK","result":[${log(spender, "0xaa", "0x10")},${log(other, "0xbb", "0x11", extraTopic = true)}]}""")
        val events = api.approvalEvents(owner)
        assertEquals(1, events.size)
        assertEquals(spender, events[0].spender)
        assertEquals(Usdc.ERC20_ADDRESS, events[0].token)
        assertEquals(16L, events[0].blockNumber)
        assertEquals(0x6720a000L, events[0].timestamp)

        val url = server.takeRequest().url
        assertEquals("getLogs", url.queryParameter("action"))
        assertEquals(topic(owner), url.queryParameter("topic1"))
    }

    @Test
    fun noLogs() = runTest {
        reply("""{"status":"0","message":"No logs found","result":[]}""")
        assertTrue(api.approvalEvents(owner).isEmpty())
    }

    @Test
    fun proxyNameComesFromItsImplementation() = runTest {
        reply("""{"is_contract":true,"name":"TransparentUpgradeableProxy","implementations":[{"address_hash":"0x1","name":"BridgingKitContract"}]}""")
        reply("""{"is_contract":true,"name":"XyloRouter","implementations":[]}""")
        reply("""{"is_contract":false,"name":null}""")
        reply("""not found""", code = 404)
        assertEquals("BridgingKitContract", api.contractName(other))
        assertEquals("XyloRouter", api.contractName(spender))
        assertNull(api.contractName(owner))
        assertNull(api.contractName(owner))
    }

    @Test
    fun aPageWithoutItemsIsAnErrorNotAnEmptyHistory() = runTest {
        val calls = listOf<suspend () -> Any>(
            { api.transactions(owner) }, { api.sentTransactions(owner) }, { api.tokenTransfers(owner) }, { api.tokenHolders(other) },
        )
        for (call in calls) for (body in listOf("{}", """{"items":null}""")) {
            reply(body)
            assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { call() } }
        }
        reply("""{"items":[]}""")
        assertTrue(api.transactions(owner).isEmpty())
    }

    @Test
    fun approvalsOfOneTransactionWithoutALogIndexAreAllKept() = runTest {
        val a = log(spender, "0xaa", "0x10").replace("\"logIndex\":\"0x1\",", "")
        val b = log(other, "0xaa", "0x10").replace("\"logIndex\":\"0x1\",", "")
        reply("""{"status":"1","message":"OK","result":[$a,$b,$a]}""")
        assertEquals(listOf(spender, other), api.approvalLog(owner).events.map { it.spender })
    }

    @Test
    fun anApprovalSaysWhereItCameFrom() = runTest {
        val hash = "0x" + "aa".repeat(32)
        reply("""{"status":"1","message":"OK","result":[${log(spender, hash, "0x10").replace("\"logIndex\"", "\"transactionIndex\":\"0x2\",\"logIndex\"")}]}""")
        val event = api.approvalLog(owner).events.single()
        assertEquals(hash, event.transactionHash)
        assertEquals(2, event.transactionIndex)
        assertEquals(BigInteger.valueOf(5), event.amount)
    }

    /** A signed ethers.js transaction (NoteRecipientsTest has the same one) of the wallet [signer]. */
    private val signer = EvmAddress("0x19E7E376E7C213B7E7e7e46cc70A5dD086DAff2A")
    private val signedBySigner = app.gallium.wallet.core.crypto.SignedTransactionFields(
        type = 2, chainId = BigInteger.valueOf(5042002), nonce = BigInteger.valueOf(7),
        maxPriorityFeePerGas = BigInteger.valueOf(5_000_000_000), maxFeePerGas = BigInteger.valueOf(45_000_000_000), gasPrice = null,
        gasLimit = BigInteger.valueOf(25000), to = Hex.decode("0x1563915e194d8cfba1943570603f7606a3115508"),
        value = BigInteger("500000000000000000"), data = Hex.decode("0x474e01deadbeef"), hasAccessList = false, v = BigInteger.ZERO,
        r = BigInteger("dbee9f91dca70d20e0087560e0dd49210736817814348915d69a331f512ccc51", 16),
        s = BigInteger("342391ed57bdc585ecd7c25a457416181b39cd76198e630ee0c570325854ba56", 16),
    )

    /** Whether the report on [wallet] is complete when a stranger's token with [event] reverts `allowance()`. */
    private suspend fun completeWithReverting(
        wallet: EvmAddress,
        event: ApprovalEvent,
        byHash: () -> app.gallium.wallet.core.crypto.SignedTransactionFields? = { signedBySigner },
        byPlace: app.gallium.wallet.core.crypto.SignedTransactionFields? = null,
    ): Boolean {
        val rpc = object : FakeChainRpc() {
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
                throw ChainException("RPC error in eth_call: execution reverted", rejectedByNode = true, rpcCode = 3)
            override suspend fun signedTransaction(hash: String) = byHash()
            override suspend fun signedTransactionAt(block: Long, index: Int) = byPlace
        }
        val report = AllowanceScanner(explorerOf(listOf(event)), rpc, TokenReader(rpc)).scanReport(wallet)
        assertTrue(report.allowances.isEmpty())
        assertTrue(report.circleComplete)
        return report.complete
    }

    @Test
    fun aRevertingTokenTheWalletItselfApprovedIsNotTakenForNoPermission() = runTest {
        val approval = ApprovalEvent(other, spender, 1, 1, BigInteger.TEN, "0x" + "aa".repeat(32), 2)
        assertFalse(completeWithReverting(signer, approval))
        // The node forgot the hash but still has the block.
        assertFalse(completeWithReverting(signer, approval, byHash = { null }, byPlace = signedBySigner))
        // It couldn't be asked: unknown is not "no permission".
        assertFalse(completeWithReverting(signer, approval, byHash = { throw ChainException("offline") }))
        // An airdropped contract names the wallet, but the wallet didn't sign that transaction.
        assertTrue(completeWithReverting(owner, approval))
        // The wallet took the permission back.
        assertTrue(completeWithReverting(signer, approval.copy(amount = BigInteger.ZERO)))
    }


    @Test
    fun theNextPageIsAskedForWithTheExplorersOwnWords() = runTest {
        reply("""{"items":[],"next_page_params":{"block_number":35797248,"index":26,"inserted_at":"2026-12-25T09:43:51.765149Z","gone":null}}""")
        val next = api.transactionsPage(owner, sentOnly = true, cursor = null).next
        reply("""{"items":[],"next_page_params":null}""")
        assertNull(api.transactionsPage(owner, sentOnly = true, cursor = next).next)
        assertEquals("filter=from", server.takeRequest().url.query)
        val url = server.takeRequest().url
        assertEquals("from", url.queryParameter("filter"))
        assertEquals("35797248", url.queryParameter("block_number"))
        assertEquals("26", url.queryParameter("index"))
        assertEquals("2026-12-25T09:43:51.765149Z", url.queryParameter("inserted_at"))
        assertEquals(4, url.querySize)
    }

    /** The words come from outside and go into an address the app opens: anything odd ends the list instead. */
    @Test
    fun strangeNextPagesAreNotFollowed() = runTest {
        for (params in listOf("[]", "{}", "5", """{"A&b":1}""", """{"index":"${"9".repeat(81)}"}""", "{" + (1..13).joinToString { """"${"a".repeat(it)}":1""" } + "}")) {
            reply("""{"items":[],"next_page_params":$params}""")
            assertNull(params, api.tokenTransfersPage(owner, cursor = null).next)
        }
        // A value can't add a parameter of its own.
        reply("""{"items":[],"next_page_params":{"index":"1&filter=to"}}""")
        assertEquals("index=1%26filter%3Dto", api.tokenTransfersPage(owner, cursor = null).next)
    }

    /** Explorer says two permissions existed; the token says only one is still live. */
    @Test
    fun scannerKeepsOnlyLivePermissions() = runTest {
        val explorer = object : ExplorerApi {
            override suspend fun approvalEvents(owner: EvmAddress) = listOf(
                ApprovalEvent(Usdc.ERC20_ADDRESS, spender, 1, 100),
                ApprovalEvent(Usdc.ERC20_ADDRESS, spender, 2, 200),
                ApprovalEvent(Usdc.ERC20_ADDRESS, other, 3, 300),
            )
            override suspend fun contractName(address: EvmAddress) = if (address == spender) "XyloRouter" else null
            override suspend fun transactions(address: EvmAddress) = emptyList<ExplorerTx>()
            override suspend fun tokenTransfers(address: EvmAddress) = emptyList<ExplorerTokenTransfer>()
            override suspend fun tokenHolders(token: EvmAddress): List<app.gallium.wallet.core.chain.TokenHolder> = error("unused")
            override suspend fun isVerified(contract: EvmAddress): Boolean = error("unused")
            override suspend fun tokenBalances(owner: EvmAddress): List<app.gallium.wallet.core.chain.ExplorerTokenBalance> = error("unused")
        }
        val rpc = object : FakeChainRpc() {
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
                when (Abi.selector(data)) {
                    Erc20.ALLOWANCE -> if (Abi.address(Abi.argument(data, 1)) == spender) Abi.word(Abi.MAX_UINT256) else Abi.word(BigInteger.ZERO)
                    Erc20.SYMBOL -> Hex.decode("0x" + "00".repeat(31) + "20" + "00".repeat(31) + "04" + "55534443" + "00".repeat(28))
                    Erc20.DECIMALS -> Abi.word(BigInteger.valueOf(6))
                    else -> ByteArray(0)
                }
        }
        val found = AllowanceScanner(explorer, rpc, TokenReader(rpc)).scan(owner)
        assertEquals(1, found.size)
        val allowance = found.single()
        assertEquals(spender, allowance.spender)
        assertEquals("XyloRouter", allowance.spenderName)
        assertEquals(TokenInfo("USDC", 6), allowance.tokenInfo)
        assertEquals(200L, allowance.lastApprovedAt)
        assertTrue(allowance.unlimited)
        assertEquals(Asset.USDC, allowance.official)
    }

    /** Any contract can emit Approval(owner = this wallet) and call itself "USDC": it is not Circle's token. */
    @Test
    fun aStrangerTokenCallingItselfUsdcIsNotOfficial() = runTest {
        val fake = EvmAddress.fromAnyCase("0x4f3b7c2ce5d1a52a6e6a0dd1e1b1f2c2c0a320c2")
        val explorer = object : ExplorerApi {
            override suspend fun approvalEvents(owner: EvmAddress) = listOf(
                ApprovalEvent(fake, spender, 1, 900),
                ApprovalEvent(Usdc.ERC20_ADDRESS, other, 2, 100),
            )
            override suspend fun contractName(address: EvmAddress) = null
            override suspend fun transactions(address: EvmAddress) = emptyList<ExplorerTx>()
            override suspend fun tokenTransfers(address: EvmAddress) = emptyList<ExplorerTokenTransfer>()
            override suspend fun tokenHolders(token: EvmAddress): List<app.gallium.wallet.core.chain.TokenHolder> = error("unused")
            override suspend fun isVerified(contract: EvmAddress): Boolean = error("unused")
            override suspend fun tokenBalances(owner: EvmAddress): List<app.gallium.wallet.core.chain.ExplorerTokenBalance> = error("unused")
        }
        val rpc = object : FakeChainRpc() {
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
                when (Abi.selector(data)) {
                    // The fake claims an unlimited permission; the real USDC one is limited.
                    Erc20.ALLOWANCE -> Abi.word(if (to == fake) Abi.MAX_UINT256 else BigInteger.valueOf(5_000_000))
                    Erc20.SYMBOL -> Hex.decode("0x" + "00".repeat(31) + "20" + "00".repeat(31) + "04" + "55534443" + "00".repeat(28))
                    Erc20.DECIMALS -> Abi.word(BigInteger.valueOf(6))
                    else -> ByteArray(0)
                }
        }
        val found = AllowanceScanner(explorer, rpc, TokenReader(rpc)).scan(owner)
        assertEquals(listOf(Usdc.ERC20_ADDRESS, fake), found.map { it.token })
        assertEquals(Asset.USDC, found[0].official)
        assertEquals(null, found[1].official)
        assertEquals("USDC", found[1].tokenInfo.symbol) // what it claims, which the screen doesn't trust
    }

    @Test
    fun aRevertReasonWithALinkIsNotShown() = runTest {
        val message = "Visit claim-usdc.xyz now".toByteArray()
        val padded = message + ByteArray(32 - message.size)
        val rpc = object : FakeChainRpc() {
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
                throw ChainException("RPC error", rejectedByNode = true, revertData = Hex.decode("0x08c379a0" + "00".repeat(31) + "20" + "00".repeat(31) + "%02x".format(message.size)) + padded)
        }
        val result = TransactionSimulator(rpc).simulate(owner, Usdc.ERC20_ADDRESS, TokenAmount.zero(18), Erc20.approve(spender, BigInteger.ZERO))
        assertEquals(DryRun.Fails(null), result.dryRun)
    }

    @Test
    fun simulatorReportsRevertReason() = runTest {
        val rpc = object : FakeChainRpc() {
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
                throw ChainException("RPC error", rejectedByNode = true, revertData = Hex.decode("0x08c379a0" + "00".repeat(31) + "20" + "00".repeat(31) + "04" + "6e6f706500000000000000000000000000000000000000000000000000000000"))
        }
        val result = TransactionSimulator(rpc).simulate(owner, Usdc.ERC20_ADDRESS, TokenAmount.zero(18), Erc20.approve(spender, BigInteger.ZERO))
        assertEquals(DryRun.Fails("nope"), result.dryRun)
        assertEquals(listOf(TxEffect.RevokesAllowance(Usdc.ERC20_ADDRESS, spender)), result.effects)
    }

    @Test
    fun connectionDroppedMidBodyThrowsChainException() = runTest {
        server.enqueue(MockResponse.Builder().body("x".repeat(64 * 1024)).onResponseBody(SocketEffect.CloseSocket()).build())
        val error = assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.transactions(owner) } }
        assertFalse(error.rejectedByNode)
        assertFalse(error.rateLimited)
    }

    @Test
    fun simulatorWithoutNetworkIsUnchecked() = runTest {
        val rpc = object : FakeChainRpc() {
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
                throw ChainException("Network error")
        }
        assertEquals(DryRun.Unchecked, TransactionSimulator(rpc).simulate(owner, spender, TokenAmount.zero(18), ByteArray(0)).dryRun)
    }

    private fun page(count: Int, block: String, firstTx: Int) = (0 until count).joinToString(",", "[", "]") {
        log(spender, "0x" + "%064x".format(firstTx + it), block)
    }

    /** A full page that repeats what was already read can't end the scan silently: the answer is marked incomplete. */
    @Test
    fun aFullPageInsideOneBlockIsReportedAsIncompleteAndTheScanGoesOn() = runTest {
        reply("""{"status":"1","message":"OK","result":${page(1000, "0x10", 0)}}""")
        reply("""{"status":"1","message":"OK","result":${page(1000, "0x10", 0)}}""")
        reply("""{"status":"1","message":"OK","result":[${log(other, "0x" + "ff".repeat(32), "0x12")}]}""")
        val log = api.approvalLog(owner)
        assertFalse(log.complete)
        assertEquals(1000 + 1, log.events.size)
        assertEquals(18L, log.events.last().blockNumber)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun anOrdinaryAnswerIsComplete() = runTest {
        reply("""{"status":"1","message":"OK","result":[${log(spender, "0xaa", "0x10")}]}""")
        assertTrue(api.approvalLog(owner).complete)
    }

    private fun strangerPairs(count: Int) = (0 until count).map {
        val spenderOf = EvmAddress.fromAnyCase("0x" + "%040x".format(it + 1))
        val tokenOf = EvmAddress.fromAnyCase("0x" + "%040x".format(0x100000 + it))
        ApprovalEvent(tokenOf, spenderOf, 1, 1000L + it)
    }

    private fun explorerOf(events: List<ApprovalEvent>, complete: Boolean = true) = object : ExplorerApi {
        override suspend fun approvalEvents(owner: EvmAddress) = events
        override suspend fun approvalLog(owner: EvmAddress) = ApprovalLog(events, complete)
        override suspend fun contractName(address: EvmAddress) = null
        override suspend fun transactions(address: EvmAddress) = emptyList<ExplorerTx>()
        override suspend fun tokenTransfers(address: EvmAddress) = emptyList<ExplorerTokenTransfer>()
        override suspend fun tokenHolders(token: EvmAddress): List<app.gallium.wallet.core.chain.TokenHolder> = error("unused")
        override suspend fun isVerified(contract: EvmAddress): Boolean = error("unused")
        override suspend fun tokenBalances(owner: EvmAddress): List<app.gallium.wallet.core.chain.ExplorerTokenBalance> = error("unused")
    }

    /** Anyone can emit Approval for any wallet: the work stays bounded, and Circle's own token is never the part left out. */
    @Test
    fun scannerLimitsTheNumberOfPairsAndChecksCirclesTokensFirst() = runTest {
        val events = strangerPairs(1_000) + ApprovalEvent(Usdc.ERC20_ADDRESS, spender, 1, 1) // the oldest of all
        var allowanceCalls = 0
        val rpc = object : FakeChainRpc() {
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
                when (Abi.selector(data)) {
                    Erc20.ALLOWANCE -> {
                        allowanceCalls++
                        Abi.word(if (to == Usdc.ERC20_ADDRESS) BigInteger.valueOf(5_000_000) else BigInteger.ZERO)
                    }
                    Erc20.SYMBOL -> Hex.decode("0x" + "00".repeat(31) + "20" + "00".repeat(31) + "04" + "55534443" + "00".repeat(28))
                    Erc20.DECIMALS -> Abi.word(BigInteger.valueOf(6))
                    else -> ByteArray(0)
                }
        }
        val report = AllowanceScanner(explorerOf(events), rpc, TokenReader(rpc)).scanReport(owner)
        assertEquals(AllowanceScanner.MAX_PAIRS, allowanceCalls)
        assertFalse(report.complete)
        assertEquals(listOf(Usdc.ERC20_ADDRESS), report.allowances.map { it.token })
    }

    @Test
    fun aReplyWithoutAListOfEventsIsAnErrorNotAnEmptyList() = runTest {
        reply("""{"status":"0","message":"Something went wrong","result":null}""")
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.approvalLog(owner) } }
    }

    @Test
    fun oneTokensApprovalsAreAskedForByItsAddress() = runTest {
        reply("""{"status":"1","message":"OK","result":[${log(spender, "0xaa", "0x10")}]}""")
        assertEquals(spender, api.tokenApprovalLog(owner, Usdc.ERC20_ADDRESS).events.single().spender)
        assertEquals(Usdc.ERC20_ADDRESS.checksummed, server.takeRequest().url.queryParameter("address"))
    }

    @Test
    fun anExplorerThatIgnoresTheTokenFilterIsNotBelieved() = runTest {
        reply("""{"status":"1","message":"OK","result":[${log(spender, "0xaa", "0x10")}]}""")
        assertThrows(ChainException::class.java) { kotlinx.coroutines.runBlocking { api.tokenApprovalLog(owner, other) } }
    }

    /** Allowances of one unit everywhere, except where [broken] says the read fails. */
    private fun allowanceRpc(broken: (EvmAddress) -> Boolean) = object : FakeChainRpc() {
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
            when (Abi.selector(data)) {
                Erc20.ALLOWANCE -> if (broken(to)) throw ChainException("offline") else Abi.word(BigInteger.ONE)
                else -> throw ChainException("offline")
            }
    }

    @Test
    fun anAllowanceThatCannotBeReadMakesTheReportIncomplete() = runTest {
        val events = strangerPairs(2) + ApprovalEvent(Usdc.ERC20_ADDRESS, spender, 1, 1)
        val rpc = allowanceRpc { it == Usdc.ERC20_ADDRESS }
        val report = AllowanceScanner(explorerOf(events), rpc, TokenReader(rpc)).scanReport(owner)
        assertEquals(2, report.allowances.size)
        assertFalse(report.complete)
        assertFalse(report.circleComplete)
    }

    @Test
    fun aBrokenStrangerTokenLeavesCirclesPartComplete() = runTest {
        val events = strangerPairs(2) + ApprovalEvent(Usdc.ERC20_ADDRESS, spender, 1, 1)
        val rpc = allowanceRpc { it != Usdc.ERC20_ADDRESS }
        val report = AllowanceScanner(explorerOf(events), rpc, TokenReader(rpc)).scanReport(owner)
        assertFalse(report.complete)
        assertTrue(report.circleComplete)
    }

    private fun revertingRpc(reverts: (EvmAddress) -> Boolean, error: ChainException) = object : FakeChainRpc() {
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
            if (reverts(to)) throw error else Abi.word(BigInteger.ONE)
    }

    @Test
    fun aStrangerTokenThatRevertsHasNoPermissionAndLeavesTheReportComplete() = runTest {
        val events = strangerPairs(2) + ApprovalEvent(Usdc.ERC20_ADDRESS, spender, 1, 1)
        val reverts = listOf(
            ChainException("RPC error in eth_call: execution reverted", rejectedByNode = true),
            ChainException("RPC error in eth_call: no", rejectedByNode = true, revertData = ByteArray(0), rpcCode = 3),
        ) + listOf("invalid opcode: INVALID", "out of gas", "stack underflow (0 <=> 1)", "stack limit reached 1024", "invalid jump destination")
            .map { ChainException("RPC error in eth_call: $it", rejectedByNode = true, rpcCode = -32000) }
        for (revert in reverts) {
            val rpc = revertingRpc({ it != Usdc.ERC20_ADDRESS }, revert)
            val report = AllowanceScanner(explorerOf(events), rpc, TokenReader(rpc)).scanReport(owner)
            assertEquals(listOf(Usdc.ERC20_ADDRESS), report.allowances.map { it.token })
            assertTrue(report.complete)
        }
    }

    @Test
    fun aRevertOfCirclesTokenOrAnotherNodeErrorLeavesTheReportIncomplete() = runTest {
        val events = strangerPairs(1) + ApprovalEvent(Usdc.ERC20_ADDRESS, spender, 1, 1)
        val revert = ChainException("RPC error in eth_call: execution reverted", rejectedByNode = true, rpcCode = 3)
        val circle = revertingRpc({ it == Usdc.ERC20_ADDRESS }, revert)
        val report = AllowanceScanner(explorerOf(events), circle, TokenReader(circle)).scanReport(owner)
        assertFalse(report.complete)
        assertFalse(report.circleComplete)

        val others = listOf(
            ChainException("RPC error in eth_call: rate limit exceeded", rejectedByNode = true, rpcCode = -32005),
            ChainException("RPC error in eth_call: internal error", rejectedByNode = true, rpcCode = -32603),
        )
        for (error in others) {
            val busy = revertingRpc({ it != Usdc.ERC20_ADDRESS }, error)
            assertFalse(AllowanceScanner(explorerOf(events), busy, TokenReader(busy)).scanReport(owner).complete)
        }
    }

    @Test
    fun aFailedReadOfCirclesTokenIsTriedOnceMore() = runTest {
        var failures = 1
        val rpc = allowanceRpc { failures-- > 0 }
        val events = listOf(ApprovalEvent(Usdc.ERC20_ADDRESS, spender, 1, 1))
        val report = AllowanceScanner(explorerOf(events), rpc, TokenReader(rpc)).scanReport(owner)
        assertTrue(report.complete)
        // The token didn't say its decimals either: Circle's are known, so one unit is not shown as a whole token.
        assertEquals(Usdc.ERC20_DECIMALS, report.allowances.single().tokenInfo.decimals)
    }

    /** The general list is cut off by strangers' events; [circle] answers when a token is asked for by address. */
    private fun spammedExplorer(circle: (EvmAddress) -> ApprovalLog) =
        object : ExplorerApi by explorerOf(strangerPairs(3), complete = false) {
            override suspend fun tokenApprovalLog(owner: EvmAddress, token: EvmAddress) = circle(token)
        }

    @Test
    fun circlesPermissionsAreFoundHoweverFullTheGeneralListIs() = runTest {
        val explorer = spammedExplorer { token ->
            val events = if (token == Usdc.ERC20_ADDRESS) listOf(ApprovalEvent(token, spender, 1, 1)) else emptyList()
            ApprovalLog(events, complete = true)
        }
        val rpc = allowanceRpc { false }
        val report = AllowanceScanner(explorer, rpc, TokenReader(rpc)).scanReport(owner)
        assertTrue(report.allowances.any { it.official == Asset.USDC })
        assertFalse(report.complete)
        assertTrue(report.circleComplete)
    }

    @Test
    fun anExplorerThatRefusesTheTokenFilterStillGivesAList() = runTest {
        val explorer = spammedExplorer { throw ChainException("Explorer HTTP 400") }
        val rpc = allowanceRpc { false }
        val report = AllowanceScanner(explorer, rpc, TokenReader(rpc)).scanReport(owner)
        assertEquals(3, report.allowances.size)
        assertFalse(report.complete)
        assertFalse(report.circleComplete)
    }

    @Test
    fun aTokenReadThatFailedIsNotRemembered() = runTest {
        var offline = true
        val rpc = object : FakeChainRpc() {
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray {
                if (offline) throw ChainException("offline")
                return Abi.word(BigInteger.valueOf(6))
            }
        }
        val reader = TokenReader(rpc)
        assertNull(reader.info(other).decimals)
        offline = false
        assertEquals(6, reader.info(other).decimals)
    }

    @Test
    fun scannerReportsWhatTheExplorerCutShort() = runTest {
        val rpc = object : FakeChainRpc() {
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray = Abi.word(BigInteger.ZERO)
        }
        assertFalse(AllowanceScanner(explorerOf(strangerPairs(3), complete = false), rpc, TokenReader(rpc)).scanReport(owner).complete)
        assertTrue(AllowanceScanner(explorerOf(strangerPairs(3)), rpc, TokenReader(rpc)).scanReport(owner).complete)
    }

    @Test
    fun aSlowNodeEndsTheScanAtTheDeadlineWithWhatItHas() = runTest {
        val rpc = object : FakeChainRpc() {
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray {
                kotlinx.coroutines.delay(10 * 60_000L)
                return Abi.word(BigInteger.ZERO)
            }
        }
        val report = AllowanceScanner(explorerOf(strangerPairs(3)), rpc, TokenReader(rpc)).scanReport(owner)
        assertFalse(report.complete)
        assertTrue(report.allowances.isEmpty())
    }

    /** A reply that isn't exactly one 32-byte word is not an amount. */
    @Test
    fun anAllowanceAnswerOfTheWrongSizeIsIgnored() = runTest {
        val rpc = object : FakeChainRpc() {
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
                ByteArray(40) { 1 }
        }
        val report = AllowanceScanner(explorerOf(listOf(ApprovalEvent(Usdc.ERC20_ADDRESS, spender, 1, 1))), rpc, TokenReader(rpc)).scanReport(owner)
        assertTrue(report.allowances.isEmpty())

        // From a stranger's token it is no permission at all; from Circle's it was not read.
        assertFalse(report.complete)
        for (size in listOf(0, 40)) {
            val odd = object : FakeChainRpc() {
                override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray =
                    ByteArray(size) { 1 }
            }
            val strangers = AllowanceScanner(explorerOf(strangerPairs(2)), odd, TokenReader(odd)).scanReport(owner)
            assertTrue(strangers.allowances.isEmpty())
            assertTrue(strangers.complete)
        }
    }
}

/** A ChainRpc where every method fails unless a test overrides it. */
internal open class FakeChainRpc : ChainRpc {
    override val network = ArcNetwork.TESTNET
    override suspend fun nativeBalance(address: EvmAddress): TokenAmount = error("unused")
    override suspend fun gasPrice(): BigInteger = error("unused")
    override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = error("unused")
    override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray = error("unused")
    override suspend fun feeSuggestion(): FeeSuggestion = error("unused")
    override suspend fun nonce(address: EvmAddress): BigInteger = error("unused")
    override suspend fun sendRawTransaction(raw: ByteArray): String = error("unused")
    override suspend fun receiptStatus(hash: String): ReceiptStatus? = error("unused")
    override suspend fun code(address: EvmAddress): ByteArray = error("unused")
    override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
}
