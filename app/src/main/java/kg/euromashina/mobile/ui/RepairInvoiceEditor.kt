package kg.euromashina.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kg.euromashina.mobile.*
import kg.euromashina.mobile.data.*
import java.math.BigDecimal
import java.time.LocalDateTime

@Composable
fun RepairInvoiceEditor(state: AppState, existing: Invoice?, onLoadContracts: (CatalogItem) -> Unit,
    onLoadPrice: (CatalogItem,InvoiceAccounting,String) -> Unit,
    onInspect: (CatalogKind,CatalogItem,((CatalogItem)->Unit)?) -> Unit,
    onCancel: () -> Unit, onSave: (Invoice) -> Unit) {
    var draft by rememberSaveable { mutableStateOf(InvoiceJson.encode(existing ?: Invoice(customer = CatalogItem("",""),lines = emptyList()))) }
    val initial = remember { InvoiceJson.decode(draft) }
    var customer by remember { mutableStateOf(initial.customer.takeIf { it.id.isNotBlank() }) }
    var contract by remember { mutableStateOf(initial.contract) }
    var accounting by remember { mutableStateOf(initial.accounting) }
    var vehicle by remember { mutableStateOf(initial.vehiclePlate) }
    var repair by remember { mutableStateOf(initial.repairDescription) }
    var date by remember { mutableStateOf(initial.date.take(10)) }
    var comment by remember { mutableStateOf(initial.comment) }
    var lines by remember { mutableStateOf(initial.lines) }
    var services by remember { mutableStateOf(initial.services) }
    var customerPicker by remember { mutableStateOf(false) }
    var contractPicker by remember { mutableStateOf(false) }
    var productPicker by remember { mutableStateOf(false) }
    var serviceSection by rememberSaveable { mutableStateOf(false) }
    var product by remember { mutableStateOf<CatalogItem?>(null) }
    var editIndex by remember { mutableStateOf<Int?>(null) }
    var quantity by rememberSaveable { mutableStateOf("1") }
    var work by rememberSaveable { mutableStateOf("") }
    var hourly by rememberSaveable { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    fun snapshot() = initial.copy(customer = customer ?: CatalogItem("",""),contract = contract,accounting = accounting,
        vehiclePlate = vehicle.trim(),repairDescription = repair.trim(),date = "${date}T00:00:00",comment = comment,
        lines = lines, services = services, status = InvoiceStatus.DRAFT)
    LaunchedEffect(customer?.id) { customer?.let(onLoadContracts) }
    LaunchedEffect(state.references,contract?.id) {
        val currency = state.references["Catalog_Валюты"].orEmpty().firstOrNull { it.code == "417" }?.id.orEmpty()
        val type = state.references["Catalog_ТипыЦенНоменклатуры"].orEmpty().firstOrNull { it.id == accounting.priceType }
        accounting = accounting.copy(currency = accounting.currency.ifBlank { currency },pricesIncludeTax = type?.attribute("ЦенаВключаетНалоги") == "true")
    }
    LaunchedEffect(customer,contract,accounting,vehicle,repair,date,comment,lines,services) { draft = InvoiceJson.encode(snapshot()) }
    val editingItem = product
    if (editingItem != null) {
        val key = "${editingItem.id}|${accounting.organization}|${accounting.priceType}|$date|${accounting.currency}"
        val price = state.price.takeIf { it.key == key }
        val quote = price?.quote
        LaunchedEffect(key) { onLoadPrice(editingItem,accounting,"${date}T00:00:00") }
        androidx.activity.compose.BackHandler { product = null }
        Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (serviceSection) "Работа / услуга" else "Деталь для ремонта",style = MaterialTheme.typography.titleLarge)
            Text(editingItem.name,style = MaterialTheme.typography.titleMedium)
            if (serviceSection) {
                Row { Checkbox(hourly,{ hourly = it }); Text("Работа по часам") }
                OutlinedTextField(work,{work=it},label={Text("Наименование выполняемой работы")},modifier=Modifier.fillMaxWidth().testTag("invoice-work"))
            }
            OutlinedTextField(quantity,{quantity=it},label={Text(if (serviceSection && hourly) "Затрачено часов" else "Количество")},singleLine=true,
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth().testTag("invoice-line-quantity"))
            OutlinedTextField(quote?.price?.money().orEmpty(),{},readOnly=true,label={Text(if(serviceSection && hourly) "Ставка за час, KGS" else "Цена, KGS")},
                modifier=Modifier.fillMaxWidth().testTag("invoice-line-price"))
            if (price?.loading == true) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (quote != null) Text("Цена из 1С от ${quote.period.take(10)}" + if(price.cached) " · сохранённая" else "",style=MaterialTheme.typography.bodySmall)
            price?.error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
            TextButton(onClick={onLoadPrice(editingItem,accounting,"${date}T00:00:00")},enabled=price?.loading!=true) { Text("Обновить цену из 1С") }
            val q = parseDecimal(quantity)
            if(q!=null && quote!=null) Text("Сумма: ${(q*quote.price).money()} KGS")
            Button(onClick={
                if(q!=null && quote!=null) {
                    val line=InvoiceLine(editingItem,q,quote.price,if(serviceSection)work.trim() else "",serviceSection && hourly,quote)
                    val index=editIndex
                    if(serviceSection) services=if(index==null)services+line else services.mapIndexed { i,old->if(i==index)line else old }
                    else lines=if(index==null)lines+line else lines.mapIndexed { i,old->if(i==index)line else old }
                    product=null
                }
            },enabled=q!=null && q>BigDecimal.ZERO && q.scale()<=3 && quote!=null && price?.loading!=true,modifier=Modifier.fillMaxWidth()) {Text(if(editIndex==null)"Добавить" else "Сохранить строку")}
            TextButton(onClick={product=null}){Text("Отмена")}
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(if(existing==null)"Новый счёт" else "Изменение счёта",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
        OutlinedTextField(date,{date=it},label={Text("Дата счёта, ГГГГ-ММ-ДД")},singleLine=true,modifier=Modifier.fillMaxWidth())
        OutlinedButton(onClick={customerPicker=true},enabled=!state.busy,modifier=Modifier.fillMaxWidth()) {Text(customer?.name?:"Выбрать контрагента")}
        OutlinedButton(onClick={contractPicker=true},enabled=customer!=null && !state.busy,modifier=Modifier.fillMaxWidth().testTag("invoice-contract")){Text(contract?.let{"Договор: ${it.name}"}?:"Выбрать договор")}
        OutlinedTextField(vehicle,{vehicle=it},label={Text("Госномер автомобиля")},singleLine=true,modifier=Modifier.fillMaxWidth().testTag("invoice-vehicle"))
        OutlinedTextField(repair,{repair=it},label={Text("Описание ремонта / назначение услуг")},modifier=Modifier.fillMaxWidth().testTag("invoice-repair"))
        AccountingEditor(accounting,state.references,{accounting=it})
        for ((section,rows) in listOf(false to lines,true to services)) {
            Text(if(section)"Услуги" else "Детали для ремонта",fontWeight=FontWeight.Bold)
            rows.forEachIndexed { index,line->
                OutlinedCard(Modifier.fillMaxWidth()) {Column(Modifier.padding(10.dp)) {
                    Text(line.workDescription.ifBlank {line.item.name})
                    Text("${line.quantity.toPlainString()} ${if(line.hourly)"ч" else "ед."} × ${line.price.money()} = ${line.total.money()} KGS")
                    if(line.quote==null || line.quote.organization!=accounting.organization || line.quote.priceType!=accounting.priceType || line.quote.asOfDate!=date) Text("Нужно обновить цену из 1С",color=MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick={serviceSection=section;editIndex=index;quantity=line.quantity.toPlainString();work=line.workDescription;hourly=line.hourly;product=line.item},enabled=!state.busy){Text("Изменить")}
                        TextButton(onClick={if(section)services=services.filterIndexed{i,_->i!=index} else lines=lines.filterIndexed{i,_->i!=index}},enabled=!state.busy){Text("Убрать")}
                    }
                }}
            }
            OutlinedButton(onClick={serviceSection=section;editIndex=null;productPicker=true},enabled=!state.busy && contract!=null,modifier=Modifier.fillMaxWidth()) {Text(if(section)"Добавить услугу" else "Добавить деталь")}
        }
        OutlinedTextField(comment,{comment=it},label={Text("Комментарий")},modifier=Modifier.fillMaxWidth())
        val invoice=snapshot()
        val totals=invoiceAmounts(invoice)
        if(accounting.vatPercent.isBlank() || (lines.isNotEmpty() && accounting.goodsPercent.isBlank()) || (services.isNotEmpty() && accounting.servicePercent.isBlank()))
            Text("Налоги не заполнены. Итог предварительный.",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        Text("Детали и работы: ${invoice.subtotal.money()} KGS")
        Text("НДС: ${totals.vat.money()} · НСП: ${totals.salesTax.money()} KGS")
        Text("Итого: ${totals.total.money()} KGS",style=MaterialTheme.typography.titleLarge)
        Text("В 1С отправляется непроведённый счёт. Акт оформляется стандартными средствами 1С.",style=MaterialTheme.typography.bodySmall)
        error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        Button(onClick={runCatching { java.time.LocalDate.parse(date); invoice.validate() }.onSuccess{onSave(invoice)}.onFailure{error=it.message?:"Проверьте данные"}},enabled=!state.busy,modifier=Modifier.fillMaxWidth()){Text("Сохранить черновик")}
        TextButton(onClick=onCancel,enabled=!state.busy,modifier=Modifier.fillMaxWidth()){Text("Отмена")}
    }
    if(customerPicker) CatalogPickerDialog(CatalogKind.CUSTOMERS,state.customers,!state.busy,{customerPicker=false},onPick={
        if(customer?.id!=it.id){contract=null;accounting=InvoiceAccounting()};customer=it;customerPicker=false
    },onInspect=onInspect)
    if(contractPicker) customer?.let { selected -> ContractPickerDialog(selected.name,state.contracts.takeIf{it.customerId==selected.id}?:ContractState(selected.id,loading=true),!state.busy,
        onRefresh={onLoadContracts(selected)},onPick={item->
            contract=item
            accounting=accounting.copy(organization=item?.attribute("Организация_Key").orEmpty(),priceType=item?.attribute("ТипЦен_Key").orEmpty(),
                vat=item?.attribute("СтавкаНДС_Key").orEmpty(),goodsTax=item?.attribute("СтавкаНСПТовары_Key").orEmpty(),serviceTax=item?.attribute("СтавкаНСПУслуги_Key").orEmpty(),bank="",vatPercent="",goodsPercent="",servicePercent="")
            contractPicker=false
        },onDismiss={contractPicker=false}) }
    if(productPicker) CatalogPickerDialog(CatalogKind.PRODUCTS,remember(state.products,serviceSection){invoiceCatalog(state.products,serviceSection)},!state.busy,{productPicker=false},onPick={
        product=it;quantity="1";work=it.name;hourly=serviceSection;productPicker=false
    },onInspect=onInspect,title=if(serviceSection)"Выбор услуги" else "Выбор детали",
        emptyText=if(serviceSection)"В загруженной папке нет услуг. Обновите справочники." else "В загруженной папке нет деталей. Обновите справочники.")
}
