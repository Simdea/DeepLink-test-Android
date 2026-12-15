package com.simdea.deeplinktester.ui.composables

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.data.EnvironmentWithVariables

/**
 * Compact TopAppBar switcher for selecting the active environment or opening the environment manager.
 */
@Composable
fun EnvironmentSelectorChip(
    environments: List<EnvironmentWithVariables>,
    activeEnvironment: EnvironmentWithVariables?,
    onSelectEnvironment: (Int?) -> Unit,
    onManageEnvironments: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        FilterChip(
            selected = activeEnvironment != null,
            onClick = { expanded = true },
            label = {
                Text(
                    text = activeEnvironment?.environment?.name ?: "No Env",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Layers,
                    contentDescription = "Environment",
                    modifier = Modifier.size(16.dp)
                )
            },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Default.ArrowDropDown,
                    contentDescription = "Select Environment",
                    modifier = Modifier.size(18.dp)
                )
            }
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            DropdownMenuItem(
                text = { Text("No Environment") },
                trailingIcon = if (activeEnvironment == null) {
                    {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    null
                },
                onClick = {
                    onSelectEnvironment(null)
                    expanded = false
                }
            )

            if (environments.isNotEmpty()) {
                HorizontalDivider()
                environments.forEach { envWithVars ->
                    val isSelected = activeEnvironment?.environment?.id == envWithVars.environment.id
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    text = envWithVars.environment.name,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "${envWithVars.variables.size} variables",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        },
                        trailingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            onSelectEnvironment(envWithVars.environment.id)
                            expanded = false
                        }
                    )
                }
            }

            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Manage Environments") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    expanded = false
                    onManageEnvironments()
                }
            )
        }
    }
}
