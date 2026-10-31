package dev.borich.agydroid.ui.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import android.util.Log
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlipCameraAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import dev.borich.agydroid.R
import dev.borich.agydroid.ui.theme.BgDark
import dev.borich.agydroid.ui.theme.BorderDark
import dev.borich.agydroid.ui.theme.GeminiBlue
import dev.borich.agydroid.ui.theme.GeminiCyan
import dev.borich.agydroid.ui.theme.GeminiPurple
import dev.borich.agydroid.ui.theme.SurfaceDark
import dev.borich.agydroid.ui.theme.SurfaceVariantDark
import dev.borich.agydroid.ui.theme.TextMuted
import dev.borich.agydroid.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "CameraCaptureScreen"

enum class EditorTool {
    DRAW,
    CROP
}

data class NormalizedPoint(val x: Float, val y: Float)

data class DrawnStroke(
    val points: List<NormalizedPoint>,
    val color: Color,
    val strokeWidthDp: Float
)

@Composable
fun CameraCaptureScreen(
    onDismiss: () -> Unit,
    onPhotoAccepted: (Bitmap) -> Unit
) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color.Black
    ) {
        if (!hasCameraPermission) {
            CameraPermissionPlaceholder(
                onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                onCancel = onDismiss
            )
        } else {
            CameraWithEditorContent(
                onDismiss = onDismiss,
                onPhotoAccepted = onPhotoAccepted
            )
        }
    }
}

