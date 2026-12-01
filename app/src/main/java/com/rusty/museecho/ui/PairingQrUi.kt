package com.rusty.museecho.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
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

/**
 * CameraX preview + analysis bound to the activity, unbound when the
 * dialog goes away. The camera is picked back-first with a front-camera
 * fallback (some tablets only expose a usable front camera), and every
 * failure reaches [onCameraError] so the dialog never sits black and
 * silent: no usable camera, a provider/bind failure, a camera that
 * binds but fails to open (that error only surfaces through
 * [CameraState]), or a bound camera whose frames never arrive.
 */
@Composable
private fun QrCameraPreview(onScanned: (String) -> Unit, onCameraError: (String) -> Unit) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var stateObserver by remember { mutableStateOf<Observer<CameraState>?>(null) }
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val frameSeen = remember { AtomicBoolean(false) }
    DisposableEffect(Unit) {
        onDispose {
            val cam = boundCamera
            val obs = stateObserver
            if (cam != null && obs != null) cam.cameraInfo.cameraState.removeObserver(obs)
            provider?.unbindAll()
            analyzerExecutor.shutdown()
        }
    }
    // A camera that bound but never delivers a frame (failed open,
    // stuck HAL, a provider future that never completes) must not
    // leave the dialog black and silent either.
    LaunchedEffect(Unit) {
        delay(6_000)
        if (!frameSeen.get()) {
            onCameraError(
                "カメラの映像が来ていません。ほかのアプリがカメラを使っている場合は閉じてから、もう一度開いてください。",
            )
        }
    }
    AndroidView(
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            if (activity == null) {
                onCameraError("カメラを起動できませんでした")
                return@AndroidView previewView
            }
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                try {
                    val cameraProvider = future.get()
                    provider = cameraProvider
                    val selector = listOf(
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        CameraSelector.DEFAULT_FRONT_CAMERA,
                    ).firstOrNull { sel ->
                        runCatching { cameraProvider.hasCamera(sel) }.getOrDefault(false)
                    }
                    if (selector == null) {
                        onCameraError(
                            "使えるカメラが見つかりませんでした。この端末のカメラをアプリから使えない状態です。",
                        )
                    } else {
                        val preview = Preview.Builder().build()
                        preview.surfaceProvider = previewView.surfaceProvider
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                        analysis.setAnalyzer(
                            analyzerExecutor,
                            QrCodeAnalyzer(onScanned) { frameSeen.set(true) },
                        )
                        cameraProvider.unbindAll()
                        val camera = cameraProvider.bindToLifecycle(activity, selector, preview, analysis)
                        boundCamera = camera
                        // A bind can succeed while the camera itself
                        // fails to open; that error only arrives here.
                        val observer = Observer<CameraState> { state ->
                            if (state.error != null) {
                                onCameraError(
                                    "カメラを開けませんでした。ほかのアプリがカメラを使っている場合は閉じてから、もう一度開いてください。",
                                )
                            }
                        }
                        stateObserver = observer
                        camera.cameraInfo.cameraState.observe(activity, observer)
                    }
                } catch (e: Exception) {
                    onCameraError("カメラを起動できませんでした： ${e.message ?: "不明なエラー"}")
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
        modifier = Modifier.fillMaxSize(),
    )
}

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
