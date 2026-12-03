package com.opentrack.health.ui.components

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.opentrack.health.ui.common.UiFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Native date + time pickers, daylight-saving-safe through java.time. */
@Composable
fun DateTimeField(
    label: String,
    valueMs: Long,
    modifier: Modifier = Modifier,
    onChange: (Long) -> Unit,
) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val current = Instant.ofEpochMilli(valueMs).atZone(zone).toLocalDateTime()

    fun openTime(year: Int, month: Int, day: Int) {
        TimePickerDialog(
            context,
            { _, hour, minute ->
                val picked = LocalDateTime.of(year, month, day, hour, minute)
                onChange(picked.atZone(zone).toInstant().toEpochMilli())
            },
            current.hour,
            current.minute,
            true,
        ).show()
    }

    OutlinedButton(
        onClick = {
            DatePickerDialog(
                context,
                { _, year, month, day -> openTime(year, month + 1, day) },
                current.year,
                current.monthValue - 1,
                current.dayOfMonth,
            ).show()
        },
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Text(UiFormat.dateTime(valueMs), style = MaterialTheme.typography.bodyLarge)
        }
    }
}
