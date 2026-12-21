package com.example.rfplanner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.Locale

internal fun fmt(v: Double, digits: Int = 1): String =
    String.format(Locale.US, "%.${digits}f", v)

@Composable
internal fun Field(
    label: String,
    value: String,
    signed: Boolean = false,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        // The plain decimal keypad has no minus key on some keyboards, so signed fields use text.
        keyboardOptions = KeyboardOptions(
            keyboardType = if (signed) KeyboardType.Text else KeyboardType.Decimal
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
internal fun LegendItem(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(14.dp).background(color))
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun SiteDropdown(
    label: String,
    sites: List<Site>,
    selectedId: Long?,
    onSelect: (Long) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val cur = sites.firstOrNull { it.id == selectedId }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$label: " + (cur?.let { "${it.name} (${it.type.label})" } ?: "اختر نقطة"))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (sites.isEmpty()) {
                DropdownMenuItem(
                    text = { Text("لا توجد نقاط محفوظة") },
                    onClick = { open = false }
                )
            }
            sites.forEach { s ->
                DropdownMenuItem(
                    text = { Text("${s.name} (${s.type.label})") },
                    onClick = {
                        onSelect(s.id)
                        open = false
                    }
                )
            }
        }
    }
}

@Composable
internal fun TypeDropdown(current: SiteType, onSelect: (SiteType) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text("النوع: ${current.label}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SiteType.values().forEach { t ->
                DropdownMenuItem(
                    text = { Text(t.label) },
                    onClick = {
                        onSelect(t)
                        open = false
                    }
                )
            }
        }
    }
}

/** Frequency, receiver sensitivity and environment: shared by every analysis tab. */
@Composable
internal fun RadioCommon(i: Inputs) {
    Field("التردد (MHz)", i.freq) { i.freq = it }
    Field("حساسية المستقبل (dBm)", i.sens, signed = true) { i.sens = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Env.values().forEachIndexed { idx, e ->
            FilterChip(
                selected = i.envIdx == idx,
                onClick = { i.envIdx = idx },
                label = { Text(e.label) }
            )
        }
    }
}

/** Choose a saved point as transmitter (role 1) or receiver (role 2), or type new coordinates. */
@Composable
internal fun SitePicker(label: String, vm: RfViewModel, role: Int) {
    var adding by remember { mutableStateOf<Site?>(null) }
    val selected = if (role == 1) vm.txId else vm.rxId
    SiteDropdown(label, vm.sites, selected) {
        if (role == 1) vm.txId = it else vm.rxId = it
        vm.los = null
    }
    TextButton(onClick = {
        adding = Site(
            vm.newId(), "", if (role == 1) SiteType.TX else SiteType.RX,
            Mercator.lat(vm.mapCy), Mercator.lon(vm.mapCx)
        )
    }) { Text("+ إدخال إحداثيات جديدة") }
    adding?.let { s ->
        SiteDialog(
            initial = s,
            onSave = {
                vm.upsert(it)
                if (role == 1) vm.txId = it.id else vm.rxId = it.id
                adding = null
            },
            onDismiss = { adding = null }
        )
    }
}