@Composable
private fun CameraPermissionPlaceholder(
    onRequestPermission: () -> Unit,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(R.string.camera_permission_required),
            color = TextPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.camera_permission_desc),
            color = TextMuted,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )
        Spacer(modifier = Modifier.height(28.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = onCancel,
                colors = ButtonDefaults.buttonColors(containerColor = SurfaceVariantDark)
            ) {
                Text(text = stringResource(R.string.cancel), color = TextPrimary)
            }
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(containerColor = GeminiCyan)
            ) {
                Text(text = stringResource(R.string.permission_allow), color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun CameraWithEditorContent(
    onDismiss: () -> Unit,
    onPhotoAccepted: (Bitmap) -> Unit
) {
    var capturedBitmap by remember { mutableStateOf<Bitmap?>(null) }

    if (capturedBitmap == null) {
        // Mode 1: Live Camera Viewfinder
        CameraViewfinder(
            onDismiss = onDismiss,
            onPhotoCaptured = { bitmap ->
                capturedBitmap = bitmap
            }
        )
    } else {
        // Mode 2: Photo Editor with Drawing, Cropping, and "Retake / Сделать другое фото"
        PhotoEditor(
            bitmap = capturedBitmap!!,
            onRetake = {
                // Erase / discard previous photo and go back to camera preview
                capturedBitmap = null
            },
            onConfirm = { finalBitmap ->
                onPhotoAccepted(finalBitmap)
            }
        )
    }
}

@Composable
private fun CameraViewfinder(
    onDismiss: () -> Unit,
    onPhotoCaptured: (Bitmap) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var flashMode by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var isCapturing by remember { mutableStateOf(false) }

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setFlashMode(flashMode)
            .build()
    }

    var previewView: PreviewView? by remember { mutableStateOf(null) }

    // Bind CameraX on lifecycle or lens change
    LaunchedEffect(lensFacing, previewView) {
        val currentPreviewView = previewView ?: return@LaunchedEffect
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)

        cameraProviderFuture.addListener({
            try {
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(currentPreviewView.surfaceProvider)
                }

                val cameraSelector = CameraSelector.Builder()
                    .requireLensFacing(lensFacing)
                    .build()

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    cameraSelector,
                    preview,
                    imageCapture
                )
            } catch (e: Exception) {
                Log.e(TAG, "Use case binding failed", e)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    LaunchedEffect(flashMode) {
        try {
            imageCapture.flashMode = flashMode
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update flash mode", e)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // CameraX Surface View
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    previewView = this
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Top Toolbar Overlay
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Close button
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable { onDismiss() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.close),
                    tint = Color.White
                )
            }

            // Flash Mode Toggle
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable {
                        flashMode = when (flashMode) {
                            ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                            ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                            else -> ImageCapture.FLASH_MODE_OFF
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when (flashMode) {
                        ImageCapture.FLASH_MODE_ON -> Icons.Default.FlashOn
                        ImageCapture.FLASH_MODE_AUTO -> Icons.Default.FlashAuto
                        else -> Icons.Default.FlashOff
                    },
                    contentDescription = stringResource(R.string.flash),
                    tint = if (flashMode != ImageCapture.FLASH_MODE_OFF) GeminiCyan else Color.White
                )
            }
        }

        // Bottom Controls Overlay
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 28.dp, start = 24.dp, end = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Spacer for symmetry
                Spacer(modifier = Modifier.size(48.dp))

                // Big Shutter Button
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(CircleShape)
                        .border(4.dp, Color.White, CircleShape)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(if (isCapturing) GeminiCyan else Color.White)
                        .clickable(enabled = !isCapturing) {
                            isCapturing = true
                            takePhoto(
                                context = context,
                                imageCapture = imageCapture,
                                lensFacing = lensFacing,
                                onCaptured = { bmp ->
                                    isCapturing = false
                                    onPhotoCaptured(bmp)
                                },
                                onError = {
                                    isCapturing = false
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (isCapturing) {
                        CircularProgressIndicator(
                            color = Color.Black,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                // Switch Camera Lens Button (Front / Back)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.5f))
                        .clickable(enabled = !isCapturing) {
                            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                                CameraSelector.LENS_FACING_FRONT
                            } else {
                                CameraSelector.LENS_FACING_BACK
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.FlipCameraAndroid,
                        contentDescription = stringResource(R.string.flip_camera),
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
    }
}

private fun takePhoto(
    context: Context,
    imageCapture: ImageCapture,
    lensFacing: Int,
    onCaptured: (Bitmap) -> Unit,
    onError: (Exception) -> Unit
) {
    val executor = ContextCompat.getMainExecutor(context)
    imageCapture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
        override fun onCaptureSuccess(image: ImageProxy) {
            try {
                val rawBitmap = image.toBitmap()
                val rotationDegrees = image.imageInfo.rotationDegrees

                val matrix = Matrix()
                if (rotationDegrees != 0) {
                    matrix.postRotate(rotationDegrees.toFloat())
                }
                if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
                    matrix.postScale(-1f, 1f)
                }

                val rotatedBitmap = Bitmap.createBitmap(
                    rawBitmap,
                    0,
                    0,
                    rawBitmap.width,
                    rawBitmap.height,
                    matrix,
                    true
                )
                image.close()
                onCaptured(rotatedBitmap)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decode captured image", e)
                image.close()
                onError(e)
            }
        }

        override fun onError(exception: ImageCaptureException) {
            Log.e(TAG, "Image capture failed: ${exception.message}", exception)
            onError(exception)
        }
    })
}

/**
 * Full in-app photo editor with:
 * 1. Drawing (colors, stroke sizes, undo)
 * 2. Cropping (adjustable handles, aspect presets, reset)
 * 3. "Сделать другое фото" / Retake button (erases current photo and goes back to camera)
 * 4. "Прикрепить" button (bakes crop + drawings, saves to buffer and adds to chat attachments)
 */
@Composable
private fun PhotoEditor(
    bitmap: Bitmap,
    onRetake: () -> Unit,
    onConfirm: (Bitmap) -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var activeTool by remember { mutableStateOf(EditorTool.DRAW) }

    // Drawing state
    val strokes = remember { mutableStateListOf<DrawnStroke>() }
    var currentStrokePoints by remember { mutableStateOf<List<NormalizedPoint>>(emptyList()) }
    var selectedColor by remember { mutableStateOf(Color(0xFF00E5FF)) } // Default Gemini Cyan
    var selectedStrokeWidthDp by remember { mutableFloatStateOf(6f) }

    // Cropping state (normalized coordinates [0f..1f])
    var cropLeft by remember { mutableFloatStateOf(0f) }
    var cropTop by remember { mutableFloatStateOf(0f) }
    var cropRight by remember { mutableFloatStateOf(1f) }
    var cropBottom by remember { mutableFloatStateOf(1f) }

    var isBaking by remember { mutableStateOf(false) }

    val colors = listOf(
        Color(0xFF00E5FF), // Gemini Cyan
        Color(0xFFA855F7), // Gemini Purple
        Color(0xFFFFFFFF), // White
        Color(0xFFEF4444), // Red
        Color(0xFFFACC15), // Yellow
        Color(0xFF22C55E), // Green
        Color(0xFF1E293B)  // Dark slate
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Toolbar: "Переснять" / Retake (discards old photo), Undo, and "Прикрепить" / Confirm
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // "Сделать другое фото" / Retake button
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(SurfaceVariantDark)
                        .border(1.dp, BorderDark, RoundedCornerShape(20.dp))
                        .clickable(enabled = !isBaking) { onRetake() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.retake_photo),
                        tint = GeminiCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.retake_photo),
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Middle tools: Undo button (active if strokes exist)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (strokes.isNotEmpty() && activeTool == EditorTool.DRAW) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(SurfaceVariantDark)
                                .clickable {
                                    if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
                                }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Undo,
                                contentDescription = stringResource(R.string.undo),
                                tint = TextPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // "Прикрепить" / Confirm button
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(GeminiCyan)
                        .clickable(enabled = !isBaking) {
                            isBaking = true
                            scope.launch(Dispatchers.Default) {
                                val baked = bakeEditedBitmap(
                                    source = bitmap,
                                    cropLeft = cropLeft,
                                    cropTop = cropTop,
                                    cropRight = cropRight,
                                    cropBottom = cropBottom,
                                    strokes = strokes.toList(),
                                    density = density.density
                                )
                                withContext(Dispatchers.Main) {
                                    isBaking = false
                                    onConfirm(baked)
                                }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isBaking) {
                        CircularProgressIndicator(
                            color = Color.Black,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = stringResource(R.string.attach),
                            tint = Color.Black,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = stringResource(R.string.attach),
                        color = Color.Black,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Main Photo Canvas Area
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                val containerW = maxWidth.value
                val containerH = maxHeight.value

                val imageAspect = bitmap.width.toFloat() / bitmap.height.toFloat()
                val containerAspect = containerW / containerH

                val dispW: Float
                val dispH: Float
                val offX: Float
                val offY: Float

                if (imageAspect > containerAspect) {
                    dispW = containerW
                    dispH = containerW / imageAspect
                    offX = 0f
                    offY = (containerH - dispH) / 2f
                } else {
                    dispH = containerH
                    dispW = containerH * imageAspect
                    offX = (containerW - dispW) / 2f
                    offY = 0f
                }

                // Interactive touch surface for drawing and cropping
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(activeTool) {
                            if (activeTool == EditorTool.DRAW) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        val nx = ((offset.x - offX * density.density) / (dispW * density.density)).coerceIn(0f, 1f)
                                        val ny = ((offset.y - offY * density.density) / (dispH * density.density)).coerceIn(0f, 1f)
                                        currentStrokePoints = listOf(NormalizedPoint(nx, ny))
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val nx = ((change.position.x - offX * density.density) / (dispW * density.density)).coerceIn(0f, 1f)
                                        val ny = ((change.position.y - offY * density.density) / (dispH * density.density)).coerceIn(0f, 1f)
                                        currentStrokePoints = currentStrokePoints + NormalizedPoint(nx, ny)
                                    },
                                    onDragEnd = {
                                        if (currentStrokePoints.size > 1) {
                                            strokes.add(
                                                DrawnStroke(
                                                    points = currentStrokePoints,
                                                    color = selectedColor,
                                                    strokeWidthDp = selectedStrokeWidthDp
                                                )
                                            )
                                        }
                                        currentStrokePoints = emptyList()
                                    },
                                    onDragCancel = {
                                        currentStrokePoints = emptyList()
                                    }
                                )
                            }
                        }
                ) {
                    val pxOffX = offX * density.density
                    val pxOffY = offY * density.density
                    val pxDispW = dispW * density.density
                    val pxDispH = dispH * density.density

                    // 1. Draw base photo
                    drawImage(
                        image = bitmap.asImageBitmap(),
                        dstOffset = androidx.compose.ui.unit.IntOffset(pxOffX.toInt(), pxOffY.toInt()),
                        dstSize = androidx.compose.ui.unit.IntSize(pxDispW.toInt(), pxDispH.toInt())
                    )

                    // 2. Draw all finalized strokes
                    for (stroke in strokes) {
                        drawStrokePoints(stroke, pxOffX, pxOffY, pxDispW, pxDispH, density.density)
                    }

                    // 3. Draw active stroke currently being dragged
                    if (currentStrokePoints.size > 1) {
                        drawStrokePoints(
                            DrawnStroke(currentStrokePoints, selectedColor, selectedStrokeWidthDp),
                            pxOffX,
                            pxOffY,
                            pxDispW,
                            pxDispH,
                            density.density
                        )
                    }

                    // 4. In CROP mode: draw dimmed mask outside crop rect & guidelines
                    if (activeTool == EditorTool.CROP) {
                        val cLeft = pxOffX + cropLeft * pxDispW
                        val cTop = pxOffY + cropTop * pxDispH
                        val cRight = pxOffX + cropRight * pxDispW
                        val cBottom = pxOffY + cropBottom * pxDispH

                        val cropW = cRight - cLeft
                        val cropH = cBottom - cTop

                        // Dark dim mask outside crop box
                        // Top rect
                        drawRect(Color.Black.copy(alpha = 0.55f), topLeft = Offset(pxOffX, pxOffY), size = Size(pxDispW, cTop - pxOffY))
                        // Bottom rect
                        drawRect(Color.Black.copy(alpha = 0.55f), topLeft = Offset(pxOffX, cBottom), size = Size(pxDispW, (pxOffY + pxDispH) - cBottom))
                        // Left rect
                        drawRect(Color.Black.copy(alpha = 0.55f), topLeft = Offset(pxOffX, cTop), size = Size(cLeft - pxOffX, cropH))
                        // Right rect
                        drawRect(Color.Black.copy(alpha = 0.55f), topLeft = Offset(cRight, cTop), size = Size((pxOffX + pxDispW) - cRight, cropH))

                        // Crop border
                        drawRect(
                            color = Color.White,
                            topLeft = Offset(cLeft, cTop),
                            size = Size(cropW, cropH),
                            style = Stroke(width = 2.dp.toPx())
                        )

                        // Rule of thirds grid lines
                        drawLine(
                            color = Color.White.copy(alpha = 0.35f),
                            start = Offset(cLeft + cropW / 3f, cTop),
                            end = Offset(cLeft + cropW / 3f, cBottom),
                            strokeWidth = 1.dp.toPx()
                        )
                        drawLine(
                            color = Color.White.copy(alpha = 0.35f),
                            start = Offset(cLeft + 2f * cropW / 3f, cTop),
                            end = Offset(cLeft + 2f * cropW / 3f, cBottom),
                            strokeWidth = 1.dp.toPx()
                        )
                        drawLine(
                            color = Color.White.copy(alpha = 0.35f),
                            start = Offset(cLeft, cTop + cropH / 3f),
                            end = Offset(cRight, cTop + cropH / 3f),
                            strokeWidth = 1.dp.toPx()
                        )
                        drawLine(
                            color = Color.White.copy(alpha = 0.35f),
                            start = Offset(cLeft, cTop + 2f * cropH / 3f),
                            end = Offset(cRight, cTop + 2f * cropH / 3f),
                            strokeWidth = 1.dp.toPx()
                        )

                        // Corner handles (circles)
                        val handleRadius = 7.dp.toPx()
                        drawCircle(GeminiCyan, handleRadius, Offset(cLeft, cTop))
                        drawCircle(GeminiCyan, handleRadius, Offset(cRight, cTop))
                        drawCircle(GeminiCyan, handleRadius, Offset(cLeft, cBottom))
                        drawCircle(GeminiCyan, handleRadius, Offset(cRight, cBottom))
                    }
                }

                // If in CROP mode, provide draggable touch targets at 4 corners
                if (activeTool == EditorTool.CROP) {
                    val pxDispW = dispW * density.density
                    val pxDispH = dispH * density.density

                    // Corner Draggers
                    CropCornerDragger(
                        onDrag = { dx, dy ->
                            val ndx = dx / pxDispW
                            val ndy = dy / pxDispH
                            cropLeft = (cropLeft + ndx).coerceIn(0f, cropRight - 0.15f)
                            cropTop = (cropTop + ndy).coerceIn(0f, cropBottom - 0.15f)
                        },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(
                                start = (offX + cropLeft * dispW - 20f).coerceAtLeast(0f).dp,
                                top = (offY + cropTop * dispH - 20f).coerceAtLeast(0f).dp
                            )
                    )

                    CropCornerDragger(
                        onDrag = { dx, dy ->
                            val ndx = dx / pxDispW
                            val ndy = dy / pxDispH
                            cropRight = (cropRight + ndx).coerceIn(cropLeft + 0.15f, 1f)
                            cropTop = (cropTop + ndy).coerceIn(0f, cropBottom - 0.15f)
                        },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(
                                start = (offX + cropRight * dispW - 20f).coerceAtLeast(0f).dp,
                                top = (offY + cropTop * dispH - 20f).coerceAtLeast(0f).dp
                            )
                    )

                    CropCornerDragger(
                        onDrag = { dx, dy ->
                            val ndx = dx / pxDispW
                            val ndy = dy / pxDispH
                            cropLeft = (cropLeft + ndx).coerceIn(0f, cropRight - 0.15f)
                            cropBottom = (cropBottom + ndy).coerceIn(cropTop + 0.15f, 1f)
                        },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(
                                start = (offX + cropLeft * dispW - 20f).coerceAtLeast(0f).dp,
                                top = (offY + cropBottom * dispH - 20f).coerceAtLeast(0f).dp
                            )
                    )

                    CropCornerDragger(
                        onDrag = { dx, dy ->
                            val ndx = dx / pxDispW
                            val ndy = dy / pxDispH
                            cropRight = (cropRight + ndx).coerceIn(cropLeft + 0.15f, 1f)
                            cropBottom = (cropBottom + ndy).coerceIn(cropTop + 0.15f, 1f)
                        },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(
                                start = (offX + cropRight * dispW - 20f).coerceAtLeast(0f).dp,
                                top = (offY + cropBottom * dispH - 20f).coerceAtLeast(0f).dp
                            )
                    )
                }
            }

            // Bottom Tool Panel
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceDark)
                    .navigationBarsPadding()
                    .padding(vertical = 10.dp, horizontal = 16.dp)
            ) {
                // Secondary controls depending on mode
                when (activeTool) {
                    EditorTool.DRAW -> {
                        // Color Palette & Brush Size
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Colors
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                for (col in colors) {
                                    val isSelected = col == selectedColor
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(col)
                                            .border(
                                                width = if (isSelected) 2.5.dp else 1.dp,
                                                color = if (isSelected) Color.White else BorderDark,
                                                shape = CircleShape
                                            )
                                            .clickable { selectedColor = col }
                                    )
                                }
                            }

                            // Stroke Size presets
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StrokeSizeButton(label = "S", sizeDp = 4f, isSelected = selectedStrokeWidthDp == 4f) {
                                    selectedStrokeWidthDp = 4f
                                }
                                StrokeSizeButton(label = "M", sizeDp = 8f, isSelected = selectedStrokeWidthDp == 8f) {
                                    selectedStrokeWidthDp = 8f
                                }
                                StrokeSizeButton(label = "L", sizeDp = 16f, isSelected = selectedStrokeWidthDp == 16f) {
                                    selectedStrokeWidthDp = 16f
                                }
                            }
                        }
                    }

                    EditorTool.CROP -> {
                        // Quick aspect ratios / Reset
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AspectPresetButton(label = "1:1") {
                                // Center square crop
                                val minDim = minOf(1f - cropLeft, 1f - cropTop)
                                cropRight = cropLeft + minDim
                                cropBottom = cropTop + minDim
                            }
                            AspectPresetButton(label = "4:3") {
                                val w = 0.8f
                                val h = w * (3f / 4f)
                                cropLeft = (1f - w) / 2f
                                cropRight = cropLeft + w
                                cropTop = (1f - h) / 2f
                                cropBottom = cropTop + h
                            }
                            AspectPresetButton(label = "16:9") {
                                val w = 0.9f
                                val h = w * (9f / 16f)
                                cropLeft = (1f - w) / 2f
                                cropRight = cropLeft + w
                                cropTop = (1f - h) / 2f
                                cropBottom = cropTop + h
                            }
                            AspectPresetButton(label = stringResource(R.string.crop_reset)) {
                                cropLeft = 0f
                                cropTop = 0f
                                cropRight = 1f
                                cropBottom = 1f
                            }
                        }
                    }
                }

                // Mode switchers: Рисование / Обрезка
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    EditorModeTab(
                        title = stringResource(R.string.tool_draw),
                        icon = Icons.Default.Edit,
                        isSelected = activeTool == EditorTool.DRAW,
                        modifier = Modifier.weight(1f)
                    ) {
                        activeTool = EditorTool.DRAW
                    }

                    EditorModeTab(
                        title = stringResource(R.string.tool_crop),
                        icon = Icons.Default.Crop,
                        isSelected = activeTool == EditorTool.CROP,
                        modifier = Modifier.weight(1f)
                    ) {
                        activeTool = EditorTool.CROP
                    }
                }
            }
        }
    }
}

