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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kg.euromashina.mobile.data.*

@Composable
fun AccountingEditor(value: InvoiceAccounting, references: Map<String,List<CatalogItem>>, onChange: (InvoiceAccounting)->Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var choosing by remember { mutableStateOf("") }
    fun name(entity: String,id: String) = references[entity].orEmpty().firstOrNull { it.id==id }?.name ?: "Не выбрано"
    val organization=name("Catalog_Организации",value.organization)
    val type=name("Catalog_ТипыЦенНоменклатуры",value.priceType)
    Text("Организация: $organization",style=MaterialTheme.typography.bodySmall)
    Text("Тип цен из договора: $type",style=MaterialTheme.typography.bodySmall)
    TextButton(onClick={expanded=!expanded}){Text(if(expanded)"Скрыть реквизиты 1С" else "Реквизиты 1С и налоги")}
    if(expanded) {
        Text("Валюта счёта: KGS. ${if(value.pricesIncludeTax)"Цены включают налоги" else "Налоги начисляются сверху"}",style=MaterialTheme.typography.bodySmall)
        listOf("Склад" to "Catalog_Склады","Банковский счёт" to "Catalog_БанковскиеСчета","НДС" to "Catalog_СтавкиНДС","НСП деталей" to "goods","НСП услуг" to "services").forEach { (label,entity)->
            val id=when(entity){"Catalog_Склады"->value.warehouse;"Catalog_БанковскиеСчета"->value.bank;"Catalog_СтавкиНДС"->value.vat;"goods"->value.goodsTax;else->value.serviceTax}
            OutlinedButton(onClick={choosing=entity},modifier=Modifier.fillMaxWidth()) {Text("$label: ${name(if(entity in listOf("goods","services"))"Catalog_СтавкиНСП" else entity,id)}")}
        }
        Text("Укажите числовые ставки из настроек 1С для даты счёта: регистры значений ставок пока не опубликованы.",style=MaterialTheme.typography.bodySmall)
        listOf("НДС, %" to value.vatPercent,"НСП деталей, %" to value.goodsPercent,"НСП услуг, %" to value.servicePercent).forEachIndexed {index,(label,percent)->
            OutlinedTextField(percent,{entered->onChange(when(index){0->value.copy(vatPercent=entered);1->value.copy(goodsPercent=entered);else->value.copy(servicePercent=entered)})},
                label={Text(label)},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth())
        }
        Row {Checkbox(value.cashless,{onChange(value.copy(cashless=it))});Text("Безналичный расчёт")}
    }
    if(choosing.isNotEmpty()) {
        val entity=if(choosing in listOf("goods","services"))"Catalog_СтавкиНСП" else choosing
        val rows=references[entity].orEmpty().filter { entity!="Catalog_БанковскиеСчета" || (it.attribute("Owner").equals(value.organization,true) && it.attribute("Owner_Type").endsWith("Catalog_Организации")) }
        ReferencePicker(rows,onDismiss={choosing=""}) { selected ->
            onChange(when(choosing){"Catalog_Склады"->value.copy(warehouse=selected.id);"Catalog_БанковскиеСчета"->value.copy(bank=selected.id);"Catalog_СтавкиНДС"->value.copy(vat=selected.id);"goods"->value.copy(goodsTax=selected.id);else->value.copy(serviceTax=selected.id)})
            choosing=""
        }
    }
}

@Composable
private fun ReferencePicker(rows: List<CatalogItem>, onDismiss:()->Unit, onPick:(CatalogItem)->Unit) {
    var query by rememberSaveable {mutableStateOf("")}
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize()) {Column(Modifier.safeDrawingPadding().fillMaxSize().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("Выбор из 1С",style=MaterialTheme.typography.titleLarge);TextButton(onClick=onDismiss){Text("Закрыть")}}
            OutlinedTextField(query,{query=it},singleLine=true,label={Text("Поиск")},modifier=Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f)) {
                if(rows.isEmpty())item{Text("Нет доступных элементов. Проверьте загрузку справочников и настройки договора.")}
                items(rows.filter{it.name.contains(query,true)||it.code.contains(query,true)},key={it.id}){row->
                    Text(row.name,modifier=Modifier.fillMaxWidth().clickable{onPick(row)}.padding(vertical=14.dp))
                    HorizontalDivider()
                }
            }
        }}
    }
}
