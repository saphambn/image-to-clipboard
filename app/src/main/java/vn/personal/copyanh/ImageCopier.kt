package vn.personal.copyanh

import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.Locale

/**
 * Logic thuần (không phụ thuộc Android framework) để unit test chạy trên JVM.
 * Phần phụ thuộc Android (MimeTypeMap, ContentResolver) được truyền vào từ [CopyActivity].
 */
object ImageCopier {

    /** Thư mục con trong cacheDir, khớp với res/xml/file_paths.xml. */
    const val CLIP_DIR = "clip"

    const val FALLBACK_EXTENSION = "img"

    private const val WILDCARD_IMAGE = "image/*"
    private const val OCTET_STREAM = "application/octet-stream"
    private const val BUFFER_SIZE = 64 * 1024
    private const val SNIFF_BYTES = 32

    /**
     * Bảng dự phòng khi MimeTypeMap của máy không biết MIME (ví dụ HEIC/AVIF trên máy cũ).
     * Đuôi phải khớp thứ FileProvider/MimeTypeMap suy ngược ra MIME.
     */
    private val KNOWN_EXTENSIONS = mapOf(
        "image/jpeg" to "jpg",
        "image/jpg" to "jpg",
        "image/pjpeg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/heic" to "heic",
        "image/heic-sequence" to "heics",
        "image/heif" to "heif",
        "image/heif-sequence" to "heifs",
        "image/avif" to "avif",
        "image/bmp" to "bmp",
        "image/x-ms-bmp" to "bmp",
        "image/svg+xml" to "svg",
        "image/tiff" to "tiff",
        "image/x-icon" to "ico",
        "image/vnd.microsoft.icon" to "ico",
    )

