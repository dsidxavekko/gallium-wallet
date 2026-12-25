package app.gallium.wallet.feature.send

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.data.Repeat
import app.gallium.wallet.core.ui.BigButton
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.ResultHeader
import app.gallium.wallet.core.ui.StepLayout
import app.gallium.wallet.core.ui.activityDate
import app.gallium.wallet.core.ui.shortAddress
import java.time.ZoneId

/** Where "Send later" is: no dialog, choosing the day, the time of that day, or whether it comes back. */
internal enum class SchedulePhase { None, Date, Time, Repeat }

/** First step of "Send later": the day. Today is the earliest; the picker offers this year and the next. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleDateDialog(nowMillis: Long, onPicked: (Long) -> Unit, onDismiss: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val today = remember(nowMillis) { ScheduleTime.todayForPicker(nowMillis, zone) }
    val years = remember(nowMillis) { ScheduleTime.yearOf(nowMillis, zone).let { it..it + 1 } }
    val state = rememberDatePickerState(
        initialSelectedDateMillis = today,
        yearRange = years,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= today
            override fun isSelectableYear(year: Int) = year in years
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { state.selectedDateMillis?.let(onPicked) }, enabled = state.selectedDateMillis != null) {
                Text(stringResource(R.string.schedule_next))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.schedule_cancel)) } },
    ) {
        DatePicker(state)
    }
}

/** Second step: the time. [tooSoon] says the last choice was in the past (or a few seconds away). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleTimeDialog(
    nowMillis: Long,
    tooSoon: Boolean,
    onPicked: (hour: Int, minute: Int) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val state = rememberTimePickerState(
        initialHour = remember(nowMillis) { ScheduleTime.suggestedHour(nowMillis, ZoneId.systemDefault()) },
        initialMinute = 0,
        is24Hour = DateFormat.is24HourFormat(context),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.schedule_time_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TimePicker(state)
                if (tooSoon) {
                    Text(
                        stringResource(R.string.schedule_too_soon),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPicked(state.hour, state.minute) }) { Text(stringResource(R.string.schedule_confirm)) }
        },
        dismissButton = { TextButton(onClick = onBack) { Text(stringResource(R.string.schedule_back)) } },
    )
}

/** Last step: once, or again every week or month. [day] is the chosen day of the month. */
@Composable
internal fun ScheduleRepeatDialog(day: Int, onPicked: (Repeat?) -> Unit, onBack: () -> Unit, onDismiss: () -> Unit) {
    val choices = listOf(null, Repeat.Weekly, Repeat.Monthly(day))
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.schedule_repeat_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                choices.forEachIndexed { index, repeat ->
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = index == chosen, onClick = { chosen = index }, role = Role.RadioButton)
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = index == chosen, onClick = null)
                        Text(repeatText(repeat), Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Text(
                    stringResource(R.string.schedule_repeat_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onPicked(choices[chosen]) }) { Text(stringResource(R.string.schedule_confirm)) } },
        dismissButton = { TextButton(onClick = onBack) { Text(stringResource(R.string.schedule_back)) } },
    )
}

@Composable
internal fun repeatText(repeat: Repeat?): String = stringResource(
    when (repeat) {
        null -> R.string.schedule_repeat_once
        Repeat.Weekly -> R.string.schedule_repeat_weekly
        is Repeat.Monthly -> R.string.schedule_repeat_monthly
    },
)

/** The reminder is saved. Says plainly that nothing has been sent and what happens at the chosen time. */
@Composable
internal fun ScheduledStep(step: SendStep.Scheduled, onClose: () -> Unit) {
    StepLayout(
        centered = true,
        bottom = { BigButton(stringResource(R.string.send_close), onClose) },
    ) {
        ResultHeader(
            icon = CoreUiR.drawable.ic_schedule,
            container = MaterialTheme.colorScheme.secondaryContainer,
            content = MaterialTheme.colorScheme.onSecondaryContainer,
            title = stringResource(R.string.scheduled_title),
            subtitle = {
                Column(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        activityDate(step.at / 1_000),
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    step.repeat?.let {
                        Text(repeatText(it), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        stringResource(
                            R.string.scheduled_what,
                            AssetFormat.amount(step.asset, step.amount),
                            step.recipientName ?: shortAddress(step.to),
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(if (step.remindersOn) R.string.scheduled_note else R.string.scheduled_note_no_reminders),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
        )
    }
}
