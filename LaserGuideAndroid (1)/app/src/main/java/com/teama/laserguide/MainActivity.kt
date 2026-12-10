package com.teama.laserguide

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.usb.UsbDevice
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.herohan.uvcapp.CameraHelper
import com.herohan.uvcapp.ICameraHelper
import com.serenegiant.usb.IFrameCallback
import com.serenegiant.usb.Size
import com.serenegiant.usb.UVCCamera
import org.opencv.android.OpenCVLoader
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_CAMERA_PERM = 1001
    }

    private val expectedPwdHash: String by lazy { sha256("teama123") }

    private lateinit var settings: LaserSettings
    private lateinit var processor: LaserProcessor
    private var cameraHelper: ICameraHelper? = null

    private val worker = Executors.newSingleThreadExecutor()
    private val isProcessing = AtomicBoolean(false)
    private var frameW = 640
    private var frameH = 480

    private var settingsVisible = false
    private var settingsUnlocked = false
    private val usbDevices = mutableListOf<UsbDevice>()

    private lateinit var mainWorkspace: View
    private lateinit var activationView: View
    private lateinit var cameraImageView: ImageView
    private lateinit var maskPreviewImageView: ImageView
    private lateinit var settingsScroll: View
    private lateinit var btnSettings: Button
    private lateinit var btnSaveSettings: Button
    private lateinit var btnResetCenter: Button
    private lateinit var lblHeader: TextView
    private lateinit var lblLive: TextView
    private lateinit var tvLiveInfo: TextView
    private lateinit var lblCredit: TextView
    private lateinit var lblPhone: TextView
    private lateinit var chkWhiteCore: CheckBox
    private lateinit var chkFilterShape: CheckBox
    private lateinit var rgLanguage: RadioGroup
    private lateinit var rbAr: RadioButton
    private lateinit var rbEn: RadioButton
    private lateinit var spnCamera: Spinner

    private lateinit var lblLanguage: TextView
    private lateinit var lblCamera: TextView
    private lateinit var lblMaskPreview: TextView
    private lateinit var lblLaserPower: TextView
    private lateinit var lblWhiteSub: TextView
    private lateinit var lblFilterSection: TextView
    private lateinit var lblCentering: TextView

    private val sliderLabels = mutableMapOf<String, TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        OpenCVLoader.initLocal()
        settings = SettingsManager.load(this)
        processor = LaserProcessor()

        bindViews()
        setupActivation()

        if (SerialSystem.checkStartup(this)) {
            startMainApp()
        } else {
            activationView.visibility = View.VISIBLE
            mainWorkspace.visibility = View.GONE
        }
    }

    private fun bindViews() {
        mainWorkspace = findViewById(R.id.mainWorkspace)
        activationView = findViewById(R.id.activationView)
        cameraImageView = findViewById(R.id.cameraImageView)
        maskPreviewImageView = findViewById(R.id.maskPreviewImageView)
        settingsScroll = findViewById(R.id.settingsScroll)
        btnSettings = findViewById(R.id.btnSettings)
        btnSaveSettings = findViewById(R.id.btnSaveSettings)
        btnResetCenter = findViewById(R.id.btnResetCenter)
        lblHeader = findViewById(R.id.lblHeader)
        lblLive = findViewById(R.id.lblLive)
        tvLiveInfo = findViewById(R.id.tvLiveInfo)
        lblCredit = findViewById(R.id.lblCredit)
        lblPhone = findViewById(R.id.lblPhone)
        chkWhiteCore = findViewById(R.id.chkWhiteCore)
        chkFilterShape = findViewById(R.id.chkFilterShape)
        rgLanguage = findViewById(R.id.rgLanguage)
        rbAr = findViewById(R.id.rbAr)
        rbEn = findViewById(R.id.rbEn)
        spnCamera = findViewById(R.id.spnCamera)

        lblLanguage = findViewById(R.id.lblLanguage)
        lblCamera = findViewById(R.id.lblCamera)
        lblMaskPreview = findViewById(R.id.lblMaskPreview)
        lblLaserPower = findViewById(R.id.lblLaserPower)
        lblWhiteSub = findViewById(R.id.lblWhiteSub)
        lblFilterSection = findViewById(R.id.lblFilterSection)
        lblCentering = findViewById(R.id.lblCentering)
    }

    private fun setupActivation() {
        val tvHwid = findViewById<TextView>(R.id.tvHwid)
        val btnCopyHwid = findViewById<Button>(R.id.btnCopyHwid)
        val etSerial = findViewById<EditText>(R.id.etSerial)
        val tvStatus = findViewById<TextView>(R.id.tvActivationStatus)
        val btnActivate = findViewById<Button>(R.id.btnActivate)

        val hwid = SerialSystem.getHwid(this)
        tvHwid.text = hwid

        btnCopyHwid.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("HWID", hwid))
            btnCopyHwid.text = "✓"
            btnCopyHwid.postDelayed({ btnCopyHwid.text = "📋 نسخ" }, 1200)
        }

        btnActivate.setOnClickListener {
            val serial = etSerial.text.toString().trim()
            if (serial.isEmpty()) {
                tvStatus.text = "⚠ أدخل السيريال أولاً"
                return@setOnClickListener
            }
            if (SerialSystem.verifySerial(this, serial)) {
                SerialSystem.saveSerial(this, serial)
                tvStatus.setTextColor(Color.parseColor("#00CC66"))
                tvStatus.text = "✓ تم التفعيل بنجاح"
                btnActivate.isEnabled = false
                btnActivate.postDelayed({ startMainApp() }, 700)
            } else {
                tvStatus.setTextColor(Color.parseColor("#FF6060"))
                tvStatus.text = "✗ السيريال غير صحيح — تأكد إنه مطابق لجهازك"
            }
        }
    }

    private fun startMainApp() {
        activationView.visibility = View.GONE
        mainWorkspace.visibility = View.VISIBLE

        setupSettingsControls()
        retranslate()
        showWaitingScreen(t("waiting_cam"))

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), REQ_CAMERA_PERM)
        } else {
            initUvcCamera()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA_PERM) {
            initUvcCamera()
        }
    }

    private fun setupSettingsControls() {
        btnSettings.setOnClickListener { toggleSettings() }

        btnSaveSettings.setOnClickListener {
            val ok = SettingsManager.save(this, settings)
            btnSaveSettings.text = if (ok) t("settings_saved") else t("settings_save_fail")
            btnSaveSettings.setTextColor(Color.parseColor(if (ok) "#00CC66" else "#FF6060"))
            btnSaveSettings.postDelayed({
                btnSaveSettings.text = t("save_settings")
                btnSaveSettings.setTextColor(Color.parseColor("#00D9FF"))
            }, 1500)
        }

        chkWhiteCore.isChecked = settings.useWhiteCore
        chkWhiteCore.setOnCheckedChangeListener { _, isChecked ->
            settings.useWhiteCore = isChecked
        }

        chkFilterShape.isChecked = settings.filterShape
        chkFilterShape.setOnCheckedChangeListener { _, isChecked ->
            settings.filterShape = isChecked
        }

        if (settings.lang == "ar") rbAr.isChecked = true else rbEn.isChecked = true
        rgLanguage.setOnCheckedChangeListener { _, checkedId ->
            settings.lang = if (checkedId == R.id.rbAr) "ar" else "en"
            retranslate()
        }

        btnResetCenter.setOnClickListener {
            settings.centerX = LaserProcessor.W / 2
            settings.centerY = LaserProcessor.H / 2
            setupAllSliders()
        }

        setupAllSliders()
    }

    private fun setupAllSliders() {
        bindIntSlider(R.id.rowSMin, "saturation", 0, 255, settings.sMin) { settings.sMin = it }
        bindIntSlider(R.id.rowWhiteMin, "white_v", 100, 255, settings.whiteMin) { settings.whiteMin = it }
        bindIntSlider(R.id.rowWhiteSMax, "white_s", 0, 180, settings.whiteSMax) { settings.whiteSMax = it }
        bindIntSlider(R.id.rowHaloRMin, "halo_r_min", 2, 40, settings.haloRMin) { settings.haloRMin = it }
        bindIntSlider(R.id.rowHaloRMax, "halo_r_max", 10, 80, settings.haloRMax) { settings.haloRMax = it }
        bindIntSlider(R.id.rowHaloCov, "halo_coverage", 40, 100, settings.haloCoverage) { settings.haloCoverage = it }
        bindIntSlider(R.id.rowMinArea, "min_area", 1, 200, settings.minArea) { settings.minArea = it }

        val aspectRow = findViewById<View>(R.id.rowAspectMin)
        val aLabel = aspectRow.findViewById<TextView>(R.id.sliderLabel)
        val aVal = aspectRow.findViewById<TextView>(R.id.sliderValue)
        val aSeek = aspectRow.findViewById<SeekBar>(R.id.sliderSeek)
        sliderLabels["roundness"] = aLabel
        aLabel.text = t("roundness")
        aSeek.max = 20
        val initStep = (settings.aspectMin / 0.05).toInt().coerceIn(0, 20)
        aSeek.progress = initStep
        aVal.text = "%.2f".format(settings.aspectMin)
        aSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val v = p * 0.05
                settings.aspectMin = v
                aVal.text = "%.2f".format(v)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        bindIntSlider(R.id.rowCenterX, "center_x", 0, LaserProcessor.W, settings.centerX) { settings.centerX = it }
        bindIntSlider(R.id.rowCenterY, "center_y", 0, LaserProcessor.H, settings.centerY) { settings.centerY = it }
        bindIntSlider(R.id.rowRoiRadius, "roi_radius", 30, 400, settings.roiRadius) { settings.roiRadius = it }
        bindIntSlider(R.id.rowDeadband, "deadband", 0, 100, settings.centerTol) { settings.centerTol = it }
    }

    private fun bindIntSlider(
        rowId: Int,
        key: String,
        min: Int,
        max: Int,
        current: Int,
        onChange: (Int) -> Unit
    ) {
        val row = findViewById<View>(rowId)
        val lbl = row.findViewById<TextView>(R.id.sliderLabel)
        val valTv = row.findViewById<TextView>(R.id.sliderValue)
        val seek = row.findViewById<SeekBar>(R.id.sliderSeek)
        sliderLabels[key] = lbl
        lbl.text = t(key)
        seek.max = max - min
        val clamped = current.coerceIn(min, max)
        seek.progress = clamped - min
        valTv.text = clamped.toString()
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val v = min + p
                valTv.text = v.toString()
                onChange(v)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }

    private fun toggleSettings() {
        if (settingsVisible) {
            settingsScroll.visibility = View.GONE
            settingsVisible = false
            btnSettings.text = t("settings_btn")
            btnSettings.setTextColor(Color.parseColor("#8A8A8A"))
            return
        }
        if (!settingsUnlocked) {
            askPassword()
            return
        }
        openSettingsPanel()
    }

    private fun openSettingsPanel() {
        settingsScroll.visibility = View.VISIBLE
        settingsVisible = true
        btnSettings.text = t("settings_close")
        btnSettings.setTextColor(Color.parseColor("#00D9FF"))
    }

    private fun askPassword() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "••••••••"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        AlertDialog.Builder(this)
            .setTitle(t("pwd_title"))
            .setMessage(t("pwd_prompt"))
            .setView(input)
            .setPositiveButton(t("pwd_open")) { _, _ ->
                if (sha256(input.text.toString()) == expectedPwdHash) {
                    settingsUnlocked = true
                    openSettingsPanel()
                } else {
                    Toast.makeText(this, t("pwd_wrong"), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(t("pwd_cancel"), null)
            .show()
    }

    private fun initUvcCamera() {
        cameraHelper = CameraHelper()
        cameraHelper?.setStateCallback(object : ICameraHelper.StateCallback {
            override fun onAttach(device: UsbDevice) {
                runOnUiThread {
                    if (usbDevices.none { it.deviceId == device.deviceId }) {
                        usbDevices.add(device)
                        refreshCameraSpinner()
                    }
                }
                cameraHelper?.selectDevice(device)
            }

            override fun onDeviceOpen(device: UsbDevice, isFirstOpen: Boolean) {
                cameraHelper?.openCamera()
            }

            override fun onCameraOpen(device: UsbDevice) {
                val sizes = cameraHelper?.supportedSizeList
                val chosen = chooseBestSize(sizes)
                if (chosen != null) {
                    frameW = chosen.width
                    frameH = chosen.height
                    cameraHelper?.previewSize = chosen
                } else {
                    val ps = cameraHelper?.previewSize
                    if (ps != null) {
                        frameW = ps.width
                        frameH = ps.height
                    }
                }

                cameraHelper?.startPreview()
                cameraHelper?.setFrameCallback(IFrameCallback { frame: ByteBuffer ->
                    if (!isProcessing.compareAndSet(false, true)) return@IFrameCallback
                    val w = frameW
                    val h = frameH
                    val dup = ByteBuffer.allocateDirect(frame.remaining())
                    dup.put(frame)
                    dup.flip()
                    worker.execute {
                        try {
                            val res = processor.processNv21Frame(
                                dup, w, h, settings, t("no_laser"), t("blobs")
                            )
                            runOnUiThread {
                                cameraImageView.setImageBitmap(processor.mainBitmap)
                                if (settingsVisible) {
                                    maskPreviewImageView.setImageBitmap(processor.maskBitmap)
                                }
                                if (res.infoText.isNotEmpty()) {
                                    tvLiveInfo.text = res.infoText
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            isProcessing.set(false)
                        }
                    }
                }, UVCCamera.PIXEL_FORMAT_NV21)
            }

            override fun onCameraClose(device: UsbDevice) {
                runOnUiThread { showWaitingScreen(t("cam_disconnected")) }
            }

            override fun onDeviceClose(device: UsbDevice) {}

            override fun onDetach(device: UsbDevice) {
                runOnUiThread {
                    usbDevices.removeAll { it.deviceId == device.deviceId }
                    refreshCameraSpinner()
                    showWaitingScreen(t("no_cam"))
                }
            }

            override fun onCancel(device: UsbDevice) {
                runOnUiThread { showWaitingScreen(t("no_cam")) }
            }
        })

        val existing = cameraHelper?.deviceList
        if (!existing.isNullOrEmpty()) {
            usbDevices.clear()
            usbDevices.addAll(existing)
            refreshCameraSpinner()
            cameraHelper?.selectDevice(existing[0])
        } else {
            refreshCameraSpinner()
        }
    }

    private fun chooseBestSize(sizes: List<Size>?): Size? {
        if (sizes.isNullOrEmpty()) return null
        return sizes.firstOrNull { it.width == 960 && it.height == 720 }
            ?: sizes.firstOrNull { it.width == 640 && it.height == 480 }
            ?: sizes.firstOrNull { it.width == 1280 && it.height == 720 }
            ?: sizes[0]
    }

    private fun refreshCameraSpinner() {
        val names = if (usbDevices.isEmpty()) {
            listOf("OTG: ${t("no_cam")}")
        } else {
            usbDevices.mapIndexed { idx, d -> d.productName ?: "OTG Camera $idx" }
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spnCamera.adapter = adapter
        spnCamera.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (pos in usbDevices.indices) {
                    cameraHelper?.selectDevice(usbDevices[pos])
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun showWaitingScreen(msg: String) {
        val bmp = Bitmap.createBitmap(LaserProcessor.W, LaserProcessor.H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(220, 60, 60)
            textSize = 40f
            textAlign = Paint.Align.CENTER
        }
        c.drawText(msg, LaserProcessor.W / 2f, LaserProcessor.H / 2f, p)
        p.color = Color.rgb(160, 160, 160)
        p.textSize = 22f
        c.drawText("Connect OTG USB Camera", LaserProcessor.W / 2f, LaserProcessor.H / 2f + 48f, p)
        cameraImageView.setImageBitmap(bmp)
        tvLiveInfo.text = t("waiting_cam")
    }

    private fun retranslate() {
        lblHeader.text = t("header")
        btnSettings.text = if (settingsVisible) t("settings_close") else t("settings_btn")
        btnSaveSettings.text = t("save_settings")
        chkWhiteCore.text = t("enable_white_chk")
        chkFilterShape.text = t("filter_check")
        lblLanguage.text = t("language")
        lblCamera.text = t("camera")
        lblMaskPreview.text = t("mask_preview")
        lblLaserPower.text = t("laser_power")
        lblWhiteSub.text = t("white_sub_section")
        lblFilterSection.text = t("filter_section")
        lblCentering.text = t("centering")
        btnResetCenter.text = t("reset_center")
        lblLive.text = t("live_data")
        lblCredit.text = t("credit")
        lblPhone.text = t("phone")
        sliderLabels.forEach { (k, tv) -> tv.text = t(k) }
    }

    private fun t(key: String): String {
        val ar = settings.lang == "ar"
        return when (key) {
            "header" -> if (ar) "🎯  دليل الليزر" else "🎯  LASER GUIDE"
            "settings_btn" -> if (ar) "⚙  الإعدادات" else "⚙  Settings"
            "settings_close" -> if (ar) "✕  إغلاق" else "✕  Close"
            "language" -> if (ar) "🌐  اللغة" else "🌐  Language"
            "camera" -> if (ar) "📷  كاميرا OTG" else "📷  OTG Camera"
            "mask_preview" -> if (ar) "🔍  معاينة الليزر" else "🔍  Laser Preview"
            "laser_power" -> if (ar) "⚡  قوة الليزر" else "⚡  Laser Power"
            "filter_section" -> if (ar) "🧹  إزالة التشوهات" else "🧹  De-noising"
            "centering" -> if (ar) "🎯  السنترة" else "🎯  Centering"
            "saturation" -> if (ar) "التشبع" else "Saturation"
            "min_area" -> if (ar) "أقل مساحة" else "Min Area"
            "roundness" -> if (ar) "الاستدارة" else "Roundness"
            "filter_check" -> if (ar) "تفعيل فلتر الاستدارة" else "Enable roundness filter"
            "roi_radius" -> if (ar) "نصف قطر ROI" else "ROI Radius"
            "deadband" -> if (ar) "التسامح" else "Deadband"
            "center_x" -> if (ar) "المركز X" else "Center X"
            "center_y" -> if (ar) "المركز Y" else "Center Y"
            "reset_center" -> if (ar) "⟲  إعادة ضبط المركز" else "⟲  Reset Center"
            "live_data" -> if (ar) "📊  البيانات المباشرة" else "📊  LIVE DATA"
            "credit" -> if (ar) "تصميم المهندس محمد طعيمه" else "Designed by Eng. Mohamed Teama"
            "phone" -> "📞  01093087546"
            "no_laser" -> if (ar) "لا يوجد ليزر داخل ROI" else "No laser in ROI"
            "waiting_cam" -> if (ar) "في انتظار كاميرا OTG..." else "Waiting for OTG camera..."
            "no_cam" -> "No OTG Camera"
            "cam_disconnected" -> "Camera Disconnected"
            "blobs" -> if (ar) "النقاط" else "Blobs"
            "enable_white_chk" -> if (ar) "✓  تفعيل الأبيض (دقة عالية)" else "✓  Enable white (high accuracy)"
            "white_v" -> if (ar) "سطوع الأبيض" else "White brightness (V)"
            "white_s" -> if (ar) "تشبع الأبيض (أقصى)" else "White saturation max (S)"
            "halo_r_min" -> if (ar) "بداية الهالة" else "Halo inner radius"
            "halo_r_max" -> if (ar) "نهاية الهالة" else "Halo outer radius"
            "halo_coverage" -> if (ar) "نسبة الهالة المطلوبة %" else "Halo coverage needed %"
            "pwd_title" -> if (ar) "🔒  الإعدادات مقفولة" else "🔒  Settings Locked"
            "pwd_prompt" -> if (ar) "أدخل الباسورد لفتح الإعدادات:" else "Enter password to open settings:"
            "pwd_wrong" -> if (ar) "✗ باسورد غلط" else "✗ Wrong password"
            "pwd_open" -> if (ar) "فتح" else "Open"
            "pwd_cancel" -> if (ar) "إلغاء" else "Cancel"
            "save_settings" -> if (ar) "💾  حفظ الإعدادات" else "💾  Save Settings"
            "settings_saved" -> if (ar) "✓  تم الحفظ" else "✓  Saved"
            "settings_save_fail" -> if (ar) "✗  فشل الحفظ" else "✗  Save failed"
            "white_sub_section" -> if (ar) "⚪  ضبط الأبيض" else "⚪  White Tuning"
            else -> key
        }
    }

    private fun sha256(s: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraHelper?.release()
        worker.shutdownNow()
        processor.release()
    }
}
