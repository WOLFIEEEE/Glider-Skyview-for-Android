package app.glider.agent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glider.agent.ui.theme.GliderColors as C
import app.glider.agent.ui.theme.GliderIcons

/** The Glider mark: a white paper glider on a persimmon rounded square. */
@Composable
fun GliderMark(size: Dp = 38.dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.31f)).background(C.Accent),
        contentAlignment = Alignment.Center,
    ) {
        Icon(GliderIcons.Plane, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.52f))
    }
}

/** A 44 dp round, outlined icon button (back, settings). */
@Composable
fun CircleIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(C.Card).border(1.dp, C.Border, CircleShape)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = C.Ink, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 54.dp,
    trailing: ImageVector? = null,
    leading: ImageVector? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(height),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = C.Accent, contentColor = Color.White, disabledContainerColor = C.Fill, disabledContentColor = C.Muted),
        contentPadding = PaddingValues(horizontal = 22.dp),
    ) {
        if (leading != null) {
            Icon(leading, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Icon(trailing, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 54.dp, leading: ImageVector? = null) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(height),
        shape = CircleShape,
        border = BorderStroke(1.dp, C.Border),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = C.Card, contentColor = C.Ink),
        contentPadding = PaddingValues(horizontal = 18.dp),
    ) {
        if (leading != null) {
            Icon(leading, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun LinkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = C.AccentText) {
    TextButton(onClick = onClick, modifier = modifier.heightIn(min = 44.dp)) {
        Text(text, style = MaterialTheme.typography.labelMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = color)
    }
}

/** A small rounded label: status, result, "Saved". */
@Composable
fun Pill(text: String, background: Color, color: Color, modifier: Modifier = Modifier, dot: Color? = null, icon: ImageVector? = null) {
    Row(
        modifier.clip(CircleShape).background(background).padding(start = if (dot != null || icon != null) 10.dp else 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dot != null) Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        if (icon != null) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.labelMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A white rounded card with a hairline border. */
@Composable
fun Card(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(0.dp), content: @Composable () -> Unit) {
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(C.Card).border(1.dp, C.CardBorder, RoundedCornerShape(22.dp)).padding(padding),
    ) { content() }
}

/** A square icon tile, as at the start of list rows. */
@Composable
fun IconTile(icon: ImageVector, background: Color = C.Tile, tint: Color = C.Body, size: Dp = 36.dp, round: Boolean = false) {
    Box(
        Modifier.size(size).clip(if (round) CircleShape else RoundedCornerShape(11.dp)).background(background),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size / 2)) }
}

/** One row of a settings-style list. */
@Composable
fun ListRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    divider: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = { if (onClick != null) Chevron() },
) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (leading != null) leading() else if (icon != null) IconTile(icon)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = C.Ink)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = C.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            trailing()
        }
        if (divider) Box(Modifier.fillMaxWidth().height(1.dp).background(C.Divider))
    }
}

@Composable
fun Chevron() = Icon(GliderIcons.ChevronRight, contentDescription = null, tint = C.Chevron, modifier = Modifier.size(18.dp))

@Composable
fun GliderSwitch(checked: Boolean, onChange: (Boolean) -> Unit, label: String) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        modifier = Modifier.semantics { contentDescription = label },
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = C.Accent,
            checkedBorderColor = C.Accent,
            uncheckedThumbColor = C.Muted,
            uncheckedTrackColor = C.Fill,
            uncheckedBorderColor = C.Border,
        ),
    )
}

/** A small grey section label above a card. */
@Composable
fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.3.sp),
        color = C.Muted,
        modifier = Modifier.padding(start = 6.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** A labelled text field in Glider's style. */
@Composable
fun GliderField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    password: Boolean = false,
    singleLine: Boolean = true,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.Body, modifier = Modifier.padding(start = 4.dp))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(16.dp)).background(C.Card)
                .border(1.dp, C.Border, RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = C.Hint)
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = singleLine,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = C.Ink),
                    cursorBrush = SolidColor(C.Accent),
                    visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = if (password) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                )
            }
            trailing()
        }
    }
}

/** A screen with a back button and title, scrolling content, on Glider's cream background. */
@Composable
fun GliderScreen(
    title: String?,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize().background(C.Cream).safeDrawingPadding()) {
        // Phones use the full width; tablets, foldables and landscape keep a readable column in the middle.
        val gutter = maxOf(if (maxWidth < 360.dp) 14.dp else 20.dp, (maxWidth - MAX_CONTENT_WIDTH) / 2)
        CompositionLocalProvider(LocalGutter provides gutter) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = gutter, end = gutter, top = if (maxHeight < 480.dp) 12.dp else 20.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                screenItems(title, onBack, content)
            }
        }
    }
}

/** The widest a screen's content grows, so lines stay readable on tablets. */
val MAX_CONTENT_WIDTH = 640.dp

/** The side margin of the current screen, for rows that scroll edge to edge. */
val LocalGutter = staticCompositionLocalOf { 20.dp }

private fun LazyListScope.screenItems(title: String?, onBack: (() -> Unit)?, content: LazyListScope.() -> Unit) {
    if (title != null || onBack != null) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onBack != null) CircleIconButton(GliderIcons.ChevronLeft, "Back", onBack)
                if (title != null) Text(title, style = MaterialTheme.typography.headlineSmall, color = C.Ink, modifier = Modifier.semantics { heading() })
            }
        }
    }
    content()
}

/** Lets a row (like the suggestion chips) scroll edge to edge inside a padded screen. */
fun Modifier.bleed(horizontal: Dp): Modifier = layout { measurable, constraints ->
    val extra = (horizontal * 2).roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

/** A white card with a soft warm shadow, for the main task box. */
fun Modifier.raisedCard(radius: Dp = 28.dp): Modifier =
    this.shadow(14.dp, RoundedCornerShape(radius), ambientColor = Color(0x1F4A301A), spotColor = Color(0x294A301A))
        .clip(RoundedCornerShape(radius)).background(C.Card)
