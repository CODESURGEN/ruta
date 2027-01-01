package dev.codesurgen.ruta

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

data class OnboardingPermissionUi(
    val permission: AppPermission,
    val title: String,
    val supporting: String,
    val icon: String,
    val isMissing: Boolean,
    val isBlocked: Boolean
)

@Composable
fun WelcomeStepUi(
    subtitle: String,
    onContinue: () -> Unit,
    onExploreDemo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalRutaColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(horizontal = RutaSpacing.screenMargin),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(1f))
        RutaBrandMark(size = 72.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Ruta",
            style = MaterialTheme.typography.displaySmall,
            color = colors.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        RutaListGroup {
            RutaListRow(
                headline = "Live range",
                supporting = "Battery charge and learned km per %",
                icon = "battery_5_bar"
            )
            HorizontalDivider(color = colors.outlineVariant)
            RutaListRow(
                headline = "Directions on your scooter",
                supporting = "Turn arrow, distance and road from Maps",
                icon = "navigation"
            )
            HorizontalDivider(color = colors.outlineVariant)
            RutaListRow(
                headline = "Rides and insights",
                supporting = "GPS routes, charging sessions and trends",
                icon = "route"
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "No account. No cloud. No ads.",
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.weight(1f))
        RutaTonalButton(
            text = "Explore demo",
            onClick = onExploreDemo,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        RutaPrimaryButton(
            text = "Continue",
            onClick = onContinue,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun PermissionsStepUi(
    items: List<OnboardingPermissionUi>,
    onRequest: (AppPermission) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalRutaColors.current
    val missing = items.filter { it.isMissing }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.background)
            .padding(horizontal = RutaSpacing.screenMargin, vertical = 12.dp)
    ) {
        Text(
            text = "Allow access",
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Only what your rides need.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
        RutaListGroup {
            if (missing.isEmpty()) {
                RutaListRow(
                    headline = "All granted",
                    supporting = "Ready to find your scooter",
                    icon = "check_circle",
                    iconFilled = true,
                    iconContainerColor = colors.primaryContainer,
                    iconTint = colors.onPrimaryContainer
                )
            } else {
                missing.forEachIndexed { idx, perm ->
                    if (idx > 0) HorizontalDivider(color = colors.outlineVariant)
                    RutaListRow(
                        headline = perm.title,
                        supporting = if (perm.isBlocked) "Blocked" else perm.supporting,
                        supportingColor = if (perm.isBlocked) colors.error else colors.onSurfaceVariant,
                        icon = perm.icon,
                        trailing = {
                            RutaTonalButton(
                                text = if (perm.isBlocked) "Settings" else "Allow",
                                onClick = { onRequest(perm.permission) }
                            )
                        },
                        onClick = { onRequest(perm.permission) }
                    )
                }
            }
        }
        val grantedCount = items.size - missing.size
        if (missing.isNotEmpty() && grantedCount > 0) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RutaIcon("check_circle", filled = true, tint = colors.primary, size = 18.dp)
                Text(
                    text = "$grantedCount already granted",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
        }
    }
}
