package com.droidshield.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidshield.app.DroidShieldViewModel
import com.droidshield.app.ui.components.EmptyStateView
import com.droidshield.app.ui.components.EvidenceThumbnail
import com.droidshield.app.ui.components.ExpandableSection
import com.droidshield.app.ui.components.SocCard
import com.droidshield.app.ui.components.StatusBadge
import com.droidshield.app.ui.components.formatSocTimestamp
import com.droidshield.app.ui.components.severityTone
import com.droidshield.app.ui.theme.LocalSocSpacing
import com.droidshield.app.ui.theme.SocAmber
import com.droidshield.app.ui.theme.SocCyan
import com.droidshield.app.ui.theme.SocEmerald
import com.droidshield.core.models.IncidentProcessingStatus
import com.droidshield.security.camera.AuthorizedEvidenceCaptureActivity

@Composable
fun IncidentsScreen(viewModel: DroidShieldViewModel) {
    val context = LocalContext.current
    val spacing = LocalSocSpacing.current
    val incidents by viewModel.incidents.collectAsStateWithLifecycle()
    val evidence by viewModel.evidence.collectAsStateWithLifecycle()
    var expandedIncidentId by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        item {
            SocCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Authorized Evidence Capture", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Foreground CameraX session compliant with Android 13/14 privacy indicator.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val latestIncidentId = incidents.firstOrNull()?.incidentId
                            context.startActivity(
                                AuthorizedEvidenceCaptureActivity.createIntent(
                                    context = context,
                                    note = "Owner-authorized foreground evidence capture",
                                    incidentId = latestIncidentId,
                                ),
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Capture")
                    }
                }
            }
        }

        if (evidence.isNotEmpty()) {
            item {
                Text(
                    text = "Stored Evidence (${evidence.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(evidence.take(5), key = { it.evidenceId }) { ev ->
                SocCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        EvidenceThumbnail(
                            localPath = ev.localPath,
                            modifier = Modifier.size(64.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ev.evidenceId, style = MaterialTheme.typography.labelMedium, color = SocCyan)
                            Text(ev.authorizationNote, style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = formatSocTimestamp(ev.capturedAtEpochMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(4.dp))
                            StatusBadge(
                                label = if (ev.uploadedToCloud) "SYNCED CLOUD" else "LOCAL STORAGE",
                                tone = if (ev.uploadedToCloud) SocEmerald else SocAmber,
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Incident Timeline (${incidents.size})",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (incidents.isEmpty()) {
            item {
                EmptyStateView(
                    icon = Icons.Default.Warning,
                    title = "No Security Incidents",
                    subtitle = "Recorded security events, timestamps, locations, and linked evidence will appear here.",
                )
            }
        } else {
            items(incidents, key = { it.incidentId }) { inc ->
                val isExpanded = expandedIncidentId == inc.incidentId
                val linkedEvidence = evidence.filter {
                    it.incidentId == inc.incidentId || inc.evidenceRefs.contains(it.evidenceId)
                }
                ExpandableSection(
                    title = inc.type.name,
                    subtitle = "${formatSocTimestamp(inc.occurredAtEpochMs)} • ${inc.summary}",
                    badgeLabel = inc.severity.name,
                    badgeColor = severityTone(inc.severity.name),
                    expanded = isExpanded,
                    onToggle = {
                        expandedIncidentId = if (isExpanded) null else inc.incidentId
                    },
                ) {
                    Text(inc.summary, style = MaterialTheme.typography.bodySmall)
                    Text("Incident ID: ${inc.incidentId}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Device ID: ${inc.deviceId}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (inc.latitude != null && inc.longitude != null) {
                        Text(
                            text = "Location: ${"%.5f".format(inc.latitude)}, ${"%.5f".format(inc.longitude)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = SocCyan,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusBadge(
                            label = inc.processingStatus.name,
                            tone = when (inc.processingStatus) {
                                IncidentProcessingStatus.SYNCED_CLOUD, IncidentProcessingStatus.RESOLVED -> SocEmerald
                                IncidentProcessingStatus.LOCAL_PENDING_SYNC -> SocAmber
                                IncidentProcessingStatus.RECORDED -> SocCyan
                            },
                        )
                        if (inc.processingStatus != IncidentProcessingStatus.RESOLVED) {
                            OutlinedButton(
                                onClick = { viewModel.resolveIncident(inc.incidentId) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("Mark Resolved", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    if (linkedEvidence.isNotEmpty()) {
                        Text("Linked Evidence (${linkedEvidence.size})", style = MaterialTheme.typography.labelSmall, color = SocCyan)
                        linkedEvidence.forEach { ev ->
                            EvidenceThumbnail(
                                localPath = ev.localPath,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp)
                                    .padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
