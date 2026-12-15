package com.simdea.deeplinktester.ui.collectiondetails

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.data.DeeplinkWithCollections
import com.simdea.deeplinktester.data.EnvironmentWithVariables
import com.simdea.deeplinktester.ui.composables.EnvironmentSelectorChip
import com.simdea.deeplinktester.ui.history.HistoryItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionDetailsScreen(
    collectionName: String,
    deeplinks: List<DeeplinkWithCollections>,
    onNavigateUp: () -> Unit,
    onItemClick: (Int) -> Unit,
    onRetry: (Deeplink) -> Unit,
    onRemove: (Deeplink) -> Unit,
    onToggleFavorite: (Deeplink) -> Unit,
    environments: List<EnvironmentWithVariables> = emptyList(),
    activeEnvironment: EnvironmentWithVariables? = null,
    onSelectEnvironment: (Int?) -> Unit = {},
    onManageEnvironments: () -> Unit = {},
    onInspect: ((Deeplink) -> Unit)? = null,
    onRunQaSuite: (() -> Unit)? = null
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = collectionName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateUp) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    EnvironmentSelectorChip(
                        environments = environments,
                        activeEnvironment = activeEnvironment,
                        onSelectEnvironment = onSelectEnvironment,
                        onManageEnvironments = onManageEnvironments
                    )
                }
            )
        },
        floatingActionButton = {
            if (onRunQaSuite != null && deeplinks.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = onRunQaSuite,
                    icon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                    text = { Text("Run QA Suite") }
                )
            }
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(
                items = deeplinks,
                key = { item -> item.deeplink.id }
            ) { item ->
                HistoryItem(
                    item = item,
                    onClick = { onItemClick(item.deeplink.id) },
                    onRetry = { onRetry(item.deeplink) },
                    onRemove = { onRemove(item.deeplink) },
                    onToggleFavorite = { onToggleFavorite(item.deeplink) },
                    onInspect = onInspect?.let { inspectFn ->
                        { inspectFn(item.deeplink) }
                    }
                )
            }
        }
    }
}
