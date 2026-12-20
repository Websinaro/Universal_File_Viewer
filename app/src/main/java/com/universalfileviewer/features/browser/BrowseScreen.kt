@file:OptIn(ExperimentalMaterial3Api::class)

package com.universalfileviewer.features.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.universalfileviewer.ui.components.SectionCard

/** What the system file picker should offer. The picker filters by the MIME type a provider *reports*. */
enum class PickerFilter(val label: String, val description: String, val mimeTypes: Array<String>) {
    ANY("Any file", "Everything, including files with no known type.", arrayOf("*/*")),
    TEXT("Text & code", "Plain text, logs, source code, scripts, config files.", arrayOf("text/*", "application/x-sh", "application/javascript", "application/sql")),
    DATA("Structured data", "JSON, XML, CSV, TSV and YAML.", arrayOf("application/json", "application/xml", "text/xml", "text/csv", "text/tab-separated-values", "application/yaml", "application/x-yaml")),
}

@Composable
fun BrowseScreen(onPick: (Array<String>) -> Unit, modifier: Modifier = Modifier) {
    var filterName by rememberSaveable { mutableStateOf(PickerFilter.ANY.name) }
    val filter = PickerFilter.valueOf(filterName)

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Open a file", style = MaterialTheme.typography.headlineMedium)

        SectionCard("Show in the picker") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (f in PickerFilter.entries) {
                        FilterChip(selected = f == filter, onClick = { filterName = f.name }, label = { Text(f.label) })
                    }
                }
                Text(filter.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "Filters use the type your storage app reports, which can be wrong. If a file is greyed out, choose Any file.",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Button(onClick = { onPick(filter.mimeTypes) }, modifier = Modifier.fillMaxWidth()) { Text("Choose file") }

        SectionCard("Why there is no storage permission") {
            Text(
                "Files are opened through the system document picker (Storage Access Framework). You grant read access to one file at a time, " +
                    "from local storage or any cloud or document app that offers files. The app can never write, rename, move or delete what you open.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
