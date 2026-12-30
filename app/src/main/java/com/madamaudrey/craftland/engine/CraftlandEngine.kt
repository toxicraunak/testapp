package com.madamaudrey.craftland.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class VoxelBlock(
    val x: Float,
    val y: Float,
    val z: Float,
    val sx: Float,
    val sy: Float,
    val sz: Float,
    val r: Int,
    val g: Int,
    val b: Int
)

object CraftlandEngine {
    private const val TEMPLATE_UID = 19321738744L
    private const val Y_GROUND = 0.0f

    fun cleanName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9 _-]"), "").trim()
        return if (cleaned.isEmpty()) "Madam Audrey" else cleaned.take(32)
    }

    fun loadShell(context: Context): Map<String, ByteArray> {
        val am = context.assets
        return mapOf(
            "project" to am.open("shell/project.bytes").use { it.readBytes() },
            "user" to am.open("shell/user.bytes").use { it.readBytes() },
            "meta" to am.open("shell/meta.bytes").use { it.readBytes() },
            "edit_meta" to am.open("shell/edit.meta").use { it.readBytes() },
            "edit_json" to am.open("shell/edit.json").use { it.readBytes() },
            "review" to am.open("shell/review.bytes").use { it.readBytes() }
        )
    }

    fun buildMapZip(
        context: Context,
        blocks: List<VoxelBlock>,
        mapName: String,
        uid: String,
        slot: Int
    ): ByteArray {
        require(blocks.isNotEmpty()) { "Model has zero blocks." }
        val targetUid = uid.trim().toLongOrNull() ?: error("Invalid UID")
        val safeSlot = slot.coerceIn(1, 100)
        val clean = cleanName(mapName)
        val shell = loadShell(context)

        val minX = blocks.minOf { it.x }
        val maxX = blocks.maxOf { it.x }
        val minZ = blocks.minOf { it.z }
        val maxZ = blocks.maxOf { it.z }
        val gx = (minX + maxX) / 2f
        val gz = (minZ + maxZ) / 2f

        val baseId = 1810000000000L + (System.currentTimeMillis() % 1000000L)
        val sevens = mutableListOf<ByteArray>()
        val tens = mutableListOf<ByteArray>()
        val userEnts = mutableListOf<ByteArray>()
        val pdEnts = mutableListOf<ByteArray>()
        val parts = mutableListOf<ByteArray>()

        val groupUser = Proto.setPayload(Proto.hexToBytes(TemplatesData.TEMPLATES["userGroup"]!!), Proto.POS_PROP_UL, Proto.wrappedVec(gx, Y_GROUND, gz))
        val groupPd = Proto.setPayload(Proto.hexToBytes(TemplatesData.TEMPLATES["pdGroup"]!!), Proto.POS_PROP_UL, Proto.wrappedVec(gx, Y_GROUND, gz))
        var auto = Proto.setPayload(Proto.hexToBytes(TemplatesData.TEMPLATES["userAuto"]!!), Proto.AUTO_POS_PROP_UL, Proto.wrappedVec(gx, Y_GROUND, gz))
        auto = Proto.setRootVarint(auto, 7, blocks.size.toLong())

        sevens.add(Proto.setFloats(Proto.hexToBytes(TemplatesData.TEMPLATES["snap7Group"]!!), mapOf(4 to Y_GROUND, 5 to (if (kotlin.math.abs(gz) < 1e-6f) null else gz), 3 to (if (kotlin.math.abs(gx) < 1e-6f) null else gx), 6 to 1f, 7 to 1f, 8 to 1f)))
        tens.add(Proto.patchSnap10(Proto.hexToBytes(TemplatesData.TEMPLATES["snap10Group"]!!), null, gx, Y_GROUND, gz))

        val ubTmpl = Proto.hexToBytes(TemplatesData.TEMPLATES["userBlock"]!!)
        val pbTmpl = Proto.hexToBytes(TemplatesData.TEMPLATES["pdBlock"]!!)
        val s7Tmpl = Proto.hexToBytes(TemplatesData.TEMPLATES["snap7Block"]!!)
        val s10Tmpl = Proto.hexToBytes(TemplatesData.TEMPLATES["snap10Block"]!!)

        blocks.forEachIndexed { idx, p ->
            val eid = (baseId + idx).toString()
            val lx = p.x - gx
            val ly = p.y
            val lz = p.z - gz
            val wy = Y_GROUND + ly

            var ub = Proto.setId(ubTmpl, eid)
            ub = Proto.setPayload(ub, Proto.COLOR_PROP_UL, Proto.colorPayload(p.r, p.g, p.b))
            ub = Proto.setPayload(ub, Proto.POS_PROP_UL, Proto.wrappedVec(lx, ly, lz))
            ub = Proto.setPayload(ub, Proto.SCALE_PROP_UL, Proto.wrappedVec(p.sx, p.sy, p.sz))

            var pb = Proto.setId(pbTmpl, eid)
            pb = Proto.setPayload(pb, Proto.COLOR_PROP_UL, Proto.colorPayload(p.r, p.g, p.b))
            pb = Proto.setPayload(pb, Proto.POS_PROP_UL, Proto.wrappedVec(lx, ly, lz))
            pb = Proto.setPayload(pb, Proto.SCALE_PROP_UL, Proto.wrappedVec(p.sx, p.sy, p.sz))

            userEnts.add(ub)
            pdEnts.add(pb)
            sevens.add(Proto.setFloats(s7Tmpl, mapOf(3 to p.x, 4 to wy, 5 to p.z, 6 to p.sx, 7 to p.sy, 8 to p.sz), eid))
            tens.add(Proto.patchSnap10(s10Tmpl, eid, lx, ly, lz, p.sx, p.sy, p.sz))
            parts.add(Proto.mergePart(lx, ly, lz, p.r, p.g, p.b, p.sx, p.sy, p.sz))
        }

        sevens.add(Proto.setFloats(Proto.hexToBytes(TemplatesData.TEMPLATES["snap7Auto"]!!), mapOf(4 to Y_GROUND, 5 to (if (kotlin.math.abs(gz) < 1e-6f) null else gz), 3 to (if (kotlin.math.abs(gx) < 1e-6f) null else gx), 6 to 1f, 7 to 1f, 8 to 1f)))
        tens.add(Proto.patchSnap10(Proto.hexToBytes(TemplatesData.TEMPLATES["snap10Auto"]!!), null, 0f, 0f, 0f))
        val field10 = Proto.buildField10(parts)

        val forTypeNeedle = "forType".toByteArray(Charsets.UTF_8)
        val block1Needle = "Block1".toByteArray(Charsets.UTF_8)
        val cubeNeedle = "SceneEdit_Cube".toByteArray(Charsets.UTF_8)

        // Patch UserLevelData
        val userTop = Proto.parse(shell["user"]!!)
        val wrap = Proto.parse(userTop[1].bytesVal)
        val subBytes = wrap.first { it.fn == 8 && it.wt == 2 }.bytesVal
        val subRebuilt = Proto.rebuildSublevel(subBytes, sevens, tens)

        val keptUser = mutableListOf<ProtoField>()
        for (f in wrap) {
            if (f.fn == 3 && f.wt == 2 && (Proto.containsBytes(f.bytesVal, block1Needle) || Proto.containsBytes(f.bytesVal, cubeNeedle))) continue
            if (f.fn == 8 && f.wt == 2) {
                keptUser.add(ProtoField(8, 2, bytesVal = subRebuilt))
                continue
            }
            if (f.fn == 10 && f.wt == 2) {
                keptUser.add(ProtoField(10, 2, bytesVal = field10))
                continue
            }
            keptUser.add(f)
        }
        val finalUserFields = mutableListOf<ProtoField>()
        var insertedUser = false
        for (f in keptUser) {
            if (!insertedUser && f.fn == 3 && f.wt == 2 && Proto.containsBytes(f.bytesVal, forTypeNeedle)) {
                finalUserFields.add(ProtoField(3, 2, bytesVal = groupUser))
                userEnts.forEach { finalUserFields.add(ProtoField(3, 2, bytesVal = it)) }
                finalUserFields.add(f)
                finalUserFields.add(ProtoField(3, 2, bytesVal = auto))
                insertedUser = true
                continue
            }
            finalUserFields.add(f)
        }
        userTop[1].bytesVal = Proto.enc(finalUserFields)
        val userBytes = Proto.enc(userTop)

        // Patch ProjectData
        val pdTop = Proto.parse(shell["project"]!!)
        for (f in pdTop) {
            if (f.fn == 101 && f.wt == 2) f.bytesVal = field10
            if (f.fn == 5 && f.wt == 2) {
                val bag = Proto.parse(f.bytesVal).filterNot {
                    it.fn == 1 && it.wt == 2 && (Proto.containsBytes(it.bytesVal, block1Needle) || Proto.containsBytes(it.bytesVal, cubeNeedle))
                }
                val newBag = mutableListOf<ProtoField>()
                var insertedPd = false
                for (bf in bag) {
                    if (!insertedPd && bf.fn == 1 && bf.wt == 2 && Proto.containsBytes(bf.bytesVal, forTypeNeedle)) {
                        newBag.add(ProtoField(1, 2, bytesVal = groupPd))
                        pdEnts.forEach { newBag.add(ProtoField(1, 2, bytesVal = it)) }
                        insertedPd = true
                    }
                    when {
                        bf.fn == 2 && bf.wt == 2 -> bf.bytesVal = subRebuilt
                        bf.fn == 3 && bf.wt == 2 -> bf.bytesVal = clean.toByteArray(Charsets.UTF_8)
                        bf.fn == 4 && bf.wt == 2 -> bf.bytesVal = "Madam Audrey".toByteArray(Charsets.UTF_8)
                    }
                    newBag.add(bf)
                }
                f.bytesVal = Proto.enc(newBag)
            }
        }
        val projectBytes = Proto.rewriteUid(Proto.enc(pdTop), TEMPLATE_UID, targetUid)

        // Patch Meta
        val metaFields = Proto.parse(shell["meta"]!!)
        val uMd5 = Proto.md5(userBytes)
        val pMd5 = Proto.md5(projectBytes)
        val now = System.currentTimeMillis() / 1000L
        for (f in metaFields) {
            when {
                f.fn == 2 && f.wt == 2 -> f.bytesVal = clean.toByteArray(Charsets.UTF_8)
                f.fn == 3 && f.wt == 2 -> f.bytesVal = "Madam Audrey".toByteArray(Charsets.UTF_8)
                (f.fn == 14 || f.fn == 90) && f.wt == 0 -> f.varintVal = userBytes.size.toLong()
                f.fn == 15 && f.wt == 0 -> f.varintVal = projectBytes.size.toLong()
                (f.fn == 19 || f.fn == 91) && f.wt == 2 -> f.bytesVal = uMd5
                f.fn == 20 && f.wt == 2 -> f.bytesVal = pMd5
                f.fn == 9 && f.wt == 0 -> f.varintVal = now
            }
        }
        val metaBytes = Proto.rewriteUid(Proto.enc(metaFields), TEMPLATE_UID, targetUid)

        val prefix = "$targetUid/"
        val files = linkedMapOf(
            "${prefix}ProjectData_slot_${safeSlot}.bytes" to projectBytes,
            "${prefix}ProjectData_slot_${safeSlot}.meta" to metaBytes,
            "${prefix}ProjectEditRecord_slot_${safeSlot}.meta" to shell["edit_meta"]!!,
            "${prefix}ProjectEditRecord_slot_${safeSlot}.meta.json" to shell["edit_json"]!!,
            "${prefix}SceneReview_${safeSlot}.bytes" to shell["review"]!!,
            "${prefix}UserLevelData_${safeSlot}.bytes" to userBytes,
            "${prefix}UserLevelData_C_${safeSlot}.bytes" to userBytes
        )
        return packZip(files)
    }

    fun buildObjectTemplateZip(
        blocks: List<VoxelBlock>,
        name: String,
        uid: String,
        sourceThumb: Bitmap? = null
    ): ByteArray {
        require(blocks.isNotEmpty()) { "Template has zero blocks." }
        val tid = UUID.randomUUID().toString()
        val clean = cleanName(name).take(28)
        val meshEid = (1798500000000L + (System.currentTimeMillis() % 90000000L)).toString()

        val minX = blocks.minOf { it.x }
        val maxX = blocks.maxOf { it.x }
        val minZ = blocks.minOf { it.z }
        val maxZ = blocks.maxOf { it.z }
        val minY = blocks.minOf { it.y }
        val gx = (minX + maxX) / 2f
        val gz = (minZ + maxZ) / 2f

        val parts = blocks.map { p ->
            Proto.mergePart(p.x - gx, p.y - minY, p.z - gz, p.r, p.g, p.b, p.sx, p.sy, p.sz)
        }

        val coverPng = if (sourceThumb != null) {
            bitmapToThumbPng(sourceThumb)
        } else {
            renderVoxelsThumbPng(blocks, 25f, 18f)
        }

        val reviewFrames = listOf(
            coverPng,
            renderVoxelsThumbPng(blocks, -35f, 16f),
            renderVoxelsThumbPng(blocks, 0f, 16f),
            renderVoxelsThumbPng(blocks, 35f, 16f),
            renderVoxelsThumbPng(blocks, 180f, 16f)
        )
        val reviewBuf = ByteArrayOutputStream()
        reviewBuf.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(reviewFrames.size).array())
        for (fr in reviewFrames) {
            reviewBuf.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(fr.size).array())
            reviewBuf.write(fr)
        }

        var grpEnt = Proto.setPayload(
            Proto.hexToBytes(TemplatesData.OBJ_TPL_GROUP_HEX),
            Proto.ENTITY_NAME_PROP_UL,
            Proto.enc(listOf(ProtoField(7, 2, bytesVal = clean.toByteArray(Charsets.UTF_8))))
        )
        grpEnt = Proto.setPayload(grpEnt, Proto.POS_PROP_UL, Proto.wrappedVec(0f, 0f, 0f))

        var meshEnt = Proto.setId(Proto.hexToBytes(TemplatesData.OBJ_TPL_COMBINE_HEX), meshEid)
        meshEnt = Proto.setPayload(
            meshEnt,
            Proto.MESH_REF_PROP_UL,
            Proto.enc(listOf(ProtoField(7, 2, bytesVal = meshEid.toByteArray(Charsets.UTF_8))))
        )

        val meshLabel = "CL_CombineMesh_$tid".toByteArray(Charsets.UTF_8)
        val partsBlob = Proto.enc(parts.map { ProtoField(1, 2, bytesVal = it) })
        val inner10 = Proto.enc(listOf(
            ProtoField(1, 2, bytesVal = meshEid.toByteArray(Charsets.UTF_8)),
            ProtoField(2, 0, varintVal = 23L),
            ProtoField(4, 2, bytesVal = partsBlob)
        ))
        val rec = Proto.enc(listOf(
            ProtoField(1, 2, bytesVal = meshLabel),
            ProtoField(2, 2, bytesVal = meshLabel),
            ProtoField(5, 0, varintVal = 2L),
            ProtoField(10, 2, bytesVal = inner10)
        ))
        val fn10Box = Proto.enc(listOf(
            ProtoField(4, 2, bytesVal = Proto.hexToBytes("914e924e")),
            ProtoField(5, 2, bytesVal = Proto.enc(listOf(ProtoField(4, 2, bytesVal = rec)))),
            ProtoField(8, 2, bytesVal = ByteArray(0)),
            ProtoField(11, 2, bytesVal = ByteArray(0))
        ))
        val fn10 = Proto.enc(listOf(ProtoField(1, 0, varintVal = 1L), ProtoField(2, 2, bytesVal = fn10Box)))

        val templateData = Proto.enc(listOf(
            ProtoField(1, 2, bytesVal = tid.toByteArray(Charsets.UTF_8)),
            ProtoField(2, 2, bytesVal = clean.toByteArray(Charsets.UTF_8)),
            ProtoField(3, 2, bytesVal = coverPng),
            ProtoField(4, 2, bytesVal = grpEnt),
            ProtoField(4, 2, bytesVal = meshEnt),
            ProtoField(10, 2, bytesVal = fn10),
            ProtoField(14, 2, bytesVal = Proto.enc(listOf(ProtoField(1, 0, varintVal = 2L)))),
            ProtoField(15, 0, varintVal = 1L)
        ))

        val prefix = "${uid.trim()}/Created/ObjectTemplate/$tid/"
        return packZip(linkedMapOf(
            "${prefix}Cover.bytes" to coverPng,
            "${prefix}Review.bytes" to reviewBuf.toByteArray(),
            "${prefix}TemplateData.bytes" to templateData
        ))
    }

    fun transferMapZip(inputZip: ByteArray, newUid: String, newSlot: Int): ByteArray {
        val targetUid = newUid.trim().toLongOrNull() ?: error("Invalid target UID")
        val safeSlot = newSlot.coerceIn(1, 100)
        val outFiles = linkedMapOf<String, ByteArray>()
        var oldUid: Long? = null

        val rawEntries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(inputZip)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val data = zis.readBytes()
                    rawEntries[entry.name] = data
                    val m = Regex("^(\\d{5,20})/").find(entry.name)
                    if (m != null && oldUid == null) {
                        oldUid = m.groupValues[1].toLongOrNull()
                    }
                }
                entry = zis.nextEntry
            }
        }

        for ((origName, data) in rawEntries) {
            val base = origName.substringAfterLast("/")
            val renamed = base
                .replace(Regex("ProjectData_slot_\\d+\\.bytes"), "ProjectData_slot_${safeSlot}.bytes")
                .replace(Regex("ProjectData_slot_\\d+\\.meta"), "ProjectData_slot_${safeSlot}.meta")
                .replace(Regex("ProjectEditRecord_slot_\\d+\\.meta\\.json"), "ProjectEditRecord_slot_${safeSlot}.meta.json")
                .replace(Regex("ProjectEditRecord_slot_\\d+\\.meta$"), "ProjectEditRecord_slot_${safeSlot}.meta")
                .replace(Regex("SceneReview_\\d+\\.bytes"), "SceneReview_${safeSlot}.bytes")
                .replace(Regex("UserLevelData_C_\\d+\\.bytes"), "UserLevelData_C_${safeSlot}.bytes")
                .replace(Regex("UserLevelData_\\d+\\.bytes"), "UserLevelData_${safeSlot}.bytes")

            val patched = if (oldUid != null && (renamed.endsWith(".bytes") || renamed.endsWith(".meta"))) {
                try {
                    Proto.rewriteUid(data, oldUid!!, targetUid)
                } catch (_: Exception) {
                    data
                }
            } else data

            outFiles["$targetUid/$renamed"] = patched
        }
        return packZip(outFiles)
    }

    private fun bitmapToThumbPng(src: Bitmap): ByteArray {
        val outBmp = Bitmap.createBitmap(106, 60, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBmp)
        val scale = min(100f / max(src.width, 1), 54f / max(src.height, 1))
        val dw = (src.width * scale).toInt().coerceAtLeast(1)
        val dh = (src.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, dw, dh, true)
        canvas.drawBitmap(scaled, (106 - dw) / 2f, (60 - dh) / 2f, null)
        val bos = ByteArrayOutputStream()
        outBmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
        return bos.toByteArray()
    }

    private fun renderVoxelsThumbPng(blocks: List<VoxelBlock>, yawDeg: Float, pitchDeg: Float): ByteArray {
        val outBmp = Bitmap.createBitmap(106, 60, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBmp)
        val paint = Paint().apply { style = Paint.Style.FILL }
        if (blocks.isEmpty()) {
            val bos = ByteArrayOutputStream()
            outBmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
            return bos.toByteArray()
        }
        val cx = (blocks.minOf { it.x } + blocks.maxOf { it.x }) / 2f
        val cy = (blocks.minOf { it.y } + blocks.maxOf { it.y }) / 2f
        val cz = (blocks.minOf { it.z } + blocks.maxOf { it.z }) / 2f
        val yaw = Math.toRadians(yawDeg.toDouble())
        val pitch = Math.toRadians(pitchDeg.toDouble())
        val cyaw = cos(yaw).toFloat(); val syaw = sin(yaw).toFloat()
        val cpit = cos(pitch).toFloat(); val spit = sin(pitch).toFloat()

        data class Proj(val depth: Float, val rx: Float, val ry: Float, val rad: Float, val color: Int)
        val projs = blocks.map { p ->
            val x = p.x - cx; val y = p.y - cy; val z = p.z - cz
            val rx = x * cyaw - z * syaw
            val rz = x * syaw + z * cyaw
            val ry = y * cpit - rz * spit
            val depth = y * spit + rz * cpit
            val rad = max(p.sx, max(p.sy, p.sz)) * 0.5f
            Proj(depth, rx, ry, rad, Color.rgb(p.r, p.g, p.b))
        }.sortedBy { it.depth }

        val minRx = projs.minOf { it.rx - it.rad }
        val maxRx = projs.maxOf { it.rx + it.rad }
        val minRy = projs.minOf { it.ry - it.rad }
        val maxRy = projs.maxOf { it.ry + it.rad }
        val scale = min(96f / max(maxRx - minRx, 0.01f), 50f / max(maxRy - minRy, 0.01f))
        val midRx = (minRx + maxRx) / 2f
        val midRy = (minRy + maxRy) / 2f

        for (pr in projs) {
            paint.color = pr.color
            val px = (pr.rx - midRx) * scale + 53f
            val py = 30f - (pr.ry - midRy) * scale
            val rPx = max(1.2f, pr.rad * scale)
            canvas.drawRect(px - rPx, py - rPx, px + rPx, py + rPx, paint)
        }
        val bos = ByteArrayOutputStream()
        outBmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
        return bos.toByteArray()
    }

    private fun packZip(files: Map<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((name, data) in files) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }
}
