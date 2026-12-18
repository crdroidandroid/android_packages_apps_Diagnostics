/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.data

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream

data class HeapClassStat(
    val name: String,
    val count: Int,
    val bytes: Long
)

data class HeapBitmap(
    val width: Int,
    val height: Int,
    val bytes: Long,
    val exactSize: Boolean,
    val holders: List<String>,
    val image: ByteArray?
)

data class HeapAnalysis(
    val totalObjects: Long,
    val totalBytes: Long,
    val classes: List<HeapClassStat>,
    val bitmapCount: Int,
    val bitmapBytes: Long,
    val bitmaps: List<HeapBitmap>
)

class HprofParser(
    private val file: File,
    private val onProgress: (Float) -> Unit = {}
) {

    private class ClassInfo(
        val superId: Long,
        val instanceSize: Int,
        val fieldTypes: IntArray,
        val fieldNames: LongArray,
        val staticNames: LongArray,
        val staticValues: LongArray
    )

    private class RefField(val offset: Int, val nameId: Long)

    private class Referrer(val holderId: Long, val classId: Long, val label: String, val weak: Boolean)

    private class Stat {
        var count = 0
        var bytes = 0L
    }

    private var idSize = 4
    private val strings = HashMap<Long, String>()
    private val classNameIds = HashMap<Long, Long>()
    private val classes = HashMap<Long, ClassInfo>()
    private val refLayouts = HashMap<Long, List<RefField>>()
    private val instanceStats = HashMap<Long, Stat>()
    private val objArrayStats = HashMap<Long, Stat>()
    private val primArrayStats = HashMap<Int, Stat>()
    private val bitmapRaw = HashMap<Long, ByteArray>()
    private var bitmapClassId = 0L
    private var dumpDataClassId = 0L
    private var dumpDataRaw: ByteArray? = null
    private var totalPasses = 1
    private var currentPass = 0

    fun parse(maxBitmaps: Int = 30, maxDepth: Int = 6): HeapAnalysis {
        totalPasses = maxDepth + 2
        scan(PassOneVisitor())

        val bitmaps = decodeBitmaps()
        val ranked = bitmaps.sortedByDescending { it.bytes }
        val shown = ranked.take(maxBitmaps)

        val dump = readDumpData()
        val sizesByPtr = HashMap<Long, Int>()
        dump?.let { d -> d.natives.forEachIndexed { i, ptr -> sizesByPtr[ptr] = d.sizes.getOrElse(i) { 0 } } }

        val chains = shown.associate { it.id to mutableListOf<Referrer>() }
        val visited = shown.associate { it.id to hashSetOf(it.id) }
        var frontier: Map<Long, List<Long>> = shown.associate { it.id to listOf(it.id) }
        var depth = 0
        while (frontier.isNotEmpty() && depth < maxDepth) {
            val found = findReferrers(frontier.keys)
            val next = HashMap<Long, MutableList<Long>>()
            for ((objectId, bitmapIds) in frontier) {
                val ref = found[objectId] ?: continue
                val wrapper = isWrapper(className(ref.classId))
                for (bitmapId in bitmapIds) {
                    chains.getValue(bitmapId).add(ref)
                    if (wrapper && visited.getValue(bitmapId).add(ref.holderId)) {
                        next.getOrPut(ref.holderId) { mutableListOf() }.add(bitmapId)
                    }
                }
            }
            frontier = next
            depth++
        }

        val imagesByPtr = dump?.let { readImages(it, shown.map { b -> b.nativePtr }.toSet()) } ?: emptyMap()

        val heapBitmaps = shown.map { b ->
            val exact = sizesByPtr[b.nativePtr]
            HeapBitmap(
                width = b.width,
                height = b.height,
                bytes = exact?.toLong()?.takeIf { it > 0 } ?: b.bytes,
                exactSize = exact != null && exact > 0,
                holders = chains[b.id].orEmpty().map { it.label },
                image = imagesByPtr[b.nativePtr]
            )
        }

        val classStats = ArrayList<HeapClassStat>()
        instanceStats.forEach { (id, s) -> classStats.add(HeapClassStat(className(id), s.count, s.bytes)) }
        objArrayStats.forEach { (id, s) -> classStats.add(HeapClassStat(className(id), s.count, s.bytes)) }
        primArrayStats.forEach { (type, s) -> classStats.add(HeapClassStat(primArrayName(type), s.count, s.bytes)) }
        onProgress(1f)

        return HeapAnalysis(
            totalObjects = classStats.sumOf { it.count.toLong() },
            totalBytes = classStats.sumOf { it.bytes },
            classes = classStats.sortedByDescending { it.bytes },
            bitmapCount = bitmaps.size,
            bitmapBytes = bitmaps.sumOf { b ->
                sizesByPtr[b.nativePtr]?.toLong()?.takeIf { it > 0 } ?: b.bytes
            },
            bitmaps = heapBitmaps
        )
    }

    private class RawBitmap(val id: Long, val width: Int, val height: Int, val nativePtr: Long) {
        val bytes get() = width.toLong() * height * 4
    }

    private fun decodeBitmaps(): List<RawBitmap> {
        if (bitmapClassId == 0L) return emptyList()
        return bitmapRaw.mapNotNull { (id, data) ->
            val width = readIntField(bitmapClassId, data, "mWidth") ?: return@mapNotNull null
            val height = readIntField(bitmapClassId, data, "mHeight") ?: return@mapNotNull null
            val ptr = readLongField(bitmapClassId, data, "mNativePtr") ?: 0L
            RawBitmap(id, width, height, ptr)
        }
    }

    private class DumpData(val natives: LongArray, val sizes: IntArray, val buffers: LongArray)

    private fun readDumpData(): DumpData? {
        val staticId = classes[bitmapClassId]?.let { info ->
            info.staticNames.indices.firstOrNull { strings[info.staticNames[it]] == "dumpData" }
                ?.let { info.staticValues[it] }
        } ?: return null
        if (staticId == 0L) return null
        val raw = dumpDataRaw ?: return null
        if (dumpDataClassId == 0L) return null
        val count = readIntField(dumpDataClassId, raw, "count") ?: return null
        val nativesId = readRefField(dumpDataClassId, raw, "natives") ?: return null
        val sizesId = readRefField(dumpDataClassId, raw, "sizes") ?: return null
        val buffersId = readRefField(dumpDataClassId, raw, "buffers") ?: return null
        val visitor = ArrayFetchVisitor(setOf(nativesId, sizesId), setOf(buffersId))
        scan(visitor)
        val natives = visitor.prim[nativesId]?.let { toLongs(it, count) } ?: return null
        val sizes = visitor.prim[sizesId]?.let { toInts(it, count) } ?: IntArray(count)
        val buffers = visitor.objects[buffersId]?.copyOf(count) ?: return null
        return DumpData(natives, sizes, buffers)
    }

    private fun readImages(dump: DumpData, wanted: Set<Long>): Map<Long, ByteArray> {
        val idToPtr = HashMap<Long, Long>()
        dump.natives.forEachIndexed { i, ptr ->
            if (ptr in wanted && i < dump.buffers.size && dump.buffers[i] != 0L) {
                idToPtr[dump.buffers[i]] = ptr
            }
        }
        if (idToPtr.isEmpty()) return emptyMap()
        val visitor = ArrayFetchVisitor(idToPtr.keys, emptySet())
        scan(visitor)
        return visitor.prim.mapNotNull { (id, data) -> idToPtr[id]?.let { it to data } }.toMap()
    }

    private fun findReferrers(targets: Set<Long>): Map<Long, Referrer> {
        val visitor = ReferrerVisitor(targets)
        scan(visitor)
        return visitor.best
    }

    private fun isWrapper(name: String): Boolean =
        name.startsWith("android.graphics.") ||
            name.startsWith("java.") ||
            name.startsWith("kotlin.") ||
            name.startsWith("libcore.") ||
            name.startsWith("android.util.") ||
            name.startsWith("androidx.collection.") ||
            name.endsWith("[]")

    private fun isWeakClass(name: String): Boolean =
        name.startsWith("java.lang.ref.") ||
            name.startsWith("sun.misc.Cleaner") ||
            name.startsWith("libcore.util.NativeAllocationRegistry") ||
            name.contains("WeakHashMap")

    private fun className(classId: Long): String {
        val nameId = classNameIds[classId] ?: return "class@${classId.toString(16)}"
        return (strings[nameId] ?: "class@${classId.toString(16)}").replace('/', '.')
    }

    private fun primArrayName(type: Int): String = when (type) {
        T_BOOLEAN -> "boolean[]"
        T_CHAR -> "char[]"
        T_FLOAT -> "float[]"
        T_DOUBLE -> "double[]"
        T_BYTE -> "byte[]"
        T_SHORT -> "short[]"
        T_INT -> "int[]"
        T_LONG -> "long[]"
        else -> "prim[]"
    }

    private fun typeSize(type: Int): Int = when (type) {
        T_OBJECT -> idSize
        T_BOOLEAN, T_BYTE -> 1
        T_CHAR, T_SHORT -> 2
        T_FLOAT, T_INT -> 4
        T_DOUBLE, T_LONG -> 8
        else -> throw IllegalStateException("Unknown hprof type $type")
    }

    private fun fieldOffset(classId: Long, name: String): Pair<Int, Int>? {
        var offset = 0
        var current = classId
        while (current != 0L) {
            val info = classes[current] ?: return null
            for (i in info.fieldTypes.indices) {
                if (strings[info.fieldNames[i]] == name) return offset to info.fieldTypes[i]
                offset += typeSize(info.fieldTypes[i])
            }
            current = info.superId
        }
        return null
    }

    private fun readIntField(classId: Long, data: ByteArray, name: String): Int? {
        val (offset, type) = fieldOffset(classId, name) ?: return null
        if (type != T_INT || offset + 4 > data.size) return null
        return beInt(data, offset)
    }

    private fun readLongField(classId: Long, data: ByteArray, name: String): Long? {
        val (offset, type) = fieldOffset(classId, name) ?: return null
        if (type != T_LONG || offset + 8 > data.size) return null
        return beLong(data, offset)
    }

    private fun readRefField(classId: Long, data: ByteArray, name: String): Long? {
        val (offset, type) = fieldOffset(classId, name) ?: return null
        if (type != T_OBJECT || offset + idSize > data.size) return null
        return readId(data, offset)
    }

    private fun refLayout(classId: Long): List<RefField> = refLayouts.getOrPut(classId) {
        val result = ArrayList<RefField>()
        var offset = 0
        var current = classId
        while (current != 0L) {
            val info = classes[current] ?: break
            for (i in info.fieldTypes.indices) {
                if (info.fieldTypes[i] == T_OBJECT) result.add(RefField(offset, info.fieldNames[i]))
                offset += typeSize(info.fieldTypes[i])
            }
            current = info.superId
        }
        result
    }

    private fun readId(data: ByteArray, offset: Int): Long =
        if (idSize == 4) beInt(data, offset).toLong() and 0xffffffffL else beLong(data, offset)

    private fun toLongs(data: ByteArray, count: Int): LongArray =
        LongArray(minOf(count, data.size / 8)) { beLong(data, it * 8) }

    private fun toInts(data: ByteArray, count: Int): IntArray =
        IntArray(minOf(count, data.size / 4)) { beInt(data, it * 4) }

    private open inner class Visitor {
        open fun string(id: Long, value: () -> String) {}
        open fun loadClass(classId: Long, nameId: Long) {}
        open fun classDump(id: Long, info: () -> ClassInfo) {}
        open fun wantsInstance(classId: Long): Boolean = false
        open fun instance(id: Long, classId: Long, size: Int, data: ByteArray?, appHeap: Boolean) {}
        open fun wantsObjectArray(id: Long): Boolean = false
        open fun objectArray(id: Long, classId: Long, count: Int, elements: LongArray?, appHeap: Boolean) {}
        open fun wantsPrimArray(id: Long): Boolean = false
        open fun primArray(id: Long, type: Int, count: Int, data: ByteArray?, appHeap: Boolean) {}
    }

    private inner class PassOneVisitor : Visitor() {
        override fun string(id: Long, value: () -> String) {
            strings[id] = value()
        }

        override fun loadClass(classId: Long, nameId: Long) {
            classNameIds[classId] = nameId
            when (strings[nameId]?.replace('/', '.')) {
                "android.graphics.Bitmap" -> bitmapClassId = classId
                "android.graphics.Bitmap\$DumpData" -> dumpDataClassId = classId
            }
        }

        override fun classDump(id: Long, info: () -> ClassInfo) {
            classes[id] = info()
        }

        override fun wantsInstance(classId: Long): Boolean =
            classId == bitmapClassId || classId == dumpDataClassId

        override fun instance(id: Long, classId: Long, size: Int, data: ByteArray?, appHeap: Boolean) {
            if (data != null) {
                if (classId == bitmapClassId && appHeap) bitmapRaw[id] = data.copyOf(size)
                if (classId == dumpDataClassId) dumpDataRaw = data.copyOf(size)
            }
            if (appHeap) {
                val stat = instanceStats.getOrPut(classId) { Stat() }
                stat.count++
                stat.bytes += OBJECT_HEADER + size
            }
        }

        override fun objectArray(id: Long, classId: Long, count: Int, elements: LongArray?, appHeap: Boolean) {
            if (!appHeap) return
            val stat = objArrayStats.getOrPut(classId) { Stat() }
            stat.count++
            stat.bytes += ARRAY_HEADER + count.toLong() * idSize
        }

        override fun primArray(id: Long, type: Int, count: Int, data: ByteArray?, appHeap: Boolean) {
            if (!appHeap) return
            val stat = primArrayStats.getOrPut(type) { Stat() }
            stat.count++
            stat.bytes += ARRAY_HEADER + count.toLong() * typeSize(type)
        }
    }

    private inner class ArrayFetchVisitor(
        private val primIds: Set<Long>,
        private val objectIds: Set<Long>
    ) : Visitor() {
        val prim = HashMap<Long, ByteArray>()
        val objects = HashMap<Long, LongArray>()

        override fun wantsPrimArray(id: Long) = id in primIds

        override fun primArray(id: Long, type: Int, count: Int, data: ByteArray?, appHeap: Boolean) {
            if (data != null) prim[id] = data.copyOf(count * typeSize(type))
        }

        override fun wantsObjectArray(id: Long) = id in objectIds

        override fun objectArray(id: Long, classId: Long, count: Int, elements: LongArray?, appHeap: Boolean) {
            if (elements != null) objects[id] = elements.copyOf(count)
        }
    }

    private inner class ReferrerVisitor(private val targets: Set<Long>) : Visitor() {
        val best = HashMap<Long, Referrer>()
        private val weakCache = HashMap<Long, Boolean>()

        private fun offer(target: Long, ref: Referrer) {
            val existing = best[target]
            if (existing == null || (existing.weak && !ref.weak)) best[target] = ref
        }

        private fun isWeak(classId: Long) = weakCache.getOrPut(classId) { isWeakClass(className(classId)) }

        override fun wantsInstance(classId: Long) = true

        override fun instance(id: Long, classId: Long, size: Int, data: ByteArray?, appHeap: Boolean) {
            if (data == null || id in targets) return
            val weak = isWeak(classId)
            for (field in refLayout(classId)) {
                if (field.offset + idSize > size) continue
                val value = readId(data, field.offset)
                if (value != 0L && value in targets) {
                    val label = "${simpleName(className(classId))}.${strings[field.nameId] ?: "?"}"
                    offer(value, Referrer(id, classId, label, weak))
                }
            }
        }

        override fun wantsObjectArray(id: Long) = true

        override fun objectArray(id: Long, classId: Long, count: Int, elements: LongArray?, appHeap: Boolean) {
            if (elements == null) return
            for (i in 0 until count) {
                val value = elements[i]
                if (value != 0L && value in targets) {
                    offer(value, Referrer(id, classId, "${simpleName(className(classId))}[$i]", false))
                }
            }
        }
    }

    private fun simpleName(name: String): String = name.substringAfterLast('.')

    private fun scan(visitor: Visitor) {
        currentPass++
        appHeap = true
        val length = file.length().coerceAtLeast(1L)
        DataInputStream(BufferedInputStream(FileInputStream(file), 1 shl 20)).use { input ->
            val reader = Reader(input)
            while (reader.u1() != 0) Unit
            idSize = reader.u4()
            reader.skip(8)
            var lastReport = 0L
            while (true) {
                val tag = try {
                    input.readUnsignedByte()
                } catch (e: EOFException) {
                    break
                }
                reader.position++
                reader.skip(4)
                val recordLength = reader.u4().toLong() and 0xffffffffL
                when (tag) {
                    TAG_STRING -> {
                        val id = reader.id()
                        val bytes = (recordLength - idSize).toInt()
                        var text: String? = null
                        visitor.string(id) {
                            text ?: String(reader.bytes(bytes), Charsets.UTF_8).also { text = it }
                        }
                        if (text == null) reader.skip(bytes.toLong())
                    }
                    TAG_LOAD_CLASS -> {
                        reader.skip(4)
                        val classId = reader.id()
                        reader.skip(4)
                        val nameId = reader.id()
                        visitor.loadClass(classId, nameId)
                    }
                    TAG_HEAP_DUMP, TAG_HEAP_DUMP_SEGMENT -> readHeap(reader, recordLength, visitor)
                    else -> reader.skip(recordLength)
                }
                if (reader.position - lastReport > PROGRESS_STEP) {
                    lastReport = reader.position
                    onProgress(((currentPass - 1) + reader.position.toFloat() / length) / totalPasses)
                }
            }
        }
    }

    private var appHeap = true

    private fun readHeap(reader: Reader, length: Long, visitor: Visitor) {
        val end = reader.position + length
        var buffer = ByteArray(256)
        var longs = LongArray(64)
        while (reader.position < end) {
            when (val sub = reader.u1()) {
                ROOT_UNKNOWN, ROOT_STICKY_CLASS, ROOT_MONITOR_USED, ROOT_INTERNED_STRING,
                ROOT_FINALIZING, ROOT_DEBUGGER, ROOT_REFERENCE_CLEANUP, ROOT_VM_INTERNAL,
                ROOT_UNREACHABLE -> reader.skip(idSize.toLong())
                ROOT_JNI_GLOBAL -> reader.skip(2L * idSize)
                ROOT_JNI_LOCAL, ROOT_JAVA_FRAME, ROOT_THREAD_OBJECT, ROOT_JNI_MONITOR ->
                    reader.skip(idSize + 8L)
                ROOT_NATIVE_STACK, ROOT_THREAD_BLOCK -> reader.skip(idSize + 4L)
                HEAP_DUMP_INFO -> {
                    reader.skip(4)
                    val nameId = reader.id()
                    appHeap = strings[nameId] == null || strings[nameId] == "app"
                }
                CLASS_DUMP -> readClassDump(reader, visitor)
                INSTANCE_DUMP -> {
                    val id = reader.id()
                    reader.skip(4)
                    val classId = reader.id()
                    val size = reader.u4()
                    if (visitor.wantsInstance(classId)) {
                        if (buffer.size < size) buffer = ByteArray(size * 2)
                        reader.readFully(buffer, size)
                        visitor.instance(id, classId, size, buffer, appHeap)
                    } else {
                        reader.skip(size.toLong())
                        visitor.instance(id, classId, size, null, appHeap)
                    }
                }
                OBJ_ARRAY_DUMP -> {
                    val id = reader.id()
                    reader.skip(4)
                    val count = reader.u4()
                    val classId = reader.id()
                    if (visitor.wantsObjectArray(id)) {
                        if (longs.size < count) longs = LongArray(count * 2)
                        for (i in 0 until count) longs[i] = reader.id()
                        visitor.objectArray(id, classId, count, longs, appHeap)
                    } else {
                        reader.skip(count.toLong() * idSize)
                        visitor.objectArray(id, classId, count, null, appHeap)
                    }
                }
                PRIM_ARRAY_DUMP -> {
                    val id = reader.id()
                    reader.skip(4)
                    val count = reader.u4()
                    val type = reader.u1()
                    val bytes = count * typeSize(type)
                    if (visitor.wantsPrimArray(id)) {
                        if (buffer.size < bytes) buffer = ByteArray(bytes)
                        reader.readFully(buffer, bytes)
                        visitor.primArray(id, type, count, buffer, appHeap)
                    } else {
                        reader.skip(bytes.toLong())
                        visitor.primArray(id, type, count, null, appHeap)
                    }
                }
                PRIM_ARRAY_NODATA -> {
                    reader.skip(idSize + 8L)
                    reader.skip(1)
                }
                else -> throw IllegalStateException("Unknown heap sub-record 0x${sub.toString(16)}")
            }
        }
    }

    private fun readClassDump(reader: Reader, visitor: Visitor) {
        val id = reader.id()
        reader.skip(4)
        val superId = reader.id()
        reader.skip(5L * idSize)
        val instanceSize = reader.u4()
        repeat(reader.u2()) {
            reader.skip(2)
            reader.skip(typeSize(reader.u1()).toLong())
        }
        val staticCount = reader.u2()
        val staticNames = LongArray(staticCount)
        val staticValues = LongArray(staticCount)
        for (i in 0 until staticCount) {
            staticNames[i] = reader.id()
            val type = reader.u1()
            staticValues[i] = if (type == T_OBJECT) reader.id() else {
                reader.skip(typeSize(type).toLong())
                0L
            }
        }
        val fieldCount = reader.u2()
        val fieldNames = LongArray(fieldCount)
        val fieldTypes = IntArray(fieldCount)
        for (i in 0 until fieldCount) {
            fieldNames[i] = reader.id()
            fieldTypes[i] = reader.u1()
        }
        visitor.classDump(id) {
            ClassInfo(superId, instanceSize, fieldTypes, fieldNames, staticNames, staticValues)
        }
    }

    private inner class Reader(private val input: DataInputStream) {
        var position = 0L

        fun u1(): Int {
            position++
            return input.readUnsignedByte()
        }

        fun u2(): Int {
            position += 2
            return input.readUnsignedShort()
        }

        fun u4(): Int {
            position += 4
            return input.readInt()
        }

        fun id(): Long {
            position += idSize
            return if (idSize == 4) input.readInt().toLong() and 0xffffffffL else input.readLong()
        }

        fun bytes(count: Int): ByteArray {
            val out = ByteArray(count)
            readFully(out, count)
            return out
        }

        fun readFully(target: ByteArray, count: Int) {
            input.readFully(target, 0, count)
            position += count
        }

        fun skip(count: Long) {
            var remaining = count
            while (remaining > 0) {
                val skipped = input.skip(remaining)
                if (skipped > 0) {
                    remaining -= skipped
                } else {
                    input.readByte()
                    remaining--
                }
            }
            position += count
        }
    }

    private companion object {
        const val TAG_STRING = 0x01
        const val TAG_LOAD_CLASS = 0x02
        const val TAG_HEAP_DUMP = 0x0C
        const val TAG_HEAP_DUMP_SEGMENT = 0x1C

        const val ROOT_UNKNOWN = 0xFF
        const val ROOT_JNI_GLOBAL = 0x01
        const val ROOT_JNI_LOCAL = 0x02
        const val ROOT_JAVA_FRAME = 0x03
        const val ROOT_NATIVE_STACK = 0x04
        const val ROOT_STICKY_CLASS = 0x05
        const val ROOT_THREAD_BLOCK = 0x06
        const val ROOT_MONITOR_USED = 0x07
        const val ROOT_THREAD_OBJECT = 0x08
        const val ROOT_INTERNED_STRING = 0x89
        const val ROOT_FINALIZING = 0x8A
        const val ROOT_DEBUGGER = 0x8B
        const val ROOT_REFERENCE_CLEANUP = 0x8C
        const val ROOT_VM_INTERNAL = 0x8D
        const val ROOT_JNI_MONITOR = 0x8E
        const val ROOT_UNREACHABLE = 0x90
        const val PRIM_ARRAY_NODATA = 0xC3
        const val HEAP_DUMP_INFO = 0xFE
        const val CLASS_DUMP = 0x20
        const val INSTANCE_DUMP = 0x21
        const val OBJ_ARRAY_DUMP = 0x22
        const val PRIM_ARRAY_DUMP = 0x23

        const val T_OBJECT = 2
        const val T_BOOLEAN = 4
        const val T_CHAR = 5
        const val T_FLOAT = 6
        const val T_DOUBLE = 7
        const val T_BYTE = 8
        const val T_SHORT = 9
        const val T_INT = 10
        const val T_LONG = 11

        const val OBJECT_HEADER = 8
        const val ARRAY_HEADER = 12
        const val PROGRESS_STEP = 4L shl 20

        fun beInt(data: ByteArray, offset: Int): Int =
            ((data[offset].toInt() and 0xff) shl 24) or
                ((data[offset + 1].toInt() and 0xff) shl 16) or
                ((data[offset + 2].toInt() and 0xff) shl 8) or
                (data[offset + 3].toInt() and 0xff)

        fun beLong(data: ByteArray, offset: Int): Long =
            (beInt(data, offset).toLong() shl 32) or (beInt(data, offset + 4).toLong() and 0xffffffffL)
    }
}
