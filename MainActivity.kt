package com.example.rfplanner

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val vm: RfViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { AppRoot(vm) }
            }
        }
    }
}

@Composable
fun AppRoot(vm: RfViewModel) {
    var tab by rememberSaveable { mutableStateOf(0) }
    val titles = listOf("الخريطة", "النقاط", "خط الرؤية", "التغطية", "حاسبة")
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScrollableTabRow(
            selectedTabIndex = tab,
            edgePadding = 0.dp,
            containerColor = Color(0xFF2B2B2B),
            contentColor = Color.White
        ) {
            titles.forEachIndexed { idx, title ->
                Tab(
                    selected = tab == idx,
                    onClick = {
                        tab = idx
                        vm.message = null
                    },
                    text = { Text(title) }
                )
            }
        }
        Box(Modifier.weight(1f)) {
            when (tab) {
                0 -> MapScreen(vm)
                1 -> SitesScreen(vm) { tab = 0 }
                2 -> LosScreen(vm) { tab = 0 }
                3 -> CoverageScreen(vm) { tab = 0 }
                else -> CalcScreen(vm.inputs)
            }
        }
    }
}

@Composable
fun CalcScreen(i: Inputs) {
    val envs = Env.values()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("حاسبة سريعة", style = MaterialTheme.typography.headlineSmall)
        Text("70 MHz – 7 GHz • يعمل بدون إنترنت", style = MaterialTheme.typography.bodySmall)

        Field("التردد (MHz)", i.freq) { i.freq = it }
        Field("قدرة الإرسال (W)", i.power) { i.power = it }
        Field("كسب هوائي الإرسال (dBi)", i.gTx, signed = true) { i.gTx = it }
        Field("كسب هوائي الاستقبال (dBi)", i.gRx, signed = true) { i.gRx = it }
        Field("خسارة الكابل - إرسال (dB)", i.lTx) { i.lTx = it }
        Field("خسارة الكابل - استقبال (dB)", i.lRx) { i.lRx = it }
        Field("ارتفاع هوائي الإرسال (m)", i.hTx) { i.hTx = it }
        Field("ارتفاع هوائي الاستقبال (m)", i.hRx) { i.hRx = it }
        Field("حساسية المستقبل (dBm)", i.sens, signed = true) { i.sens = it }
        Field("المسافة (km)", i.dist) { i.dist = it }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            envs.forEachIndexed { idx, e ->
                FilterChip(
                    selected = i.envIdx == idx,
                    onClick = { i.envIdx = idx },
                    label = { Text(e.label) }
                )
            }
        }

        val f = i.freq.num()
        val p = i.power.num()
        val gt = i.gTx.num()
        val gr = i.gRx.num()
        val lt = i.lTx.num()
        val lr = i.lRx.num()
        val ht = i.hTx.num()
        val hr = i.hRx.num()
        val s = i.sens.num()
        val d = i.dist.num()

        val valid = listOf(f, p, gt, gr, lt, lr, ht, hr, s, d).all { it != null } &&
            f!! in 70.0..7000.0 && p!! > 0 && d!! > 0

        if (!valid) {
            Text("أدخل قيماً صحيحة (التردد بين 70 و7000 ميغاهرتز).", color = Color.Red)
        } else {
            val r = RfMath.compute(
                fMHz = f!!, txW = p!!, gTxDbi = gt!!, gRxDbi = gr!!,
                lossTxDb = lt!!, lossRxDb = lr!!, hTxM = ht!!, hRxM = hr!!,
                sensDbm = s!!, dKm = d!!, env = envs[i.envIdx]
            )
            val (verdict, color) = when {
                r.marginDb >= 10 -> "الوصلة ناجحة" to Color(0xFF2E7D32)
                r.marginDb >= 0 -> "وصلة حدّية" to Color(0xFFF9A825)
                else -> "الوصلة فاشلة" to Color(0xFFC62828)
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(verdict, style = MaterialTheme.typography.titleLarge, color = color)
                    Text("خسارة المسار: ${fmt(r.pathLossDb)} dB")
                    Text("القدرة المستلمة: ${fmt(r.rxDbm)} dBm")
                    Text("الهامش: ${fmt(r.marginDb)} dB")
                    Text("أقصى مدى (بهامش 10 dB): ${fmt(r.maxRangeKm, 2)} km")
                    Text("الأفق الراديوي: ${fmt(r.horizonKm)} km")
                    Text("خلوص فرينل المطلوب (60%) في منتصف المسار: ${fmt(r.fresnel60M)} m")
                }
            }
            Text(
                "تقديرات تخطيطية بدون تضاريس. للتحليل مع التضاريس استخدم تبويبي خط الرؤية والتغطية.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
