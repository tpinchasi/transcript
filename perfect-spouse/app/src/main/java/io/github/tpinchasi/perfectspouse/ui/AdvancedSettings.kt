package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Npu
import io.github.tpinchasi.perfectspouse.Settings
import io.github.tpinchasi.perfectspouse.SummaryModel

/**
 * Settings → "מתקדם": closed until opened (asked for, 4.11.2026: advanced
 * settings hidden in a drawer). The NPU (Npu): on by default; its state says
 * whether it's used here, and why not.
 */
@Composable
fun AdvancedSection() {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    var on by remember { mutableStateOf(Settings.load(context).npu) }

    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp).clickable { open = !open }.spot("settings:advanced").padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("מתקדם", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (open) "לסגור" else "לפתוח")
    }
    if (!open) return

    Column {
        val state = remember(on) { npuState(context) }
        ListItem(
            headlineContent = { Text("מעבד הבינה המלאכותית (NPU)") },
            supportingContent = {
                Column {
                    Text("סיכומים, תמלול, זיהוי דוברים וקריאת תמונות על המעבד הייעודי לבינה מלאכותית שבטלפון: מהר יותר ובפחות סוללה.")
                    Text(
                        when (state) {
                            Npu.State.ON -> "פועל בטלפון הזה."
                            Npu.State.OFF -> "כבוי: הכול נעשה על המעבד הרגיל."
                            Npu.State.UNSUPPORTED -> "בטלפון הזה אין מעבד כזה שהאפליקציה יכולה להשתמש בו."
                            Npu.State.REFUSED -> "הטלפון לא מאפשר לאפליקציה להשתמש בו."
                            Npu.State.FAILED -> "הופסק אחרי תקלה, ועד הגרסה הבאה הכול נעשה על המעבד הרגיל. אפשר לכבות ולהדליק כדי לנסות שוב."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            },
            trailingContent = {
                Switch(on, enabled = state != Npu.State.UNSUPPORTED, onCheckedChange = { now ->
                    Settings.update(context) { it.copy(npu = now) }
                    if (now) Npu.reset(context)
                    // The summary model loads again, where the setting now says, at its next job.
                    SummaryModel.freeWhenIdle()
                    on = now
                })
            },
        )
    }
}

/** One state for all its engines: a problem with any shows. */
private fun npuState(context: android.content.Context): Npu.State {
    val states = Npu.Engine.entries.map { Npu.state(context, it) }
    return listOf(Npu.State.OFF, Npu.State.UNSUPPORTED, Npu.State.FAILED, Npu.State.REFUSED).firstOrNull { it in states } ?: Npu.State.ON
}
