package dev.codesurgen.ruta

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Renders any Material Symbols Rounded vector drawable from `res/drawable/ic_<name>.xml`
 * without an R class and without per-frame bitmap allocations.
 */
@Composable
fun RutaIcon(
    name: String,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    tint: Color = LocalRutaColors.current.onSurfaceVariant,
    size: Dp = 24.dp,
    contentDescription: String? = null
) {
    val context = LocalContext.current
    val drawable: Drawable? = remember(context, name, filled) {
        val id = Icons.id(context, name, filled)
        if (id != 0) runCatching { context.getDrawable(id)?.mutate() }.getOrNull() else null
    }
    val argb = tint.toArgb()
    val a11yModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }
    Canvas(modifier = a11yModifier.size(size)) {
        drawable?.let { d ->
            d.setTint(argb)
            d.setBounds(0, 0, this.size.width.toInt(), this.size.height.toInt())
            drawIntoCanvas { canvas -> d.draw(canvas.nativeCanvas) }
        }
    }
}

/**
 * Fixed Ruta cookie badge (#B7F36B + #0E1A12 electric_moped). Never changes with connected scooter brand.
 */
@Composable
fun RutaBrandMark(size: Dp = 72.dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val moped = remember(context) {
        val id = Icons.id(context, "electric_moped", filled = true)
        if (id != 0) runCatching { context.getDrawable(id)?.mutate() }.getOrNull() else null
    }
    Box(
        modifier = modifier.size(size).semantics { contentDescription = "Ruta" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) * 0.44f
            val path = Path()
            val steps = 72
            for (i in 0..steps) {
                val angle = (2.0 * PI * i / steps)
                val wave = 1.0 + 0.08 * cos(9.0 * angle)
                val px = cx + (r * wave * cos(angle)).toFloat()
                val py = cy + (r * wave * sin(angle)).toFloat()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            drawPath(path, Color(BrandThemeRegistry.RUTA_BADGE_BG))
            moped?.let { d ->
                d.setTint(BrandThemeRegistry.RUTA_BADGE_INK)
                val iconSize = (minOf(w, h) * 0.50f).toInt()
                val left = ((w - iconSize) / 2f).toInt()
                val top = ((h - iconSize) / 2f).toInt()
                d.setBounds(left, top, left + iconSize, top + iconSize)
                drawIntoCanvas { c -> d.draw(c.nativeCanvas) }
            }
        }
    }
}

/**
 * Local brand monogram container for More -> My scooters only.
 */
@Composable
fun BrandLogoBadge(spec: BrandThemeSpec, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val bg = Color(spec.primarySeed).copy(alpha = 0.16f)
    val fg = Color(spec.primarySeed)
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.35f), CircleShape)
            .semantics { contentDescription = spec.displayName },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = spec.monogram,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = fg
        )
    }
}

@Composable
fun RutaCard(
    modifier: Modifier = Modifier,
    containerColor: Color = LocalRutaColors.current.surfaceContainer,
    radius: Dp = RutaRadius.card,
    contentPadding: PaddingValues = PaddingValues(RutaSpacing.cardPadding),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalRutaColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.985f else 1f,
        animationSpec = if (Motion.enabled()) spring(stiffness = Motion.STIFFNESS_FAST, dampingRatio = Motion.DAMPING_FAST) else snap(),
        label = "cardScale"
    )
    val shape = RoundedCornerShape(radius)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .scale(scale)
            .then(
                if (onClick != null) {
                    Modifier.clip(shape).clickable(
                        interactionSource = interactionSource,
                        indication = androidx.compose.material3.ripple(),
                        onClick = onClick
                    )
                } else Modifier
            ),
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun RutaMetricTile(
    icon: String,
    label: String,
    value: String,
    unit: String? = null,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    onClick: () -> Unit
) {
    val colors = LocalRutaColors.current
    val spoken = if (unit.isNullOrBlank()) "$label $value" else "$label $value $unit"
    RutaCard(
        modifier = modifier
            .defaultMinSize(minHeight = 96.dp)
            .semantics(mergeDescendants = true) { contentDescription = "$spoken. Double-tap for details" },
        radius = RutaRadius.tile,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        onClick = onClick
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RutaIcon(
                icon,
                size = 16.dp,
                tint = if (dimmed) colors.onSurfaceVariant.copy(alpha = 0.6f) else colors.onSurfaceVariant
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = if (dimmed) colors.onSurfaceVariant else colors.onSurface,
                maxLines = 1
            )
            if (!unit.isNullOrBlank()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = unit,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
        }
    }
}

