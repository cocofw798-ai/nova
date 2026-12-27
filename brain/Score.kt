import com.avenor.nova.*
import java.io.File
object School {
    fun rows(f: File) = f.readLines().map { it.split('\t') }.filter { it.size == 2 }.map { it[0] to it[1] }
    fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), "").trim()
    fun canon(root: File) = File(root, "brain/lessons.txt").readLines().filter { it.startsWith("= ") }.map { it.drop(2).split('|').map(String::trim) }.associate { it[0] to it[1] }
    fun say(m: Judge.Mark) = "mark %.2f · understood %.1f%% · does %.1f%% of the jobs herself · wrong %d of %d done (%.1f%%)".format(m.mark, 100f * m.right / m.asked, 100f * m.alone / m.jobs, m.oops, m.alone + m.oops, 100f * m.oops / maxOf(1, m.alone + m.oops))
}
