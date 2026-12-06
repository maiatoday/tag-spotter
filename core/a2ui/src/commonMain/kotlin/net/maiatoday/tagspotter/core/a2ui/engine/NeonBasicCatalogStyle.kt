package net.maiatoday.tagspotter.core.a2ui.engine

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

val NEON_A2UI_DEFAULT_SPACING = 8.dp

enum class NeonButtonVariant {
    PRIMARY,
    SECONDARY,
    BORDERLESS
}

/**
 * Shared TagSpotter Neon-styled A2UI Card used by both KMP (`a2ui-4k`) and Android Jetpack (`androidx.a2ui`)
 * Basic Catalog overrides so surfaces match the custom Neon domain cards.
 */
@Composable
fun NeonA2uiCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f))
    ) {
        Box(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}

/**
 * Shared TagSpotter Neon-styled A2UI Button used by both KMP (`a2ui-4k`) and Android Jetpack (`androidx.a2ui`).
 */
@Composable
fun NeonA2uiButton(
    variant: NeonButtonVariant,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    val buttonModifier = modifier.padding(vertical = 4.dp)
    when (variant) {
        NeonButtonVariant.PRIMARY -> Button(
            onClick = onClick,
            enabled = enabled,
            modifier = buttonModifier,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            ),
            content = content
        )
        NeonButtonVariant.BORDERLESS -> TextButton(
            onClick = onClick,
            enabled = enabled,
            modifier = buttonModifier,
            colors = ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.primaryContainer
            ),
            content = content
        )
        NeonButtonVariant.SECONDARY -> OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = buttonModifier,
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.onSurface
            ),
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f)
            ),
            content = content
        )
    }
}

/**
 * Shared TagSpotter Neon-styled ChoicePicker that matches Jetpack A2UI semantics:
 * - Defaults to mutuallyExclusive (single-select) rendered as a compact ExposedDropdownMenuBox
 * - Honors `displayStyle = "chips"` with a FlowRow of Neon FilterChips
 * - Renders Checkbox rows for `multipleSelection`
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NeonA2uiChoicePicker(
    label: String?,
    options: List<Pair<String, String>>,
    selectedValues: Set<String>,
    multipleSelection: Boolean,
    displayStyle: String?,
    errorMessage: String?,
    onSelectionChange: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
    filterable: Boolean = false,
    enabled: Boolean = true
) {
    val accent = MaterialTheme.colorScheme.primaryContainer
    val onAccent = MaterialTheme.colorScheme.onPrimaryContainer

    var filterQuery by remember { mutableStateOf("") }
    val visibleOptions = remember(options, filterable, filterQuery) {
        if (!filterable || filterQuery.isBlank()) {
            options
        } else {
            val q = filterQuery.trim().lowercase()
            options.filter { (optLabel, optValue) ->
                optLabel.lowercase().contains(q) || optValue.lowercase().contains(q)
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (filterable) {
            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                enabled = enabled,
                singleLine = true,
                placeholder = { Text("Filter options...") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = accent.copy(alpha = 0.5f),
                    focusedLabelColor = accent
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (displayStyle.equals("chips", ignoreCase = true)) {
            if (!label.isNullOrEmpty()) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                visibleOptions.forEach { (optLabel, optValue) ->
                    val isSelected = optValue in selectedValues
                    FilterChip(
                        selected = isSelected,
                        enabled = enabled,
                        onClick = {
                            if (!enabled) return@FilterChip
                            val updated = if (multipleSelection) {
                                if (isSelected) selectedValues - optValue else selectedValues + optValue
                            } else {
                                setOf(optValue)
                            }
                            onSelectionChange(updated)
                        },
                        label = { Text(optLabel) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent,
                            selectedLabelColor = onAccent
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = enabled,
                            selected = isSelected,
                            borderColor = accent.copy(alpha = 0.6f),
                            selectedBorderColor = accent
                        )
                    )
                }
            }
        } else if (!multipleSelection) {
            var expanded by remember { mutableStateOf(false) }
            val isExpanded = expanded && enabled
            val selectedLabel = options.firstOrNull { (_, value) -> value in selectedValues }?.first ?: ""

            ExposedDropdownMenuBox(
                expanded = isExpanded,
                onExpandedChange = { if (enabled) expanded = !expanded },
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = selectedLabel,
                    onValueChange = {},
                    readOnly = true,
                    enabled = enabled,
                    label = if (!label.isNullOrEmpty()) {
                        { Text(label) }
                    } else null,
                    placeholder = { Text("Select an option") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isExpanded) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accent,
                        unfocusedBorderColor = accent.copy(alpha = 0.5f),
                        focusedLabelColor = accent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled)
                )
                ExposedDropdownMenu(
                    expanded = isExpanded,
                    onDismissRequest = { expanded = false }
                ) {
                    visibleOptions.forEach { (optLabel, optValue) ->
                        DropdownMenuItem(
                            text = { Text(optLabel) },
                            enabled = enabled,
                            onClick = {
                                if (enabled) {
                                    onSelectionChange(setOf(optValue))
                                }
                                expanded = false
                            }
                        )
                    }
                }
            }
        } else {
            if (!label.isNullOrEmpty()) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
            visibleOptions.forEach { (optLabel, optValue) ->
                val isSelected = optValue in selectedValues
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = enabled) {
                            val updated = if (isSelected) selectedValues - optValue else selectedValues + optValue
                            onSelectionChange(updated)
                        }
                        .padding(vertical = 4.dp)
                ) {
                    Checkbox(
                        checked = isSelected,
                        enabled = enabled,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(
                            checkedColor = accent,
                            checkmarkColor = onAccent,
                            uncheckedColor = accent.copy(alpha = 0.7f)
                        )
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = optLabel)
                }
            }
        }

        if (!errorMessage.isNullOrEmpty()) {
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}
