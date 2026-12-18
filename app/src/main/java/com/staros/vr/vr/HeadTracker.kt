package com.staros.vr.vr

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface

/**
 * 3DoF head orientation from the phone's rotation sensors.
 * Uses GAME_ROTATION_VECTOR (gyro + accelerometer, no compass jumps), falls back to
 * ROTATION_VECTOR, then to accelerometer-only tilt for phones without a gyroscope.
 */
class HeadTracker(context: Context) : SensorEventListener {
    enum class Quality { GYRO, COMPASS, TILT_ONLY, NONE }

    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor?
    val quality: Quality

    @Volatile var displayRotation: Int = Surface.ROTATION_90
    @Volatile private var raw = Quat()
    @Volatile private var yawOffset = 0f
    /** Extra yaw added by snap turning, radians. */
    @Volatile var turnYaw = 0f
    /** Debug builds only: extra head pitch, for driving VR from adb on an emulator. */
    @Volatile var devPitch = 0f
    /** Debug builds (adb hook) only: the whole head orientation, replacing the sensors. */
    @Volatile var devLook: Quat? = null
    /** Draws the head a moment ahead, so turning feels instant (off: the sensor as it is). */
    val predictor = HeadPredictor()
    private val history = HeadHistory(128)
    private val zero = Vec3()
    private var thread: HandlerThread? = null
    private val rIn = FloatArray(9)
    private val rOut = FloatArray(9)
    private val grav = FloatArray(3)

    init {
        val game = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        when {
            game != null -> { sensor = game; quality = Quality.GYRO }
            rot != null -> { sensor = rot; quality = Quality.COMPASS }
            acc != null -> { sensor = acc; quality = Quality.TILT_ONLY }
            else -> { sensor = null; quality = Quality.NONE }
        }
    }

    fun start() {
        val s = sensor ?: return
        if (thread != null) return
        val t = HandlerThread("head-tracker").also { it.start() }
        thread = t
        sm.registerListener(this, s, SensorManager.SENSOR_DELAY_FASTEST, Handler(t.looper))
    }

    fun stop() {
        sm.unregisterListener(this)
        history.clear()
        thread?.quitSafely()
        thread = null
    }

    /** The moment the last [orientation] stands for ([SystemClock.elapsedRealtimeNanos]; ahead of now when guessed ahead). */
    @Volatile var poseTimeNanos = 0L
        private set

    /** Head orientation in the GL world, recentered and including snap turns. */
    fun orientation(): Quat {
        val clock = SystemClock.elapsedRealtimeNanos()
        devLook?.let { poseTimeNanos = clock; return it }
        // Tilt from gravity alone is too noisy to run ahead of.
        val now = if (quality == Quality.TILT_ONLY) raw else predictor.predict(clock)
        poseTimeNanos = if (quality == Quality.TILT_ONLY) clock else predictor.targetNanos
        return inWorld(now)
    }

    /** Measured rotation at exposure, unaffected by display prediction. GL thread. */
    private val sample = Quat()
    private val unusedPosition = Vec3()
    fun orientationAt(timeNs: Long): Quat? {
        devLook?.let { return it }
        if (quality == Quality.NONE || quality == Quality.TILT_ONLY) return null
        if (!history.at(timeNs, sample, unusedPosition)) return null
        return inWorld(sample)
    }

    private fun inWorld(now: Quat): Quat {
        val q = VrMath.applyRecenter(now, yawOffset)
        val t = turnYaw
        val turned = if (t == 0f) q else (Quat.axisAngle(0f, 1f, 0f, t) * q).normalized()
        val p = devPitch
        return if (p == 0f) turned else (turned * Quat.axisAngle(1f, 0f, 0f, p)).normalized()
    }

    /** Makes the direction the person faces now the new "front". */
    fun recenter() {
        yawOffset = raw.yaw()
        turnYaw = 0f
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            // Tilt only: build a rotation from gravity, with no heading.
            val a = 0.8f
            for (i in 0 until 3) grav[i] = grav[i] * a + e.values[i] * (1 - a)
            // Pretend "north" is wherever the camera points, so heading stays fixed.
            if (!SensorManager.getRotationMatrix(rIn, null, grav, FAKE_NORTH)) return
        } else {
            SensorManager.getRotationMatrixFromVector(rIn, e.values)
        }
        val (ax, ay) = when (displayRotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        SensorManager.remapCoordinateSystem(rIn, ax, ay, rOut)
        val q = VrMath.sensorToGl(rOut)
        raw = q
        history.record(e.timestamp, q, zero)
        if (quality != Quality.TILT_ONLY) predictor.add(q, e.timestamp, e.timestamp)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private companion object {
        val FAKE_NORTH = floatArrayOf(0f, 0f, -1f)
    }
}
