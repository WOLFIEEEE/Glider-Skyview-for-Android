package app.glider.agent.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.ui.theme.GliderColors as C
import app.glider.agent.ui.theme.GliderIcons

@Composable
private fun NumberedStep(n: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(C.AccentTint), contentAlignment = Alignment.Center) {
            Text("$n", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold), color = C.AccentText)
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = C.Ink, modifier = Modifier.weight(1f))
    }
}

/** First run, step 1: turn on the accessibility service. */
@Composable
fun WelcomeScreen(onContinue: () -> Unit) {
    val context = LocalContext.current
    val service by GliderAccessibilityService.instance.collectAsState()
    val on = service != null

    GliderScreen(title = null, onBack = null) {
        item { OnboardingProgress(1) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 8.dp)) {
                GliderMark(72.dp)
                Text("Let Glider work your phone for you", style = MaterialTheme.typography.displaySmall, color = C.Ink, modifier = Modifier.semantics { heading() })
                Text(
                    "Say or type a task. Glider looks at the screen, then taps, types and scrolls for you, and asks before anything risky.",
                    style = MaterialTheme.typography.bodyMedium, color = C.Body,
                )
            }
        }
        item {
            Card(padding = PaddingValues(20.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (on) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconTile(GliderIcons.Check, C.SageTint, C.Sage, round = true)
                            Column {
                                Text("Glider is on", style = MaterialTheme.typography.titleMedium, color = C.Ink)
                                Text("It can now see the screen and act when you give it a task.", style = MaterialTheme.typography.bodySmall, color = C.Muted)
                            }
                        }
                    } else {
                        Text("Turn on Glider", style = MaterialTheme.typography.titleMedium, color = C.Ink)
                        NumberedStep(1, "Tap the button below to open Accessibility settings.")
                        NumberedStep(2, "Find Glider agent and turn it on.")
                        if (Build.VERSION.SDK_INT >= 33) {
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.Cream).padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    "Android says it’s restricted? Open App info, tap ⋮, choose Allow restricted settings, then try again.",
                                    style = MaterialTheme.typography.bodySmall, color = C.Body,
                                )
                                LinkButton("Open App info", {
                                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                                })
                            }
                        }
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (on) {
                    PrimaryButton("Continue", onClick = onContinue, modifier = Modifier.fillMaxWidth())
                } else {
                    PrimaryButton("Open Accessibility settings", onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }, modifier = Modifier.fillMaxWidth())
                    LinkButton("Skip for now", onContinue, modifier = Modifier.align(Alignment.CenterHorizontally), color = C.Body)
                }
            }
        }
    }
}
