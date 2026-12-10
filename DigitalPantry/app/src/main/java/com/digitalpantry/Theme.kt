package com.digitalpantry

import android.app.Activity
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat

/** Colours taken from 18gag's stylesheet. */
data class Pal(
    val bg: Color, val surface: Color, val ink: Color, val muted: Color, val line: Color, val soft: Color,
    val accent: Color, val accentInk: Color, val pop: Color, val up: Color, val down: Color, val dark: Boolean,
)

val LightPal = Pal(
    Color(0xFFEEF0F6), Color(0xFFFFFFFF), Color(0xFF15172B), Color(0xFF646984), Color(0xFFD6D9E6), Color(0xFFE6E8F1),
    Color(0xFFFF3D6E), Color(0xFFFFFFFF), Color(0xFFFFD23F), Color(0xFF12A36B), Color(0xFF5B6CFF), false,
)
val DarkPal = Pal(
    Color(0xFF0D0E19), Color(0xFF181A2C), Color(0xFFECEEFB), Color(0xFF9A9FBD), Color(0xFF2C2F49), Color(0xFF22253B),
    Color(0xFFFF5C85), Color(0xFF1A0710), Color(0xFFFFD23F), Color(0xFF3DDC9A), Color(0xFF8C99FF), true,
)

val LocalPal = staticCompositionLocalOf { LightPal }
val pal: Pal
    @Composable @ReadOnlyComposable get() = LocalPal.current

val Display = FontFamily(
    Font(R.font.bricolage_extrabold, FontWeight.ExtraBold),
    Font(R.font.bricolage_bold, FontWeight.Bold),
)
val Body = FontFamily(
    Font(R.font.figtree_regular, FontWeight.Normal),
    Font(R.font.figtree_semibold, FontWeight.SemiBold),
    Font(R.font.figtree_bold, FontWeight.Bold),
    Font(R.font.figtree_extrabold, FontWeight.ExtraBold),
)

private fun TextStyle.f(family: FontFamily) = copy(fontFamily = family)

@Composable
fun AppTheme(mode: Int, content: @Composable () -> Unit) {
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    val p = if (dark) DarkPal else LightPal
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = p.accent, onPrimary = p.accentInk, secondary = p.down, background = p.bg, onBackground = p.ink,
        surface = p.surface, onSurface = p.ink, surfaceVariant = p.soft, onSurfaceVariant = p.muted, outline = p.ink,
        error = p.accent,
    )
    val t = Typography()
    val typo = Typography(
        displayLarge = t.displayLarge.f(Display), displayMedium = t.displayMedium.f(Display), displaySmall = t.displaySmall.f(Display),
        headlineLarge = t.headlineLarge.f(Display), headlineMedium = t.headlineMedium.f(Display), headlineSmall = t.headlineSmall.f(Display),
        titleLarge = t.titleLarge.f(Display), titleMedium = t.titleMedium.f(Body), titleSmall = t.titleSmall.f(Body),
        bodyLarge = t.bodyLarge.f(Body), bodyMedium = t.bodyMedium.f(Body), bodySmall = t.bodySmall.f(Body),
        labelLarge = t.labelLarge.f(Body), labelMedium = t.labelMedium.f(Body), labelSmall = t.labelSmall.f(Body),
    )
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val w = (view.context as Activity).window
            w.statusBarColor = p.bg.toArgb()
            w.navigationBarColor = p.surface.toArgb()
            WindowCompat.getInsetsController(w, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    CompositionLocalProvider(LocalPal provides p, LocalContentColor provides p.ink) {
        MaterialTheme(colorScheme = scheme, typography = typo) {
            ProvideTextStyle(TextStyle(fontFamily = Body, color = p.ink)) { content() }
        }
    }
}

/** 18gag's "sticker" look: 2dp ink border with a hard offset shadow. */
fun Modifier.sticker(p: Pal, bg: Color = p.surface, radius: Dp = 16.dp, shadow: Dp = 4.dp, border: Color = p.ink): Modifier = this
    .padding(end = shadow, bottom = shadow)
    .drawBehind {
        val o = shadow.toPx()
        drawRoundRect(p.ink, topLeft = Offset(o, o), size = size, cornerRadius = CornerRadius(radius.toPx()))
    }
    .clip(RoundedCornerShape(radius))
    .background(bg)
    .border(2.dp, border, RoundedCornerShape(radius))

@Composable
fun Sticker(
    modifier: Modifier = Modifier,
    bg: Color = pal.surface,
    radius: Dp = 16.dp,
    shadow: Dp = 4.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = pal
    Column(
        modifier
            .sticker(p, bg, radius, shadow)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        content = content,
    )
}

