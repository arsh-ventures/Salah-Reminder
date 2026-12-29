package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mosque
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.data.model.SalahStatus
import com.example.ui.theme.StatusLate
import com.example.ui.theme.StatusMissed
import com.example.ui.theme.StatusOnTime

@Composable
fun AzaanAlarmDialog(
    prayerName: String,
    azaanTitle: String,
    isExempt: Boolean,
    onStatusSelected: (SalahStatus) -> Unit,
    onStopAzaan: () -> Unit
) {
    Dialog(onDismissRequest = onStopAzaan) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Mosque,
                        contentDescription = "Masjid",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "$prayerName Prayer Azaan",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(4.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.VolumeUp,
                        contentDescription = "Audio Playing",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = azaanTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (isExempt) {
                    Text(
                        text = "Time for $prayerName. Tracking is currently paused in Exempt Mode.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    FilledTonalButton(
                        onClick = onStopAzaan,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Stop Azaan")
                    }
                } else {
                    Text(
                        text = "Did you pray $prayerName?",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { onStatusSelected(SalahStatus.ON_TIME) },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = StatusOnTime.copy(alpha = 0.15f),
                                contentColor = StatusOnTime
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("On Time", maxLines = 1)
                        }

                        FilledTonalButton(
                            onClick = { onStatusSelected(SalahStatus.LATE_QAZA) },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = StatusLate.copy(alpha = 0.15f),
                                contentColor = StatusLate
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Late/Qaza", maxLines = 1)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    TextButton(onClick = onStopAzaan) {
                        Text("Dismiss / Mute Azaan")
                    }
                }
            }
        }
    }
}
