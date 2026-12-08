package app.gallium.wallet.feature.swap

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.DollarFormat
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.chain.swap.RateCheck
import app.gallium.wallet.core.chain.swap.SwapPlan
import app.gallium.wallet.core.chain.swap.SwapStep as PlanStep
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.DetailRow
import app.gallium.wallet.core.ui.DetailRows
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.Spinner
import app.gallium.wallet.core.ui.TermIds
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.ResultHeader
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.amount.AmountDisplay
import app.gallium.wallet.core.ui.amount.AmountKeys
import app.gallium.wallet.core.ui.amount.AssetChoice
import app.gallium.wallet.core.ui.groupTileColor
import app.gallium.wallet.core.ui.motion.StepMotion
import app.gallium.wallet.core.ui.motion.StepTransition
import app.gallium.wallet.core.ui.pin.NumberPad
import app.gallium.wallet.core.ui.pin.PinApproval
import app.gallium.wallet.core.ui.rememberBiometricAuthenticator
import java.math.BigDecimal
import java.math.RoundingMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwapScreen(onClose: () -> Unit, viewModel: SwapViewModel = hiltViewModel()) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val approvalState by viewModel.approval.state.collectAsStateWithLifecycle()
    val back = { if (!viewModel.onBack()) onClose() }
    // Always on: Back first closes the PIN pad or returns to the amount; while swapping it closes the screen and the
    // swap carries on.
    BackHandler { back() }

    val authenticator = rememberBiometricAuthenticator(
        title = stringResource(R.string.swap_biometrics_title),
        cancelLabel = stringResource(R.string.swap_biometrics_cancel),
        confirmPayment = true,
    )
    val approval = viewModel.approval
    val approve: () -> Unit = {
        if (approval.biometricsEnabled) {
            approval.biometricCipher()?.let { cipher ->
                authenticator.authenticate(cipher, approval::onBiometricAuthenticated, onCancel = {}, onUsePin = approval::startPin)
            }
        } else {
            approval.startPin()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    if (step !is SwapStep.Done) {
                        IconButton(onClick = back) {
                            Icon(
                                painter = painterResource(CoreUiR.drawable.ic_arrow_back),
                                contentDescription = stringResource(CoreUiR.string.navigate_back),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            val screen: Any = approvalState as? SigningApproval.State.Pin ?: step
            StepTransition(screen, key = ::swapKey, motion = ::swapMotion) { current ->
                if (current is SigningApproval.State.Pin) {
                    PinApproval(
                        title = stringResource(R.string.swap_pin_title),
                        entered = current.entered,
                        length = PinRules.LENGTH,
                        wrongTriesLeft = (current.message as? PinCheck.Wrong)?.freeAttemptsLeft,
                        lockedOut = current.message is PinCheck.LockedOut,
                        onDigit = approval::onDigit,
                        onBackspace = approval::onBackspace,
                    )
                    return@StepTransition
                }
                when (val s = current as SwapStep) {
                    is SwapStep.Amount -> AmountStep(
                        step = s,
                        onPay = viewModel::onPaySelected,
                        onChange = viewModel::onChange,
                        onMax = viewModel::onMax,
                        onContinue = viewModel::onContinue,
                    )
                    is SwapStep.Review -> ReviewStep(
                        step = s,
                        networkName = viewModel.networkName,
                        isTestnet = viewModel.isTestnet,
                        biometrics = approval.biometricsEnabled,
                        onSwap = approve,
                        onUsePin = approval::startPin,
                    )
                    is SwapStep.Swapping -> SwappingStep(s)
                    is SwapStep.Done -> DoneStep(s, onClose)
                    is SwapStep.Failed -> FailedStep(s, onClose)
                }
            }
        }
    }
}

private fun swapKey(screen: Any): Any = if (screen is SigningApproval.State.Pin) "pin" else screen::class

private fun swapMotion(from: Any, to: Any): StepMotion = when {
    to is SwapStep.Swapping || to is SwapStep.Done || to is SwapStep.Failed -> StepMotion.Through
    swapOrder(to) >= swapOrder(from) -> StepMotion.Forward
    else -> StepMotion.Back
}

private fun swapOrder(screen: Any): Int = when (screen) {
    is SwapStep.Amount -> 0
    is SwapStep.Review -> 1
    else -> 2
}

// --- Amount ---

@Composable
internal fun AmountStep(
    step: SwapStep.Amount,
    onPay: (Asset) -> Unit,
    onChange: (String) -> Unit,
    onMax: () -> Unit,
    onContinue: () -> Unit,
) {
    StepLayout(
        bottom = {
            NumberPad(
                onKey = { onChange(AmountKeys.type(step.text, it)) },
                onBackspace = { onChange(AmountKeys.backspace(step.text)) },
                enabled = !step.working,
                decimalPoint = true,
                keyHeight = 56.dp,
            )
            Spacer(Modifier.height(8.dp))
            BigButton(
                stringResource(R.string.swap_continue),
                onContinue,
                enabled = step.balance != null && step.text.isNotBlank(),
                busy = step.working,
            )
        },
    ) {
        Text(stringResource(R.string.swap_amount_title), style = MaterialTheme.typography.headlineSmall)
        // Which one you pay with; the other is what you get.
        AssetChoice(listOf(Asset.USDC, Asset.EURC), step.pay, enabled = !step.working, onAsset = onPay)
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = groupTileColor()) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AmountDisplay(step.pay, step.text, isError = step.error != null)
                step.error?.let { error ->
                    Text(
                        stringResource(error.message()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = step.balance?.let { stringResource(R.string.swap_available, AssetFormat.balance(step.pay, it)) } ?: "…",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AssistChip(
                        onClick = onMax,
                        enabled = step.balance != null && !step.working,
                        label = { Text(stringResource(R.string.swap_max)) },
                    )
                }
            }
        }
        Text(
            stringResource(R.string.swap_you_get_asset, step.get.symbol),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun SwapError.message(): Int = when (this) {
    SwapError.NotANumber -> R.string.swap_amount_not_a_number
    SwapError.Zero -> R.string.swap_amount_zero
    SwapError.MoreThanBalance -> R.string.swap_amount_too_much
    SwapError.NotEnoughForFee -> R.string.swap_amount_fee
    SwapError.NoUsdcForFee -> R.string.swap_amount_no_usdc
    SwapError.Network -> R.string.swap_amount_network
}

// --- Review ---

@Composable
internal fun ReviewStep(
    step: SwapStep.Review,
    networkName: String,
    isTestnet: Boolean,
    biometrics: Boolean,
    onSwap: () -> Unit,
    onUsePin: () -> Unit,
) {
    val quote = step.plan.quote
    val pay = AssetFormat.amount(quote.pay, quote.amountIn)
    StepLayout(
        bottom = {
            BigButton(stringResource(R.string.swap_confirm), onSwap, enabled = step.canSwap)
            if (biometrics && step.canSwap) {
                TextButton(onClick = onUsePin, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.swap_use_pin))
                }
            }
        },
    ) {
        Text(stringResource(R.string.swap_review_title), style = MaterialTheme.typography.headlineSmall)
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.swap_you_pay), style = MaterialTheme.typography.labelLarge)
                Text(pay, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.swap_you_receive), style = MaterialTheme.typography.labelLarge)
                // Rounded down: "at least" must never promise more than the swap guarantees.
                Text(AssetFormat.balance(quote.get, quote.minOut), style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
                Text(
                    stringResource(R.string.swap_expected, AssetFormat.balance(quote.get, quote.amountOut)),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
        }
        when (val check = step.check) {
            RateCheck.Ok -> Unit
            is RateCheck.BadRate -> WarningCard(
                title = stringResource(R.string.swap_bad_rate_title),
                body = stringResource(
                    R.string.swap_bad_rate_body,
                    rate(check.poolRate) + " " + quote.get.symbol,
                    "1 " + quote.pay.symbol,
                    rate(check.fairRate) + " " + quote.get.symbol,
                ),
                extra = if (isTestnet) stringResource(R.string.swap_bad_rate_testnet) else null,
            )
            is RateCheck.BigImpact -> WarningCard(
                title = stringResource(R.string.swap_big_impact_title),
                body = stringResource(
                    R.string.swap_big_impact_body,
                    rate(check.poolRate) + " " + quote.get.symbol,
                    "1 " + quote.pay.symbol,
                    rate(check.smallSwapRate) + " " + quote.get.symbol,
                ),
            )
            RateCheck.NoReferenceRate -> WarningCard(
                title = stringResource(R.string.swap_no_rate_title),
                body = stringResource(R.string.swap_no_rate_body),
            )
        }
        ListGroup {
            DetailRows {
                DetailRow(
                    label = stringResource(R.string.swap_rate),
                    value = { Text(stringResource(R.string.swap_rate_value, quote.pay.symbol, rate(quote.rate), quote.get.symbol)) },
                    explain = TermIds.SWAP,
                )
                step.dollarsPerEuro?.let { ecb ->
                    val fair = if (quote.pay == Asset.USDC) BigDecimal.ONE.divide(ecb, java.math.MathContext.DECIMAL64) else ecb
                    DetailRow(
                        label = stringResource(R.string.swap_market_rate),
                        value = { Text(stringResource(R.string.swap_rate_value, quote.pay.symbol, rate(fair), quote.get.symbol)) },
                    )
                }
                DetailRow(
                    label = stringResource(R.string.swap_fee),
                    value = { Text(DollarFormat.fee(step.plan.feeCeiling)) },
                    note = stringResource(R.string.swap_fee_paid),
                )
                DetailRow(label = stringResource(R.string.swap_network), value = { Text(networkName) })
            }
        }
        SwapStepList(step.plan)
        val steps = step.plan.steps.size
        if (steps > 1) {
            Text(
                stringResource(R.string.swap_steps_note, steps, pay),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            stringResource(R.string.swap_slippage_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Each transaction the one approval signs, in plain words: what it allows, how much, and for how long. */
@Composable
private fun SwapStepList(plan: SwapPlan) {
    val quote = plan.quote
    // Approvals are in the pool's 6-decimal units of the asset being sold.
    fun poolAmount(units: java.math.BigInteger) = AssetFormat.amount(quote.pay, TokenAmount(units, Usdc.ERC20_DECIMALS))
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.swap_steps_title), style = MaterialTheme.typography.titleSmall)
        plan.steps.forEachIndexed { index, step ->
            val text = when (step) {
                is PlanStep.ApprovePermit2 -> stringResource(R.string.swap_step_approve_permit2, poolAmount(step.amount))
                is PlanStep.ApproveRouter -> stringResource(R.string.swap_step_approve_router, poolAmount(step.amount))
                PlanStep.Swap -> stringResource(
                    R.string.swap_step_swap,
                    AssetFormat.amount(quote.pay, quote.amountIn),
                    AssetFormat.balance(quote.get, quote.minOut),
                )
            }
            Text("${index + 1}. $text", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun WarningCard(title: String, body: String, extra: String? = null) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.errorContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            extra?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer) }
        }
    }
}

/** A price for display: 4 decimals, cut off (never rounded up into a better-looking number). */
private fun rate(value: BigDecimal): String = value.setScale(4, RoundingMode.DOWN).toPlainString()

// --- Progress and results ---

@Composable
internal fun SwappingStep(step: SwapStep.Swapping) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Spinner()
        Text(stringResource(R.string.swap_swapping), style = MaterialTheme.typography.bodyLarge)
        if (step.total > 1) {
            Text(
                stringResource(R.string.swap_swapping_step, step.step + 1, step.total),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun DoneStep(step: SwapStep.Done, onClose: () -> Unit) {
    val context = LocalContext.current
    StepLayout(
        centered = true,
        bottom = {
            BigButton(stringResource(R.string.swap_close), onClose)
            TextButton(onClick = { openUrl(context, step.explorerUrl) }) { Text(stringResource(R.string.swap_view_explorer)) }
        },
    ) {
        ResultHeader(
            icon = CoreUiR.drawable.ic_check,
            container = app.gallium.wallet.core.ui.theme.GalliumTheme.colors.successContainer,
            content = app.gallium.wallet.core.ui.theme.GalliumTheme.colors.onSuccessContainer,
            title = stringResource(R.string.swap_done_title),
        ) {
            Text(
                stringResource(R.string.swap_done_summary, AssetFormat.amount(step.pay, step.paid), AssetFormat.amount(step.get, step.got)),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
        if (!step.confirmed) {
            Text(
                stringResource(R.string.swap_done_pending),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun FailedStep(step: SwapStep.Failed, onClose: () -> Unit) {
    val context = LocalContext.current
    StepLayout(
        centered = true,
        bottom = {
            BigButton(stringResource(R.string.swap_try_again), onClose)
            step.explorerUrl?.let { url ->
                TextButton(onClick = { openUrl(context, url) }) { Text(stringResource(R.string.swap_view_explorer)) }
            }
        },
    ) {
        ResultHeader(
            icon = CoreUiR.drawable.ic_error,
            container = MaterialTheme.colorScheme.errorContainer,
            content = MaterialTheme.colorScheme.onErrorContainer,
            title = stringResource(R.string.swap_failed_title),
        ) {
            Text(
                stringResource(
                    when (step.reason) {
                        SendFailure.NotSent -> R.string.swap_failed_not_sent
                        SendFailure.Reverted -> R.string.swap_failed_reverted
                        SendFailure.Unknown -> R.string.swap_failed_unknown
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
        }
        if (step.approvalsDone) {
            Text(
                stringResource(R.string.swap_failed_approvals),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        // No browser: nothing to do.
    }
}