@Composable
fun PopButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    bg: Color = pal.accent,
    fg: Color = pal.accentInk,
    small: Boolean = false,
    enabled: Boolean = true,
) {
    val p = pal
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val off = if (small) 2.dp else 3.dp
    val shift by animateDpAsState(if (pressed && enabled) off else 0.dp, label = "press")
    Box(
        modifier
            .padding(end = off, bottom = off)
            .offset(shift, shift)
            .drawBehind {
                val o = (off - shift).toPx()
                drawRoundRect(p.ink, topLeft = Offset(o, o), size = size, cornerRadius = CornerRadius(size.height / 2))
            }
            .clip(CircleShape)
            .background(if (enabled) bg else p.soft)
            .border(2.dp, p.ink, CircleShape)
            .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = if (small) 14.dp else 20.dp, vertical = if (small) 7.dp else 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val color = if (enabled) fg else p.muted
            if (icon != null) Icon(icon, null, tint = color, modifier = Modifier.size(if (small) 16.dp else 20.dp))
            Text(text, color = color, fontWeight = FontWeight.Bold, fontSize = if (small) 14.sp else 16.sp, fontFamily = Body)
        }
    }
}

@Composable
fun OutlineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, small: Boolean = false) =
    PopButton(text, onClick, modifier, icon, bg = pal.surface, fg = pal.ink, small = small)

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val p = pal
    val shape = CircleShape
    Box(
        modifier
            .padding(end = 2.dp, bottom = 2.dp)
            .then(
                if (selected) Modifier.drawBehind {
                    val o = 2.dp.toPx()
                    drawRoundRect(p.ink, topLeft = Offset(o, o), size = size, cornerRadius = CornerRadius(size.height / 2))
                } else Modifier,
            )
            .clip(shape)
            .background(if (selected) p.pop else p.surface)
            .border(2.dp, if (selected) p.ink else p.line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(text, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (selected) Color(0xFF15172B) else p.ink)
    }
}

@Composable
fun Pill(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Text(
        text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.clip(CircleShape).background(bg).padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

@Composable
fun EmojiBadge(emoji: String, size: Dp = 48.dp, bg: Color = pal.soft) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(bg).border(2.dp, pal.ink, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) { Text(emoji, fontSize = (size.value * 0.5f).sp) }
}

@Composable
fun Logo() {
    val p = pal
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.rotate(-4f).clip(RoundedCornerShape(9.dp)).background(p.accent)
                .border(2.dp, p.ink, RoundedCornerShape(9.dp)).padding(horizontal = 7.dp, vertical = 1.dp),
        ) { Text("digital", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = p.accentInk) }
        Text("pantry", fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, color = p.ink, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
fun Heading(title: String, sub: String? = null) {
    Column(Modifier.padding(top = 12.dp, bottom = 6.dp)) {
        Text(title, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 32.sp, color = pal.ink)
        if (sub != null) Text(sub, color = pal.muted, fontSize = 15.sp)
    }
}

@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    number: Boolean = false,
    singleLine: Boolean = true,
    placeholder: String? = null,
) {
    val p = pal
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = { if (placeholder != null) Text(placeholder, color = p.muted) },
        singleLine = singleLine,
        shape = RoundedCornerShape(14.dp),
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = p.ink, unfocusedBorderColor = p.line, focusedLabelColor = p.ink, unfocusedLabelColor = p.muted,
            cursorColor = p.accent, focusedContainerColor = p.surface, unfocusedContainerColor = p.surface,
            focusedTextColor = p.ink, unfocusedTextColor = p.ink,
        ),
    )
}

/** A centred pop-up card in the sticker style. */
@Composable
fun Popup(onDismiss: () -> Unit, title: String? = null, dismissable: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = { if (dismissable) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = dismissable)) {
        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            Sticker(Modifier.fillMaxWidth().heightIn(max = 680.dp), radius = 20.dp, shadow = 5.dp) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (title != null) Text(title, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, lineHeight = 26.sp)
                    content()
                }
            }
        }
    }
}

@Composable
fun Empty(emoji: String, title: String, text: String, action: (@Composable () -> Unit)? = null) {
    Sticker(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(emoji, fontSize = 44.sp)
            Text(title, fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp, textAlign = TextAlign.Center)
            Text(text, color = pal.muted, textAlign = TextAlign.Center)
            if (action != null) Box(Modifier.padding(top = 6.dp)) { action() }
        }
    }
}

@Composable
fun Loading(text: String) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(color = pal.accent, strokeWidth = 4.dp)
        Text(text, color = pal.muted, textAlign = TextAlign.Center)
    }
}

@Composable
fun UnitChips(unit: String, onPick: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("g" to "grams", "ml" to "ml", "pcs" to "items").forEach { (u, label) -> Chip(label, unit == u, { onPick(u) }) }
    }
}
