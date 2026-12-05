package top.linkora.mobile.ui.marketplace

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

private const val MAX_ICON_BYTES = 1024 * 1024
private const val MAX_ICON_EDGE = 512

private val marketplaceIconCache = object : LruCache<String, Bitmap>(24) {}
private val failedMarketplaceIconUrls = mutableSetOf<String>()

@Composable
fun MarketplaceModuleIcon(
    iconUrl: String?,
    fallback: ImageVector = Icons.Rounded.Extension,
    modifier: Modifier = Modifier,
    containerColor: Color,
    tint: Color,
    contentDescription: String? = null,
    imagePadding: Dp = 10.dp,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(7.dp),
    border: BorderStroke? = null,
) {
    val normalizedUrl = iconUrl?.trim()?.takeIf(String::isNotBlank)
    var bitmap by remember(normalizedUrl) {
        mutableStateOf(normalizedUrl?.let(marketplaceIconCache::get))
    }
    var failed by remember(normalizedUrl) {
        mutableStateOf(
            normalizedUrl != null && synchronized(failedMarketplaceIconUrls) {
                failedMarketplaceIconUrls.contains(normalizedUrl)
            },
        )
    }

    LaunchedEffect(normalizedUrl) {
        if (normalizedUrl == null || bitmap != null || failed) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) { downloadMarketplaceIcon(normalizedUrl) }
        if (loaded == null) {
            synchronized(failedMarketplaceIconUrls) { failedMarketplaceIconUrls += normalizedUrl }
            failed = true
        } else {
            marketplaceIconCache.put(normalizedUrl, loaded)
            bitmap = loaded
        }
    }

    Surface(
        modifier = modifier,
        color = containerColor,
        shape = shape,
        border = border,
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(imagePadding),
            )
        } else {
            Icon(
                imageVector = fallback,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize().padding(imagePadding),
                tint = tint,
            )
        }
    }
}

private fun downloadMarketplaceIcon(url: String): Bitmap? {
    val connection = (runCatching { URL(url).openConnection() }.getOrNull() as? HttpURLConnection)
        ?: return null
    return try {
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        connection.instanceFollowRedirects = true
        connection.useCaches = true
        if (connection.responseCode !in 200..299 || connection.url.protocol != "https") return null
        if (connection.contentLengthLong > MAX_ICON_BYTES) return null
        val bytes = ByteArrayOutputStream().use { output ->
            connection.inputStream.use { input ->
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_ICON_BYTES) return null
                    output.write(buffer, 0, read)
                }
            }
            output.toByteArray()
        }
        decodeMarketplaceIcon(bytes)
    } catch (_: Exception) {
        null
    } finally {
        connection.disconnect()
    }
}

private fun decodeMarketplaceIcon(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (bounds.outWidth / sample > MAX_ICON_EDGE || bounds.outHeight / sample > MAX_ICON_EDGE) {
        sample *= 2
    }
    return BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    )
}
