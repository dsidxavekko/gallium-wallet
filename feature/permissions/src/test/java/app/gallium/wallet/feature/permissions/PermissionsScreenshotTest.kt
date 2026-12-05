package app.gallium.wallet.feature.permissions

import app.gallium.wallet.core.chain.Abi
import app.gallium.wallet.core.chain.AddressRisk
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.DryRun
import app.gallium.wallet.core.chain.Erc20
import app.gallium.wallet.core.chain.RiskLevel
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.Simulation
import app.gallium.wallet.core.chain.TokenAllowance
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TokenInfo
import app.gallium.wallet.core.chain.TransactionPreview
import app.gallium.wallet.core.chain.TransactionQuote
import app.gallium.wallet.core.chain.TxEffect
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.captureThemes
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class PermissionsScreenshotTest {

    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val router = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")
    private val bridge = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val usdcInfo = TokenInfo("USDC", 6)

    // Noon UTC on Oct 31, 2026: the same date in any CI time zone.
    private val given = 1_793_448_000L

    private val unlimited = TokenAllowance(Usdc.ERC20_ADDRESS, usdcInfo, router, "XyloRouter", Abi.MAX_UINT256, given, Asset.USDC)
    private val limited = TokenAllowance(Usdc.ERC20_ADDRESS, usdcInfo, bridge, null, BigInteger.valueOf(50_000_000), given, Asset.USDC)

    /** A stranger's contract that calls itself "USDC" and claims an unlimited permission. */
    private val foreign = TokenAllowance(
        EvmAddress.fromAnyCase("0x4f3b7c2ce5d1a52a6e6a0dd1e1b1f2c2c0a320c2"),
        usdcInfo, router, null, Abi.MAX_UINT256, given,
    )

    @Test
    fun list() = captureThemes("permissions_list") {
        PermissionList(PermissionsState.Loaded(listOf(unlimited, limited, foreign)), onRemove = {})
    }

    @Test
    fun removed() = captureThemes("permissions_removed") {
        PermissionList(PermissionsState.Loaded(emptyList(), notice = Notice.Removed), onRemove = {})
    }

    private val vault = EvmAddress("0x3C44CdDdB6a900fa2b585dd299e03d12FA4293BC")
    private val pool = EvmAddress("0x90F79bf6EB2c4f870365E785982E1f101E93b906")

    private fun permission(spender: EvmAddress, name: String?) =
        TokenAllowance(Usdc.ERC20_ADDRESS, usdcInfo, spender, name, Abi.MAX_UINT256, given, Asset.USDC)

    /** Before a check, while it runs, and after it failed. */
    @Test
    fun checkStates() = captureThemes("permissions_check_states") {
        PermissionList(
            PermissionsState.Loaded(listOf(permission(router, "XyloRouter"), permission(bridge, null), permission(vault, "Vault"))),
            onRemove = {},
            appChecks = mapOf(bridge to AppCheck.Checking, vault to AppCheck.Failed),
        )
    }

    /** Each colour: green with the app's own words (no server text), yellow and red with the server's. */
    @Test
    fun checkResults() = captureThemes("permissions_check_results") {
        PermissionList(
            PermissionsState.Loaded(listOf(permission(router, "XyloRouter"), permission(bridge, null), permission(pool, "Pool"))),
            onRemove = {},
            appChecks = mapOf(
                router to AppCheck.Done(AddressRisk(RiskLevel.Green, null)),
                bridge to AppCheck.Done(
                    AddressRisk(RiskLevel.Yellow, "The code of this app is not published. If you don't recognise this app, remove the permission."),
                ),
                pool to AppCheck.Done(AddressRisk(RiskLevel.Red, "This address is on a list of known scams. Remove the permission.")),
            ),
        )
    }

    @Test
    fun confirm() {
        val quote = TransactionQuote(
            chainId = 5042002,
            from = owner,
            to = Usdc.ERC20_ADDRESS,
            value = TokenAmount.zero(Usdc.NATIVE_DECIMALS),
            data = Erc20.approve(router, BigInteger.ZERO),
            nonce = BigInteger.ONE,
            gasLimit = BigInteger.valueOf(40_000),
            fees = FeeSuggestion(BigInteger.valueOf(20_000_000_000), BigInteger.ONE),
        )
        val preview = TransactionPreview(
            simulation = Simulation(listOf(TxEffect.RevokesAllowance(Usdc.ERC20_ADDRESS, router)), DryRun.Succeeds),
            fee = quote.expectedFee,
            tokens = mapOf(Usdc.ERC20_ADDRESS to usdcInfo),
            names = mapOf(router to "XyloRouter"),
        )
        captureThemes("permissions_confirm") {
            ConfirmRemoval(PermissionsState.Confirm(unlimited, quote, preview), owner, onConfirm = {})
        }
    }
}
