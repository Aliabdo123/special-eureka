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
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun CoverageScreen(vm: RfViewModel, goMap: () -> Unit) {
    val i = vm.inputs
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> vm.importAny(uris) }
    val kmz = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.google-earth.kmz")
    ) { uri -> if (uri != null) vm.exportKmz(uri, true) }
    val geojson = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/geo+json")
    ) { uri -> if (uri != null) vm.exportGeoJson(uri) }
    val tiff = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/tiff")
    ) { uri -> if (uri != null) vm.exportGeoTiff(uri) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("خريطة التغطية", style = MaterialTheme.typography.headlineSmall)
        SitePicker("نقطة الإرسال", vm, 1)
        Text(
            "القدرة والكسب والارتفاع تؤخذ من بيانات النقطة. عدّلها من تبويب النقاط.",
            style = MaterialTheme.typography.bodySmall
        )
        RadioCommon(i)

        Text("افتراضات جهاز الاستقبال", style = MaterialTheme.typography.titleSmall)
        Field("كسب هوائي الاستقبال (dBi)", i.gRx, signed = true) { i.gRx = it }
        Field("خسارة الكابل (dB)", i.lRx) { i.lRx = it }
        Field("ارتفاع هوائي الاستقبال (m)", i.hRx) { i.hRx = it }

        Field("نصف القطر (km، من 1 إلى 300)", vm.covRadius) { vm.covRadius = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("سريعة", "متوسطة", "دقيقة").forEachIndexed { idx, label ->
                FilterChip(
                    selected = vm.covQuality == idx,
                    onClick = { vm.covQuality = idx },
                    label = { Text(label) }
                )
            }
        }
        Text(
            "الدقة الأعلى تحتاج وقتاً أطول، خصوصاً مع نصف القطر الكبير.",
            style = MaterialTheme.typography.bodySmall
        )

        OutlinedButton(
            onClick = { picker.launch(arrayOf("*/*")) },
            enabled = !vm.busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text("استيراد ارتفاعات / خرائط (HGT, ZIP, MBTiles, TIF)") }
        Text(
            if (vm.tiles.isEmpty()) "لم تُستورد ملفات ارتفاعات بعد."
            else "مربعات الارتفاع المتوفرة: " + vm.tiles.joinToString(", "),
            style = MaterialTheme.typography.bodySmall
        )

        Button(
            onClick = { vm.runCoverage() },
            enabled = !vm.busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text("احسب التغطية") }
        if (vm.busy) {
            LinearProgressIndicator(progress = { vm.progress }, modifier = Modifier.fillMaxWidth())
        }
        vm.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        vm.coverage?.let { r ->
            Text("نسبة المساحة المغطاة (هامش ≥ 0 dB): ${fmt(r.coveredPct)}%")
            Text(
                "ارتفاع موقع الإرسال: ${fmt(r.txElevM, 0)} m • نصف القطر: ${fmt(r.radiusKm, 0)} km",
                style = MaterialTheme.typography.bodySmall
            )
            Button(onClick = goMap, modifier = Modifier.fillMaxWidth()) {
                Text("عرض التغطية على الخريطة")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LegendItem(Color(0xFF00C853), "جيدة (≥10 dB)")
                LegendItem(Color(0xFFFFD600), "حدّية")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LegendItem(Color(0xFFD50000), "لا تغطية")
                LegendItem(Color(0xFF888888), "بدون بيانات ارتفاع")
            }

            Text("تصدير التغطية كاملة", style = MaterialTheme.typography.titleSmall)
            OutlinedButton(
                onClick = { kmz.launch("rf-coverage.kmz") },
                modifier = Modifier.fillMaxWidth()
            ) { Text("KMZ — مضلّعات التغطية (أغلب برامج الخرائط)") }
            OutlinedButton(
                onClick = { geojson.launch("rf-coverage.geojson") },
                modifier = Modifier.fillMaxWidth()
            ) { Text("GeoJSON — مضلّعات (QGIS وGlobal Mapper)") }
            OutlinedButton(
                onClick = { tiff.launch("rf-coverage.tif") },
                modifier = Modifier.fillMaxWidth()
            ) { Text("GeoTIFF — صورة مرجعية (QGIS وGlobal Mapper وArcGIS)") }
            Text(
                "الملفات الثلاثة تحوي منطقة التغطية كاملة، وKMZ وGeoJSON تضمّان النقاط المحفوظة أيضاً. " +
                    "تقدير تخطيطي يعتمد على التضاريس فقط، تحقق بقياس ميداني.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
