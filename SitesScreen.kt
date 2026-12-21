package com.example.rfplanner

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun SitesScreen(vm: RfViewModel, goMap: () -> Unit) {
    var editing by remember { mutableStateOf<Site?>(null) }
    var deleting by remember { mutableStateOf<Site?>(null) }
    val kmz = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.google-earth.kmz")
    ) { uri -> if (uri != null) vm.exportKmz(uri, false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("النقاط المحفوظة", style = MaterialTheme.typography.headlineSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                editing = Site(
                    vm.newId(), "", SiteType.TEST,
                    Mercator.lat(vm.mapCy), Mercator.lon(vm.mapCx)
                )
            }) { Text("نقطة جديدة") }
            OutlinedButton(
                onClick = { kmz.launch("rf-sites.kmz") },
                enabled = vm.sites.isNotEmpty()
            ) { Text("تصدير KMZ") }
        }
        vm.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        if (vm.sites.isEmpty()) {
            Text("لا توجد نقاط بعد. أضف نقطة من هنا، أو اضغط مطولاً على الخريطة.")
        }

        vm.sites.forEach { s ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val role = (if (s.id == vm.txId) " [Tx]" else "") +
                        (if (s.id == vm.rxId) " [Rx]" else "")
                    Text("${s.name}$role", fontWeight = FontWeight.Bold)
                    Text(
                        "${s.type.label} • ${fmt(s.lat, 5)}, ${fmt(s.lon, 5)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "ارتفاع ${fmt(s.heightM, 1)} m • قدرة ${fmt(s.powerW, 2)} W • " +
                            "كسب ${fmt(s.gainDbi, 1)} dBi • خسارة كابل ${fmt(s.lossDb, 1)} dB",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row {
                        TextButton(onClick = {
                            vm.centerOn(s, 12f)
                            vm.selectedId = s.id
                            goMap()
                        }) { Text("عرض") }
                        TextButton(onClick = { editing = s }) { Text("تعديل") }
                        TextButton(onClick = { deleting = s }) { Text("حذف") }
                    }
                }
            }
        }
    }

    editing?.let { s ->
        SiteDialog(
            initial = s,
            onSave = {
                vm.upsert(it)
                editing = null
            },
            onDismiss = { editing = null }
        )
    }

    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("حذف النقطة") },
            text = { Text("هل تريد حذف «${s.name}»؟") },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(s.id)
                    deleting = null
                }) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("إلغاء") } }
        )
    }
}

/** Add or edit a point: name, type, location and radio data. */
@Composable
fun SiteDialog(initial: Site, onSave: (Site) -> Unit, onDismiss: () -> Unit) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var type by remember(initial.id) { mutableStateOf(initial.type) }
    var lat by remember(initial.id) { mutableStateOf(fmt(initial.lat, 6)) }
    var lon by remember(initial.id) { mutableStateOf(fmt(initial.lon, 6)) }
    var h by remember(initial.id) { mutableStateOf(fmt(initial.heightM, 1)) }
    var p by remember(initial.id) { mutableStateOf(fmt(initial.powerW, 2)) }
    var g by remember(initial.id) { mutableStateOf(fmt(initial.gainDbi, 1)) }
    var l by remember(initial.id) { mutableStateOf(fmt(initial.lossDb, 1)) }
    var error by remember(initial.id) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.name.isEmpty()) "نقطة جديدة" else "تعديل النقطة") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("الاسم") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TypeDropdown(type) { type = it }
                Field("خط العرض Lat", lat, signed = true) { lat = it }
                Field("خط الطول Lon", lon, signed = true) { lon = it }
                Field("ارتفاع الهوائي (m)", h) { h = it }
                Field("قدرة الإرسال (W)", p) { p = it }
                Field("كسب الهوائي (dBi)", g, signed = true) { g = it }
                Field("خسارة الكابل (dB)", l) { l = it }
                if (error) {
                    Text("تحقق من القيم المدخلة.", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val la = lat.num()
                val lo = lon.num()
                val hh = h.num()
                val pp = p.num()
                val gg = g.num()
                val ll = l.num()
                if (la == null || lo == null || hh == null || pp == null || gg == null ||
                    ll == null || la !in -90.0..90.0 || lo !in -180.0..180.0 ||
                    pp <= 0.0 || hh < 0.0
                ) {
                    error = true
                } else {
                    onSave(
                        Site(
                            id = initial.id,
                            name = name.trim().ifEmpty { type.label },
                            type = type,
                            lat = la, lon = lo,
                            heightM = hh, powerW = pp, gainDbi = gg, lossDb = ll
                        )
                    )
                }
            }) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}
