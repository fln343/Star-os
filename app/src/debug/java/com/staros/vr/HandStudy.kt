package com.staros.vr

import android.content.Intent
import com.staros.vr.input.HandMath
import com.staros.vr.input.HandPose
import com.staros.vr.vr.HandModel
import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3

/** Reproducible poses for inspecting the production skinning and stereo passes.
 * A study is display-only unless the test explicitly opts in to routing. */
internal object HandStudy {
    private fun rad(d: Float) = Math.toRadians(d.toDouble()).toFloat()

    fun set(sys: StarSystem, i: Intent) {
        val count = i.getIntExtra("hand", 0).coerceIn(0,2)
        val l = if (count == 0) null else {
            val right = HandModel.load(sys.activity.assets.open("handmesh/hand.bin").use { it.readBytes() })
            List(count) { index ->
                val side = if (index == 0) 1f else -1f
                val pose = i.getStringExtra(if (index == 0) "handPose" else "leftPose") ?:
                    if (i.getBooleanExtra("pinch",false)) "pinch" else "open"
                val local = build(right, pose)
                val tilt = rad(i.getFloatExtra("handTilt", 0f))
                val yaw = rad(i.getFloatExtra("handYaw", 0f))*side
                val roll = rad(i.getFloatExtra("handRoll", 0f))*side
                val turn = Quat.axisAngle(0f,0f,1f,roll)*Quat.axisAngle(0f,1f,0f,yaw)*Quat.axisAngle(1f,0f,0f,-tilt)
                val wrist = Vec3(side*i.getFloatExtra("handX", .1f), i.getFloatExtra("handY", -.1f),
                    i.getFloatExtra("handZ", -.35f))
                val head = sys.renderer.headPosition
                val q = sys.tracker.orientation()
                HandPose(index == 0).also { h ->
                    val xyz = FloatArray(63)
                    for (k in local.indices) {
                        val point = local[k]
                        point.x *= side
                        h.points[k].set(head + q.rotate(wrist + turn.rotate(point)))
                        xyz[3*k] = point.x; xyz[3*k+1] = point.y; xyz[3*k+2] = point.z
                    }
                    h.pinchGap = (local[4]-local[8]).length()
                    HandMath.fingerReach(xyz,h.reach)
                    h.reliable = true
                }
            }
        }
        sys.gl {
            sys.renderer.handInput.devPreview = !i.getBooleanExtra("handAct", !i.hasExtra("handPose"))
            sys.renderer.handInput.devHands = l
            if (i.hasExtra("handQuality")) {
                val preset = com.staros.vr.ui.PerfPresets.of(i.getStringExtra("handQuality") ?: "balanced")
                sys.renderer.settings.msaa = preset.msaa
                sys.renderer.settings.renderScale = preset.renderScale
            }
            if (i.hasExtra("handStyle")) sys.renderer.handStyle = i.getIntExtra("handStyle",4)
        }
    }

    fun build(model: HandModel, pose: String): Array<Vec3> {
        val p = Array(21) { model.restPoint(it) }
        fun fold(base: Int, a: Float, b: Float, c: Float, spread: Float = 0f) {
            val turn = Quat.axisAngle(0f,0f,1f,rad(spread))
            for ((i,angle) in floatArrayOf(a, a+b, a+b+c).withIndex()) {
                val j = base+i
                val v = model.restPoint(j+1)-model.restPoint(j)
                p[j+1] = p[j]+Quat.axisAngle(1f,0f,0f,-rad(angle)).rotate(turn.rotate(v))
            }
        }
        when (pose) {
            "spread" -> {
                fold(5,0f,0f,0f,12f); fold(9,0f,0f,0f,2f)
                fold(13,0f,0f,0f,-6f); fold(17,0f,0f,0f,-16f)
                p[2] = Vec3(-.049f,.034f,-.014f)
                p[3] = Vec3(-.074f,.048f,-.016f)
                p[4] = Vec3(-.094f,.061f,-.014f)
            }
            "point","poke","fist","thumb" -> {
                // Advance the index alone. The palm and thumb are identical to "point".
                if (pose == "poke") fold(5,15f,0f,0f)
                else if (pose != "point") fold(5,80f,98f,56f,-6f)
                fold(9,82f,98f,56f,-1f); fold(13,83f,96f,56f,6f); fold(17,85f,93f,56f,16f)
                if (pose != "thumb") {
                    p[2] = Vec3(-.041f,.037f,-.029f)
                    p[3] = Vec3(-.030f,.054f,-.049f)
                    p[4] = Vec3(-.009f,.062f,-.056f)
                }
            }
            "pinch" -> {
                fold(5,34f,61f,43f)
                fold(9,14f,26f,10f); fold(13,18f,28f,12f); fold(17,21f,30f,14f)
                p[2] = Vec3(-.039f,.043f,-.027f)
                p[3] = Vec3(-.043f,.067f,-.043f)
                p[4] = Vec3(-.039f,.089f,-.053f)
            }
            "relaxed" -> {
                fold(5,11f,12f,7f); fold(9,14f,18f,8f)
                fold(13,17f,21f,12f); fold(17,22f,25f,14f)
            }
        }
        return p
    }
}
