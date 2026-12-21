package com.example.rfplanner

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

@Composable
private fun ToolButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(
            contentColor = Color.White,
            disabledContentColor = Color.Gray
        )
    ) { Text(text, fontSize = 13.sp) }
}

@Composable
private fun ActionButton(text: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp)) {
        Text(text, fontSize = 12.sp)
    }
}

@Composable
private fun GoToDialog(onGo: (Double, Double) -> Unit, onDismiss: () -> Unit) {
    var lat by remember { mutableStateOf("") }
    var lon by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("الانتقال إلى إحداثيات") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("خط العرض Lat (مثال 15.35)", lat, signed = true) { lat = it }
                Field("خط الطول Lon (مثال 44.20)", lon, signed = true) { lon = it }
                if (error) Text("إحداثيات غير صحيحة.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val la = lat.num()
                val lo = lon.num()
                if (la == null || lo == null || la !in -85.0..85.0 || lo !in -180.0..180.0) {
                    error = true
                } else {
                    onGo(la, lo)
                }
            }) { Text("انتقال") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
fun MapScreen(vm: RfViewModel) {
    val density = LocalDensity.current.density
    val ts = 256f * density * 0.5f // on-screen size of one tile at an integer zoom level
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var tick by remember { mutableStateOf(0) }
    var relief by remember { mutableStateOf<ReliefLayer?>(null) }
    var adding by remember { mutableStateOf<Site?>(null) }
    var addingRole by remember { mutableStateOf(0) } // 1 = transmitter, 2 = receiver
    var editing by remember { mutableStateOf<Site?>(null) }
    var showActions by remember { mutableStateOf(false) }
    var showGoTo by remember { mutableStateOf(false) }
    var layersOpen by remember { mutableStateOf(false) }
    val tm = rememberTextMeasurer()
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> vm.importAny(uris) }

    val mb = vm.mb
    val z = vm.mapZoom
    val worldPx = ts.toDouble() * 2.0.pow(z.toDouble())
    val tz = if (mb != null) floor(z).toInt().coerceIn(mb.minZoom, mb.maxZoom) else 0

    // Range of base-map tiles that cover the screen
    var x0 = 0
    var x1 = -1
    var y0 = 0
    var y1 = -1
    if (mb != null && vm.showBase && viewSize.width > 0) {
        val nTiles = 1 shl tz
        val halfW = viewSize.width / 2.0 / worldPx
        val halfH = viewSize.height / 2.0 / worldPx
        x0 = floor((vm.mapCx - halfW) * nTiles).toInt().coerceAtLeast(0)
        x1 = floor((vm.mapCx + halfW) * nTiles).toInt().coerceAtMost(nTiles - 1)
        y0 = floor((vm.mapCy - halfH) * nTiles).toInt().coerceAtLeast(0)
        y1 = floor((vm.mapCy + halfH) * nTiles).toInt().coerceAtMost(nTiles - 1)
    }

    LaunchedEffect(mb, tz, x0, x1, y0, y1) {
        if (mb != null && x1 >= x0 && y1 >= y0) {
            withContext(Dispatchers.IO) {
                for (x in x0..x1) for (y in y0..y1) mb.ensure(tz, x, y)
            }
            tick++
        }
    }

    // Colour-shaded terrain, re-rendered shortly after the view stops moving
    LaunchedEffect(vm.mapCx, vm.mapCy, vm.mapZoom, viewSize, vm.tiles, vm.showRelief) {
        if (!vm.showRelief || vm.tiles.isEmpty() || viewSize.width == 0) {
            relief = null
        } else {
            delay(150)
            val cx = vm.mapCx
            val cy = vm.mapCy
            val wpx = ts.toDouble() * 2.0.pow(vm.mapZoom.toDouble())
            val vs = viewSize
            relief = withContext(Dispatchers.Default) {
                Relief.render(vm.store, cx, cy, wpx, vs.width, vs.height)
            }
        }
    }

    val covImg = remember(vm.coverage) { vm.coverage?.bitmap?.asImageBitmap() }
    val pickElev = remember(vm.pick, vm.tiles) {
        vm.pick?.let { vm.store.elevation(it.lat, it.lon) }
    }

    fun startAdd(type: SiteType, role: Int) {
        val p = vm.pick ?: return
        adding = Site(vm.newId(), "", type, p.lat, p.lon)
        addingRole = role
    }

    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF1E272C))
                .onSizeChanged { viewSize = it }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoomChange, _ ->
                        val minZ = vm.mb?.minZoom?.toFloat() ?: 1f
                        val maxZ = (vm.mb?.maxZoom?.toFloat() ?: 16f) + 3f
                        val w = viewSize.width.toDouble()
                        val h = viewSize.height.toDouble()
                        val oldW = ts.toDouble() * 2.0.pow(vm.mapZoom.toDouble())
                        val nz = (vm.mapZoom + (ln(zoomChange.toDouble()) / ln(2.0)).toFloat())
                            .coerceIn(minZ, maxZ)
                        val newW = ts.toDouble() * 2.0.pow(nz.toDouble())
                        // keep the point under the fingers fixed while zooming
                        val wx = vm.mapCx + (centroid.x - w / 2) / oldW
                        val wy = vm.mapCy + (centroid.y - h / 2) / oldW
                        val cx = wx - (centroid.x - w / 2) / newW - pan.x / newW
                        val cy = wy - (centroid.y - h / 2) / newW - pan.y / newW
                        vm.mapZoom = nz
                        vm.mapCx = cx.coerceIn(0.0, 1.0)
                        vm.mapCy = cy.coerceIn(0.0, 1.0)
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { off ->
                            val wp = ts.toDouble() * 2.0.pow(vm.mapZoom.toDouble())
                            val nx = vm.mapCx + (off.x - viewSize.width / 2.0) / wp
                            val ny = vm.mapCy + (off.y - viewSize.height / 2.0) / wp
                            val hit = vm.sites.minByOrNull { s ->
                                hypot(
                                    (Mercator.x(s.lon) - nx) * wp,
                                    (Mercator.y(s.lat) - ny) * wp
                                )
                            }
                            val dist = hit?.let { s ->
                                hypot(
                                    (Mercator.x(s.lon) - nx) * wp,
                                    (Mercator.y(s.lat) - ny) * wp
                                )
                            }
                            if (hit != null && dist != null && dist <= 28 * density) {
                                vm.selectedId = hit.id
                                vm.pick = Pick(hit.lat, hit.lon)
                            } else {
                                vm.selectedId = null
                                vm.pick = Pick(Mercator.lat(ny), Mercator.lon(nx))
                            }
                        },
                        onLongPress = { off ->
                            val wp = ts.toDouble() * 2.0.pow(vm.mapZoom.toDouble())
                            val nx = vm.mapCx + (off.x - viewSize.width / 2.0) / wp
                            val ny = vm.mapCy + (off.y - viewSize.height / 2.0) / wp
                            vm.selectedId = null
                            vm.pick = Pick(Mercator.lat(ny), Mercator.lon(nx))
                            showActions = true
                        }
                    )
                }
        ) {
            @Suppress("UNUSED_VARIABLE")
            val redraw = tick // read so the map redraws when tiles finish loading

            val cx = vm.mapCx
            val cy = vm.mapCy
            fun sx(x: Double): Float = ((x - cx) * worldPx + size.width / 2.0).toFloat()
            fun sy(y: Double): Float = ((y - cy) * worldPx + size.height / 2.0).toFloat()

            // base map
            if (mb != null && vm.showBase) {
                val tileSize = ts.toDouble() * 2.0.pow((z - tz).toDouble())
                val n = 1 shl tz
                val side = ceil(tileSize).toInt() + 1
                for (x in x0..x1) for (y in y0..y1) {
                    val bmp = mb.cached(tz, x, y) ?: continue
                    drawImage(
                        bmp,
                        dstOffset = IntOffset(
                            sx(x.toDouble() / n).roundToInt(),
                            sy(y.toDouble() / n).roundToInt()
                        ),
                        dstSize = IntSize(side, side)
                    )
                }
            }

            // colour-shaded elevation
            val rl = relief
            if (vm.showRelief && rl != null) {
                val l = sx(rl.x0)
                val t = sy(rl.y0)
                val r = sx(rl.x1)
                val b = sy(rl.y1)
                drawImage(
                    rl.image,
                    dstOffset = IntOffset(l.roundToInt(), t.roundToInt()),
                    dstSize = IntSize(
                        (r - l).roundToInt().coerceAtLeast(1),
                        (b - t).roundToInt().coerceAtLeast(1)
                    ),
                    filterQuality = FilterQuality.Low
                )
            }

            // coverage overlay
            val cov = vm.coverage
            if (cov != null && covImg != null && vm.showCoverage) {
                val l = sx(Mercator.x(cov.west))
                val t = sy(Mercator.y(cov.north))
                val r = sx(Mercator.x(cov.east))
                val b = sy(Mercator.y(cov.south))
                drawImage(
                    covImg,
                    dstOffset = IntOffset(l.roundToInt(), t.roundToInt()),
                    dstSize = IntSize(
                        (r - l).roundToInt().coerceAtLeast(1),
                        (b - t).roundToInt().coerceAtLeast(1)
                    ),
                    filterQuality = FilterQuality.Low
                )
            }

            // line between the chosen transmitter and receiver
            val txS = vm.siteById(vm.txId)
            val rxS = vm.siteById(vm.rxId)
            if (txS != null && rxS != null) {
                val los = vm.los
                val col = when {
                    los == null -> Color.White
                    los.clear && los.fresnelClear -> Color(0xFF00C853)
                    los.clear -> Color(0xFFFFA000)
                    else -> Color(0xFFD50000)
                }
                drawLine(
                    col,
                    Offset(sx(Mercator.x(txS.lon)), sy(Mercator.y(txS.lat))),
                    Offset(sx(Mercator.x(rxS.lon)), sy(Mercator.y(rxS.lat))),
                    strokeWidth = 3f * density
                )
            }

            // markers
            vm.sites.forEach { s ->
                val px = sx(Mercator.x(s.lon))
                val py = sy(Mercator.y(s.lat))
                if (px > -60f && py > -60f && px < size.width + 60f && py < size.height + 60f) {
                    val c = Offset(px, py)
                    drawCircle(Color.White, 11f * density, c)
                    drawCircle(Color(s.type.colorHex), 8f * density, c)
                    if (s.id == vm.txId) {
                        drawCircle(Color(0xFFFF1744), 15f * density, c, style = Stroke(3f * density))
                    }
                    if (s.id == vm.rxId) {
                        drawCircle(Color(0xFF2979FF), 19f * density, c, style = Stroke(3f * density))
                    }
                    if (s.id == vm.selectedId) {
                        drawCircle(Color(0xFFFFEA00), 23f * density, c, style = Stroke(2f * density))
                    }
                    val tag = (if (s.id == vm.txId) " [Tx]" else "") +
                        (if (s.id == vm.rxId) " [Rx]" else "")
                    drawText(
                        textMeasurer = tm,
                        text = s.name + tag,
                        topLeft = Offset(px + 14f * density, py - 9f * density),
                        style = TextStyle(
                            color = Color.White,
                            fontSize = 12.sp,
                            background = Color(0xAA000000)
                        )
                    )
                }
            }

            // crosshair on the picked point
            vm.pick?.let { p ->
                val px = sx(Mercator.x(p.lon))
                val py = sy(Mercator.y(p.lat))
                val a = 16f * density
                val w = 2f * density
                drawLine(Color.Red, Offset(px - a, py), Offset(px + a, py), w)
                drawLine(Color.Red, Offset(px, py - a), Offset(px, py + a), w)
                drawCircle(Color.Red, 7f * density, Offset(px, py), style = Stroke(w))
            }
        }

        if (mb == null && relief == null) {
            Text(
                "لا توجد بيانات معروضة. استورد ملفات الارتفاع (HGT) أو خريطة MBTiles من زر «استيراد».",
                color = Color.White,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.Center).padding(40.dp)
            )
        }

        // toolbar (Global Mapper style)
        Row(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .background(Color(0xDD2B2B2B))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolButton("استيراد", enabled = !vm.busy) { picker.launch(arrayOf("*/*")) }
            ToolButton("إحداثيات") { showGoTo = true }
            Box {
                ToolButton("الطبقات ▾") { layersOpen = true }
                DropdownMenu(expanded = layersOpen, onDismissRequest = { layersOpen = false }) {
                    DropdownMenuItem(
                        text = { Text((if (vm.showBase) "✓ " else "    ") + "الخريطة الأساسية") },
                        onClick = { vm.showBase = !vm.showBase }
                    )
                    DropdownMenuItem(
                        text = { Text((if (vm.showRelief) "✓ " else "    ") + "الارتفاعات الملوّنة") },
                        onClick = { vm.showRelief = !vm.showRelief }
                    )
                    DropdownMenuItem(
                        text = { Text((if (vm.showCoverage) "✓ " else "    ") + "التغطية") },
                        onClick = { vm.showCoverage = !vm.showCoverage }
                    )
                }
            }
        }

        // zoom buttons
        Column(
            Modifier.align(Alignment.CenterEnd).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val maxZ = (vm.mb?.maxZoom?.toFloat() ?: 16f) + 3f
            val minZ = vm.mb?.minZoom?.toFloat() ?: 1f
            FilledTonalButton(
                onClick = { vm.mapZoom = (vm.mapZoom + 1f).coerceAtMost(maxZ) },
                modifier = Modifier.width(52.dp)
            ) { Text("+") }
            FilledTonalButton(
                onClick = { vm.mapZoom = (vm.mapZoom - 1f).coerceAtLeast(minZ) },
                modifier = Modifier.width(52.dp)
            ) { Text("−") }
        }

        // elevation colour bar
        val rl = relief
        if (vm.showRelief && rl != null) {
            val stopsArray = remember {
                Relief.stops.indices.reversed().map { i ->
                    (1f - Relief.stops[i].toFloat()) to Color(0xFF000000.toInt() or Relief.colors[i])
                }.toTypedArray()
            }
            Row(
                Modifier.align(Alignment.CenterStart).padding(start = 6.dp, bottom = 90.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.width(14.dp).height(150.dp)
                        .background(Brush.verticalGradient(*stopsArray))
                )
                Column(
                    Modifier.height(150.dp).padding(start = 4.dp).background(Color(0x99000000)),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("${rl.max.roundToInt()} m", color = Color.White, fontSize = 10.sp)
                    Text("${((rl.max + rl.min) / 2).roundToInt()} m", color = Color.White, fontSize = 10.sp)
                    Text("${rl.min.roundToInt()} m", color = Color.White, fontSize = 10.sp)
                }
            }
        }

        // status bar: coordinates and elevation of the picked point
        Surface(
            color = Color(0xEE2B2B2B),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
        ) {
            Column(
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val p = vm.pick
                if (p != null) {
                    Text(
                        "Lat ${fmt(p.lat, 6)}°    Lon ${fmt(p.lon, 6)}°",
                        color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp
                    )
                    Text(
                        pickElev?.let { "الارتفاع: ${fmt(it, 0)} m" }
                            ?: "الارتفاع: لا توجد بيانات (استورد ملف HGT لهذه المنطقة)",
                        color = Color(0xFFFFEE58), fontSize = 13.sp
                    )
                } else {
                    Text(
                        "اضغط على الخريطة لعرض الإحداثيات والارتفاع، واضغط مطولاً لتحديد مرسل أو مستقبل.",
                        color = Color.White, fontSize = 12.sp
                    )
                }
                val sel = vm.siteById(vm.selectedId)
                if (sel != null) {
                    Text("${sel.name} • ${sel.type.label}", color = Color.White, fontSize = 13.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (sel != null) {
                        ActionButton("مرسل Tx") { vm.txId = sel.id; vm.los = null }
                        ActionButton("مستقبل Rx") { vm.rxId = sel.id; vm.los = null }
                        ActionButton("تعديل") { editing = sel }
                    } else if (p != null) {
                        ActionButton("مرسل Tx") { startAdd(SiteType.TX, 1) }
                        ActionButton("مستقبل Rx") { startAdd(SiteType.RX, 2) }
                        ActionButton("حفظ نقطة") { startAdd(SiteType.TEST, 0) }
                    }
                }
                vm.message?.let { Text(it, color = Color(0xFFB3E5FC), fontSize = 12.sp) }
            }
        }
    }

    // long-press menu
    if (showActions) {
        AlertDialog(
            onDismissRequest = { showActions = false },
            title = { Text("تحديد النقطة") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.pick?.let { Text("${fmt(it.lat, 5)}, ${fmt(it.lon, 5)}") }
                    Button(
                        onClick = { showActions = false; startAdd(SiteType.TX, 1) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("تعيين كمرسل Tx") }
                    Button(
                        onClick = { showActions = false; startAdd(SiteType.RX, 2) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("تعيين كمستقبل Rx") }
                    OutlinedButton(
                        onClick = { showActions = false; startAdd(SiteType.TEST, 0) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("حفظ كنقطة مسماة") }
                }
            },
            confirmButton = { TextButton(onClick = { showActions = false }) { Text("إلغاء") } }
        )
    }

    if (showGoTo) {
        GoToDialog(
            onGo = { la, lo ->
                vm.pick = Pick(la, lo)
                vm.selectedId = null
                vm.mapCx = Mercator.x(lo)
                vm.mapCy = Mercator.y(la)
                vm.mapZoom = maxOf(vm.mapZoom, 11f)
                showGoTo = false
            },
            onDismiss = { showGoTo = false }
        )
    }

    adding?.let { s ->
        SiteDialog(
            initial = s,
            onSave = { site ->
                vm.upsert(site)
                when (addingRole) {
                    1 -> vm.txId = site.id
                    2 -> vm.rxId = site.id
                }
                vm.selectedId = site.id
                adding = null
            },
            onDismiss = { adding = null }
        )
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
}
