package com.madamaudrey.craftland.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

data class ProtoField(
    val fn: Int,
    val wt: Int,
    var varintVal: Long = 0L,
    var bytesVal: ByteArray = ByteArray(0)
)

object Proto {
    const val POS_PROP: Long = -100005L // 18446744073709451611 unsigned -> let's use exact ULong bits
    val COLOR_PROP_UL: ULong = 18446744073709426616UL
    val POS_PROP_UL: ULong = 18446744073709454611UL
    val SCALE_PROP_UL: ULong = 18446744073709454608UL
    val AUTO_POS_PROP_UL: ULong = 18446744073709454611UL
    val ENTITY_NAME_PROP_UL: ULong = 18446744073709541610UL
    val MESH_REF_PROP_UL: ULong = 18446744073709185616UL
    val ALL_ONES_UL: ULong = 18446744073709551615UL

    fun hexToBytes(hex: String): ByteArray {
        val len = hex.length
        val out = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            out[i / 2] = ((Character.digit(hex[i], 16) shl 4) + Character.digit(hex[i + 1], 16)).toByte()
            i += 2
        }
        return out
    }

    fun writeVarint(v: ULong, out: ByteArrayOutputStream) {
        var n = v
        while (true) {
            val b = (n and 0x7FUL).toInt()
            n = n shr 7
            if (n != 0UL) {
                out.write(b or 0x80)
            } else {
                out.write(b)
                break
            }
        }
    }

    fun readVarint(buf: ByteArray, start: Int): Pair<ULong, Int> {
        var res = 0UL
        var shift = 0
        var i = start
        while (i < buf.size) {
            val b = buf[i].toInt() and 0xFF
            i++
            res = res or ((b and 0x7F).toULong() shl shift)
            if ((b and 0x80) == 0) return res to i
            shift += 7
        }
        throw IllegalArgumentException("Truncated varint")
    }

    fun parse(buf: ByteArray): MutableList<ProtoField> {
        val out = mutableListOf<ProtoField>()
        var i = 0
        while (i < buf.size) {
            val (tag, nextI) = readVarint(buf, i)
            i = nextI
            val fn = (tag shr 3).toInt()
            val wt = (tag and 7UL).toInt()
            when (wt) {
                0 -> {
                    val (v, ni) = readVarint(buf, i)
                    i = ni
                    out.add(ProtoField(fn, 0, varintVal = v.toLong()))
                }
                1 -> {
                    val b = buf.copyOfRange(i, i + 8)
                    i += 8
                    out.add(ProtoField(fn, 1, bytesVal = b))
                }
                2 -> {
                    val (len, ni) = readVarint(buf, i)
                    i = ni
                    val l = len.toInt()
                    val b = buf.copyOfRange(i, i + l)
                    i += l
                    out.add(ProtoField(fn, 2, bytesVal = b))
                }
                5 -> {
                    val b = buf.copyOfRange(i, i + 4)
                    i += 4
                    out.add(ProtoField(fn, 5, bytesVal = b))
                }
                else -> throw IllegalArgumentException("Unsupported wire type $wt")
            }
        }
        return out
    }

    fun enc(fields: List<ProtoField>): ByteArray {
        val out = ByteArrayOutputStream()
        for (f in fields) {
            val tag = (f.fn.toULong() shl 3) or f.wt.toULong()
            writeVarint(tag, out)
            when (f.wt) {
                0 -> writeVarint(f.varintVal.toULong(), out)
                1, 5 -> out.write(f.bytesVal)
                2 -> {
                    writeVarint(f.bytesVal.size.toULong(), out)
                    out.write(f.bytesVal)
                }
            }
        }
        return out.toByteArray()
    }

    fun f32(v: Float): ByteArray {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(v).array()
    }

    fun innerVec(x: Float, y: Float, z: Float): ByteArray {
        val list = mutableListOf<ProtoField>()
        if (kotlin.math.abs(x) > 1e-6f) list.add(ProtoField(1, 5, bytesVal = f32(x)))
        if (kotlin.math.abs(y) > 1e-6f) list.add(ProtoField(2, 5, bytesVal = f32(y)))
        if (kotlin.math.abs(z) > 1e-6f) list.add(ProtoField(3, 5, bytesVal = f32(z)))
        return enc(list)
    }

    fun wrappedVec(x: Float, y: Float, z: Float): ByteArray {
        return enc(listOf(ProtoField(8, 2, bytesVal = innerVec(x, y, z))))
    }

    fun colorVarint(r: Int, g: Int, b: Int, a: Int = 255): ULong {
        val rv = (r and 0xFF).toULong()
        val gv = (g and 0xFF).toULong()
        val bv = (b and 0xFF).toULong()
        val av = (a and 0xFF).toULong()
        val v32 = (rv shl 24) or (gv shl 16) or (bv shl 8) or av
        return if ((v32 and 0x80000000UL) != 0UL) {
            v32 or 0xFFFFFFFF00000000UL
        } else {
            v32
        }
    }

    fun colorPayload(r: Int, g: Int, b: Int): ByteArray {
        return enc(listOf(ProtoField(5, 0, varintVal = colorVarint(r, g, b).toLong())))
    }

    fun setId(entity: ByteArray, entityId: String): ByteArray {
        val fields = parse(entity)
        for (f in fields) {
            if (f.fn == 1 && f.wt == 2) {
                f.bytesVal = entityId.toByteArray(Charsets.UTF_8)
                break
            }
        }
        return enc(fields)
    }

    fun setPayload(entity: ByteArray, propId: ULong, payload: ByteArray): ByteArray {
        val fields = parse(entity)
        val targetLong = propId.toLong()
        for (f in fields) {
            if (f.fn == 4 && f.wt == 2) {
                val sub = parse(f.bytesVal)
                if (sub.any { it.fn == 1 && it.wt == 0 && it.varintVal == targetLong }) {
                    for (sf in sub) {
                        if (sf.fn == 2 && sf.wt == 2) {
                            sf.bytesVal = payload
                        }
                    }
                    f.bytesVal = enc(sub)
                    return enc(fields)
                }
            }
        }
        return enc(fields)
    }

    fun setRootVarint(entity: ByteArray, fn: Int, value: Long): ByteArray {
        val fields = parse(entity)
        for (f in fields) {
            if (f.fn == fn && f.wt == 0) {
                f.varintVal = value
                return enc(fields)
            }
        }
        fields.add(ProtoField(fn, 0, varintVal = value))
        return enc(fields)
    }

    fun setFloats(msg: ByteArray, mapping: Map<Int, Float?>, entityId: String? = null): ByteArray {
        val fields = parse(msg)
        val out = mutableListOf<ProtoField>()
        val handled = mutableSetOf<Int>()
        for (f in fields) {
            if (entityId != null && f.fn == 14 && f.wt == 2) {
                out.add(ProtoField(14, 2, bytesVal = entityId.toByteArray(Charsets.UTF_8)))
                continue
            }
            if (mapping.containsKey(f.fn)) {
                handled.add(f.fn)
                val v = mapping[f.fn]
                if (v != null) out.add(ProtoField(f.fn, 5, bytesVal = f32(v)))
                continue
            }
            out.add(f)
        }
        for ((k, v) in mapping) {
            if (k !in handled && v != null) {
                out.add(ProtoField(k, 5, bytesVal = f32(v)))
            }
        }
        out.sortBy { it.fn }
        return enc(out)
    }

    fun patchSnap10(
        tmpl: ByteArray,
        entityId: String?,
        x: Float, y: Float, z: Float,
        sx: Float? = null, sy: Float? = null, sz: Float? = null
    ): ByteArray {
        val fields = parse(tmpl)
        for (f in fields) {
            if (entityId != null && f.fn == 1 && f.wt == 2) {
                f.bytesVal = entityId.toByteArray(Charsets.UTF_8)
            } else if (f.fn == 3 && f.wt == 2) {
                f.bytesVal = innerVec(x, y, z)
            } else if (f.fn == 4 && f.wt == 2 && sx != null && sy != null && sz != null) {
                f.bytesVal = innerVec(sx, sy, sz)
            }
        }
        return enc(fields)
    }

    fun mergePart(x: Float, y: Float, z: Float, r: Int, g: Int, b: Int, sx: Float, sy: Float, sz: Float): ByteArray {
        return enc(listOf(
            ProtoField(2, 2, bytesVal = innerVec(x, y, z)),
            ProtoField(3, 2, bytesVal = innerVec(sx, sy, sz)),
            ProtoField(4, 2, bytesVal = enc(listOf(ProtoField(4, 5, bytesVal = f32(1f))))),
            ProtoField(5, 0, varintVal = 91L),
            ProtoField(6, 0, varintVal = colorVarint(r, g, b).toLong()),
            ProtoField(7, 2, bytesVal = "clear".toByteArray(Charsets.UTF_8)),
            ProtoField(8, 0, varintVal = ALL_ONES_UL.toLong()),
            ProtoField(9, 2, bytesVal = "clear".toByteArray(Charsets.UTF_8))
        ))
    }

    fun buildField10(parts: List<ByteArray>): ByteArray {
        val top = parse(hexToBytes(TemplatesData.TEMPLATES["field10"]!!))
        val boxField = top.first { it.fn == 2 && it.wt == 2 }
        val box = parse(boxField.bytesVal)
        val bag = box.first { it.fn == 5 && it.wt == 2 }
        val bagFields = parse(bag.bytesVal)
        val needle = "CL_AutoMerge".toByteArray(Charsets.UTF_8)
        for (f in bagFields) {
            if (f.fn == 4 && f.wt == 2 && containsBytes(f.bytesVal, needle)) {
                val rec = parse(f.bytesVal)
                for (rf in rec) {
                    if (rf.fn == 10 && rf.wt == 2) {
                        val inner = parse(rf.bytesVal)
                        val outInner = inner.filter { it.fn != 4 }.toMutableList()
                        outInner.add(ProtoField(4, 2, bytesVal = enc(parts.map { ProtoField(1, 2, bytesVal = it) })))
                        outInner.sortBy { it.fn }
                        rf.bytesVal = enc(outInner)
                    }
                }
                f.bytesVal = enc(rec)
                break
            }
        }
        bag.bytesVal = enc(bagFields)
        boxField.bytesVal = enc(box)
        return enc(top)
    }

    fun rebuildSublevel(sub: ByteArray, sevens: List<ByteArray>, tens: List<ByteArray>): ByteArray {
        val outer = parse(sub)
        val inner = parse(outer[0].bytesVal)
        val kept = inner.filter { it.fn != 7 && it.fn != 10 }.toMutableList()
        val out = mutableListOf<ProtoField>()
        var added7 = false
        for (f in kept) {
            if (!added7 && f.fn > 7) {
                sevens.forEach { out.add(ProtoField(7, 2, bytesVal = it)) }
                added7 = true
            }
            out.add(f)
        }
        if (!added7) sevens.forEach { out.add(ProtoField(7, 2, bytesVal = it)) }
        tens.forEach { out.add(ProtoField(10, 2, bytesVal = it)) }
        outer[0].bytesVal = enc(out)
        return enc(outer)
    }

    fun containsBytes(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }

    fun md5(data: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(data)

    fun rewriteUid(buf: ByteArray, oldUid: Long, newUid: Long): ByteArray {
        if (oldUid == newUid) return buf
        val fields = parse(buf)
        var changed = false
        for (f in fields) {
            if (f.wt == 0 && f.varintVal == oldUid) {
                f.varintVal = newUid
                changed = true
            }
        }
        return if (changed) enc(fields) else buf
    }
}
