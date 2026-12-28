package io.github.zyvrae.aicam.engine.live

import io.github.zyvrae.aicam.engine.finish.Cube
import io.github.zyvrae.aicam.engine.finish.CubeFile
import io.github.zyvrae.aicam.engine.finish.CubeRead
import io.github.zyvrae.aicam.engine.finish.LookBook
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer

/** Looks the user brought along, in the app's own storage: one file each, with its name, its size and its table. */
class OwnLooks(private val folder: File) {
    private class Own(val file: File, val name: String, val hidden: Boolean)
    private val tables = HashMap<String, Cube>()
    private var known: List<Own>? = null

    @Synchronized private fun all(): List<Own> = known ?: folder.listFiles().orEmpty().filter { it.extension == "look" }.sortedBy { it.name }.mapNotNull { f ->
        runCatching { f.inputStream().buffered().let { java.io.DataInputStream(it) }.use { Own(f, it.readUTF(), File(folder, "${f.nameWithoutExtension}.gone").exists()) } }.getOrNull()
    }.also { known = it }

    fun names(): List<String> = all().filter { !it.hidden }.map { it.name }

    @Synchronized fun table(name: String?): Cube? = tables[name] ?: all().find { it.name == name }?.let { own ->
        runCatching {
            java.io.DataInputStream(own.file.inputStream().buffered()).use { d ->
                d.readUTF(); val side = d.readInt(); if (side !in CubeFile.Sides) throw IOException("not a table")
                val b = ByteArray(side * side * side * 6).also(d::readFully)
                val s = ByteBuffer.wrap(b).asShortBuffer()
                Cube(side, FloatArray(side * side * side * 3) { (s.get(it).toInt() and 0xFFFF) / 65535f })
            }
        }.getOrNull()
    }?.also { if (tables.size > 8) tables.clear(); tables[name!!] = it }

    /** The new Look's name, or why it cannot be used. */
    fun add(from: InputStream, fileName: String?): Pair<String?, String?> {
        val read = when (val r = CubeFile.read(from)) { is CubeRead.Broken -> return null to r.why; is CubeRead.Fine -> r }
        return add(read.cube, read.title ?: fileName?.substringBeforeLast('.')) to null
    }

    fun add(cube: Cube, title: String?): String {
        val plain = title.orEmpty().map { if (it.isLetterOrDigit() || it in " -+&.") it else ' ' }.joinToString("").trim().replace(Regex(" +"), " ").take(20).trim().ifEmpty { "My Look" }
        return synchronized(this) {
            val used = (LookBook.Names + all().map { it.name }).map { it.lowercase() }
            var name = plain; var n = 2
            while (name.lowercase() in used) name = "$plain ${n++}"
            folder.mkdirs()
            val part = File(folder, "new.part")
            val side = cube.side
            val b = ByteBuffer.allocate(side * side * side * 6).also { b -> cube.values.forEach { b.putShort((it * 65535 + .5f).toInt().toShort()) } }
            java.io.DataOutputStream(part.outputStream().buffered()).use { it.writeUTF(name); it.writeInt(side); it.write(b.array()) }
            if (!part.renameTo(File(folder, "${System.currentTimeMillis()}-${all().size}.look"))) throw IOException("not kept")
            known = null
            name
        }
    }

    /** Takes it out of the list. The table stays, as photos may still be finished with it. */
    @Synchronized fun remove(name: String) {
        all().filter { it.name == name }.forEach { File(folder, "${it.file.nameWithoutExtension}.gone").createNewFile() }
        known = null
    }
}
