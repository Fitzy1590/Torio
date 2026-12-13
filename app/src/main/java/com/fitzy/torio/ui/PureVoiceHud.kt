package com.fitzy.torio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fitzy.torio.audio.dsp.OutputProfile
import com.fitzy.torio.audio.dsp.PureVoiceState

/** The HUD palette in one place (Obsidian / Cyan / Emerald / Amber). */
internal object Hud { val Obsidian = Color(0xFF0B0E14); val Cyan = Color(0xFF00F2FE); val Emerald = Color(0xFF10B981); val Amber = Color(0xFFF59E0B) }
private val Amber = Hud.Amber

/** One-tap "Pure Voice: ON/OFF" pill (48 dp tall) plus the amber format badge. Disabled with a hint while the studio chain is not in the pipeline. */
@Composable
fun PureVoicePill(available: Boolean, onToggle: (Boolean) -> Unit) {
    val on by PureVoiceState.enabled.collectAsStateWithLifecycle()
    val badge by PureVoiceState.badge.collectAsStateWithLifecycle()
    val profile by PureVoiceState.profileFlow.collectAsStateWithLifecycle()
    val status by PureVoiceState.status.collectAsStateWithLifecycle()
    val live = available && badge != null
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = { if (live) onToggle(!on) }, enabled = live, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.5.dp, if (live && on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)), modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Pure Voice: ${if (on) "ON" else "OFF"}", color = if (live && on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
            }
        }
        val line = when {
            !available -> "Turn on Studio voice chain in Settings, then reopen the app"
            badge == null -> status
            !on -> "Unprocessed"
            else -> "[$badge] ${if (profile == OutputProfile.SPEAKER) "Speaker" else "Earbuds"}"
        }
        Text(line, color = Amber, fontFamily = LocalMetricFont.current, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    }
}
