package com.smartscheduler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val Teal = Color(0xFF008872)
private val DarkTeal = Color(0xFF006B5B)
private val Mint = Color(0xFFE5F7F2)
private val Page = Color(0xFFF5FAF8)

@Composable fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(primary = Teal, onPrimary = Color.White, primaryContainer = Mint, onPrimaryContainer = DarkTeal,
        secondaryContainer = Mint, onSecondaryContainer = DarkTeal, background = Page, surface = Page),
    shapes = Shapes(medium = RoundedCornerShape(16.dp)), content = content)

fun label(s: String) = if (s == "SCHEDULED_IN_WHATSAPP_UNVERIFIED") "In WhatsApp (unverified)" else if (s == "AWAITING_CONFIRMATION") "Ready to send" else if (s == "UNVERIFIED") "Sent? Unverified" else s.lowercase().replaceFirstChar { it.uppercase() }
fun whenText(t: Long): String = if (t <= 0) "No time set" else
    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(t))

@Composable fun Section(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
@Composable fun Notice(t: String) = Text(t, Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
@Composable fun Field(value: String, hint: String, lines: Int = 1, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), placeholder = { Text(hint) }, minLines = lines, singleLine = lines == 1,
        shape = MaterialTheme.shapes.medium,
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.White, unfocusedContainerColor = Color.White, unfocusedBorderColor = Color(0xFFD3E7E1)))

object Ic {
    const val home = "M3 11L12 3L21 11V21H15V15H9V21H3Z"
    const val chat = "M4 4H20V17H8L4 21ZM8 9H16M8 13H13"
    const val clock = "M12 3A9 9 0 1 0 12 21A9 9 0 1 0 12 3M12 7V12L15 14"
    const val gear = "M12 9A3 3 0 1 0 12 15A3 3 0 1 0 12 9M12 2V5M12 19V22M2 12H5M19 12H22M5 5L7 7M17 17L19 19M19 5L17 7M7 17L5 19"
    const val plus = "M12 5V19M5 12H19"
    const val check = "M5 12L10 17L19 7"
    const val alert = "M12 5V14M12 18V19"
    const val user = "M12 4A4 4 0 1 0 12 12A4 4 0 1 0 12 4M4 21C5 13 19 13 20 21"
    const val send = "M3 11L21 3L13 21L11 13Z"
}
@Composable fun Symbol(path: String, tint: Color = LocalContentColor.current, size: Int = 22) = Icon(
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 2f).build(),
    null, Modifier.size(size.dp), tint)

@Composable fun Header(title: String, subtitle: String?, back: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth()
        .background(Brush.linearGradient(listOf(Teal, DarkTeal)), RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
        .statusBarsPadding().padding(20.dp),
    verticalAlignment = Alignment.CenterVertically) {
    if (back != null) TextButton(back) { Text("←", color = Color.White, style = MaterialTheme.typography.titleLarge) }
    Column(Modifier.weight(1f)) {
        Text(title, color = Color.White, style = if (subtitle == null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (subtitle != null) Text(subtitle, color = Color.White)
    }
    if (subtitle != null) Symbol(Ic.send, Color.White, 64)
}

@Composable fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    ElevatedCard(modifier.fillMaxWidth(), colors = CardDefaults.elevatedCardColors(containerColor = Color.White)) {
        Column(Modifier.padding(14.dp), content = content)
    }
@Composable fun Avatar(name: String) = Box(Modifier.size(42.dp).background(Teal, CircleShape), contentAlignment = Alignment.Center) {
    Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
}
@Composable fun Pill(text: String, on: Boolean, onClick: () -> Unit) =
    Surface(selected = on, onClick = onClick, shape = CircleShape, color = if (on) Teal else Mint, contentColor = if (on) Color.White else DarkTeal) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
    }
@Composable fun Entry(icon: String, title: String, detail: String, onClick: (() -> Unit)?) =
    Panel(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Symbol(icon, Teal)
            Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.Bold); Text(detail, style = MaterialTheme.typography.bodySmall) }
            if (onClick != null) Text("›")
        }
    }
@Composable fun Stat(title: String, count: Int, icon: String, color: Color, modifier: Modifier) = Panel(modifier) {
    Box(Modifier.size(38.dp).background(color, CircleShape), contentAlignment = Alignment.Center) { Symbol(icon, Color.White) }
    Text("$count", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    Text(title)
}

@Composable fun StatusPill(s: Status) {
    val (bg, fg) = when (s) {
        Status.DRAFT -> Color(0xFFE3EEFC) to Color(0xFF1557B0)
        Status.PAUSED, Status.FAILED, Status.CANCELLED -> Color(0xFFFDE8E7) to Color(0xFFB3261E)
        else -> Mint to DarkTeal
    }
    Surface(color = bg, contentColor = fg, shape = CircleShape) {
        Text(label(s.name), Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}
