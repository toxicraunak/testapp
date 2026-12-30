package com.madamaudrey.craftland

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.madamaudrey.craftland.engine.CraftlandEngine
import com.madamaudrey.craftland.engine.GeminiClient
import com.madamaudrey.craftland.engine.ImageTracer
import com.madamaudrey.craftland.engine.VoxelBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val BgDark = Color(0xFF0B0E14)
private val CardDark = Color(0xFF151A24)
private val AccentViolet = Color(0xFF7C3AED)
private val AccentEmerald = Color(0xFF10B981)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = AccentViolet,
                    secondary = AccentEmerald,
                    background = BgDark,
                    surface = CardDark
                )
            ) {
                MadamAudreyApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MadamAudreyApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("madam_audrey_prefs", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    var tab by remember { mutableIntStateOf(0) }
    var uid by remember { mutableStateOf(prefs.getString("uid", "") ?: "") }
    var slot by remember { mutableStateOf(prefs.getString("slot", "1") ?: "1") }
    var apiKey by remember { mutableStateOf(prefs.getString("apiKey", "") ?: "") }
    var model by remember { mutableStateOf(prefs.getString("model", "gemini-2.5-flash") ?: "gemini-2.5-flash") }
    var statusMsg by remember { mutableStateOf("Ready (100% Native Offline Engine)") }
    var busy by remember { mutableStateOf(false) }

    fun saveZipToDownloads(bytes: ByteArray, fileName: String) {
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MadamAudrey")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                statusMsg = "Saved to Downloads/MadamAudrey/$safeName"
                Toast.makeText(context, "Saved: $safeName", Toast.LENGTH_LONG).show()
            }
        } else {
            val dir = java.io.File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "MadamAudrey")
            dir.mkdirs()
            val out = java.io.File(dir, safeName)
            out.writeBytes(bytes)
            statusMsg = "Saved: ${out.absolutePath}"
            Toast.makeText(context, "Saved: $safeName", Toast.LENGTH_LONG).show()
        }
    }

    Scaffold(
        containerColor = BgDark,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Madam Audrey", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White)
                        Text("v15 Native · UID: ${uid.ifBlank { "Not Set" }} · Slot $slot", fontSize = 11.sp, color = Color(0xFF94A3B8))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CardDark)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = CardDark) {
                val items = listOf(
                    Triple("Draw", Icons.Default.Brush, 0),
                    Triple("Image", Icons.Default.Image, 1),
                    Triple("Transfer", Icons.Default.SwapHoriz, 2),
                    Triple("AI 3D", Icons.Default.AutoAwesome, 3),
                    Triple("Settings", Icons.Default.Settings, 4)
                )
                items.forEach { (label, icon, idx) ->
                    NavigationBarItem(
                        selected = tab == idx,
                        onClick = { tab = idx },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label, fontSize = 11.sp) }
                    )
                }
            }
        }
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(14.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AccentViolet)
            }
            Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(12.dp)) {
                Text(statusMsg, modifier = Modifier.padding(12.dp), fontSize = 12.sp, color = AccentEmerald)
            }

            when (tab) {
                0 -> DrawScreen(uid, slot, busy,
                    onExport = { blocks, name, asTemplate ->
                        if (uid.length < 5) { statusMsg = "Enter your UID in Settings first!"; return@DrawScreen }
                        busy = true
                        scope.launch {
                            try {
                                val bytes = withContext(Dispatchers.Default) {
                                    if (asTemplate) CraftlandEngine.buildObjectTemplateZip(blocks, name, uid)
                                    else CraftlandEngine.buildMapZip(context, blocks, name, uid, slot.toIntOrNull() ?: 1)
                                }
                                saveZipToDownloads(bytes, "${name}_${if (asTemplate) "Template" else "Slot$slot"}.zip")
                            } catch (e: Exception) {
                                statusMsg = "Error: ${e.message}"
                            } finally { busy = false }
                        }
                    }
                )
                1 -> ImageTraceScreen(uid, slot, busy,
                    onExport = { bmp, name, is3D, budget, scale, removeBg, asTemplate ->
                        if (uid.length < 5) { statusMsg = "Enter your UID in Settings first!"; return@ImageTraceScreen }
                        busy = true
                        scope.launch {
                            try {
                                val bytes = withContext(Dispatchers.Default) {
                                    val blocks = ImageTracer.traceBitmap(bmp, is3D, budget, scale, removeBg)
                                    if (asTemplate) CraftlandEngine.buildObjectTemplateZip(blocks, name, uid, bmp)
                                    else CraftlandEngine.buildMapZip(context, blocks, name, uid, slot.toIntOrNull() ?: 1)
                                }
                                saveZipToDownloads(bytes, "${name}_${if (asTemplate) "Template" else "Slot$slot"}.zip")
                            } catch (e: Exception) {
                                statusMsg = "Error: ${e.message}"
                            } finally { busy = false }
                        }
                    }
                )
                2 -> TransferScreen(uid, slot, busy,
                    onTransfer = { uri, targetUid, targetSlot ->
                        busy = true
                        scope.launch {
                            try {
                                val bytes = withContext(Dispatchers.IO) {
                                    val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Cannot read zip")
                                    CraftlandEngine.transferMapZip(raw, targetUid, targetSlot)
                                }
                                saveZipToDownloads(bytes, "Transferred_${targetUid}_Slot${targetSlot}.zip")
                            } catch (e: Exception) {
                                statusMsg = "Error: ${e.message}"
                            } finally { busy = false }
                        }
                    }
                )
                3 -> AiScreen(uid, slot, apiKey, model, busy,
                    onGenerate = { prompt, name, scale, asTemplate ->
                        if (uid.length < 5) { statusMsg = "Enter your UID in Settings first!"; return@AiScreen }
                        if (apiKey.isBlank()) { statusMsg = "Enter your Gemini API Key in Settings first!"; return@AiScreen }
                        busy = true
                        scope.launch {
                            try {
                                val bytes = withContext(Dispatchers.IO) {
                                    val blocks = GeminiClient.generate3DVoxels(apiKey, model, prompt, scale)
                                    if (asTemplate) CraftlandEngine.buildObjectTemplateZip(blocks, name, uid)
                                    else CraftlandEngine.buildMapZip(context, blocks, name, uid, slot.toIntOrNull() ?: 1)
                                }
                                saveZipToDownloads(bytes, "${name}_AI_${if (asTemplate) "Template" else "Slot$slot"}.zip")
                            } catch (e: Exception) {
                                statusMsg = "AI Error: ${e.message}"
                            } finally { busy = false }
                        }
                    }
                )
                4 -> SettingsScreen(
                    uid = uid, slot = slot, apiKey = apiKey, model = model,
                    onSave = { newUid, newSlot, newKey, newModel ->
                        uid = newUid; slot = newSlot; apiKey = newKey; model = newModel
                        prefs.edit()
                            .putString("uid", newUid)
                            .putString("slot", newSlot)
                            .putString("apiKey", newKey)
                            .putString("model", newModel)
                            .apply()
                        statusMsg = "Settings saved locally on device!"
                    }
                )
            }
        }
    }
}

