package io.github.zyvrae.aicam

import io.github.zyvrae.aicam.coach.PeopleFraming
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class FaceTest {
    @Test fun framing() {
        assumeTrue(PictureSet.folder != null)
        val finder = PictureSet.finder()
        val out = StringBuilder()
        for (e in PictureSet.entries) {
            val p = ImagePicture(e.image)
            val faces = finder.find(p).mapIndexed { i, f -> f.copy(id = i + 1) }
            val plan = PeopleFraming.plan(faces, p.width.toFloat() / p.height, 2f)
            out.append("${e.id} ${faces.size} ${plan.hint?.replace(' ', '_')} " + plan.ideas.joinToString(" ") { "${it.x},${it.y},${it.zoom},${it.good},${it.subject!!.replace(' ', '_').replace(",", "")}" } + "\n")
        }
        File(PictureSet.folder!!.parentFile, "plans.txt").writeText(out.toString())
    }

    @Test fun dump() {
        assumeTrue(PictureSet.folder != null)
        val finder = PictureSet.finder()
        val out = StringBuilder()
        for (side in listOf(384, 256)) {
            finder.side = side
            var ns = 0L
            for (e in PictureSet.entries) {
                val p = ImagePicture(e.image)
                val t = System.nanoTime()
                val f = finder.find(p)
                ns += System.nanoTime() - t
                f.forEach { out.append("$side ${e.id} ${it.score} ${it.left} ${it.top} ${it.right} ${it.bottom} ${it.turn} ${it.eyes} ${it.light} ${it.open} ${it.sharp}\n") }
            }
            println("side $side: ${ns / 1e6 / PictureSet.entries.size} ms each")
        }
        File(PictureSet.folder!!.parentFile, "faces.txt").writeText(out.toString())
    }
}
