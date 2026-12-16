package vn.personal.copyanh

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Nhận ảnh từ bảng Share, chép vào cache của app rồi đưa vào clipboard. Không có giao diện.
 *
 * Phải chép sang cache vì URI app nguồn gửi chỉ có quyền đọc tạm thời, cấp riêng cho app này:
 * nếu đưa thẳng URI đó vào clipboard, app đích sẽ không đọc được khi dán.
 */
class CopyActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private class CopiedImage(val uri: Uri, val mime: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Không cho activity được tạo lại (xoay màn hình...) chạy copy lần hai.
        if (savedInstanceState != null) {
            finish()
            return
        }

        val sources = extractUris(intent)
        if (sources.isEmpty()) {
            fail(null)
            return
        }

        val intentType = intent.type
        scope.launch {
            val copied = try {
                withContext(Dispatchers.IO) { copyToCache(sources, intentType) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "Copy thất bại", e)
                emptyList()
            }
            if (copied.isEmpty()) {
                fail(null)
                return@launch
            }
            try {
                setClipboard(copied)
                // Android 13+ hệ thống tự hiện popup "Đã sao chép".
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    toast(R.string.toast_copied)
                }
                finish()
            } catch (e: Throwable) {
                fail(e)
            }
        }
    }

    override fun onDestroy() {
        // Activity bị huỷ giữa chừng thì job IO cũng dừng; file dở dang đã được copyStream dọn.
        scope.cancel()
        super.onDestroy()
    }

    private fun extractUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return try {
            when (intent.action) {
                Intent.ACTION_SEND ->
                    listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                Intent.ACTION_SEND_MULTIPLE ->
                    IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                        ?.filterNotNull()
                        .orEmpty()
                else -> emptyList()
            }
                // Ảnh trong ClipData của intent (một số app chỉ gửi kiểu này).
                .ifEmpty { clipDataUris(intent) }
                .distinct()
        } catch (e: Exception) {
            // Intent hỏng / Parcelable lạ từ app nguồn: coi như không có ảnh.
            Log.w(TAG, "Không đọc được EXTRA_STREAM", e)
            emptyList()
        }
    }

    private fun clipDataUris(intent: Intent): List<Uri> {
        val clip = intent.clipData ?: return emptyList()
        return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
    }

    /** Chạy trên Dispatchers.IO. */
    private fun copyToCache(sources: List<Uri>, intentType: String?): List<CopiedImage> {
        val dir = File(cacheDir, ImageCopier.CLIP_DIR).apply { mkdirs() }
        val timestamp = System.currentTimeMillis()
        val authority = "$packageName.files"
        val mimeMap = MimeTypeMap.getSingleton()

        val results = ArrayList<CopiedImage>(sources.size)
        val newFiles = ArrayList<File>(sources.size)
        try {
            sources.forEachIndexed { index, source ->
                val copied = copyOne(source, index, timestamp, dir, intentType, mimeMap) ?: return@forEachIndexed
                newFiles += copied.first
                results += CopiedImage(FileProvider.getUriForFile(this, authority, copied.first), copied.second)
            }
        } catch (e: Throwable) {
            // Lỗi giữa chừng: dọn file mới, giữ nguyên clip cũ (clipboard vẫn trỏ tới nó).
            newFiles.forEach { it.delete() }
            throw e
        }

        // F7: chỉ giữ ảnh của lần copy gần nhất. Dọn sau khi copy thành công
        // để lần copy lỗi không làm hỏng ảnh đang nằm trong clipboard.
        if (results.isNotEmpty()) ImageCopier.cleanDir(dir, keep = newFiles)
        return results
    }

    /** Trả về (file đã chép, MIME), hoặc null nếu URI này không phải ảnh / không đọc được. */
    private fun copyOne(
        source: Uri,
        index: Int,
        timestamp: Long,
        dir: File,
        intentType: String?,
        mimeMap: MimeTypeMap,
    ): Pair<File, String>? {
        val resolverType = try {
            contentResolver.getType(source)
        } catch (e: Exception) {
            null
        }
        if (ImageCopier.isExplicitlyNotImage(resolverType)) return null

        val raw = try {
            contentResolver.openInputStream(source)
        } catch (e: Exception) {
            Log.w(TAG, "Không mở được ảnh #$index", e)
            null
        } ?: return null

        val (input, sniffed) = try {
            ImageCopier.peekMime(raw)
        } catch (e: Exception) {
            raw.close()
            return null
        }
        val mime = ImageCopier.resolveMime(resolverType, intentType, sniffed)
        if (mime == null) {
            input.close()
            return null
        }

        val ext = ImageCopier.extensionForMime(mime) { mimeMap.getExtensionFromMimeType(it) }
        val target = File(dir, ImageCopier.fileName(timestamp, index, ext))
        return try {
            ImageCopier.copyStream(input, target)
            target to mime
        } catch (e: Exception) {
            Log.w(TAG, "Không chép được ảnh #$index", e)
            null
        }
    }

    private fun setClipboard(images: List<CopiedImage>) {
        val clipboard = getSystemService(ClipboardManager::class.java)
            ?: error("Không có ClipboardManager")
        // Tự dựng ClipDescription với MIME gốc của từng ảnh thay vì để ClipData.newUri
        // hỏi lại FileProvider (vốn suy MIME từ đuôi file, có thể ra octet-stream với HEIC/AVIF trên máy cũ).
        val mimes = images.map { it.mime }.distinct().toTypedArray()
        val clip = ClipData(ClipDescription(CLIP_LABEL, mimes), ClipData.Item(images.first().uri))
        images.drop(1).forEach { clip.addItem(ClipData.Item(it.uri)) }
        clipboard.setPrimaryClip(clip)
    }

    private fun fail(error: Throwable?) {
        if (error != null) Log.w(TAG, "Không copy được ảnh", error)
        toast(R.string.toast_failed)
        finish()
    }

    private fun toast(resId: Int) {
        // applicationContext: Toast vẫn hiện sau khi activity đã finish().
        Toast.makeText(applicationContext, resId, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val TAG = "CopyAnh"
        const val CLIP_LABEL = "image"
    }
}
