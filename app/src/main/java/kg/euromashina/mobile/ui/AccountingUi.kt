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
    TextButton(onClick={expanded=!expanded}){Text(if(expanded)"Скрыть реквизиты 1С" else "Реквизиты 1С")}
    if(expanded) {
        Text("Валюта счёта: KGS",style=MaterialTheme.typography.bodySmall)
        listOf("Склад" to "Catalog_Склады","Банковский счёт" to "Catalog_БанковскиеСчета").forEach { (label,entity)->
            val id=if(entity=="Catalog_Склады")value.warehouse else value.bank
            OutlinedButton(onClick={choosing=entity},modifier=Modifier.fillMaxWidth()) {Text("$label: ${name(entity,id)}")}
        }
        Row {Checkbox(value.cashless,{onChange(value.copy(cashless=it))});Text("Безналичный расчёт")}
    }
    if(choosing.isNotEmpty()) {
        val entity=choosing
        val rows=references[entity].orEmpty().filter { entity!="Catalog_БанковскиеСчета" || (it.attribute("Owner").equals(value.organization,true) && it.attribute("Owner_Type").endsWith("Catalog_Организации")) }
        ReferencePicker(rows,onDismiss={choosing=""}) { selected ->
            onChange(if(choosing=="Catalog_Склады") value.copy(warehouse=selected.id) else value.copy(bank=selected.id))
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
