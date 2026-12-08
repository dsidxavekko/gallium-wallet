package app.gallium.wallet.core.scan

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Full-screen camera with a viewfinder frame; reports the text of the first QR code it reads. */
@Composable
fun QrScanner(onResult: (String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.scan_title), style = MaterialTheme.typography.headlineMedium)
            Box(
                Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (granted) {
                    CameraPreview(onResult, Modifier.fillMaxSize())
                    Viewfinder(Modifier.fillMaxSize())
                    Text(
                        stringResource(R.string.scan_hint),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(stringResource(R.string.scan_no_permission), textAlign = TextAlign.Center)
                        Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) {
                            Text(stringResource(R.string.scan_allow))
                        }
                    }
                }
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.scan_cancel), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** Dims everything outside a centred square and draws bright corner brackets around it. */
@Composable
private fun Viewfinder(modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val side = size.minDimension * 0.7f
        val topLeft = Offset((size.width - side) / 2, (size.height - side) / 2)
        val radius = 24.dp.toPx()
        val window = RoundRect(Rect(topLeft, Size(side, side)), CornerRadius(radius))

        val dim = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            addRoundRect(window)
        }
        drawPath(dim, Color.Black.copy(alpha = 0.55f))

        val stroke = 4.dp.toPx()
        val arm = side * 0.18f
        val l = topLeft.x
        val t = topLeft.y
        val r = l + side
        val b = t + side
        val brackets = Path().apply {
            // top-left
            moveTo(l, t + arm); lineTo(l, t + radius); quadraticTo(l, t, l + radius, t); lineTo(l + arm, t)
            // top-right
            moveTo(r - arm, t); lineTo(r - radius, t); quadraticTo(r, t, r, t + radius); lineTo(r, t + arm)
            // bottom-right
            moveTo(r, b - arm); lineTo(r, b - radius); quadraticTo(r, b, r - radius, b); lineTo(r - arm, b)
            // bottom-left
            moveTo(l + arm, b); lineTo(l + radius, b); quadraticTo(l, b, l, b - radius); lineTo(l, b - arm)
        }
        drawPath(brackets, accent, style = Stroke(width = stroke, cap = StrokeCap.Round))
    }
}

@Composable
private fun CameraPreview(onResult: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnResult by rememberUpdatedState(onResult)
    // TextureView-based preview: it respects Compose clipping (rounded corners) and overlays, SurfaceView doesn't.
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner) {
        val analysisExecutor = Executors.newSingleThreadExecutor()
        val delivered = AtomicBoolean(false)
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val providerFuture = ProcessCameraProvider.getInstance(context)
        // Closed before the camera was ready: it must not be bound after the scanner is gone.
        val disposed = AtomicBoolean(false)
        providerFuture.addListener({
            if (disposed.get()) return@addListener
            val provider = try {
                providerFuture.get()
            } catch (_: Exception) {
                return@addListener // no camera service: the frame just stays empty
            }
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analysisExecutor, QrAnalyzer { text ->
                if (delivered.compareAndSet(false, true)) mainExecutor.execute { latestOnResult(text) }
            })
            provider.unbindAll()
            try {
                provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (_: Exception) {
                // No back camera (some tablets, Chromebooks) or it is busy: no preview rather than a crash.
                // The address can still be pasted.
            }
        }, mainExecutor)
        onDispose {
            disposed.set(true)
            if (providerFuture.isDone) runCatching { providerFuture.get().unbindAll() }
            analysisExecutor.shutdown()
        }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}

/**
 * Reads QR codes from the camera's brightness (Y) plane with ZXing; nothing leaves the device.
 * Also reads inverted codes (light on dark, common in dark-mode wallets) and codes with a logo in the
 * middle (Trust Wallet and others) thanks to TRY_HARDER and QR error correction.
 */
internal class QrAnalyzer(private val onText: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.ALSO_INVERTED to true,
            ),
        )
    }

    override fun analyze(image: ImageProxy) {
        image.use {
            val plane = it.planes[0]
            val buffer = plane.buffer
            // The last row may be shorter than rowStride, so the copy is padded to a full rectangle.
            val data = ByteArray(plane.rowStride * it.height)
            buffer.get(data, 0, minOf(buffer.remaining(), data.size))
            decode(data, plane.rowStride, it.width, it.height)?.let(onText)
        }
    }

    /** Decodes a luminance frame; returns null when there is no readable code. */
    fun decode(luminance: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        val source = PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false)
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: ReaderException) {
            null
        } catch (_: RuntimeException) {
            // ZXing sometimes throws plain runtime exceptions (array bounds) on odd frames: just the next frame then.
            null
        } finally {
            reader.reset()
        }
    }
}