    /** Chuẩn hoá MIME: bỏ tham số (`; charset=...`), khoảng trắng, chữ hoa. Trả null nếu rỗng. */
    fun normalizeMime(mime: String?): String? =
        mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }

    fun isImageMime(mime: String?): Boolean =
        normalizeMime(mime)?.startsWith("image/") == true

    /** MIME ảnh cụ thể, không phải wildcard [WILDCARD_IMAGE]. */
    fun isConcreteImageMime(mime: String?): Boolean =
        isImageMime(mime) && normalizeMime(mime) != WILDCARD_IMAGE

    /**
     * Resolver nói rõ đây không phải ảnh (vd. `video/mp4`): bỏ qua luôn, khỏi mở stream.
     * `application/octet-stream` không tính là "rõ", vì nhiều app gửi kiểu đó cho mọi file.
     */
    fun isExplicitlyNotImage(resolverType: String?): Boolean {
        val mime = normalizeMime(resolverType) ?: return false
        return !mime.startsWith("image/") && mime != OCTET_STREAM
    }

    /**
     * Chọn MIME cho một URI, theo thứ tự tin cậy:
     * 1. `ContentResolver.getType(uri)` nếu là MIME ảnh cụ thể;
     * 2. MIME đoán từ byte đầu file ([sniffedMime]);
     * 3. `intent.type` nếu là MIME ảnh cụ thể;
     * 4. wildcard ảnh ([WILDCARD_IMAGE]) nếu resolver/intent ít nhất nói đây là ảnh.
     *
     * Trả null nếu không phải ảnh: URI đó bị bỏ qua.
     */
    fun resolveMime(resolverType: String?, intentType: String?, sniffedMime: String? = null): String? {
        if (isExplicitlyNotImage(resolverType)) return null
        val resolver = normalizeMime(resolverType)
        val intent = normalizeMime(intentType)
        return when {
            isConcreteImageMime(resolver) -> resolver
            sniffedMime != null -> sniffedMime
            isConcreteImageMime(intent) -> intent
            isImageMime(resolver) || isImageMime(intent) -> WILDCARD_IMAGE
            else -> null
        }
    }

    /**
     * Suy đuôi file từ MIME. [platformLookup] là `MimeTypeMap.getExtensionFromMimeType`
     * (truyền vào để test chạy không cần Android). Không biết thì trả [FALLBACK_EXTENSION].
     */
    fun extensionForMime(mime: String?, platformLookup: (String) -> String? = { null }): String {
        val normalized = normalizeMime(mime) ?: return FALLBACK_EXTENSION
        KNOWN_EXTENSIONS[normalized]?.let { return it }
        val fromPlatform = platformLookup(normalized)
            ?.trim()?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() } }
        return fromPlatform ?: FALLBACK_EXTENSION
    }

    /** Tên file: `img_<timestamp>_<index>.<ext>`. */
    fun fileName(timestamp: Long, index: Int, extension: String): String =
        "img_${timestamp}_$index.$extension"

    /**
     * Nhận diện định dạng ảnh từ những byte đầu file (magic number).
     * Dùng khi app nguồn không cho MIME hoặc chỉ cho wildcard ảnh.
     */
    fun sniffMime(header: ByteArray): String? {
        fun at(offset: Int, vararg bytes: Int): Boolean =
            header.size >= offset + bytes.size &&
                bytes.indices.all { header[offset + it] == bytes[it].toByte() }

        fun ascii(offset: Int, text: String): Boolean = at(offset, *text.map { it.code }.toIntArray())

        return when {
            at(0, 0xFF, 0xD8, 0xFF) -> "image/jpeg"
            at(0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png"
            ascii(0, "GIF87a") || ascii(0, "GIF89a") -> "image/gif"
            ascii(0, "RIFF") && ascii(8, "WEBP") -> "image/webp"
            ascii(0, "BM") && header.size >= 14 -> "image/bmp"
            ascii(4, "ftyp") -> when {
                listOf("heic", "heix", "heim", "heis").any { ascii(8, it) } -> "image/heic"
                listOf("hevc", "hevx").any { ascii(8, it) } -> "image/heic-sequence"
                listOf("mif1", "msf1", "heif").any { ascii(8, it) } -> "image/heif"
                listOf("avif", "avis").any { ascii(8, it) } -> "image/avif"
                else -> null
            }
            else -> null
        }
    }

    /**
     * Đọc trước vài byte đầu của stream để [sniffMime] mà không làm mất dữ liệu.
     * Trả về stream mới (đã đặt lại vị trí) cùng MIME đoán được.
     */
    fun peekMime(input: InputStream): Pair<InputStream, String?> {
        val buffered = input as? BufferedInputStream ?: BufferedInputStream(input, BUFFER_SIZE)
        buffered.mark(SNIFF_BYTES)
        val header = ByteArray(SNIFF_BYTES)
        var read = 0
        while (read < SNIFF_BYTES) {
            val n = buffered.read(header, read, SNIFF_BYTES - read)
            if (n < 0) break
            read += n
        }
        buffered.reset()
        return buffered to sniffMime(header.copyOf(read))
    }

    /**
     * Chép nguyên byte từ [input] sang [target] bằng stream (không nạp cả ảnh vào RAM,
     * không decode). Đóng [input]. Lỗi giữa chừng thì xoá file dở dang rồi ném lại.
     * Trả về số byte đã chép.
     */
    fun copyStream(input: InputStream, target: File): Long {
        target.parentFile?.mkdirs()
        try {
            return input.use { source ->
                target.outputStream().buffered(BUFFER_SIZE).use { sink ->
                    source.copyTo(sink, BUFFER_SIZE)
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    /**
     * Xoá mọi file trong [dir] trừ những file trong [keep]. Trả về số file đã xoá.
     * Gọi với `keep` rỗng để dọn sạch.
     */
    fun cleanDir(dir: File, keep: Collection<File> = emptyList()): Int {
        val keepPaths = keep.map { it.absoluteFile.normalize() }.toSet()
        val files = dir.listFiles() ?: return 0
        var deleted = 0
        for (file in files) {
            if (file.absoluteFile.normalize() in keepPaths) continue
            if (file.deleteRecursively()) deleted++
        }
        return deleted
    }
}
