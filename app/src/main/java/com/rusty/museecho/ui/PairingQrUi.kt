package com.rusty.museecho.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.core.Camera
import androidx.camera.core.CameraState
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.PreviewView
import androidx.lifecycle.Observer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.rusty.museecho.gadget.GadgetService
import com.rusty.museecho.gadget.PairingQr
import com.rusty.museecho.gadget.PairingQrSender
import com.rusty.museecho.gadget.PairingQrServer
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Encode [content] as a QR bitmap, the way the guest Wi-Fi code does. */
private fun qrBitmapOf(content: String, size: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(
        content, BarcodeFormat.QR_CODE, size, size,
        mapOf(EncodeHintType.MARGIN to 2),
    )
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (x in 0 until size) for (y in 0 until size) {
        bmp.setPixel(x, y, if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
    }
    bmp
}.getOrNull()

/**
 * The receiving device's dialog: while it is open, a one-shot LAN server
 * (see [PairingQrServer]) waits for the paired phone to POST the pairing
 * files to the URL in the QR code. On receipt the service is told to
 * import them (GadgetService.ACTION_IMPORT_PAIRING), which restarts the
 * app onto the imported identity when it differs.
 */
@Composable
fun PairingQrReceiveDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val token = remember { PairingQr.newToken() }
    val ip = remember { PairingQr.lanIpAddress(context) }
    var received by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(ip) {
        val server = if (ip != null) {
            PairingQrServer(
                token = token,
                dropDir = context.getExternalFilesDir(null) ?: context.filesDir,
                onReceived = { received = true },
                onError = { error = it },
            ).also { it.start() }
        } else null
        onDispose { server?.close() }
    }

    LaunchedEffect(received) {
        if (received) {
            // Let the success line land before the import restarts the app.
            delay(1_500)
            GadgetService.start(context, GadgetService.ACTION_IMPORT_PAIRING)
            onDismiss()
        }
    }

    val qrBitmap = remember(ip, token) {
        ip?.let { qrBitmapOf(PairingQr.receiveUrl(it, token), 520) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("QRコードで受け取る") },
        text = {
            Column {
                when {
                    error != null -> Text(error!!)
                    received -> Text("ペアリング情報を受け取りました。アプリを再起動して接続します。")
                    ip == null -> Text(
                        "Wi-Fi（LAN）のIPアドレスが分かりませんでした。" +
                            "同じネットワークにつないでから、もう一度開いてください。",
                    )
                    else -> {
                        Text("ペアリング済みのスマホで、設定の「QRコードで送る」を開いて、このコードを読み取ってください。")
                        qrBitmap?.let { bmp ->
                            Box(
                                Modifier.padding(top = 12.dp).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    bmp.asImageBitmap(),
                                    contentDescription = "受け取り用QRコード",
                                    modifier = Modifier.size(240.dp)
                                        .background(Color.White)
                                        .padding(8.dp),
                                )
                            }
                        }
                        Text("受け取り待ちです…", modifier = Modifier.padding(top = 10.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

/**
 * The sending phone's dialog: an in-app QR scanner (CameraX preview +
 * ZXing decoding). A code that parses as a pairing target is POSTed this
 * device's pairing files ([PairingQrSender]); any other code is ignored
 * and scanning continues.
 */
@Composable
fun PairingQrSendDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var denied by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        if (!granted) denied = true
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    var sending by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    // One send at a time: the analyzer fires per frame while a code is in view.
    val busy = remember { AtomicBoolean(false) }

    LaunchedEffect(sent) {
        if (sent) {
            delay(1_200)
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("QRコードで送る") },
        text = {
            Column {
                when {
                    sent -> Text("ペアリング情報を送りました。")
                    denied && !hasPermission -> Text(
                        "カメラの許可がないため、QRコードを読み取れません。" +
                            "端末の設定で、このアプリの「カメラ」を許可してから、もう一度開いてください。",
                    )
                    !hasPermission -> Text("カメラの許可を確認しています…")
                    cameraError != null -> Text(cameraError!!)
                    else -> {
                        Text("受け取る側の端末に表示されたQRコードを読み取ってください。")
                        Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(200.dp)) {
                            QrCameraPreview(
                                onCameraError = { cameraError = it },
                                onScanned = { text ->
                                    val target = PairingQr.parseTarget(text)
                                    if (target != null && busy.compareAndSet(false, true)) {
                                        sending = true
                                        failed = null
                                        scope.launch {
                                            val problem = PairingQrSender.send(context, target)
                                            sending = false
                                            if (problem == null) {
                                                sent = true
                                            } else {
                                                // Stay busy: the same code is still in
                                                // view, so an instant retry would spin.
                                                failed = problem
                                            }
                                        }
                                    }
                                },
                            )
                        }
                        when {
                            sending -> Text("送信しています…", modifier = Modifier.padding(top = 8.dp))
                            failed != null -> {
                                Text(failed!!, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = {
                                    failed = null
                                    busy.set(false)
                                }) { Text("もう一度読み取る") }
                            }
                            else -> Text("読み取り中…", modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

/** Which physical camera a QR-preview bind attempt targets. */
internal enum class QrCameraFacing { BACK, FRONT }

/** Bind-attempt order: the back camera first, the front one as fallback. */
internal fun qrCameraCandidates(hasBack: Boolean, hasFront: Boolean): List<QrCameraFacing> =
    listOfNotNull(
        if (hasBack) QrCameraFacing.BACK else null,
        if (hasFront) QrCameraFacing.FRONT else null,
    )

/** Readable name for a [CameraState] error code, shown in the failure message. */
internal fun cameraErrorKindName(code: Int): String = when (code) {
    CameraState.ERROR_STREAM_CONFIG -> "STREAM_CONFIG"
    CameraState.ERROR_CAMERA_IN_USE -> "CAMERA_IN_USE"
    CameraState.ERROR_MAX_CAMERAS_IN_USE -> "MAX_CAMERAS_IN_USE"
    CameraState.ERROR_OTHER_RECOVERABLE_ERROR -> "OTHER_RECOVERABLE_ERROR"
    CameraState.ERROR_CAMERA_DISABLED -> "CAMERA_DISABLED"
    CameraState.ERROR_CAMERA_FATAL_ERROR -> "CAMERA_FATAL_ERROR"
    CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> "DO_NOT_DISTURB_MODE_ENABLED"
    else -> "UNKNOWN($code)"
}

/** Errors worth one retry on the same camera before falling back. */
internal fun isRecoverableCameraError(code: Int): Boolean =
    code == CameraState.ERROR_CAMERA_IN_USE ||
        code == CameraState.ERROR_MAX_CAMERAS_IN_USE ||
        code == CameraState.ERROR_OTHER_RECOVERABLE_ERROR

/**
 * The first node of a wrapper chain matching [isTarget], following
 * [unwrap] links; null when the chain ends without a match. Pure, so
 * the walk behind [findActivity] is unit-testable without Android.
 */
internal fun <T : Any> findInWrapperChain(
    start: T,
    unwrap: (T) -> T?,
    isTarget: (T) -> Boolean,
): T? {
    var current: T? = start
    while (current != null) {
        if (isTarget(current)) return current
        current = unwrap(current)
    }
    return null
}

/**
 * The activity hosting this context, unwrapping any [ContextWrapper]s.
 * A dialog's composition hands out a themed wrapper rather than the
 * activity itself, so a plain `as? ComponentActivity` cast on
 * LocalContext misses it and the QR camera never even starts.
 */
internal fun Context.findActivity(): Activity? = findInWrapperChain(
    start = this,
    unwrap = { context -> (context as? ContextWrapper)?.baseContext },
    isTarget = { context -> context is Activity },
) as? Activity

/**
 * Drives the QR preview's bind attempts. Every usable camera is tried in
 * turn (back first, then front): a bind can succeed while the camera
 * itself fails to open, and that error only arrives through
 * [CameraState], so an open failure moves on to the next candidate
 * instead of giving up. Recoverable errors (camera in use, too many
 * cameras, other recoverable) first earn the same camera one retry
 * after a short delay. Only when every candidate is exhausted is the
 * failure reported, with the last error's kind named so it can be read
 * off the screen. Preview and analysis request a 1280x720 stream with a
 * closest-match fallback, so a quirky tablet HAL that would reject the
 * default stream config still gets a supported size.
 */
private class QrCameraBinder(
    private val activity: ComponentActivity,
    private val previewView: PreviewView,
    private val analyzerExecutor: Executor,
    private val onScanned: (String) -> Unit,
    private val onFrame: () -> Unit,
    private val reportError: (String) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var provider: ProcessCameraProvider? = null
    private var candidates: List<CameraSelector> = emptyList()
    private var attemptIndex = 0
    private var retriedCurrent = false
    private var currentCamera: Camera? = null
    private var currentObserver: Observer<CameraState>? = null
    private var lastCameraErrorCode: Int? = null
    private var lastBindFailure: String? = null
    private var disposed = false

    /** Elapsed-realtime of the latest successful bind; 0 = none yet. */
    val lastBindAtMs = AtomicLong(0)

    fun start(cameraProvider: ProcessCameraProvider) {
        provider = cameraProvider
        val facings = qrCameraCandidates(
            hasBack = runCatching {
                cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
            }.getOrDefault(false),
            hasFront = runCatching {
                cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
            }.getOrDefault(false),
        )
        candidates = facings.map { facing ->
            when (facing) {
                QrCameraFacing.BACK -> CameraSelector.DEFAULT_BACK_CAMERA
                QrCameraFacing.FRONT -> CameraSelector.DEFAULT_FRONT_CAMERA
            }
        }
        if (candidates.isEmpty()) {
            reportError(
                "使えるカメラが見つかりませんでした。この端末のカメラをアプリから使えない状態です。",
            )
            return
        }
        attemptIndex = 0
        retriedCurrent = false
        bindCurrent()
    }

    private fun bindCurrent() {
        if (disposed) return
        val cameraProvider = provider ?: return
        val selector = candidates[attemptIndex]
        try {
            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                    ),
                )
                .build()
            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .build()
            preview.surfaceProvider = previewView.surfaceProvider
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analyzerExecutor, QrCodeAnalyzer(onScanned, onFrame))
            cameraProvider.unbindAll()
            val camera = cameraProvider.bindToLifecycle(activity, selector, preview, analysis)
            currentCamera = camera
            lastBindAtMs.set(SystemClock.elapsedRealtime())
            var handled = false
            val observer = Observer<CameraState> { state ->
                val error = state.error ?: return@Observer
                if (handled || disposed) return@Observer
                handled = true
                onOpenError(error.code)
            }
            currentObserver = observer
            camera.cameraInfo.cameraState.observe(activity, observer)
        } catch (e: Exception) {
            lastCameraErrorCode = null
            lastBindFailure = e.message ?: "不明なエラー"
            advance()
        }
    }

    private fun onOpenError(code: Int) {
        lastCameraErrorCode = code
        lastBindFailure = null
        if (isRecoverableCameraError(code) && !retriedCurrent) {
            retriedCurrent = true
            teardownCurrent()
            handler.postDelayed({ bindCurrent() }, RETRY_DELAY_MS)
        } else {
            advance()
        }
    }

    private fun advance() {
        teardownCurrent()
        attemptIndex++
        retriedCurrent = false
        if (attemptIndex < candidates.size) {
            bindCurrent()
        } else {
            val code = lastCameraErrorCode
            if (code != null) {
                reportError(
                    "カメラを開けませんでした。ほかのアプリがカメラを使っている場合は閉じてから、もう一度開いてください。" +
                        "（エラーの種類： ${cameraErrorKindName(code)}）",
                )
            } else {
                reportError("カメラを起動できませんでした： ${lastBindFailure ?: "不明なエラー"}")
            }
        }
    }

    private fun teardownCurrent() {
        val camera = currentCamera
        val observer = currentObserver
        if (camera != null && observer != null) {
            camera.cameraInfo.cameraState.removeObserver(observer)
        }
        currentCamera = null
        currentObserver = null
        runCatching { provider?.unbindAll() }
    }

    fun dispose() {
        disposed = true
        handler.removeCallbacksAndMessages(null)
        teardownCurrent()
    }

    companion object {
        private const val RETRY_DELAY_MS = 800L
    }
}

/**
 * CameraX preview + analysis bound to the activity, unbound when the
 * dialog goes away. Binding is delegated to [QrCameraBinder], which
 * tries every usable camera in turn; every failure reaches
 * [onCameraError] so the dialog never sits black and silent: no usable
 * camera, a provider failure, every camera failing to open, or a bound
 * camera whose frames never arrive (the watchdog below).
 */
@Composable
private fun QrCameraPreview(onScanned: (String) -> Unit, onCameraError: (String) -> Unit) {
    val context = LocalContext.current
    val activity = context.findActivity() as? ComponentActivity
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val frameSeen = remember { AtomicBoolean(false) }
    val errorSurfaced = remember { AtomicBoolean(false) }
    val binderHolder = remember { arrayOfNulls<QrCameraBinder>(1) }
    // First failure wins: once the dialog shows an error, later attempt
    // or watchdog reports must not replace it.
    val reportError = remember {
        { message: String ->
            if (errorSurfaced.compareAndSet(false, true)) onCameraError(message)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            binderHolder[0]?.dispose()
            analyzerExecutor.shutdown()
        }
    }
    // A camera that bound but never delivers a frame (stuck HAL) must
    // not leave the dialog black and silent either. The six-second
    // clock runs from the latest bind, so it stays quiet while the
    // binder is still cycling through candidates or waiting out a
    // retry; the long deadline covers a provider future that never
    // completes at all.
    LaunchedEffect(Unit) {
        val startMs = SystemClock.elapsedRealtime()
        while (!frameSeen.get() && !errorSurfaced.get()) {
            delay(500)
            if (frameSeen.get() || errorSurfaced.get()) break
            val boundMs = binderHolder[0]?.lastBindAtMs?.get() ?: 0L
            val now = SystemClock.elapsedRealtime()
            val stuck = if (boundMs > 0L) {
                now - boundMs >= NO_FRAME_AFTER_BIND_MS
            } else {
                now - startMs >= NO_BIND_DEADLINE_MS
            }
            if (stuck) {
                reportError(
                    "カメラの映像が来ていません。ほかのアプリがカメラを使っている場合は閉じてから、もう一度開いてください。",
                )
                break
            }
        }
    }
    AndroidView(
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            if (activity == null) {
                reportError("画面が見つからなかったため、カメラを起動できませんでした")
                return@AndroidView previewView
            }
            val binder = QrCameraBinder(
                activity = activity,
                previewView = previewView,
                analyzerExecutor = analyzerExecutor,
                onScanned = onScanned,
                onFrame = { frameSeen.set(true) },
                reportError = reportError,
            )
            binderHolder[0] = binder
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                try {
                    binder.start(future.get())
                } catch (e: Exception) {
                    reportError("カメラを起動できませんでした： ${e.message ?: "不明なエラー"}")
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
        modifier = Modifier.fillMaxSize(),
    )
}

private const val NO_FRAME_AFTER_BIND_MS = 6_000L
private const val NO_BIND_DEADLINE_MS = 20_000L

/** ZXing decoding over the camera's luminance plane, one result per decoded frame. */
private class QrCodeAnalyzer(
    private val onText: (String) -> Unit,
    private val onFrame: () -> Unit = {},
) : ImageAnalysis.Analyzer {
    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
            ),
        )
    }

    override fun analyze(image: ImageProxy) {
        onFrame()
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val raw = ByteArray(buffer.remaining()).also { buffer.get(it) }
            val width = image.width
            val height = image.height
            val data = ByteArray(width * height)
            for (y in 0 until height) {
                val rowStart = y * plane.rowStride
                for (x in 0 until width) {
                    data[y * width + x] = raw[rowStart + x * plane.pixelStride]
                }
            }
            val rotated = PairingQr.rotateLuminance(data, width, height, image.imageInfo.rotationDegrees)
            val source = PlanarYUVLuminanceSource(
                rotated.data, rotated.width, rotated.height,
                0, 0, rotated.width, rotated.height, false,
            )
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            runCatching { reader.decodeWithState(bitmap) }.getOrNull()?.let { onText(it.text) }
        } finally {
            reader.reset()
            image.close()
        }
    }
}
