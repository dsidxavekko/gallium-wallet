package app.gallium.wallet.widget

import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.components.FilledButton
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.action.ActionParameters
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import app.gallium.wallet.MainActivity
import app.gallium.wallet.R
import app.gallium.wallet.core.data.SeedVault
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.Date

/**
 * The home-screen widget: the total balance (as on Home), an eye to hide it, and Send / Receive shortcuts.
 * It draws from [WidgetStore]; the network is only touched by [WidgetUpdater]. Send and Receive open the app,
 * which still asks for the PIN or fingerprint first.
 */
class BalanceWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(setOf(COMPACT, FULL, TALL))

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Wallet {
        fun seedVault(): SeedVault
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val deps = context.widgetDependencies()
        // A cheap file-existence check.
        val hasWallet = EntryPointAccessors.fromApplication(context.applicationContext, Wallet::class.java).seedVault().hasWallet()
        val states = deps.widgetStore().state(deps.network().chainId)
        val themes = deps.widgetTheme().colors
        provideContent {
            val state by states.collectAsState(WidgetState())
            val colors by themes.collectAsState(null)
            val custom = colors
            if (custom != null) {
                GlanceTheme(custom) { WidgetContent(state, hasWallet) }
            } else {
                GlanceTheme { WidgetContent(state, hasWallet) }
            }
        }
    }

    companion object {
        /** One row of cells: the balance only. */
        val COMPACT = DpSize(110.dp, 48.dp)

        /** Two rows or more: the balance and the Send / Receive buttons. */
        val FULL = DpSize(180.dp, 110.dp)

        /** Launchers with tall cells: the same widget with a bigger number, so the tile isn't mostly empty. */
        val TALL = DpSize(180.dp, 220.dp)
    }
}

@Composable
private fun WidgetContent(state: WidgetState, hasWallet: Boolean) {
    val context = LocalContext.current
    val open = actionStartActivity(openApp(context, ACTION_OPEN_HOME))
    val roomy = LocalSize.current.height >= BalanceWidget.FULL.height
    val tall = LocalSize.current.height >= BalanceWidget.TALL.height
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(24.dp)
            .clickable(open)
            .padding(horizontal = 16.dp, vertical = if (roomy) 14.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!hasWallet) {
            Text(
                context.getString(R.string.widget_no_wallet),
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 14.sp),
            )
            return@Column
        }
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    label(context, state),
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = if (tall) 14.sp else 12.sp),
                    maxLines = 1,
                )
                Text(
                    when {
                        state.hidden -> HIDDEN
                        else -> state.balance ?: LOADING
                    },
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = when {
                            tall -> 40.sp
                            roomy -> 28.sp
                            else -> 22.sp
                        },
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
            }
            Image(
                provider = ImageProvider(if (state.hidden) R.drawable.ic_widget_visibility_off else R.drawable.ic_widget_visibility),
                contentDescription = context.getString(if (state.hidden) R.string.widget_show_balance else R.string.widget_hide_balance),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
                modifier = GlanceModifier
                    .size(40.dp)
                    .cornerRadius(20.dp)
                    .clickable(actionRunCallback<ToggleHiddenAction>())
                    .padding(8.dp),
            )
        }
        if (roomy) {
            Spacer(GlanceModifier.defaultWeight())
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                ShortcutButton(R.string.widget_send, R.drawable.ic_widget_send, actionStartActivity(openApp(context, MainActivity.ACTION_OPEN_SEND)), GlanceModifier.defaultWeight())
                Spacer(GlanceModifier.width(8.dp))
                ShortcutButton(R.string.widget_receive, R.drawable.ic_widget_receive, actionStartActivity(openApp(context, MainActivity.ACTION_OPEN_RECEIVE)), GlanceModifier.defaultWeight())
            }
        }
    }
}

@Composable
private fun ShortcutButton(text: Int, icon: Int, onClick: Action, modifier: GlanceModifier) {
    FilledButton(
        text = LocalContext.current.getString(text),
        onClick = onClick,
        modifier = modifier,
        icon = ImageProvider(icon),
        maxLines = 1,
    )
}

/** "Total balance · 2:05 PM": the time tells how fresh the number is, since the widget can lag by minutes. */
private fun label(context: Context, state: WidgetState): String {
    val title = context.getString(R.string.widget_total)
    if (state.balance == null || state.updatedAt <= 0) return title
    return context.getString(R.string.widget_total_at, title, DateFormat.getTimeFormat(context).format(Date(state.updatedAt)))
}

/** [action] says which screen the app opens: [MainActivity.ACTION_OPEN_SEND], [MainActivity.ACTION_OPEN_RECEIVE] or just the app. */
private fun openApp(context: Context, action: String): Intent =
    Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        .setAction(action)

/** The eye: dots instead of the number, for a screen other people can see. */
class ToggleHiddenAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        context.widgetDependencies().widgetStore().toggleHidden()
        BalanceWidget().update(context, glanceId)
    }
}

/** Registered in the manifest. Starts and stops the background refresh with the first and last widget. */
class BalanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BalanceWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        context.widgetDependencies().widgetUpdater().start()
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        context.widgetDependencies().widgetUpdater().stop()
    }
}

private const val ACTION_OPEN_HOME = "app.gallium.wallet.widget.OPEN_HOME"
private const val HIDDEN = "••••••"
private const val LOADING = "…"
