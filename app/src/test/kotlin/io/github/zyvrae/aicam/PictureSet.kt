package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.coach.Face
import io.github.zyvrae.aicam.engine.face.FaceFinder
import io.github.zyvrae.aicam.engine.face.FaceNet
import io.github.zyvrae.aicam.engine.face.FacePicture
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** The test pictures. They live outside this public repo: see testset/README.md. */
object PictureSet {
    class Entry(val id: String, val group: String, val people: List<List<Float>>, private val path: File, val held: Boolean) {
        /** Never the path of a missing one: Android's decoder in Robolectric makes an empty file there. */
        val file: File get() = path.also { check(it.isFile) { "No test picture $it" } }
        val image: BufferedImage by lazy { ImageIO.read(file) }
    }

    val folder = System.getProperty("aicam.pictures")?.let(::File)?.takeIf { it.isDirectory }
    val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "testset").isDirectory }

    /** Only with the folder. Without it the paths would point into this repo. */
    val entries: List<Entry> by lazy {
        checkNotNull(folder) { "This needs the test pictures: -Paicam.pictures=<folder>" }
        val all = org.json.JSONArray(File(root, "testset/pictures.json").readText())
        (0 until all.length()).map { all.getJSONObject(it) }.map { o ->
            val p = o.getJSONArray("people")
            Entry(o.getString("id"), o.getString("group"), (0 until p.length()).map { i -> p.getJSONArray(i).let { b -> List(4) { b.getDouble(it).toFloat() } } }, File(folder, "${o.getString("id")}.jpg"), o.optInt("held") == 1)
        }
    }

    val weights: FloatArray by lazy { FaceNet.weights(File(root, "app/src/main/assets/faces.bin").inputStream()) }
    fun finder() = FaceFinder(weights)
}

class ImagePicture(private val image: BufferedImage) : FacePicture {
    override val width = image.width
    override val height = image.height
    private val data = image.getRGB(0, 0, width, height, null, 0, width)
    override fun colour(x: Int, y: Int) = data[y * width + x] and 0xFFFFFF
    override fun light(x: Int, y: Int) = data[y * width + x].let { ((it shr 16 and 255) * 77 + (it shr 8 and 255) * 150 + (it and 255) * 29) shr 8 }
}
