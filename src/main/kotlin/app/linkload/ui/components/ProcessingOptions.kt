package app.linkload.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.linkload.core.model.Processing
import app.linkload.core.model.ShrinkLevel
import app.linkload.ui.theme.AppIcons
import app.linkload.ui.theme.Space

private val TARGET_SIZES = listOf(10, 25, 50, 100)

/** File size + Incognito choices, shared by Home, the Library dialog and Settings. */
@Composable
fun ProcessingOptions(value: Processing, onChange: (Processing) -> Unit, modifier: Modifier = Modifier, canShrink: Boolean = true) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        if (canShrink) {
            Column {
                SectionLabel("File size")
                Spacer(Modifier.height(Space.s))
                ChoiceChips(ShrinkLevel.entries.toList(), value.shrink, { it.label }, { onChange(value.copy(shrink = it)) })
                if (value.shrink == ShrinkLevel.FIT) {
                    Spacer(Modifier.height(Space.s))
                    ChoiceChips((TARGET_SIZES + value.targetMb).distinct().sorted(), value.targetMb, { "Under $it MB" }, { onChange(value.copy(targetMb = it)) })
                }
                Spacer(Modifier.height(Space.s))
                Text(shrinkHint(value.shrink), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (value.shrink != ShrinkLevel.OFF) {
                OptionSwitch(AppIcons.Compress, "Squeeze harder with H.265", "Smaller files, but slower to make, and some players, browsers and chat apps can't play them.", value.hevc) {
                    onChange(value.copy(hevc = it))
                }
            }
        }
        OptionSwitch(
            AppIcons.Incognito, "Incognito",
            "Removes hidden info: source link, account, dates, location, cover art and the ID in the file name. Picture and sound stay the same.",
            value.incognito,
        ) { onChange(value.copy(incognito = it)) }
    }
}

private fun shrinkHint(level: ShrinkLevel) = when (level) {
    ShrinkLevel.OFF -> "Keeps the file exactly as the site provides it."
    ShrinkLevel.BALANCED -> "Same resolution, smaller file. The difference is usually hard to see. Takes extra time after the download."
    ShrinkLevel.SMALL -> "Up to 720p and 30 fps, for sharing. Some quality loss. Takes extra time after the download."
    ShrinkLevel.FIT -> "Stays under the limit by lowering quality and resolution as needed. Long videos can look rough."
}

@Composable
private fun OptionSwitch(icon: ImageVector, label: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(Space.m))
        Switch(checked, onChange)
    }
}
