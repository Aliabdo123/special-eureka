package com.example.rfplanner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

@Composable
fun LosScreen(vm: RfViewModel, goMap: () -> Unit) {
    val i = vm.inputs
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("خط الرؤية (Line of Sight)", style = MaterialTheme.typography.headlineSmall)
        Text(
            "اختر نقطتين محفوظتين. القدرة والكسب والارتفاع تؤخذ من بيانات كل نقطة.",
            style = MaterialTheme.typography.bodySmall
        )
        SitePicker("المرسل Tx", vm, 1)
        SitePicker("المستقبل Rx", vm, 2)
        RadioCommon(i)
        Button(onClick = { vm.runLos() }, modifier = Modifier.fillMaxWidth()) {
            Text("حلّل المسار")
        }
        vm.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        vm.los?.let { r ->
            val (verdict, color) = when {
                !r.clear -> "الرؤية محجوبة بالتضاريس" to Color(0xFFC62828)
                !r.fresnelClear -> "رؤية مباشرة لكن منطقة فرينل مخترقة" to Color(0xFFF9A825)
                else -> "رؤية واضحة" to Color(0xFF2E7D32)
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(verdict, style = MaterialTheme.typography.titleLarge, color = color)
                    Text("المسافة: ${fmt(r.distKm, 2)} km • الاتجاه: ${fmt(r.bearingDeg, 0)}°")
                    val at = r.d[r.worstIdx]
                    Text(
                        "أقل خلوص: ${fmt(r.minClearanceM, 1)} m عند ${fmt(at, 2)} km " +
                            "(المطلوب 60% من فرينل: ${fmt(r.fresnel60[r.worstIdx], 1)} m)"
                    )
                    Text("خسارة الحجب: ${fmt(r.diffractionDb)} dB")
                    Text("خسارة المسار الكلية: ${fmt(r.pathLossDb)} dB")
                    Text("القدرة المستلمة: ${fmt(r.rxDbm)} dBm")
                    val (lv, lc) = when {
                        r.marginDb >= 10 -> "الوصلة ناجحة" to Color(0xFF2E7D32)
                        r.marginDb >= 0 -> "وصلة حدّية" to Color(0xFFF9A825)
                        else -> "الوصلة فاشلة" to Color(0xFFC62828)
                    }
                    Text("الهامش: ${fmt(r.marginDb)} dB — $lv", color = lc)
                    if (r.missingSamples > 0) {
                        Text(
                            "تنبيه: ${r.missingSamples} نقطة على المسار بلا بيانات ارتفاع، " +
                                "فاستُخدمت أقرب قيمة معروفة.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
            ProfileChart(r)
            Text(
                "بني: التضاريس مع انحناء الأرض • أزرق: خط الرؤية • برتقالي: حدود 60% من منطقة فرينل",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedButton(onClick = goMap, modifier = Modifier.fillMaxWidth()) {
                Text("عرض على الخريطة")
            }
        }
    }
}

@Composable
fun ProfileChart(r: LosResult) {
    Canvas(
        Modifier.fillMaxWidth().height(220.dp).background(Color(0xFFF5F5F5))
    ) {
        val w = size.width
        val h = size.height
        val yMax = maxOf(
            r.terrain.max(),
            r.los.indices.maxOf { r.los[it] + r.fresnel60[it] }
        ) + 10
        val yMin = minOf(
            r.terrain.min(),
            r.los.indices.minOf { r.los[it] - r.fresnel60[it] }
        ) - 10

        fun px(i: Int): Float = (r.d[i] / r.distKm * w).toFloat()
        fun py(v: Double): Float = (h - (v - yMin) / (yMax - yMin) * h).toFloat()

        val ground = Path().apply {
            moveTo(0f, h)
            for (i in r.terrain.indices) lineTo(px(i), py(r.terrain[i]))
            lineTo(w, h)
            close()
        }
        drawPath(ground, Color(0xFF8D6E63))

        for (sign in listOf(1.0, -1.0)) {
            val p = Path()
            for (i in r.los.indices) {
                val y = py(r.los[i] + sign * r.fresnel60[i])
                if (i == 0) p.moveTo(px(i), y) else p.lineTo(px(i), y)
            }
            drawPath(p, Color(0xFFFFA000), style = Stroke(2f))
        }

        drawLine(
            Color(0xFF1976D2),
            Offset(0f, py(r.los.first())),
            Offset(w, py(r.los.last())),
            strokeWidth = 3f
        )

        if (r.minClearanceM < r.fresnel60[r.worstIdx]) {
            drawCircle(
                if (r.clear) Color(0xFFFFA000) else Color.Red,
                9f,
                Offset(px(r.worstIdx), py(r.terrain[r.worstIdx]))
            )
        }
    }
}
