package app.dekta

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun Scanner(dismiss: () -> Unit, onResult: (String) -> Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var allowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var problem by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    val onResultLatest by rememberUpdatedState(onResult)
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        problem = if (it) null else "Camera permission denied"
    }
    LaunchedEffect(Unit) { if (!allowed) camera.launch(Manifest.permission.CAMERA) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val raw = withContext(Dispatchers.IO) { qrFromImage(context, uri) }
            if (raw == null || !onResultLatest(raw)) problem = "Invalid QR"
        }
    }
    AeroDialog("Scan QR", dismiss, actions = {
        IconControl(Icons.Rounded.Image, "Scan image", onClick = { gallery.launch("image/*") })
        Spacer(Modifier.weight(1f))
        DialogAction("Cancel", onClick = dismiss)
        if (problem != null) Control("Retry", tint = Aqua) {
            if (allowed) { problem = null; retry++ } else camera.launch(Manifest.permission.CAMERA)
        }
    }) {
        if (allowed) key(retry) {
            CameraPreview(onResult = { text ->
                val accepted = onResultLatest(text)
                if (!accepted) problem = "Invalid QR"
                accepted
            }, error = { problem = "Camera unavailable" })
        }
        problem?.let { Text(it, color = Tint.Amber.color, fontSize = 13.sp) }
    }
}

@Composable
private fun CameraPreview(onResult: (String) -> Boolean, error: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val result by rememberUpdatedState(onResult)
    val onError by rememberUpdatedState(error)
    val preview = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(preview, lifecycle) {
        val main = ContextCompat.getMainExecutor(context)
        val worker = Executors.newSingleThreadExecutor()
        val active = AtomicBoolean(true)
        val processing = AtomicBoolean(false)
        val provider = ProcessCameraProvider.getInstance(context)
        var cameraProvider: ProcessCameraProvider? = null
        val surface = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()

        provider.addListener({
            if (active.get()) runCatching {
                cameraProvider = provider.get()
                val selector = if (cameraProvider?.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) == true) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else CameraSelector.DEFAULT_FRONT_CAMERA
                cameraProvider?.bindToLifecycle(lifecycle, selector, surface, analysis)
            }.onFailure { onError() }
        }, main)

        analysis.setAnalyzer(worker) { image ->
            try {
                if (!processing.get()) {
                    val decoded = qrFromFrame(image)
                    if (decoded != null && processing.compareAndSet(false, true)) {
                        main.execute {
                            if (active.get() && !result(decoded)) preview.postDelayed({ processing.set(false) }, 900)
                        }
                    }
                }
            } finally { image.close() }
        }

        onDispose {
            active.set(false)
            analysis.clearAnalyzer()
            cameraProvider?.unbind(surface, analysis)
            worker.shutdown()
        }
    }

    Box(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(14.dp)).background(Midnight),
        contentAlignment = Alignment.Center) {
        AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
        Canvas(Modifier.size(104.dp)) {
            val leg = 18.dp.toPx()
            val stroke = 2.dp.toPx()
            for (x in listOf(0f, size.width)) for (y in listOf(0f, size.height)) {
                val corner = Offset(x, y)
                drawLine(Aqua, corner, Offset(x + if (x == 0f) leg else -leg, y), stroke, StrokeCap.Round)
                drawLine(Aqua, corner, Offset(x, y + if (y == 0f) leg else -leg), stroke, StrokeCap.Round)
            }
        }
    }
}

private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)

private fun qrFromFrame(image: ImageProxy): String? = runCatching {
    val plane = image.planes[0]
    val width = image.width
    val height = image.height
    val rowStride = plane.rowStride
    val stride = plane.pixelStride
    val src = plane.buffer
    val offset = src.position()
    val data = ByteArray(width * height)
    if (stride == 1) {
        repeat(height) { row ->
            src.position(offset + row * rowStride)
            src.get(data, row * width, width)
        }
    } else {
        repeat(height) { row -> repeat(width) { col ->
            data[row * width + col] = src.get(offset + row * rowStride + col * stride)
        } }
    }
    val source = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), hints).text
}.getOrNull()

private fun qrFromImage(context: Context, uri: Uri): String? = runCatching {
    val resolver = context.contentResolver
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    var sample = 1
    while (maxOf(options.outWidth, options.outHeight) / sample > 1800) sample *= 2
    val bitmap = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), hints).text
}.getOrNull()
