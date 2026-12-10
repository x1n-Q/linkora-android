package top.linkora.mobile.ui.platform

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import top.linkora.mobile.platform.DiscoveredGenericExtension
import top.linkora.module.contract.LinkoraCapabilityRisk
import top.linkora.module.contract.LinkoraHostCapabilities

/**
 * Capability approval dialog presented to the user before granting an
 * extension access to Linkora Host API capabilities, displaying plain-language
 * explanations and risk badges.
 */
@Composable
fun CapabilityApprovalDialog(
    extension: DiscoveredGenericExtension,
    requestedCapabilities: Set<String>,
    alreadyGranted: Set<String> = emptySet(),
    onApprove: (Set<String>) -> Unit,
    onRevoke: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val hasGrant = alreadyGranted.isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = if (hasGrant) {
                        "Manage ${extension.descriptor.name}"
                    } else {
                        "Allow ${extension.descriptor.name}?"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "${extension.trustTier.label} · ${extension.packageName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                requestedCapabilities.sorted().forEach { cap ->
                    val meta = LinkoraHostCapabilities.metadata(cap)
                    val isGranted = cap in alreadyGranted
                    val riskColor = when (meta?.risk) {
                        LinkoraCapabilityRisk.High -> MaterialTheme.colorScheme.error
                        LinkoraCapabilityRisk.Medium -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.primary
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = meta?.title ?: cap,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = if (isGranted) "Granted" else (meta?.risk?.label ?: "Capability"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = riskColor,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(
                                text = meta?.description ?: "Access to $cap.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (extension.descriptor.optional.isNotEmpty()) {
                    val skipped = extension.descriptor.optional.filterNot { it in requestedCapabilities }
                    if (skipped.isNotEmpty()) {
                        Text(
                            text = "Optional (not granted by default): ${skipped.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (hasGrant && onRevoke != null) {
                Button(onClick = onRevoke) {
                    Text("Revoke")
                }
            } else {
                Button(onClick = { onApprove(requestedCapabilities) }) {
                    Text("Approve")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (hasGrant) "Close" else "Deny")
            }
        },
    )
}