@Composable
private fun CropCornerDragger(
    onDrag: (dx: Float, dy: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(44.dp)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x, dragAmount.y)
                }
            }
    )
}

@Composable
private fun StrokeSizeButton(
    label: String,
    sizeDp: Float,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (isSelected) GeminiCyan else SurfaceVariantDark)
            .border(1.dp, BorderDark, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (isSelected) Color.Black else TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun AspectPresetButton(
    label: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(SurfaceVariantDark)
            .border(1.dp, BorderDark, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun EditorModeTab(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) SurfaceVariantDark else Color.Transparent)
            .border(
                width = if (isSelected) 1.dp else 0.dp,
                color = if (isSelected) GeminiCyan.copy(alpha = 0.5f) else Color.Transparent,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = if (isSelected) GeminiCyan else TextMuted,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            color = if (isSelected) GeminiCyan else TextMuted,
            fontSize = 13.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStrokePoints(
    stroke: DrawnStroke,
    pxOffX: Float,
    pxOffY: Float,
    pxDispW: Float,
    pxDispH: Float,
    density: Float
) {
    if (stroke.points.size < 2) return

    val path = Path()
    val first = stroke.points.first()
    path.moveTo(pxOffX + first.x * pxDispW, pxOffY + first.y * pxDispH)

    for (i in 1 until stroke.points.size) {
        val pt = stroke.points[i]
        path.lineTo(pxOffX + pt.x * pxDispW, pxOffY + pt.y * pxDispH)
    }

    drawPath(
        path = path,
        color = stroke.color,
        style = Stroke(
            width = stroke.strokeWidthDp * density,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
}

/**
 * Bakes crop and drawings onto the source Bitmap in background thread.
 */
private fun bakeEditedBitmap(
    source: Bitmap,
    cropLeft: Float,
    cropTop: Float,
    cropRight: Float,
    cropBottom: Float,
    strokes: List<DrawnStroke>,
    density: Float
): Bitmap {
    val srcW = source.width
    val srcH = source.height

    // Calculate crop rectangle in pixel coordinates
    val cropX = (cropLeft * srcW).toInt().coerceIn(0, srcW - 1)
    val cropY = (cropTop * srcH).toInt().coerceIn(0, srcH - 1)
    val cropW = ((cropRight - cropLeft) * srcW).toInt().coerceIn(1, srcW - cropX)
    val cropH = ((cropBottom - cropTop) * srcH).toInt().coerceIn(1, srcH - cropY)

    // Create cropped base bitmap
    val croppedBitmap = Bitmap.createBitmap(source, cropX, cropY, cropW, cropH)
        .copy(Bitmap.Config.ARGB_8888, true)

    if (strokes.isEmpty()) {
        return croppedBitmap
    }

    val canvas = AndroidCanvas(croppedBitmap)

    // Render drawings onto canvas
    val normCropW = cropRight - cropLeft
    val normCropH = cropBottom - cropTop

    for (stroke in strokes) {
        if (stroke.points.size < 2) continue

        val paint = AndroidPaint().apply {
            color = stroke.color.toArgb()
            style = AndroidPaint.Style.STROKE
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
            isAntiAlias = true
            // Scale stroke width proportionally to cropped bitmap resolution
            val scale = cropW.toFloat() / 360f
            strokeWidth = stroke.strokeWidthDp * scale.coerceAtLeast(1f)
        }

        val path = AndroidPath()
        val first = stroke.points.first()
        val firstX = ((first.x - cropLeft) / normCropW) * cropW
        val firstY = ((first.y - cropTop) / normCropH) * cropH
        path.moveTo(firstX, firstY)

        for (i in 1 until stroke.points.size) {
            val pt = stroke.points[i]
            val px = ((pt.x - cropLeft) / normCropW) * cropW
            val py = ((pt.y - cropTop) / normCropH) * cropH
            path.lineTo(px, py)
        }

        canvas.drawPath(path, paint)
    }

    return croppedBitmap
}