@Composable
fun DrawScreen(uid: String, slot: String, busy: Boolean, onExport: (List<VoxelBlock>, String, Boolean) -> Unit) {
    val gridSize = 12
    var cells by remember { mutableStateOf(List(gridSize * gridSize) { Color.Transparent }) }
    var selectedColor by remember { mutableStateOf(Color(0xFF7C3AED)) }
    var projectName by remember { mutableStateOf("PixelArt") }
    var asTemplate by remember { mutableStateOf(false) }

    val palette = listOf(Color(0xFF7C3AED), Color(0xFFEF4444), Color(0xFF10B981), Color(0xFFF59E0B), Color(0xFF3B82F6), Color(0xFFFFFFFF), Color(0xFF111827), Color.Transparent)

    OutlinedTextField(value = projectName, onValueChange = { projectName = it }, label = { Text("Project Name") }, modifier = Modifier.fillMaxWidth())

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        palette.forEach { col ->
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (col == Color.Transparent) Color(0xFF2A3142) else col)
                    .border(if (selectedColor == col) 3.dp else 1.dp, if (selectedColor == col) Color.White else Color.Gray, CircleShape)
                    .clickable { selectedColor = col }
            )
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1E2433))
            .pointerInput(selectedColor) {
                detectTapGestures { offset ->
                    val cw = size.width / gridSize.toFloat()
                    val ch = size.height / gridSize.toFloat()
                    val gx = (offset.x / cw).toInt().coerceIn(0, gridSize - 1)
                    val gy = (offset.y / ch).toInt().coerceIn(0, gridSize - 1)
                    val copy = cells.toMutableList()
                    copy[gy * gridSize + gx] = selectedColor
                    cells = copy
                }
            }
    ) {
        val cw = size.width / gridSize
        val ch = size.height / gridSize
        for (y in 0 until gridSize) {
            for (x in 0 until gridSize) {
                val c = cells[y * gridSize + x]
                if (c != Color.Transparent) {
                    drawRect(c, Offset(x * cw, y * ch), Size(cw - 1f, ch - 1f))
                }
                drawLine(Color(0x33FFFFFF), Offset(x * cw, 0f), Offset(x * cw, size.height))
            }
            drawLine(Color(0x33FFFFFF), Offset(0f, y * ch), Offset(size.width, y * ch))
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(checked = asTemplate, onCheckedChange = { asTemplate = it })
        Text(if (asTemplate) "Export as Object Template (Auto Thumb)" else "Export as Full Map Zip (Slot $slot)", color = Color.White, fontSize = 13.sp)
    }

    Button(
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        onClick = {
            val blocks = mutableListOf<VoxelBlock>()
            for (y in 0 until gridSize) {
                for (x in 0 until gridSize) {
                    val c = cells[y * gridSize + x]
                    if (c != Color.Transparent) {
                        blocks.add(VoxelBlock((x - gridSize / 2f) * 0.5f, 0f, (y - gridSize / 2f) * 0.5f, 0.5f, 0.5f, 0.5f, (c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()))
                    }
                }
            }
            onExport(blocks, projectName, asTemplate)
        }
    ) {
        Text(if (asTemplate) "Build Object Template Zip" else "Build Map Zip")
    }
}

@Composable
fun ImageTraceScreen(uid: String, slot: String, busy: Boolean, onExport: (Bitmap, String, Boolean, Int, Float, Boolean, Boolean) -> Unit) {
    val context = LocalContext.current
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var name by remember { mutableStateOf("TracedModel") }
    var is3D by remember { mutableStateOf(true) }
    var removeBg by remember { mutableStateOf(true) }
    var asTemplate by remember { mutableStateOf(true) }
    var budget by remember { mutableStateOf("5000") }
    var scale by remember { mutableStateOf("0.5") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }
    }

    OutlinedButton(onClick = { picker.launch("image/*") }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
        Text(if (bitmap == null) "Pick Photo from Gallery (Offline)" else "Photo Selected (${bitmap!!.width}x${bitmap!!.height})")
    }
    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Model Name") }, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = budget, onValueChange = { budget = it }, label = { Text("Budget") }, modifier = Modifier.weight(1f))
        OutlinedTextField(value = scale, onValueChange = { scale = it }, label = { Text("Scale") }, modifier = Modifier.weight(1f))
    }
    Row(verticalAlignment = Alignment.CenterVertically) { Switch(checked = is3D, onCheckedChange = { is3D = it }); Text(" 3D Upright Model", color = Color.White) }
    Row(verticalAlignment = Alignment.CenterVertically) { Switch(checked = removeBg, onCheckedChange = { removeBg = it }); Text(" Remove Flat Background", color = Color.White) }
    Row(verticalAlignment = Alignment.CenterVertically) { Switch(checked = asTemplate, onCheckedChange = { asTemplate = it }); Text(" Export as Object Template (Auto Thumb)", color = Color.White) }

    Button(
        enabled = !busy && bitmap != null,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        onClick = {
            onExport(bitmap!!, name, is3D, budget.toIntOrNull() ?: 5000, scale.toFloatOrNull() ?: 0.5f, removeBg, asTemplate)
        }
    ) {
        Text("Trace Offline & Export Zip")
    }
}

