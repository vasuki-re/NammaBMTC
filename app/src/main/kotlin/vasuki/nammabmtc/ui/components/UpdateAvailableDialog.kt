package vasuki.nammabmtc.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import vasuki.nammabmtc.data.updater.AppUpdateInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateAvailableDialog(
    updateInfo: AppUpdateInfo,
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    BasicAlertDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .padding(vertical = 24.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                Text(
                    text = "Update Available: ${updateInfo.versionName}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(16.dp))

                val scrollState = rememberScrollState()
                val normalColor = MaterialTheme.colorScheme.onSurfaceVariant
                val boldColor = MaterialTheme.colorScheme.onSurface

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(scrollState)
                ) {
                    val lines = updateInfo.changelog.split("\n")
                    for (rawLine in lines) {
                        val line = rawLine.trim()
                        if (line.isEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            continue
                        }

                        if (line.startsWith("- ")) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = parseMarkdownText(line.substring(2), normalColor, boldColor),
                                    style = MaterialTheme.typography.bodyMedium,
                                    lineHeight = 20.sp
                                )
                            }
                        } else if (line.startsWith("[") && line.endsWith("]")) {
                            Text(
                                text = line.substring(1, line.length - 1),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                            )
                        } else {
                            Text(
                                text = parseMarkdownText(line, normalColor, boldColor),
                                style = MaterialTheme.typography.bodyMedium,
                                lineHeight = 20.sp,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
                ) {
                    ShadcnButton(
                        text = "Later",
                        onClick = onDismissRequest,
                        variant = ShadcnButtonVariant.GHOST,
                        modifier = Modifier.weight(1f)
                    )
                    ShadcnButton(
                        text = "Download",
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(updateInfo.downloadUrl))
                            runCatching { context.startActivity(intent) }
                            onDismissRequest()
                        },
                        variant = ShadcnButtonVariant.DEFAULT,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

private fun parseMarkdownText(
    text: String,
    normalColor: Color,
    boldColor: Color
): AnnotatedString {
    return buildAnnotatedString {
        var currentIndex = 0
        while (currentIndex < text.length) {
            val startBold = text.indexOf("**", currentIndex)
            if (startBold != -1) {
                val endBold = text.indexOf("**", startBold + 2)
                if (endBold != -1) {
                    withStyle(SpanStyle(color = normalColor)) {
                        append(text.substring(currentIndex, startBold))
                    }
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = boldColor)) {
                        append(text.substring(startBold + 2, endBold))
                    }
                    currentIndex = endBold + 2
                    continue
                }
            }
            withStyle(SpanStyle(color = normalColor)) {
                append(text.substring(currentIndex))
            }
            break
        }
    }
}
