package kg.euromashina.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kg.euromashina.mobile.ContractState
import kg.euromashina.mobile.data.CatalogItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContractPickerDialog(customerName: String, state: ContractState, enabled: Boolean,
    onRefresh: () -> Unit, onPick: (CatalogItem?) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable(state.customerId) { mutableStateOf("") }
    val rows = remember(state.items, query) {
        state.items.filter { (it.name + " " + it.code + " " + it.attribute("НомерДоговора")).contains(query.trim(), ignoreCase = true) }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("contract-picker")) {
            Column(Modifier.safeDrawingPadding().imePadding().fillMaxSize()) {
                TopAppBar(title = { Text("Договор контрагента", fontSize = 16.sp) }, expandedHeight = 48.dp,
                    actions = { TextButton(onClick = onDismiss) { Text("Закрыть") } })
                Text(customerName, modifier = Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text("Название или номер договора") }, modifier = Modifier.fillMaxWidth().padding(8.dp).testTag("contract-search"))
                if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp)) }
                if (state.cached && state.items.isNotEmpty()) Text("Показаны сохранённые договоры", modifier = Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { onPick(null) }, enabled = enabled) { Text("Без договора") }
                    TextButton(onClick = onRefresh, enabled = enabled && !state.loading) { Text("Обновить") }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("contract-list")) {
                    if (rows.isEmpty() && !state.loading) item {
                        Text(if (state.error != null) "Договоры не удалось загрузить" else if (query.isBlank()) "У контрагента нет доступных договоров" else "Ничего не найдено",
                            modifier = Modifier.padding(16.dp))
                    }
                    items(rows, key = { it.id }) { item ->
                        Column(Modifier.fillMaxWidth().testTag("contract-item-${item.id}").clickable(enabled = enabled) { onPick(item) }.padding(12.dp)) {
                            Text(item.name, style = MaterialTheme.typography.bodyLarge)
                            val info = listOf(item.attribute("НомерДоговора").ifBlank { item.code }.takeIf { it.isNotBlank() }?.let { "№ $it" },
                                item.attribute("ДатаДоговора").take(10).takeIf { it.isNotBlank() && !it.startsWith("0001-") }).filterNotNull().joinToString(" · ")
                            if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
