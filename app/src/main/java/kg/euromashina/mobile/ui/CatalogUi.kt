package kg.euromashina.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kg.euromashina.mobile.AppState
import kg.euromashina.mobile.CatalogDetailState
import kg.euromashina.mobile.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun catalogTime(time: Long): String = if (time == 0L) "ещё не выполнялась" else
    Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))

@Composable
fun CatalogScreen(state: AppState, onOpen: (CatalogKind, CatalogItem) -> Unit) {
    var kindName by rememberSaveable { mutableStateOf(CatalogKind.PRODUCTS.name) }
    val kind = CatalogKind.valueOf(kindName)
    val holder = rememberSaveableStateHolder()
    val productCount = remember(state.products) { state.products.count { !it.isFolder } }
    val customerCount = remember(state.customers) { state.customers.count { !it.isFolder } }
    Column(Modifier.padding(horizontal = 8.dp).padding(top = 4.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(CatalogKind.PRODUCTS to "Товары ($productCount)", CatalogKind.CUSTOMERS to "Контрагенты ($customerCount)").forEach { (entry, title) ->
                Surface(color = if (kind == entry) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.weight(1f).height(32.dp).clickable(role = Role.Tab) { kindName = entry.name }) {
                    Box(contentAlignment = Alignment.Center) { Text(title, fontSize = 13.sp, lineHeight = 16.sp,
                        fontWeight = if (kind == entry) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
        holder.SaveableStateProvider(kind.name) {
            CatalogBrowser(kind, if (kind == CatalogKind.PRODUCTS) state.products else state.customers,
                enabled = !state.busy, onOpen = { onOpen(kind, it) }, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
fun CatalogLoadingScreen(state: AppState, onSync: () -> Unit, onOpenCatalogs: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Загрузка данных", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Номенклатура: «Услуга покупка». Контрагенты: «Покупатели». Вложенные группы включены. Обновление автоматически при входе и каждые 15 минут открытого сеанса.")
        Text("Последняя успешная загрузка: ${catalogTime(state.lastCatalogSync)}", style = MaterialTheme.typography.bodySmall)
        listOf("Номенклатура" to state.products, "Контрагенты" to state.customers).forEach { (title, rows) ->
            val counts = remember(rows) { rows.count { !it.isFolder } to rows.count { it.isFolder } }
            OutlinedCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text("Элементов: ${counts.first} · Папок: ${counts.second}")
            } }
        }
        if (!state.demoMode && state.lastCatalogSync > 0 && state.priceRecordCount == 0) Text("Регистр ЦеныНоменклатуры пуст или в нём нет доступных записей. Для подстановки цены заполните цены в 1С.", color = MaterialTheme.colorScheme.error)
        if (state.demoMode) Text("Открыт учебный режим. Для загрузки войдите под пользователем 1С.")
        state.syncError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.catalogSyncing) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(state.syncProgress ?: "Выполняется запрос к 1С…", style = MaterialTheme.typography.bodyMedium)
        }
        Button(onClick = onSync, enabled = !state.catalogSyncing && !state.demoMode, modifier = Modifier.fillMaxWidth().testTag("catalog-sync")) {
            Text("Загрузить справочники из 1С")
        }
        OutlinedButton(onClick = onOpenCatalogs, modifier = Modifier.fillMaxWidth().testTag("open-catalogs")) { Text("Открыть списки") }
    }
}

@Composable
private fun CompactCatalogSearch(kind: CatalogKind, value: String, onChange: (String) -> Unit, onSearch: () -> Unit, modifier: Modifier = Modifier) {
    BasicTextField(value = value, onValueChange = onChange, singleLine = true,
        textStyle = LocalTextStyle.current.copy(fontSize = 14.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        modifier = modifier.height(40.dp).testTag("catalog-search").semantics { contentDescription = "Поиск по всему справочнику" },
        decorationBox = { inner ->
            Surface(shape = MaterialTheme.shapes.small, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty()) Text(if (kind == CatalogKind.PRODUCTS) "Название, код, артикул" else "Название, код, ИНН",
                            fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        inner()
                    }
                    if (value.isNotEmpty()) Box(Modifier.width(32.dp).fillMaxHeight().clickable(role = Role.Button) { onChange("") }
                        .semantics { contentDescription = "Очистить поиск" }, contentAlignment = Alignment.Center) { Text("×", fontSize = 20.sp) }
                }
            }
        })
}

@Composable
fun CatalogBrowser(
    kind: CatalogKind,
    entries: List<CatalogItem>,
    enabled: Boolean,
    onOpen: (CatalogItem) -> Unit,
    modifier: Modifier = Modifier,
    onPick: ((CatalogItem) -> Unit)? = null,
    emptyText: String? = null,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var showPath by remember { mutableStateOf(false) }
    var folderId by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable(folderId, query) { mutableIntStateOf(50) }
    val index by produceState<CatalogIndex?>(null, entries) {
        value = null
        value = withContext(Dispatchers.Default) { CatalogIndex(entries) }
    }
    val page by produceState<CatalogPage?>(null, index, folderId, query, limit) {
        value = null
        val ready = index ?: return@produceState
        if (query.isNotBlank()) delay(120)
        value = withContext(Dispatchers.Default) { ready.page(folderId, query, limit) }
    }
    val path = index?.path(folderId).orEmpty()
    val listState = rememberLazyListState()
    var lastLocation by rememberSaveable { mutableStateOf("$folderId|$query") }
    LaunchedEffect(folderId, query) {
        val key = "$folderId|$query"
        if (lastLocation != key) { lastLocation = key; listState.scrollToItem(0) }
    }
    LaunchedEffect(index) { if (index != null && folderId.isNotBlank() && path.isEmpty()) folderId = "" }
    BackHandler(enabled = folderId.isNotBlank() || query.isNotBlank()) {
        if (query.isNotBlank()) query = "" else folderId = path.dropLast(1).lastOrNull()?.id.orEmpty()
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val current = page
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box {
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.size(40.dp).testTag("catalog-path").clickable { showPath = true }
                        .semantics { contentDescription = "Папки справочника" }) {
                    Box(contentAlignment = Alignment.Center) { Text("▸", fontSize = 20.sp) }
                }
                DropdownMenu(expanded = showPath, onDismissRequest = { showPath = false }) {
                    DropdownMenuItem(text = { Text("Корень справочника") }, modifier = Modifier.testTag("catalog-root"),
                        onClick = { folderId = ""; query = ""; showPath = false })
                    path.forEach { folder ->
                        DropdownMenuItem(text = { Text(folder.name) }, onClick = { folderId = folder.id; query = ""; showPath = false })
                    }
                    if (current != null) Text("Показано ${current.items.size} из ${current.total}", fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                }
            }
            CompactCatalogSearch(kind, query, { query = it }, { focusManager.clearFocus(); keyboard?.hide() }, Modifier.weight(1f))
        }
        if (current == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("catalog-list").semantics { contentDescription = if (current == null) "Загрузка списка" else "Показано ${current.items.size} из ${current.total}" }, state = listState,
            contentPadding = PaddingValues(bottom = 8.dp)) {
            if (current != null && current.total == 0) item {
                Text(if (entries.isEmpty() && emptyText != null) emptyText else if (entries.isEmpty()) "Справочник ещё не загружен. Откройте страницу «Загрузка» в главном меню."
                    else if (query.isNotBlank()) "Ничего не найдено во всём загруженном справочнике."
                    else "Эта папка пуста.", modifier = Modifier.padding(vertical = 24.dp))
            }
            items(current?.items.orEmpty(), key = { it.id }) { item ->
                Column(Modifier.fillMaxWidth().testTag("catalog-item-${item.id}")
                    .clickable(enabled = enabled) {
                        focusManager.clearFocus(force = true)
                        keyboard?.hide()
                        if (item.isFolder) { folderId = item.id; query = "" }
                        else if (onPick != null) onPick(item) else onOpen(item)
                    }) {
                    Row(Modifier.heightIn(min = 52.dp).padding(start = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (item.isFolder) Text("▸", fontSize = 18.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(20.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("catalog-name-${item.id}"))
                            val subtitle = listOf(if (item.isFolder) "Папка" else "", item.subtitle).filter { it.isNotBlank() }.joinToString(" · ")
                            if (subtitle.isNotBlank()) Text(subtitle, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        }
                        Box(Modifier.width(36.dp).height(40.dp).testTag("catalog-info-${item.id}")
                            .clickable(enabled = enabled, role = Role.Button) { focusManager.clearFocus(force = true); keyboard?.hide(); onOpen(item) }
                            .semantics { contentDescription = "Карточка: ${item.name}" }, contentAlignment = Alignment.Center) {
                            Text("ⓘ", fontSize = 20.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            if (current != null && current.items.size < current.total) item {
                OutlinedButton(onClick = { limit += 50 }, modifier = Modifier.fillMaxWidth().testTag("catalog-more")) { Text("Показать ещё 50") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogPickerDialog(
    kind: CatalogKind,
    entries: List<CatalogItem>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onPick: (CatalogItem) -> Unit,
    onInspect: (CatalogKind, CatalogItem, ((CatalogItem) -> Unit)?) -> Unit,
    title: String = if (kind == CatalogKind.PRODUCTS) "Выбор товара" else "Выбор контрагента",
    emptyText: String? = null,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().fillMaxSize()) {
                TopAppBar(title = { Text(title, fontSize = 16.sp) },
                    expandedHeight = 48.dp, actions = { TextButton(onClick = onDismiss) { Text("Закрыть", fontSize = 13.sp) } })
                CatalogBrowser(kind, entries, enabled, onOpen = { onInspect(kind, it, onPick) }, onPick = onPick, emptyText = emptyText,
                    modifier = Modifier.padding(horizontal = 8.dp).weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogDetailDialog(detail: CatalogDetailState, onDismiss: () -> Unit, onRefresh: () -> Unit, onPick: ((CatalogItem) -> Unit)? = null) {
    var navigation by rememberSaveable(detail.item.id) { mutableStateOf(emptyList<String>()) }
    var query by rememberSaveable(detail.item.id) { mutableStateOf("") }
    val fields = navigation.fold(detail.fields) { rows, key -> rows.firstOrNull { it.key == key }?.children.orEmpty() }
    val visible = fields.filter { (it.title + " " + it.value).contains(query, ignoreCase = true) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            BackHandler(enabled = navigation.isNotEmpty()) { navigation = navigation.dropLast(1); query = "" }
            Column(Modifier.safeDrawingPadding().imePadding().fillMaxSize()) {
                TopAppBar(title = { Text(if (detail.item.isFolder) "Карточка группы" else if (detail.kind == CatalogKind.PRODUCTS) "Карточка товара" else "Карточка контрагента", maxLines = 2) },
                    actions = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("catalog-detail-close")) { Text("Закрыть") } })
                if (detail.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp).testTag("catalog-detail"), verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 20.dp)) {
                    item {
                        Text(detail.item.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        if (detail.item.subtitle.isNotBlank()) Text(detail.item.subtitle, style = MaterialTheme.typography.bodyMedium)
                        if (detail.groupName.isNotBlank()) Text("Группа: ${detail.groupName}", style = MaterialTheme.typography.bodySmall)
                        Text(if (detail.updatedAt == 0L) "Локальные данные" else
                            "${if (detail.cached) "Сохранённая копия" else "Получено из 1С"} · ${catalogTime(detail.updatedAt)}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (detail.error != null) item { Text(detail.error, color = MaterialTheme.colorScheme.error) }
                    detail.issues.forEach { issue -> item { Text(issue, style = MaterialTheme.typography.bodySmall) } }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (navigation.isNotEmpty()) OutlinedButton(onClick = { navigation = navigation.dropLast(1); query = "" }) { Text("Назад к реквизитам") }
                            OutlinedButton(onClick = onRefresh, enabled = !detail.loading) { Text("Обновить карточку") }
                        }
                    }
                    item { OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                        label = { Text("Поиск по реквизитам") }, modifier = Modifier.fillMaxWidth()) }
                    if (visible.isEmpty() && !detail.loading) item { Text("Дополнительных реквизитов нет или они ещё не загружены.") }
                    items(visible, key = { it.key }) { field ->
                        OutlinedCard(Modifier.fillMaxWidth().then(if (field.children.isNotEmpty()) Modifier.clickable {
                            navigation = navigation + field.key; query = ""
                        } else Modifier)) {
                            Column(Modifier.padding(12.dp)) {
                                Text(field.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                if (field.children.isEmpty()) SelectionContainer { Text(field.value) }
                                else Text("${field.value}  ›", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                if (onPick != null && !detail.item.isFolder) Button(onClick = { onPick(detail.item) }, enabled = !detail.loading,
                    modifier = Modifier.padding(16.dp).fillMaxWidth().testTag("catalog-detail-pick")) { Text(if (detail.kind == CatalogKind.PRODUCTS) "Выбрать товар" else "Выбрать контрагента") }
            }
        }
    }
}
