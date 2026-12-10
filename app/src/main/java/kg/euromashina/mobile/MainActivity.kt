package kg.euromashina.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kg.euromashina.mobile.data.*
import kg.euromashina.mobile.ui.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF145A46), secondary = Color(0xFF3B685B))) {
                EuroApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EuroApp(model: AppViewModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    if (!state.loggedIn) LoginScreen(state, model::login, model::openDemo, model::authorizeConnectionSettings, model::lockConnectionSettings)
    else key(state.account?.databaseName ?: "demo") { WorkspaceScreen(state, model) }
    state.message?.let { message ->
        AlertDialog(onDismissRequest = model::dismissMessage, title = { Text("Евромашин") }, text = { Text(message) },
            confirmButton = { TextButton(onClick = model::dismissMessage) { Text("Понятно") } })
    }
}

@Composable
internal fun LoginScreen(state: AppState, onLogin: (String, String, String) -> Unit, onDemo: () -> Unit,
    onAuthorizeSettings: (String, String) -> Unit, onLockSettings: () -> Unit) {
    var url by rememberSaveable { mutableStateOf(state.settings.url) }
    var username by rememberSaveable { mutableStateOf(state.settings.username) }
    var password by remember { mutableStateOf("") }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Spacer(Modifier.height(32.dp))
            Text("Евромашин", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Вход в 1С", style = MaterialTheme.typography.titleLarge)
            Text("Используйте свой логин и пароль от базы 1С.")
            if (state.connectionEditorAuthorized && isProgrammerName(username)) OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Адрес базы") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = username, onValueChange = { username = it; url = state.settings.url; onLockSettings() }, label = { Text("Логин 1С") },
                singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Пароль 1С") },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
            if (isProgrammerName(username) && !state.connectionEditorAuthorized) TextButton(
                onClick = { onAuthorizeSettings(username, password) }, enabled = !state.busy,
                modifier = Modifier.fillMaxWidth()) { Text("Настроить адрес базы") }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(onClick = { val secret = password; password = ""; onLogin(if (state.connectionEditorAuthorized && isProgrammerName(username)) url else state.settings.url, username, secret) },
                enabled = !state.busy && url.isNotBlank() && username.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Войти") }
            Text("Пароль действует до выхода или закрытия приложения и не сохраняется на устройстве.", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onDemo, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Посмотреть учебный режим") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceScreen(state: AppState, model: AppViewModel) {
    val tabState = rememberSaveableStateHolder()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.canManageConnection) { if (!state.canManageConnection && tab == 3) tab = 0 }
    var editing by remember { mutableStateOf<Invoice?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Invoice?>(null) }
    var cardPick by remember { mutableStateOf<((CatalogItem) -> Unit)?>(null) }
    val inspect: (CatalogKind, CatalogItem, ((CatalogItem) -> Unit)?) -> Unit = { kind, item, pick ->
        cardPick = pick
        model.openCatalogDetail(kind, item)
    }
    Scaffold(
        topBar = { TopAppBar(title = { Column {
            Text("Евромашин", fontWeight = FontWeight.Bold, fontSize = if (tab == 1 && !creating) 16.sp else 20.sp)
            if (tab != 1 || creating) Text(if (state.demoMode) "Учебный режим" else state.account?.username.orEmpty(), style = MaterialTheme.typography.labelSmall)
        } }, expandedHeight = if (tab == 1 && !creating) 48.dp else 64.dp,
            actions = { TextButton(onClick = model::logout, enabled = !state.busy) { Text("Выйти", fontSize = 13.sp) } }) },
        bottomBar = {
            if (!creating) NavigationBar(modifier = Modifier.navigationBarsPadding().height(64.dp), windowInsets = WindowInsets(0, 0, 0, 0)) {
                (listOf("Счета", "Справочники", "Загрузка") + if (state.canManageConnection) listOf("Подключение") else emptyList()).forEachIndexed { index, label ->
                    NavigationBarItem(selected = tab == index, onClick = { tab = index },
                        icon = { Text(listOf("▤", "≡", "↓", "⚙")[index], fontSize = 18.sp) }, label = { Text(label, fontSize = 11.sp, maxLines = 1) })
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.busy && tab != 2) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (creating) {
                key(editing?.id ?: "new") {
                    RepairInvoiceEditor(state, editing, model::loadContracts, model::loadPrice, inspect,
                        onCancel = { creating = false; editing = null }, onSave = { invoice ->
                            model.saveInvoice(invoice) { creating = false; editing = null }
                        })
                }
            } else tabState.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> InvoicesScreen(state, model::select, { editing = null; creating = true }, model::prepareSending) { detail = it }
                    1 -> CatalogScreen(state) { kind, item -> inspect(kind, item, null) }
                    2 -> CatalogLoadingScreen(state, model::syncCatalogs) { tab = 1 }
                    3 -> if (state.canManageConnection) ConnectionScreen(state, model::checkConnection, model::logout)
                }
            }
        }
    }
    detail?.let { selectedInvoice ->
        val invoice = state.invoices.firstOrNull { it.id == selectedInvoice.id } ?: selectedInvoice
        AlertDialog(onDismissRequest = { detail = null }, title = { Text("Счёт ${invoice.id.take(8)}") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(invoice.customer.name)
                Text("Договор: ${invoice.contract?.name ?: "не выбран"}")
                Text("Госномер: ${invoice.vehiclePlate}")
                Text(invoice.repairDescription)
                if (invoice.remoteNumber.isNotBlank()) Text("Счёт 1С № ${invoice.remoteNumber}")
                if (invoice.message.isNotBlank()) Text(invoice.message)
                Text("${invoice.date.replace('T', ' ')} · ${invoice.status.label}")
                listOf("Детали для ремонта" to invoice.lines, "Услуги" to invoice.services).forEach { (title, rows) ->
                    Text(title, fontWeight = FontWeight.Bold)
                    if (rows.isEmpty()) Text("Не добавлены")
                    rows.forEach { line -> Text("${line.workDescription.ifBlank { line.item.name }}\n${line.quantity.toPlainString()} ${if (line.hourly) "ч" else "ед."} × ${line.price.money()} = ${line.total.money()}") }
                }
                Text("НДС: ${invoiceAmounts(invoice).vat.money()} · НСП: ${invoiceAmounts(invoice).salesTax.money()}")
                Text("Итого: ${invoice.total.money()}", fontWeight = FontWeight.Bold)
                if (invoice.comment.isNotBlank()) Text(invoice.comment)
            } }, confirmButton = { TextButton(onClick = { detail = null }) { Text("Закрыть") } },
            dismissButton = { if (invoice.status in setOf(InvoiceStatus.DRAFT,InvoiceStatus.ERROR)) TextButton(onClick = { editing = invoice; creating = true; detail = null }, enabled = !state.busy) { Text("Изменить") } })
    }
    state.catalogDetail?.let { card ->
        CatalogDetailDialog(card, onDismiss = { model.closeCatalogDetail(); cardPick = null },
            onRefresh = { model.openCatalogDetail(card.kind, card.item) }, onPick = cardPick?.let { pick ->
                { item -> pick(item); model.closeCatalogDetail(); cardPick = null }
            })
    }
}

@Composable
private fun InvoicesScreen(state: AppState, onSelect: (String) -> Unit, onCreate: () -> Unit, onSend: () -> Unit, onDetail: (Invoice) -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Счета на оплату", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Выберите счета для отправки в 1С. Они будут созданы без проведения.", style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onCreate, enabled = !state.busy && state.customers.any { !it.isFolder } && state.products.any { !it.isFolder }, modifier = Modifier.fillMaxWidth()) {
            Text("Создать счёт")
        }
        if (state.customers.isEmpty() || state.products.isEmpty()) {
            Text("Сначала загрузите справочники на вкладке «Загрузка».", color = MaterialTheme.colorScheme.primary)
        }
        if (state.invoices.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text("Здесь появятся ваши счета") }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.invoices, key = { it.id }) { invoice ->
                    OutlinedCard(Modifier.fillMaxWidth().clickable { onDetail(invoice) }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = invoice.id in state.selected, onCheckedChange = { onSelect(invoice.id) }, enabled = !state.busy)
                            Column(Modifier.weight(1f)) {
                                Text(invoice.customer.name, fontWeight = FontWeight.SemiBold)
                                Text("${invoice.date.take(10)} · ${invoice.id.take(8)}", style = MaterialTheme.typography.bodySmall)
                                if (invoice.remoteNumber.isNotBlank()) Text("№ ${invoice.remoteNumber}", style = MaterialTheme.typography.bodySmall)
                                if (invoice.message.isNotBlank()) Text(invoice.message, style = MaterialTheme.typography.bodySmall)
                                Text(invoice.status.label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                            }
                            Text(invoice.total.money(), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        FilledTonalButton(onClick = onSend, enabled = state.selected.isNotEmpty() && !state.busy, modifier = Modifier.fillMaxWidth()) {
            Text("Отправить выбранные (${state.selected.size})")
        }
        Text("Для статуса «Нужна сверка» кнопка проверяет существование счёта в 1С.", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ConnectionScreen(state: AppState, onCheck: () -> Unit, onLogout: () -> Unit) {
    Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Подключение к 1С", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(if (state.demoMode) "Учебный режим · подключение к 1С не выполнялось" else "Пользователь: ${state.account?.username}")
        if (!state.demoMode) Text(state.account?.publication.orEmpty(), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = onCheck, enabled = !state.busy && !state.demoMode,
            modifier = Modifier.fillMaxWidth()) { Text("Проверить OData") }
        TextButton(onClick = onLogout, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text(if (state.demoMode) "Войти в 1С" else "Сменить пользователя или сервер") }
        Text("Запросы выполняются под текущим пользователем 1С. Локальные счета и справочники разделены по учётным записям и базам.", style = MaterialTheme.typography.bodySmall)
        Text("Выбранные счета передаются в 1С без проведения. Госномер и описание ремонта сохраняются в комментарии, описание работ — в строках услуг.", style = MaterialTheme.typography.bodyMedium)
        if (state.entityNames.isNotEmpty()) {
            Text("Доступные объекты (${state.entityNames.size})", fontWeight = FontWeight.Bold)
            state.entityNames.take(40).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (state.entityNames.size > 40) Text("И ещё ${state.entityNames.size - 40}")
        }
    }
}