/**
 * 32 dp chip centered inside a 48 dp minimum touch target.
 */
@Composable
fun RutaChip(
    label: String,
    modifier: Modifier = Modifier,
    icon: String? = null,
    containerColor: Color = LocalRutaColors.current.surfaceContainerHigh,
    contentColor: Color = LocalRutaColors.current.onSurface,
    borderColor: Color? = LocalRutaColors.current.outlineVariant,
    onClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(RutaRadius.chip)
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = RutaSpacing.minTouchTarget, minHeight = RutaSpacing.minTouchTarget)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.height(32.dp),
            shape = shape,
            color = containerColor,
            border = borderColor?.let { BorderStroke(1.dp, it) }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (icon != null) {
                    RutaIcon(icon, size = 18.dp, tint = contentColor)
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = contentColor,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun RutaDemoChip(scenarioLabel: String, onClick: () -> Unit) {
    val colors = LocalRutaColors.current
    RutaChip(
        label = if (scenarioLabel.isBlank()) "Demo" else "Demo · $scenarioLabel",
        icon = "explore",
        containerColor = Color.Transparent,
        contentColor = colors.tertiary,
        borderColor = colors.outline,
        onClick = onClick
    )
}

@Composable
fun RutaPrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val view = LocalView.current
    Button(
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            onClick()
        },
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = RutaSpacing.minRowHeight),
        shape = RoundedCornerShape(50),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp)
    ) {
        if (icon != null) {
            RutaIcon(icon, size = 20.dp, tint = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
fun RutaTonalButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val colors = LocalRutaColors.current
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = RutaSpacing.minTouchTarget),
        shape = RoundedCornerShape(50),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = colors.secondaryContainer,
            contentColor = colors.onSecondaryContainer
        )
    ) {
        if (icon != null) {
            RutaIcon(icon, size = 18.dp, tint = colors.onSecondaryContainer)
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun RutaOutlinedButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: String? = null,
    onClick: () -> Unit
) {
    val colors = LocalRutaColors.current
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = RutaSpacing.minTouchTarget),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, colors.outline)
    ) {
        if (icon != null) {
            RutaIcon(icon, size = 18.dp, tint = colors.primary)
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
    }
}

@Composable
fun RutaTextButton(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalRutaColors.current.primary,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = RutaSpacing.minTouchTarget),
        shape = RoundedCornerShape(50)
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = color)
    }
}

@Composable
fun RutaSectionHeader(title: String, modifier: Modifier = Modifier, trailing: (@Composable RowScope.() -> Unit)? = null) {
    val colors = LocalRutaColors.current
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) trailing()
    }
}

@Composable
fun RutaListGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalRutaColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RutaRadius.listOuter),
        color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(content = content)
    }
}

@Composable
fun RutaListRow(
    headline: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    supportingColor: Color = LocalRutaColors.current.onSurfaceVariant,
    icon: String? = null,
    iconFilled: Boolean = false,
    iconTint: Color = LocalRutaColors.current.onSurfaceVariant,
    iconContainerColor: Color = LocalRutaColors.current.surfaceContainerHigh,
    leadingContent: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    headlineColor: Color = LocalRutaColors.current.onSurface,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalRutaColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = RutaSpacing.minRowHeight)
            .then(if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = RutaSpacing.l, vertical = RutaSpacing.m),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingContent != null) {
            leadingContent()
            Spacer(Modifier.width(RutaSpacing.l))
        } else if (icon != null) {
            Box(
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(iconContainerColor),
                contentAlignment = Alignment.Center
            ) {
                RutaIcon(icon, filled = iconFilled, size = 20.dp, tint = iconTint)
            }
            Spacer(Modifier.width(RutaSpacing.m))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = headline,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) headlineColor else colors.onSurface.copy(alpha = 0.38f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!supporting.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) supportingColor else colors.onSurfaceVariant.copy(alpha = 0.38f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(RutaSpacing.m))
            trailing()
        }
    }
}

@Composable
fun RutaSwitchRow(
    headline: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    icon: String? = null,
    enabled: Boolean = true
) {
    val view = LocalView.current
    val colors = LocalRutaColors.current
    RutaListRow(
        headline = headline,
        supporting = supporting,
        icon = icon,
        enabled = enabled,
        modifier = modifier,
        onClick = if (enabled) {
            {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onCheckedChange(!checked)
            }
        } else null,
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onCheckedChange(it)
                },
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colors.onPrimary,
                    checkedTrackColor = colors.primary,
                    uncheckedThumbColor = colors.onSurfaceVariant,
                    uncheckedTrackColor = colors.surfaceContainerHighest,
                    uncheckedBorderColor = colors.outline
                )
            )
        }
    )
}

