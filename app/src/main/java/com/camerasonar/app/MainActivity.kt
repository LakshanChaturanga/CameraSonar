package com.camerasonar.app

import android.Manifest
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.camerasonar.app.databinding.ActivityMainBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.tan

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private enum class Mode { TRACK, TRANSLATE }
    @Volatile private var mode = Mode.TRACK

    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val scope = MainScope()
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var sfx: SoundFx
    private lateinit var prefs: SharedPreferences
    private val translator = TranslateEngine()
    private val textEngine = TextEngine()
    private var detector: ObjectDetector? = null
    private val tracker = ObjectTracker()
    private var camera: Camera? = null
    private var tts: TextToSpeech? = null
    private lateinit var hub: SensorHub
    private var torchOn = false
    @Volatile private var lastFrame: Bitmap? = null
    private val identified = HashMap<Int, OnlineResult>()
    private val identifying = HashSet<Int>()
    private var lastIdentifyMs = 0L
    private var onlineMsg = ""
    private var onlineMsgUntil = 0L

    // focal length as a fraction of the image's long side (f_mm / sensor_long_mm); 0.785 ≈ 65° fallback FOV
    @Volatile private var focalFrac = 0.785f
    @Volatile private var online = false

    // ---- tracking page state
    private val chipAdapter = ChipAdapter()
    private var selectedId = -1
    private var userPicked = false
    private var snaps: List<TrackSnap> = emptyList()
    private var lastChipUpdate = 0L
    private var analyzing = false
    private val aDist = ArrayList<Float>()
    private val aSpeed = ArrayList<Float>()
    private var scanAnim: ValueAnimator? = null

    // ---- translate page state
    private var script = OcrScript.AUTO
    private var fromCode: String? = null
    private var toCode = "si"
    private var live = false
    private var lastOcrMs = 0L
    private var lastText = ""
    private var textChangedAt = 0L
    private var lastTranslatedSrc = ""
    private var translating = false

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startCamera() else showCamError("Camera permission is required.\nGrant it in Settings → Apps → CameraSonar.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        Fonts.init(this)
        prefs = getSharedPreferences("camerasonar", MODE_PRIVATE)
        sfx = SoundFx(this).also { it.enabled = prefs.getBoolean("sfx", true) }
        toCode = prefs.getString("to", "si") ?: "si"
        fromCode = prefs.getString("from", null)

        hub = SensorHub(this)
        tracker.camHeightM = prefs.getFloat("camHeight", 1.45f)
        b.overlay.rotProvider = { hub.latest() }
        b.torchBtn.setOnClickListener { toggleTorch() }
        b.sensorStrip.setOnLongClickListener { pickCamHeight(); true }

        setupMetrics()
        Fonts.apply(b.root)
        b.chipList.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        b.chipList.adapter = chipAdapter

        b.overlay.onTrackTap = { select(it, true) }
        b.tabTrack.setOnClickListener { setMode(Mode.TRACK) }
        b.tabTranslate.setOnClickListener { setMode(Mode.TRANSLATE) }
        b.btnAnalyze.setOnClickListener { startAnalyze() }
        b.menuBtn.setOnClickListener { sfx.play(SoundFx.Fx.SELECT); finish() }
        b.chipScript.setOnClickListener { pickScript() }
        b.chipFrom.setOnClickListener { pickLanguage(true) }
        b.chipTo.setOnClickListener { pickLanguage(false) }
        b.btnTranslate.setOnClickListener { translateNow(lastText, true) }
        b.btnLive.setOnClickListener { toggleLive() }
        b.btnCopy.setOnClickListener { copyOut() }
        b.btnSpeak.setOnClickListener { speakOut() }
        refreshLangChips()
        if (intent.getStringExtra("mode") == "translate") setMode(Mode.TRANSLATE)

        tracker.onNewTrack = { chirp() }
        watchNetwork()
        initDetector()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else permission.launch(Manifest.permission.CAMERA)
        sfx.play(SoundFx.Fx.SCAN)
    }

    // ------------------------------------------------------------------ setup

    private fun setupMetrics() {
        for (m in listOf(b.mDistance, b.mSpeed)) { m.metricValue.textSize = 21f; m.metricValue.setTextColor(getColor(R.color.neon)) }
        b.mDistance.metricLabel.text = "DISTANCE"
        b.mSpeed.metricLabel.text = "SPEED"
        b.mMotion.metricLabel.text = "MOTION"
        b.mContact.metricLabel.text = "CONTACT IN"
        b.mSize.metricLabel.text = "EST. SIZE"
        b.mColor.metricLabel.text = "COLOUR"
    }

    private fun initDetector() {
        analysisExecutor.execute {
            try {
                val base = BaseOptions.builder().setModelAssetPath("efficientdet_lite0.tflite").build()
                val opts = ObjectDetector.ObjectDetectorOptions.builder()
                    .setBaseOptions(base).setRunningMode(RunningMode.IMAGE)
                    .setMaxResults(10).setScoreThreshold(0.4f).build()
                detector = ObjectDetector.createFromOptions(this, opts)
            } catch (e: Throwable) {
                Log.e(TAG, "Detector init failed", e)
                ui.post {
                    b.trackNote.text = "Detection model missing. Run scripts/fetch_model.sh (the GitHub Action does this automatically)."
                }
            }
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val pb = Preview.Builder().setTargetAspectRatio(AspectRatio.RATIO_4_3)
                val ab = ImageAnalysis.Builder()
                    .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                // OIS/EIS would move the image without the gyro seeing it, which breaks the sensor geometry.
                // Stabilisation is done in software from the gyro/rotation data instead.
                fun noStab(ext: Camera2Interop.Extender<*>) {
                    ext.setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
                    ext.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                }
                noStab(Camera2Interop.Extender(pb))
                noStab(Camera2Interop.Extender(ab))
                val preview = pb.build().also { it.setSurfaceProvider(b.previewView.surfaceProvider) }
                val analysis = ab.build()
                analysis.setAnalyzer(analysisExecutor, ImageAnalysis.Analyzer { analyze(it) })
                provider.unbindAll()
                val cam = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                camera = cam
                try {
                    val ci = Camera2CameraInfo.from(cam.cameraInfo)
                    val f = ci.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                    val sz = ci.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    if (f != null && sz != null) {
                        val longSide = maxOf(sz.width, sz.height)
                        if (longSide > 0f) { focalFrac = f / longSide; b.overlay.focalFrac = focalFrac }
                    }
                } catch (e: Throwable) { Log.w(TAG, "Focal length unavailable, using default FOV", e) }
            } catch (e: Exception) {
                showCamError("Could not start the camera:\n${e.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun showCamError(msg: String) { b.camError.text = msg; b.camError.visibility = View.VISIBLE }

    private fun watchNetwork() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        fun check() {
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
        check()
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = check()
                override fun onLost(network: Network) = check()
            })
        } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------ frame analysis (background thread)

    private fun analyze(proxy: ImageProxy) {
        try {
            val m = mode
            if (hub.near) return                                   // phone covered / in a pocket: pause
            if (m == Mode.TRANSLATE && SystemClock.elapsedRealtime() - lastOcrMs < 450) return
            if (m == Mode.TRACK && hub.blurry) return              // fast pan = motion blur: keep last result
            if (m == Mode.TRANSLATE && hub.gyroMag > 0.9f) return  // hold steady for sharp OCR
            val frameR = hub.rotationAt(proxy.imageInfo.timestamp)
            val rot = proxy.imageInfo.rotationDegrees
            val raw = proxy.toBitmap()
            val bmp = if (rot == 0) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height,
                Matrix().apply { postRotate(rot.toFloat()) }, true)
            if (m == Mode.TRACK) trackFrame(bmp, frameR) else textFrame(bmp, frameR)
        } catch (t: Throwable) {
            Log.e(TAG, "analyze", t)
        } finally {
            proxy.close()
        }
    }

    private fun trackFrame(bmp: Bitmap, frameR: FloatArray) {
        lastFrame = bmp
        val det = detector ?: return
        val res = det.detect(BitmapImageBuilder(bmp).build())
        val w = bmp.width.toFloat(); val h = bmp.height.toFloat()
        val dets = res.detections().mapNotNull { d ->
            val c = d.categories().firstOrNull() ?: return@mapNotNull null
            val bb = d.boundingBox()
            val box = RectF(
                (bb.left / w).coerceIn(0f, 1f), (bb.top / h).coerceIn(0f, 1f),
                (bb.right / w).coerceIn(0f, 1f), (bb.bottom / h).coerceIn(0f, 1f)
            )
            if (box.width() < 0.01f || box.height() < 0.01f) return@mapNotNull null
            Detection(c.categoryName(), c.score(), box, ColorNamer.name(bmp, bb))
        }
        val now = SystemClock.elapsedRealtime()
        val fpx = focalFrac * bmp.height
        val tracks = tracker.update(dets, now, bmp.width, bmp.height, fpx, frameR, hub.rotAbs)
        val moving = hub.translating
        val out = tracks.map { it.snap(now, moving) }
        ui.post { onTrackFrame(out, bmp.width, bmp.height, frameR) }
    }

    private fun textFrame(bmp: Bitmap, frameR: FloatArray) {
        lastOcrMs = SystemClock.elapsedRealtime()
        val r = textEngine.recognize(bmp, script)
        ui.post { b.overlay.frameR = frameR; onTextFrame(r, bmp.width, bmp.height) }
    }

    // ------------------------------------------------------------------ TRACK page (UI thread)

    private fun onTrackFrame(list: List<TrackSnap>, iw: Int, ih: Int, frameR: FloatArray) {
        if (mode != Mode.TRACK) return
        b.overlay.frameR = frameR
        snaps = list
        if (list.none { it.id == selectedId }) { selectedId = -1; userPicked = false }
        if (selectedId == -1 && list.isNotEmpty()) {
            selectedId = list.filter { !it.distance.isNaN() }.minByOrNull { it.distance }?.id ?: list.first().id
        }
        b.overlay.imgW = iw; b.overlay.imgH = ih
        b.overlay.tracks = list; b.overlay.selectedId = selectedId
        b.overlay.invalidate()

        val now = SystemClock.elapsedRealtime()
        if (now - lastChipUpdate > 350) {
            lastChipUpdate = now
            chipAdapter.items = list; chipAdapter.notifyDataSetChanged()
        }
        val s = list.firstOrNull { it.id == selectedId }
        if (s != null) maybeIdentify(s, false)
        renderDetails(s)
        if (analyzing && s != null) {
            if (!s.distance.isNaN()) aDist.add(s.distance)
            aSpeed.add(s.speedMs)
        }
    }

    private fun renderDetails(s: TrackSnap?) {
        if (s == null) {
            b.objTitle.text = "SCANNING…"; b.objSub.text = ""
            listOf(b.mDistance, b.mSpeed, b.mMotion, b.mContact, b.mSize, b.mColor).forEach { it.metricValue.text = "--" }
            if (!analyzing) b.trackNote.text = if (detector == null) b.trackNote.text else "Point the camera at objects. Tap one to lock it."
            return
        }
        b.objTitle.text = s.label.uppercase()
        b.objSub.text = String.format(Locale.US, "%sID %02d · CONF %d%%", if (s.verified) "✓ CHECKED · " else "", s.id, (s.score * 100).toInt())
        b.mDistance.metricValue.text = if (s.distance.isNaN()) "--" else fmtM(s.distance)
        b.mSpeed.metricValue.text = String.format(Locale.US, "%s%.1f km/h", if (s.relative) "~" else "", s.speedKmh)
        b.mMotion.metricValue.text = s.motion
        b.mContact.metricValue.text = if (s.ttc.isNaN()) "—" else String.format(Locale.US, "%.1f s", s.ttc)
        b.mSize.metricValue.text = String.format(Locale.US, "%s × %s", fmtM(s.widthM), fmtM(s.heightM))
        b.mColor.metricValue.text = s.color
        if (!analyzing && !reportShown) {
            val side = if (s.bearingDeg >= 0) "right" else "left"
            val acc = when {
                s.truncated -> "Partly out of frame — distance is less reliable."
                !s.sizeKnown -> "Unknown object class — size is a rough guess."
                else -> "Monocular estimate ≈ ±15–25 %."
            }
            val hd = if (s.headingDeg.isNaN()) "" else String.format(Locale.US, " · compass %03.0f° %s", s.headingDeg, SensorHub.compass(s.headingDeg))
            val rel = if (s.relative) " Phone is moving: speed is relative to you." else ""
            val core = String.format(Locale.US, "Bearing %.0f° %s%s · %s · seen %.1f s · %s%s",
                abs(s.bearingDeg), side, hd, s.fusion.lowercase(), s.ageMs / 1000f, acc, rel)
            val ai = identified[s.id]
            val msg = if (SystemClock.elapsedRealtime() < onlineMsgUntil) onlineMsg + "\n" else ""
            b.trackNote.text = msg + (if (ai != null && ai.description.isNotBlank()) "✓ ${ai.description}\n" else "") + core
        }
    }

    private var reportShown = false

    private fun startAnalyze() {
        val s = snaps.firstOrNull { it.id == selectedId }
        if (s == null) { Toast.makeText(this, "No object locked yet", Toast.LENGTH_SHORT).show(); return }
        if (analyzing) return
        maybeIdentify(s, true)
        analyzing = true; reportShown = false
        aDist.clear(); aSpeed.clear()
        sfx.play(SoundFx.Fx.ANALYZE, 0)
        b.btnAnalyze.text = "ANALYZING…"
        b.trackNote.text = "Analyzing — hold steady for a precise reading…"
        scanAnim?.cancel()
        scanAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ANALYZE_MS
            addUpdateListener {
                val v = it.animatedValue as Float
                b.overlay.scanProgress = v
                b.btnAnalyze.text = "ANALYZING " + (v * 100).toInt() + "%"
            }
            start()
        }
        val id = s.id
        ui.postDelayed({ finishAnalyze(id) }, ANALYZE_MS)
    }

    private fun finishAnalyze(id: Int) {
        analyzing = false
        b.overlay.scanProgress = -1f
        b.btnAnalyze.text = "ANALYZE OBJECT"
        val s = snaps.firstOrNull { it.id == id }
        if (s == null || aDist.isEmpty()) { b.trackNote.text = "Lost the object during analysis — try again."; return }
        val sorted = aDist.sorted()
        val med = sorted[sorted.size / 2]
        val spread = sorted.last() - sorted.first()
        val spd = aSpeed.average().toFloat()
        reportShown = true
        b.trackNote.text = String.format(
            Locale.US,
            "REFINED · %s #%d · %s away (±%s) · %.1f km/h · %s · %s wide × %s tall · %s",
            s.label.uppercase(), s.id, fmtM(med), fmtM(spread / 2f), spd * 3.6f, s.motion.lowercase(),
            fmtM(s.widthM), fmtM(s.heightM), s.color.lowercase()
        )
        ui.postDelayed({ reportShown = false }, 8000)
    }

    private fun aiReady() = prefs.getBoolean("online", true) && !prefs.getString("apiKey", "").isNullOrBlank()

    /** Ask the online vision model what this object really is (once per object, or again on ANALYZE). */
    private fun maybeIdentify(s: TrackSnap, force: Boolean) {
        if (!prefs.getBoolean("online", true)) return
        if (identifying.contains(s.id)) return
        if (!force && identified.containsKey(s.id)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastIdentifyMs < 2500) return
        val frame = lastFrame ?: return
        val w = frame.width; val h = frame.height
        val padX = s.box.width() * 0.1f; val padY = s.box.height() * 0.1f
        val x0 = ((s.box.left - padX) * w).toInt().coerceIn(0, w - 2)
        val y0 = ((s.box.top - padY) * h).toInt().coerceIn(0, h - 2)
        val x1 = ((s.box.right + padX) * w).toInt().coerceIn(x0 + 1, w)
        val y1 = ((s.box.bottom + padY) * h).toInt().coerceIn(y0 + 1, h)
        if (x1 - x0 < 24 || y1 - y0 < 24) return
        val crop = try { Bitmap.createBitmap(frame, x0, y0, x1 - x0, y1 - y0) } catch (e: Exception) { return }
        lastIdentifyMs = now
        identifying.add(s.id)
        val key = prefs.getString("apiKey", "") ?: ""
        val isOnline = online
        scope.launch {
            var r: OnlineResult? = null
            if (isOnline) {
                try {
                    r = if (key.isNotBlank()) OnlineVision.identify(key, crop, s.label) else OnlineVision.identifyFree(crop, s.label)
                } catch (e: Exception) {
                    if (key.isNotBlank()) {   // tell the user when their own key fails; the free paths stay silent
                        onlineMsg = "Online recognition: " + (e.message ?: "failed")
                        onlineMsgUntil = SystemClock.elapsedRealtime() + 6000
                    }
                }
            }
            if (r == null) r = OnlineVision.localOpinion(crop, s.label)   // free, on-device, works offline
            // always remember the attempt so we don't retry every frame (ANALYZE forces a new try)
            identified[s.id] = r ?: OnlineResult(s.label, "", "", "", 0f, 0f, "", "NONE")
            if (r != null) tracker.applyOnline(s.id, r.name.replaceFirstChar { it.uppercase() }, r.heightM, r.widthM)
            identifying.remove(s.id)
        }
    }

    private fun select(id: Int, byUser: Boolean) {
        selectedId = id; userPicked = byUser
        reportShown = false
        if (byUser) sfx.play(SoundFx.Fx.LOCK)
        b.overlay.selectedId = id; b.overlay.invalidate()
        chipAdapter.notifyDataSetChanged()
        renderDetails(snaps.firstOrNull { it.id == id })
    }

    private fun fmtM(v: Float) = when {
        v.isNaN() -> "--"
        v < 1f -> String.format(Locale.US, "%.0f cm", v * 100)
        v < 10f -> String.format(Locale.US, "%.2f m", v)
        else -> String.format(Locale.US, "%.0f m", v)
    }

    private inner class ChipAdapter : RecyclerView.Adapter<ChipAdapter.VH>() {
        var items: List<TrackSnap> = emptyList()
        inner class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)
        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val tv = layoutInflater.inflate(R.layout.item_chip, p, false) as TextView
            Fonts.apply(tv); return VH(tv)
        }
        override fun getItemCount() = items.size
        override fun onBindViewHolder(h: VH, i: Int) {
            val s = items[i]
            h.tv.text = (s.label.uppercase() + " " + s.id) + if (s.distance.isNaN()) "" else "  " + fmtM(s.distance)
            h.tv.setBackgroundResource(if (s.id == selectedId) R.drawable.bg_chip_active else R.drawable.bg_chip)
            h.tv.setOnClickListener { select(s.id, true) }
        }
    }

    // ------------------------------------------------------------------ TRANSLATE page (UI thread)

    private fun onTextFrame(r: OcrResult, iw: Int, ih: Int) {
        if (mode != Mode.TRANSLATE) return
        b.overlay.imgW = iw; b.overlay.imgH = ih
        b.overlay.textBoxes = r.lines; b.overlay.invalidate()
        val now = SystemClock.elapsedRealtime()
        if (r.text != lastText) {
            lastText = r.text; textChangedAt = now
            b.srcText.text = if (r.text.isBlank()) "Aim at any text…" else r.text
            b.srcLabel.text = "TEXT IN VIEW"
        } else if (live && r.text.isNotBlank() && r.text != lastTranslatedSrc && now - textChangedAt > 900 && !translating) {
            translateNow(r.text, false)
        }
    }

    private fun translateNow(text: String, byUser: Boolean) {
        if (text.isBlank()) { if (byUser) Toast.makeText(this, "No text in view", Toast.LENGTH_SHORT).show(); return }
        if (translating) return
        translating = true
        if (byUser) sfx.play(SoundFx.Fx.SELECT)
        b.outText.text = "Translating…"
        scope.launch {
            val r = translator.translate(text, fromCode, toCode, online)
            lastTranslatedSrc = text
            b.outText.text = r.text
            val srcName = Languages.byCode(r.src)?.english?.uppercase() ?: "UNKNOWN"
            b.srcLabel.text = "SOURCE · $srcName"
            b.outLabel.text = "TRANSLATION · ${r.mode}"
            if (r.mode != "UNAVAILABLE") sfx.play(SoundFx.Fx.TRANSLATE, 0)
            translating = false
        }
    }

    private fun pickScript() {
        sfx.play(SoundFx.Fx.SELECT)
        val all = OcrScript.values()
        MaterialAlertDialogBuilder(this).setTitle("Text script (OCR)")
            .setItems(all.map { it.label }.toTypedArray()) { _, i ->
                script = all[i]; lastText = ""; refreshLangChips()
            }.show()
    }

    private fun pickLanguage(source: Boolean) {
        sfx.play(SoundFx.Fx.SELECT)
        val langs = Languages.all
        val names = ArrayList<String>()
        if (source) names.add("Auto-detect")
        langs.forEach { names.add(it.display + if (it.offline) "" else "   (online)") }
        MaterialAlertDialogBuilder(this).setTitle(if (source) "Translate from" else "Translate to")
            .setItems(names.toTypedArray()) { _, i ->
                if (source) {
                    fromCode = if (i == 0) null else langs[i - 1].code
                    prefs.edit().putString("from", fromCode).apply()
                } else {
                    toCode = langs[i].code
                    prefs.edit().putString("to", toCode).apply()
                    if (online) scope.launch { translator.preload(toCode) }   // grab the offline pack while connected
                }
                lastTranslatedSrc = ""; refreshLangChips()
            }.show()
    }

    private fun refreshLangChips() {
        b.chipScript.text = "OCR: " + script.label
        b.chipFrom.text = Languages.byCode(fromCode)?.let { it.native.ifBlank { it.english } } ?: "AUTO"
        b.chipTo.text = Languages.byCode(toCode)?.let { it.native.ifBlank { it.english } } ?: toCode
    }

    private fun toggleLive() {
        live = !live; sfx.play(SoundFx.Fx.SELECT)
        b.btnLive.setBackgroundResource(if (live) R.drawable.bg_chip_active else R.drawable.bg_chip)
        b.btnLive.text = if (live) "LIVE ●" else "LIVE"
        lastTranslatedSrc = ""
    }

    private fun copyOut() {
        val t = b.outText.text.toString()
        if (t.isBlank() || t == "—") return
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("CameraSonar", t))
        sfx.play(SoundFx.Fx.SELECT)
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }

    private fun speakOut() {
        val t = b.outText.text.toString()
        if (t.isBlank() || t == "—") return
        sfx.play(SoundFx.Fx.SELECT)
        fun say() {
            val loc = Locale.forLanguageTag(toCode)
            val r = tts?.setLanguage(loc)
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED)
                Toast.makeText(this, "No offline voice for this language on your device", Toast.LENGTH_LONG).show()
            else tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "cs")
        }
        if (tts == null) tts = TextToSpeech(this) { st -> if (st == TextToSpeech.SUCCESS) say() } else say()
    }

    // ------------------------------------------------------------------ chrome

    private fun setMode(m: Mode) {
        if (mode == m) return
        mode = m
        val track = m == Mode.TRACK
        b.trackPanel.visibility = if (track) View.VISIBLE else View.GONE
        b.translatePanel.visibility = if (track) View.GONE else View.VISIBLE
        b.tabTrack.setBackgroundResource(if (track) R.drawable.bg_chip_active else 0)
        b.tabTranslate.setBackgroundResource(if (track) 0 else R.drawable.bg_chip_active)
        b.tabTrack.setTextColor(getColor(if (track) R.color.white_soft else R.color.grey_text))
        b.tabTranslate.setTextColor(getColor(if (track) R.color.grey_text else R.color.white_soft))
        b.overlay.trackMode = track
        b.overlay.textBoxes = emptyList(); b.overlay.tracks = emptyList()
        sfx.stop(SoundFx.Fx.ANALYZE)
        if (track) { tracker.reset(); sfx.play(SoundFx.Fx.SCAN, 0) } else sfx.play(SoundFx.Fx.SELECT, 0)
        lastText = ""
    }

    private val sensorTick = object : Runnable {
        override fun run() {
            b.sensorStrip.text = hub.strip()
            b.netChip.text = when { !online -> "OFFLINE MODE"; aiReady() -> "ONLINE · AI VISION ON"; prefs.getBoolean("online", true) -> "ONLINE · FREE AI CHECK"; else -> "ONLINE" }
            b.sensorStrip.setTextColor(getColor(if (hub.steadiness < 50 || hub.lowLight) R.color.warn else R.color.grey_text))
            if (!torchOn) b.torchBtn.text =
                if (hub.lowLight && camera?.cameraInfo?.hasFlashUnit() == true) "TORCH ?" else "TORCH"
            ui.postDelayed(this, 300)
        }
    }

    override fun onResume() {
        super.onResume()
        sfx.enabled = prefs.getBoolean("sfx", true)
        sfx.beepEnabled = prefs.getBoolean("beep", true)
        tracker.camHeightM = prefs.getFloat("camHeight", 1.45f)
        hub.start(); ui.post(sensorTick); ui.postDelayed(beepTick, 800)
    }

    /** Two quick rising beeps: a new object was detected. */
    private fun chirp() {
        sfx.play(SoundFx.Fx.BEEP, 250, 1.5f)
        ui.postDelayed({ sfx.play(SoundFx.Fx.BEEP, 0, 1.85f) }, 120)
    }

    /**
     * Radar beeping while objects are in view: more objects = a longer burst of beeps (up to 4),
     * a closer nearest object = higher pitch and a faster rhythm, like a parking sensor.
     */
    private val beepTick = object : Runnable {
        override fun run() {
            var next = 600L
            val list = snaps
            if (mode == Mode.TRACK && !analyzing && !hub.near && list.isNotEmpty()) {
                val n = minOf(list.size, 4)
                val dmin = list.map { it.distance }.filter { !it.isNaN() }.minOrNull() ?: 12f
                val far = ((dmin - 1f) / 11f).coerceIn(0f, 1f)
                val base = 1.30f - 0.45f * far
                for (i in 0 until n) ui.postDelayed({ sfx.play(SoundFx.Fx.BEEP, 0, base * (1f + 0.07f * i), 0.85f) }, i * 120L)
                next = (380 + 1100 * far).toLong() + n * 120L
            }
            ui.postDelayed(this, next)
        }
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(sensorTick); ui.removeCallbacks(beepTick); hub.stop(); sfx.stop(SoundFx.Fx.ANALYZE)
        if (torchOn) { torchOn = false; camera?.cameraControl?.enableTorch(false); b.torchBtn.setBackgroundResource(R.drawable.bg_chip); b.torchBtn.text = "TORCH" }
    }

    private fun toggleTorch() {
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) { Toast.makeText(this, "No torch on this camera", Toast.LENGTH_SHORT).show(); return }
        torchOn = !torchOn
        cam.cameraControl.enableTorch(torchOn)
        sfx.play(SoundFx.Fx.SELECT)
        b.torchBtn.text = if (torchOn) "TORCH ●" else "TORCH"
        b.torchBtn.setBackgroundResource(if (torchOn) R.drawable.bg_chip_active else R.drawable.bg_chip)
    }

    /** Long-press the sensor strip: how high you hold the phone (used for the ground-plane distance cue). */
    private fun pickCamHeight() {
        sfx.play(SoundFx.Fx.SELECT)
        val labels = arrayOf("1.0 m · sitting / low", "1.25 m", "1.45 m · standing (default)", "1.6 m", "1.8 m · held high")
        val vals = floatArrayOf(1.0f, 1.25f, 1.45f, 1.6f, 1.8f)
        MaterialAlertDialogBuilder(this).setTitle("Phone height above the ground")
            .setItems(labels) { _, i ->
                tracker.camHeightM = vals[i]; prefs.edit().putFloat("camHeight", vals[i]).apply(); tracker.reset()
            }.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        analysisExecutor.shutdown()
        sfx.release(); tts?.shutdown()
        textEngine.close(); translator.close()
        detector?.close()
    }

    companion object {
        private const val TAG = "CameraSonar"
        private const val ANALYZE_MS = 6000L   // length of the analyzer sound
    }
}
