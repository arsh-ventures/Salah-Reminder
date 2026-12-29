package com.example.sensor

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

class CompassSensorManager(private val context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val _azimuthFlow = MutableStateFlow(0f)
    val azimuthFlow: StateFlow<Float> = _azimuthFlow.asStateFlow()

    private val _hasSensors = MutableStateFlow(true)
    val hasSensors: StateFlow<Boolean> = _hasSensors.asStateFlow()

    private val _needsCalibration = MutableStateFlow(false)
    val needsCalibration: StateFlow<Boolean> = _needsCalibration.asStateFlow()

    private var rotationVectorSensor: Sensor? = null
    private var geomagneticRotationSensor: Sensor? = null
    private var accelerometer: Sensor? = null
    private var magnetometer: Sensor? = null

    private val gravity = FloatArray(3)
    private val geomagnetic = FloatArray(3)
    private var hasGravity = false
    private var hasGeomagnetic = false

    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private var isListening = false
    private var receivedRotationVectorEvent = false

    // Circular low-pass filter state (sin/cos components to prevent 0°/360° wraparound glitches)
    private var smoothedSin = 0.0
    private var smoothedCos = 1.0
    private var isFilterInitialized = false

    // Optional user coordinates for True North magnetic declination correction
    private var userLatitude: Double? = null
    private var userLongitude: Double? = null

    init {
        rotationVectorSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        geomagneticRotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        magnetometer = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        if (rotationVectorSensor == null &&
            geomagneticRotationSensor == null &&
            (accelerometer == null || magnetometer == null)
        ) {
            _hasSensors.value = false
        }
    }

    fun setUserLocation(lat: Double?, lng: Double?) {
        userLatitude = lat
        userLongitude = lng
    }

    fun startListening() {
        if (isListening || sensorManager == null) return
        receivedRotationVectorEvent = false
        isFilterInitialized = false

        var registeredAny = false
        // Register rotation vector sensor if present
        rotationVectorSensor?.let {
            registeredAny = sensorManager.registerListener(
                this,
                it,
                SensorManager.SENSOR_DELAY_GAME
            ) || registeredAny
        }

        // Also register geomagnetic rotation vector if present
        if (!registeredAny) {
            geomagneticRotationSensor?.let {
                registeredAny = sensorManager.registerListener(
                    this,
                    it,
                    SensorManager.SENSOR_DELAY_GAME
                ) || registeredAny
            }
        }

        // Always register accelerometer + magnetometer as a reliable hardware fallback
        if (accelerometer != null && magnetometer != null) {
            val accOk = sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME)
            val magOk = sensorManager.registerListener(this, magnetometer, SensorManager.SENSOR_DELAY_GAME)
            registeredAny = registeredAny || (accOk && magOk)
        }

        isListening = registeredAny
        _hasSensors.value = registeredAny
    }

    fun stopListening() {
        if (!isListening || sensorManager == null) return
        sensorManager.unregisterListener(this)
        isListening = false
        hasGravity = false
        hasGeomagnetic = false
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return

        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR,
            Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR -> {
                receivedRotationVectorEvent = true
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                computeAndPublishAzimuth(rotationMatrix)
            }

            Sensor.TYPE_ACCELEROMETER -> {
                val alpha = 0.85f
                if (!hasGravity) {
                    System.arraycopy(event.values, 0, gravity, 0, 3)
                    hasGravity = true
                } else {
                    gravity[0] = alpha * gravity[0] + (1 - alpha) * event.values[0]
                    gravity[1] = alpha * gravity[1] + (1 - alpha) * event.values[1]
                    gravity[2] = alpha * gravity[2] + (1 - alpha) * event.values[2]
                }
                if (!receivedRotationVectorEvent && hasGravity && hasGeomagnetic) {
                    if (SensorManager.getRotationMatrix(rotationMatrix, null, gravity, geomagnetic)) {
                        computeAndPublishAzimuth(rotationMatrix)
                    }
                }
            }

            Sensor.TYPE_MAGNETIC_FIELD -> {
                val alpha = 0.85f
                if (!hasGeomagnetic) {
                    System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                    hasGeomagnetic = true
                } else {
                    geomagnetic[0] = alpha * geomagnetic[0] + (1 - alpha) * event.values[0]
                    geomagnetic[1] = alpha * geomagnetic[1] + (1 - alpha) * event.values[1]
                    geomagnetic[2] = alpha * geomagnetic[2] + (1 - alpha) * event.values[2]
                }
                if (!receivedRotationVectorEvent && hasGravity && hasGeomagnetic) {
                    if (SensorManager.getRotationMatrix(rotationMatrix, null, gravity, geomagnetic)) {
                        computeAndPublishAzimuth(rotationMatrix)
                    }
                }
            }
        }
    }

    private fun computeAndPublishAzimuth(sourceMatrix: FloatArray) {
        val matrixToUse = remapForDisplayRotation(sourceMatrix)
        SensorManager.getOrientation(matrixToUse, orientationAngles)

        var magneticAzimuthDeg = Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
        magneticAzimuthDeg = (magneticAzimuthDeg + 360f) % 360f

        // Apply magnetic declination to convert Magnetic North -> True Geographic North
        val declination = getMagneticDeclination()
        val trueAzimuthDeg = (magneticAzimuthDeg + declination + 360f) % 360f

        // Smooth using circular exponential moving average (prevents 359° <-> 1° jump)
        val rad = Math.toRadians(trueAzimuthDeg.toDouble())
        val curSin = sin(rad)
        val curCos = cos(rad)

        if (!isFilterInitialized) {
            smoothedSin = curSin
            smoothedCos = curCos
            isFilterInitialized = true
        } else {
            val smoothingFactor = 0.18 // Smooth yet responsive
            smoothedSin += smoothingFactor * (curSin - smoothedSin)
            smoothedCos += smoothingFactor * (curCos - smoothedCos)
        }

        val smoothedDeg = ((Math.toDegrees(atan2(smoothedSin, smoothedCos)) + 360.0) % 360.0).toFloat()
        _azimuthFlow.value = smoothedDeg
    }

    private fun remapForDisplayRotation(inMatrix: FloatArray): FloatArray {
        val rotation = try {
            @Suppress("DEPRECATION")
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            @Suppress("DEPRECATION")
            wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0
        } catch (_: Exception) {
            Surface.ROTATION_0
        }

        val (axisX, axisY) = when (rotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }

        return if (SensorManager.remapCoordinateSystem(inMatrix, axisX, axisY, remappedMatrix)) {
            remappedMatrix
        } else {
            inMatrix
        }
    }

    private fun getMagneticDeclination(): Float {
        val lat = userLatitude ?: return 0f
        val lng = userLongitude ?: return 0f
        return try {
            val geoField = GeomagneticField(
                lat.toFloat(),
                lng.toFloat(),
                0f,
                System.currentTimeMillis()
            )
            geoField.declination
        } catch (_: Exception) {
            0f
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD ||
            sensor?.type == Sensor.TYPE_ROTATION_VECTOR
        ) {
            _needsCalibration.value = (accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
                accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW)
        }
    }

    companion object {
        const val KAABA_LAT = 21.4225
        const val KAABA_LNG = 39.8262

        fun calculateQiblaBearing(userLat: Double, userLng: Double): Float {
            val kaabaLatRad = Math.toRadians(KAABA_LAT)
            val kaabaLngRad = Math.toRadians(KAABA_LNG)
            val userLatRad = Math.toRadians(userLat)
            val deltaLng = kaabaLngRad - Math.toRadians(userLng)

            val y = sin(deltaLng)
            val x = cos(userLatRad) * tan(kaabaLatRad) - sin(userLatRad) * cos(deltaLng)
            val bearing = Math.toDegrees(atan2(y, x))
            return ((bearing + 360.0) % 360.0).toFloat()
        }

        /**
         * Computes shortest signed angular difference in degrees (-180..+180) from currentAngle to targetAngle.
         */
        fun shortestAngleDelta(currentAngle: Float, targetAngle: Float): Float {
            return ((targetAngle - currentAngle + 540f) % 360f) - 180f
        }
    }
}
