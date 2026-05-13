package com.example.pressurealtimeter

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import com.example.pressurealtimeter.databinding.ActivityMainBinding
import java.util.LinkedList
import kotlin.math.pow

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var sensorManager: SensorManager
    private var pressureSensor: Sensor? = null

    // Sample rate tracking
    private val sampleTimestamps = LinkedList<Long>()
    private val SAMPLE_WINDOW_MS = 1000L // 1秒視窗計算 sample rate

    // Handler for UI updates
    private val handler = Handler(Looper.getMainLooper())
    private var lastTimestamp: Long = 0L

    // Status tracking
    private var isListening = false

    // 基準點校零
    private var baselineAltitude: Float? = null
    private var currentAltitude: Float = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        pressureSensor = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)

        setupUI()
        checkSensorAvailability()
    }

    private fun setupUI() {
        binding.btnToggle.setOnClickListener {
            if (isListening) stopListening() else startListening()
        }

        binding.btnReset.setOnClickListener {
            resetDisplay()
        }

        binding.btnCalibrate.setOnClickListener {
            setBaseline()
        }
    }

    private fun checkSensorAvailability() {
        if (pressureSensor == null) {
            binding.tvStatus.text = "❌ 此裝置不支援氣壓感測器"
            binding.btnToggle.isEnabled = false
            binding.cardPressure.alpha = 0.4f
            binding.cardAltitude.alpha = 0.4f
            binding.cardSampleRate.alpha = 0.4f
        } else {
            val sensorInfo = pressureSensor!!
            binding.tvStatus.text = "✓ 感測器就緒：${sensorInfo.name}"
            binding.tvSensorModel.text = "型號：${sensorInfo.name} | 廠商：${sensorInfo.vendor}"
        }
    }

    private fun startListening() {
        pressureSensor?.let { sensor ->
            sensorManager.registerListener(
                this,
                sensor,
                SensorManager.SENSOR_DELAY_FASTEST
            )
            isListening = true
            binding.btnToggle.text = "⏹ 停止"
            binding.tvStatus.text = "● 正在讀取感測器..."
            binding.tvStatus.setTextColor(getColor(R.color.colorActive))
            sampleTimestamps.clear()
            lastTimestamp = 0L
        }
    }

    private fun stopListening() {
        sensorManager.unregisterListener(this)
        isListening = false
        binding.btnToggle.text = "▶ 開始"
        binding.tvStatus.text = "○ 已暫停"
        binding.tvStatus.setTextColor(getColor(R.color.colorPause))
    }

    private fun setBaseline() {
        if (!isListening) {
            binding.tvStatus.text = "⚠ 請先開始讀取感測器再校零"
            return
        }
        baselineAltitude = currentAltitude
        binding.tvBaselineValue.text = String.format("基準：%.1f m", currentAltitude)
        binding.tvBaselineValue.visibility = android.view.View.VISIBLE
        binding.tvRelativeLabel.visibility = android.view.View.VISIBLE
        binding.tvStatus.text = "✓ 基準點已設定（${String.format("%.1f", currentAltitude)} m）"
        binding.tvStatus.setTextColor(getColor(R.color.colorAccent2))
    }

    private fun resetDisplay() {
        binding.tvPressureValue.text = "---"
        binding.tvAltitudeValue.text = "---"
        binding.tvRelativeValue.text = "---"
        binding.tvSampleRateValue.text = "---"
        binding.tvPressureUnit.text = "hPa"
        binding.tvBaselineValue.visibility = android.view.View.GONE
        binding.tvRelativeLabel.visibility = android.view.View.GONE
        baselineAltitude = null
        sampleTimestamps.clear()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_PRESSURE) return

        val pressureHpa = event.values[0]
        val altitudeMeters = pressureToAltitude(pressureHpa)
        currentAltitude = altitudeMeters
        val nowMs = System.currentTimeMillis()

        // 計算 sample rate
        sampleTimestamps.add(nowMs)
        while (sampleTimestamps.isNotEmpty() && nowMs - sampleTimestamps.first > SAMPLE_WINDOW_MS) {
            sampleTimestamps.poll()
        }
        val sampleRate = sampleTimestamps.size.toFloat() // samples per second

        // 計算時間間隔
        val intervalMs = if (lastTimestamp > 0L) {
            val ns = event.timestamp - lastTimestamp
            ns / 1_000_000.0 // convert ns to ms
        } else 0.0
        lastTimestamp = event.timestamp

        // Update UI on main thread
        handler.post {
            updateUI(pressureHpa, altitudeMeters, sampleRate, intervalMs)
        }
    }

    private fun updateUI(
        pressure: Float,
        altitude: Float,
        sampleRate: Float,
        intervalMs: Double
    ) {
        // Pressure
        binding.tvPressureValue.text = String.format("%.2f", pressure)

        // Absolute Altitude
        val altSign = if (altitude >= 0) "+" else ""
        binding.tvAltitudeValue.text = String.format("$altSign%.1f", altitude)

        // Relative Altitude (if baseline is set)
        baselineAltitude?.let { base ->
            val relative = altitude - base
            val relSign = if (relative >= 0) "+" else ""
            binding.tvRelativeValue.text = String.format("$relSign%.1f", relative)
            binding.tvRelativeValue.setTextColor(
                when {
                    relative > 0.5f  -> getColor(R.color.colorAccent2)   // 上升 → 綠
                    relative < -0.5f -> getColor(R.color.colorWarn)       // 下降 → 橘
                    else             -> getColor(R.color.textPrimary)     // 持平 → 白
                }
            )
        }

        // Sample rate
        binding.tvSampleRateValue.text = String.format("%.1f", sampleRate)
        if (intervalMs > 0) {
            binding.tvIntervalValue.text = String.format("%.1f ms", intervalMs)
        }

        // Animate cards on new data
        animateCard(binding.cardPressure)
        animateCard(binding.cardAltitude)
    }

    /**
     * 將氣壓（hPa）轉換為海拔高度（公尺）
     * 使用國際標準大氣層公式 (ISA)：
     * h = 44330 × (1 - (P / P0) ^ (1/5.255))
     * P0 = 1013.25 hPa (海平面標準氣壓)
     */
    private fun pressureToAltitude(pressureHpa: Float): Float {
        val p0 = SensorManager.PRESSURE_STANDARD_ATMOSPHERE // 1013.25 hPa
        return SensorManager.getAltitude(p0, pressureHpa)
    }

    private fun animateCard(card: androidx.cardview.widget.CardView) {
        card.animate()
            .scaleX(1.02f)
            .scaleY(1.02f)
            .setDuration(50)
            .withEndAction {
                card.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(100)
                    .start()
            }
            .start()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        val accuracyText = when (accuracy) {
            SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "高精度"
            SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "中精度"
            SensorManager.SENSOR_STATUS_ACCURACY_LOW -> "低精度"
            SensorManager.SENSOR_STATUS_UNRELIABLE -> "不可靠"
            else -> "未知"
        }
        handler.post {
            binding.tvAccuracy.text = "精度：$accuracyText"
        }
    }

    override fun onResume() {
        super.onResume()
        if (isListening) startListening()
    }

    override fun onPause() {
        super.onPause()
        if (isListening) sensorManager.unregisterListener(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        sensorManager.unregisterListener(this)
    }
}
