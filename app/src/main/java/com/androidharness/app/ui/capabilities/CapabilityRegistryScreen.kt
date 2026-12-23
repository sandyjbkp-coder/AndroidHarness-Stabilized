package com.androidharness.app.ui.capabilities

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.androidharness.app.AppContainer
import com.androidharness.app.agent.AgentCapability
import com.androidharness.app.agent.CapabilityMapper
import com.androidharness.app.ui.common.AppHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CapabilityRegistryScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val mapper = remember { CapabilityMapper(container.appContext) }
    val scope = rememberCoroutineScope()
    var capabilities by remember { mutableStateOf<List<AgentCapability>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<AgentCapability?>(null) }

    fun refresh() {
        scope.launch {
            loading = true
            withContext(Dispatchers.IO) { mapper.initializeCapabilities() }
            capabilities = mapper.getAllCapabilities()
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    val categories = remember(capabilities) { capabilities.map { it.name }.distinct() }
    val filtered = capabilities.filter { cap ->
        (categoryFilter == null || cap.name == categoryFilter) &&
            (query.isBlank() || cap.name.contains(query, true) || cap.description.contains(query, true) ||
                cap.tools.any { it.contains(query, true) })
    }

    Scaffold(
        topBar = {
            AppHeader(
                title = "Capability Registry",
                subtitle = "${capabilities.count { it.isAvailable }} of ${capabilities.size} available",
                onBack = onBack,
                actions = {
                    IconButton(onClick = { refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search capabilities...") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = categoryFilter == null, onClick = { categoryFilter = null }, label = { Text("All") })
                categories.forEach { cat ->
                    FilterChip(selected = categoryFilter == cat, onClick = { categoryFilter = cat }, label = { Text(cat) })
                }
            }
            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filtered, key = { it.name }) { cap ->
                        CapabilityCard(cap) { selected = cap }
                    }
                    item { Spacer(Modifier.height(8.dp)) }
                }
            }
        }
    }

    selected?.let { cap ->
        CapabilityDetailDialog(cap, onDismiss = { selected = null })
    }
}

@Composable
private fun CapabilityCard(cap: AgentCapability, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Surface(shape = RoundedCornerShape(10.dp), color = if (cap.isAvailable) scheme.primaryContainer else scheme.errorContainer) {
                Icon(
                    if (cap.isAvailable) Icons.Outlined.CheckCircle else Icons.Outlined.Close,
                    contentDescription = null,
                    modifier = Modifier.padding(8.dp).size(18.dp),
                    tint = if (cap.isAvailable) scheme.onPrimaryContainer else scheme.onErrorContainer,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(cap.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(cap.description, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                if (cap.tools.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("Tools: ${cap.tools.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(
                if (cap.isAvailable) "Available" else "Blocked",
                style = MaterialTheme.typography.labelSmall,
                color = if (cap.isAvailable) scheme.primary else scheme.error,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun CapabilityDetailDialog(cap: AgentCapability, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(cap.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Description: ${cap.description}")
                Text("Status: ${if (cap.isAvailable) "Available" else "Blocked"}")
                Text("Tools: ${cap.tools.joinToString(", ").ifBlank { "—" }}")
                Text("Category: ${cap.name}")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
