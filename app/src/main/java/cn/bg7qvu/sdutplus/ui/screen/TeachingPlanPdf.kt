package cn.bg7qvu.sdutplus.ui.screen

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.bg7qvu.sdutplus.ui.system.*
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID

/** Render locally: authenticated documents never go to a third-party PDF viewer. */
@Composable
internal fun TeachingPlanPdf(bytes: ByteArray, title: String, dismiss: () -> Unit) {
    val context = LocalContext.current
    var file by remember { mutableStateOf<File?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var pages by remember { mutableIntStateOf(0) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf("") }
    var scale by remember(page) { mutableFloatStateOf(1f) }
    var offset by remember(page) { mutableStateOf(Offset.Zero) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(bytes) {
        val temporary = File(context.cacheDir, "teaching-plan-${UUID.randomUUID()}.pdf")
        try {
            withContext(Dispatchers.IO) { temporary.writeBytes(bytes) }
            file = temporary
            awaitCancellation()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "无法准备 PDF，请返回后重试" }
        finally { withContext(NonCancellable + Dispatchers.IO) { temporary.delete() } }
    }
    LaunchedEffect(file, page, retry) {
        val source = file ?: return@LaunchedEffect
        error = ""; bitmap = null
        try {
            val rendered = withContext(Dispatchers.IO) {
                ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    PdfRenderer(fd).use { renderer ->
                        val count = renderer.pageCount
                        require(count > 0 && page < count)
                        renderer.openPage(page).use { pdfPage ->
                            val width = 1600
                            val height = (width.toLong() * pdfPage.height / pdfPage.width).toInt().coerceIn(1, 3200)
                            val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            image.eraseColor(Color.WHITE)
                            pdfPage.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            image to count
                        }
                    }
                }
            }
            bitmap = rendered.first; pages = rendered.second
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "PDF 无法显示，请重试或返回重新加载" }
    }
    GlassSubpage(dismiss) { close ->
        GlassPageScaffold("执行计划 PDF", onBack = close) { padding ->
            Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, Modifier.padding(horizontal = PagePadding, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = page > 0, onClick = { page-- }) { Text("上一页") }
                    Text(if (pages == 0) "加载中" else "${page + 1} / $pages")
                    TextButton(enabled = pages > 0 && page < pages - 1, onClick = { page++ }) { Text("下一页") }
                    TextButton(onClick = { scale = 1f; offset = Offset.Zero }) { Text("适合页面") }
                }
                Text("双指缩放和移动", style = MaterialTheme.typography.bodySmall)
                if (error.isNotBlank()) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { retry++ }) { Text("重试") }
                }
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    bitmap?.let { image ->
                        Image(image.asImageBitmap(), "执行计划第 ${page + 1} 页", contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().pointerInput(page) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    scale = (scale * zoom).coerceIn(1f, 5f)
                                    offset = if (scale == 1f) Offset.Zero else Offset(
                                        (offset.x + pan.x).coerceIn(-size.width * (scale - 1) / 2, size.width * (scale - 1) / 2),
                                        (offset.y + pan.y).coerceIn(-size.height * (scale - 1) / 2, size.height * (scale - 1) / 2))
                                }
                            }.graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y })
                    }
                    if (bitmap == null && error.isBlank()) CircularProgressIndicator()
                }
            }
        }
    }
}