@Composable
fun TransferScreen(defaultUid: String, defaultSlot: String, busy: Boolean, onTransfer: (Uri, String, Int) -> Unit) {
    var zipUri by remember { mutableStateOf<Uri?>(null) }
    var targetUid by remember { mutableStateOf(defaultUid) }
    var targetSlot by remember { mutableStateOf(defaultSlot) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? -> zipUri = uri }

    OutlinedButton(onClick = { picker.launch("application/zip") }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
        Text(if (zipUri == null) "Pick Craftland Map .zip (Offline)" else "Zip Selected")
    }
    OutlinedTextField(value = targetUid, onValueChange = { targetUid = it }, label = { Text("Target Account UID") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = targetSlot, onValueChange = { targetSlot = it }, label = { Text("Target Slot (1-100)") }, modifier = Modifier.fillMaxWidth())

    Button(
        enabled = !busy && zipUri != null && targetUid.length >= 5,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        onClick = { onTransfer(zipUri!!, targetUid, targetSlot.toIntOrNull() ?: 1) }
    ) {
        Text("Transfer UID & Slot Offline")
    }
}

@Composable
fun AiScreen(uid: String, slot: String, apiKey: String, model: String, busy: Boolean, onGenerate: (String, String, Float, Boolean) -> Unit) {
    var prompt by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("AI_Model") }
    var scale by remember { mutableStateOf("0.5") }
    var asTemplate by remember { mutableStateOf(true) }

    Text("Uses your own Gemini API Key saved in Settings (Online Only)", fontSize = 12.sp, color = Color(0xFF94A3B8))
    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Model Name") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("3D Voxel Prompt (e.g. Chibi Hinata)") }, modifier = Modifier.fillMaxWidth().height(110.dp))
    OutlinedTextField(value = scale, onValueChange = { scale = it }, label = { Text("Block Scale") }, modifier = Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically) { Switch(checked = asTemplate, onCheckedChange = { asTemplate = it }); Text(" Export as Object Template", color = Color.White) }

    Button(
        enabled = !busy && prompt.isNotBlank(),
        modifier = Modifier.fillMaxWidth().height(48.dp),
        onClick = { onGenerate(prompt, name, scale.toFloatOrNull() ?: 0.5f, asTemplate) }
    ) {
        Text("Generate 3D with Gemini")
    }
}

@Composable
fun SettingsScreen(uid: String, slot: String, apiKey: String, model: String, onSave: (String, String, String, String) -> Unit) {
    var u by remember { mutableStateOf(uid) }
    var s by remember { mutableStateOf(slot) }
    var k by remember { mutableStateOf(apiKey) }
    var m by remember { mutableStateOf(model) }

    OutlinedTextField(value = u, onValueChange = { u = it }, label = { Text("Default Free Fire UID") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = s, onValueChange = { s = it }, label = { Text("Default Slot (1-100)") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = k, onValueChange = { k = it }, label = { Text("Gemini API Key (Saved on Device)") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = m, onValueChange = { m = it }, label = { Text("Gemini Model ID") }, modifier = Modifier.fillMaxWidth())

    Button(
        modifier = Modifier.fillMaxWidth().height(48.dp),
        onClick = { onSave(u.trim(), s.trim(), k.trim(), m.trim()) }
    ) {
        Text("Save Settings Locally")
    }
}
