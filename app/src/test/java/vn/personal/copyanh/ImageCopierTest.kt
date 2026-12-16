package vn.personal.copyanh

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random

class ImageCopierTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ---- Suy đuôi từ MIME ----

    @Test
    fun `extension for common image types`() {
        assertEquals("jpg", ImageCopier.extensionForMime("image/jpeg"))
        assertEquals("png", ImageCopier.extensionForMime("image/png"))
        assertEquals("webp", ImageCopier.extensionForMime("image/webp"))
        assertEquals("gif", ImageCopier.extensionForMime("image/gif"))
        assertEquals("heic", ImageCopier.extensionForMime("image/heic"))
        assertEquals("heif", ImageCopier.extensionForMime("image/heif"))
        assertEquals("avif", ImageCopier.extensionForMime("image/avif"))
    }

    @Test
    fun `extension ignores case and parameters`() {
        assertEquals("jpg", ImageCopier.extensionForMime("IMAGE/JPEG"))
        assertEquals("png", ImageCopier.extensionForMime(" image/png ; foo=bar"))
    }

    @Test
    fun `unknown mime falls back to img`() {
        assertEquals("img", ImageCopier.extensionForMime("image/x-something-weird"))
        assertEquals("img", ImageCopier.extensionForMime("image/*"))
        assertEquals("img", ImageCopier.extensionForMime(null))
        assertEquals("img", ImageCopier.extensionForMime(""))
    }

    @Test
    fun `unknown mime uses platform lookup when it knows`() {
        assertEquals("jxl", ImageCopier.extensionForMime("image/jxl") { if (it == "image/jxl") "jxl" else null })
    }

    @Test
    fun `platform lookup with unsafe extension is rejected`() {
        assertEquals("img", ImageCopier.extensionForMime("image/x-evil") { "../../x" })
        assertEquals("img", ImageCopier.extensionForMime("image/x-blank") { "  " })
    }

    // ---- Chọn MIME ----

    @Test
    fun `resolver type wins when concrete`() {
        assertEquals("image/png", ImageCopier.resolveMime("image/png", "image/*", "image/jpeg"))
    }

    @Test
    fun `sniffed type used when resolver is missing or wildcard`() {
        assertEquals("image/gif", ImageCopier.resolveMime(null, "image/*", "image/gif"))
        assertEquals("image/gif", ImageCopier.resolveMime("image/*", "image/jpeg", "image/gif"))
        assertEquals("image/webp", ImageCopier.resolveMime("application/octet-stream", "image/*", "image/webp"))
    }

    @Test
    fun `intent type is fallback`() {
        assertEquals("image/jpeg", ImageCopier.resolveMime(null, "image/jpeg", null))
        assertEquals("image/*", ImageCopier.resolveMime(null, "image/*", null))
    }

    @Test
    fun `non image is rejected`() {
        assertNull(ImageCopier.resolveMime("video/mp4", "image/*", "image/jpeg"))
        assertNull(ImageCopier.resolveMime("text/plain", null, null))
        assertNull(ImageCopier.resolveMime(null, null, null))
        assertNull(ImageCopier.resolveMime(null, "application/pdf", null))
        assertTrue(ImageCopier.isExplicitlyNotImage("video/mp4"))
        assertFalse(ImageCopier.isExplicitlyNotImage("application/octet-stream"))
        assertFalse(ImageCopier.isExplicitlyNotImage(null))
    }

    // ---- Nhận diện định dạng từ byte đầu ----

    @Test
    fun `sniff detects formats`() {
        assertEquals("image/jpeg", ImageCopier.sniffMime(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0)))
        assertEquals("image/png", ImageCopier.sniffMime(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0)))
        assertEquals("image/gif", ImageCopier.sniffMime("GIF89a....".toByteArray()))
        assertEquals("image/webp", ImageCopier.sniffMime("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray()))
        assertEquals("image/heic", ImageCopier.sniffMime(ftyp("heic")))
        assertEquals("image/heif", ImageCopier.sniffMime(ftyp("mif1")))
        assertEquals("image/avif", ImageCopier.sniffMime(ftyp("avif")))
    }

    @Test
    fun `sniff returns null for unknown or short data`() {
        assertNull(ImageCopier.sniffMime(ByteArray(0)))
        assertNull(ImageCopier.sniffMime(bytes(0xFF)))
        assertNull(ImageCopier.sniffMime("hello world".toByteArray()))
        assertNull(ImageCopier.sniffMime(ftyp("isom"))) // MP4
    }

    @Test
    fun `peek does not consume stream`() {
        val data = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + Random(1).nextBytes(100_000)
        val (stream, mime) = ImageCopier.peekMime(ByteArrayInputStream(data))
        assertEquals("image/png", mime)
        assertArrayEquals(data, stream.readBytes())
    }

    @Test
    fun `peek works on tiny streams`() {
        val (stream, mime) = ImageCopier.peekMime(ByteArrayInputStream(bytes(1, 2)))
        assertNull(mime)
        assertArrayEquals(bytes(1, 2), stream.readBytes())
    }

    // ---- Đặt tên file ----

    @Test
    fun `file name format`() {
        assertEquals("img_1765880000000_0.jpg", ImageCopier.fileName(1765880000000L, 0, "jpg"))
        assertEquals("img_42_3.heic", ImageCopier.fileName(42L, 3, "heic"))
    }

    // ---- Chép stream giữ nguyên byte ----

    @Test
    fun `copy keeps bytes identical`() {
        val data = Random(7).nextBytes(5 * 1024 * 1024 + 123) // > buffer, không chia hết
        val target = File(tmp.root, "clip/out.jpg")
        val copied = ImageCopier.copyStream(ByteArrayInputStream(data), target)
        assertEquals(data.size.toLong(), copied)
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun `copy empty stream`() {
        val target = File(tmp.root, "empty.png")
        assertEquals(0L, ImageCopier.copyStream(ByteArrayInputStream(ByteArray(0)), target))
        assertTrue(target.exists())
    }

    @Test
    fun `copy closes input and removes partial file on error`() {
        var closed = false
        val broken = object : InputStream() {
            var n = 0
            override fun read(): Int = if (n++ < 1000) 1 else throw IOException("boom")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (n >= 1000) throw IOException("boom")
                val count = minOf(len, 1000 - n)
                b.fill(1, off, off + count)
                n += count
                return count
            }
            override fun close() { closed = true }
        }
        val target = File(tmp.root, "partial.jpg")
        try {
            ImageCopier.copyStream(broken, target)
            fail("phải ném IOException")
        } catch (_: IOException) {
        }
        assertTrue(closed)
        assertFalse(target.exists())
    }

    // ---- Dọn cache ----

    @Test
    fun `clean removes everything`() {
        val dir = tmp.newFolder("clip")
        File(dir, "a.jpg").writeText("a")
        File(dir, "b.png").writeText("b")
        File(dir, "sub").mkdirs()
        File(dir, "sub/c.gif").writeText("c")
        assertEquals(3, ImageCopier.cleanDir(dir))
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test
    fun `clean keeps files of latest copy`() {
        val dir = tmp.newFolder("clip")
        val old1 = File(dir, "img_1_0.jpg").apply { writeText("old") }
        val old2 = File(dir, "img_1_1.png").apply { writeText("old") }
        val new1 = File(dir, "img_2_0.gif").apply { writeText("new") }
        val new2 = File(dir, "img_2_1.heic").apply { writeText("new") }
        assertEquals(2, ImageCopier.cleanDir(dir, keep = listOf(new1, File(dir, "./img_2_1.heic"))))
        assertFalse(old1.exists())
        assertFalse(old2.exists())
        assertTrue(new1.exists())
        assertTrue(new2.exists())
    }

    @Test
    fun `clean on missing dir is a no-op`() {
        assertEquals(0, ImageCopier.cleanDir(File(tmp.root, "nope")))
    }

    @Test
    fun `five consecutive copies leave only the last one`() {
        val dir = File(tmp.root, "clip")
        repeat(5) { round ->
            val file = File(dir, ImageCopier.fileName(round.toLong(), 0, "jpg"))
            ImageCopier.copyStream(ByteArrayInputStream(byteArrayOf(round.toByte())), file)
            ImageCopier.cleanDir(dir, keep = listOf(file))
        }
        assertEquals(listOf("img_4_0.jpg"), dir.list()!!.toList())
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun ftyp(brand: String): ByteArray =
        bytes(0, 0, 0, 0x18) + "ftyp$brand".toByteArray() + bytes(0, 0, 0, 0)
}