@Composable
fun RutaSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalRutaColors.current
    val view = LocalView.current
    val trackShape = RoundedCornerShape(12.dp)
    val thumbShape = RoundedCornerShape(9.dp)
    val thumbColor = if (colors.isDark) colors.surfaceContainerHighest else colors.surfaceContainerLowest
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = RutaSpacing.minTouchTarget)
            .clip(trackShape)
            .background(colors.surfaceContainerHigh)
            .border(1.dp, colors.outlineVariant, trackShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(thumbShape)
                    .clickable(enabled = enabled) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSelect(index)
                    },
                shape = thumbShape,
                color = if (selected) thumbColor else Color.Transparent,
                border = if (selected) BorderStroke(1.dp, colors.outlineVariant) else null
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RutaExplainSheet(
    sheet: ExplainSheet,
    onDismiss: () -> Unit
) {
    val colors = LocalRutaColors.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = RutaRadius.sheet, topEnd = RutaRadius.sheet),
        containerColor = colors.surfaceContainerLow,
        contentColor = colors.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RutaSpacing.xl)
                .padding(bottom = RutaSpacing.xl)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(40.dp).clip(CircleShape).background(colors.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    RutaIcon(sheet.icon, size = 20.dp, tint = colors.onSecondaryContainer)
                }
                Spacer(Modifier.width(RutaSpacing.m))
                Text(sheet.title, style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
            }
            Spacer(Modifier.height(RutaSpacing.l))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(sheet.value, style = MaterialTheme.typography.displayMedium, color = colors.onSurface)
                if (!sheet.unit.isNullOrBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = sheet.unit,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
                if (!sheet.note.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = sheet.note,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 7.dp)
                    )
                }
            }
            Spacer(Modifier.height(RutaSpacing.s))
            Text(sheet.meaning, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
            if (sheet.rows.isNotEmpty()) {
                Spacer(Modifier.height(RutaSpacing.l))
                RutaListGroup {
                    sheet.rows.forEachIndexed { i, (k, v) ->
                        if (i > 0) HorizontalDivider(color = colors.outlineVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = RutaSpacing.l, vertical = RutaSpacing.m),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(k, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            Spacer(Modifier.width(RutaSpacing.m))
                            Text(v, style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                        }
                    }
                }
            }
            if (!sheet.historyLabel.isNullOrBlank() && sheet.onHistory != null) {
                Spacer(Modifier.height(RutaSpacing.l))
                RutaTonalButton(
                    text = sheet.historyLabel,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        onDismiss()
                        sheet.onHistory.invoke()
                    }
                )
            }
        }
    }
}

/**
 * Wraps an existing Android View (e.g., InstrumentCluster, LineChart, BarChart, RouteView)
 * cleanly in Compose while preserving its measurements and updates.
 */
@Composable
fun <T : View> RutaAndroidView(
    factory: (Context) -> T,
    modifier: Modifier = Modifier,
    update: (T) -> Unit = {}
) {
    AndroidView(
        factory = { ctx ->
            factory(ctx).also { v -> (v.parent as? ViewGroup)?.removeView(v) }
        },
        modifier = modifier,
        update = update
    )
}

/**
 * Bridges a Compose tab screen into MainActivity's existing Screen contract during staged migration.
 */
class ComposeScreen(
    context: Context,
    private val onShowCallback: () -> Unit = {},
    private val onHideCallback: () -> Unit = {},
    private val onRenderCallback: (Long) -> Unit = {},
    private val onBackCallback: () -> Boolean = { false },
    private val onDisposeCallback: () -> Unit = {},
    content: @Composable () -> Unit
) : Screen {
    private val composeView = ComposeView(context).apply {
        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent {
            RutaTheme(
                connected = RutaThemeState.connected,
                brand = RutaThemeState.brand,
                themeMode = RutaThemeState.mode
            ) {
                content()
            }
        }
    }
    override val view: View = composeView
    override fun onShow() = onShowCallback()
    override fun onHide() = onHideCallback()
    override fun render(now: Long) = onRenderCallback(now)
    override fun onBack(): Boolean = onBackCallback()
    override fun dispose() = onDisposeCallback()
}
