package com.staros.vr.input

import com.staros.vr.vr.Quat
import com.staros.vr.vr.Vec3
import kotlin.math.*

/** Render-only. Filter articulation in the palm frame so a turn cannot interpolate
 * opposing knuckles through each other. Only HandInput.step handles interaction. */
internal class DisplayShape {
    private val target = Array(HandMath.COUNT) { Vec3() }
    private val filtered = Array(HandMath.COUNT) { Vec3() }
    private val velocity = Array(HandMath.COUNT) { Vec3() }
    private var rotation = Quat()
    private var shown = Quat()
    private var pending: Quat? = null
    private var time = 0L
    private var initialized = false
    private val local = Vec3()

    private fun similarity(a:Quat,b:Quat) = abs(a.x*b.x + a.y*b.y + a.z*b.z + a.w*b.w).coerceAtMost(1f)

    private fun measure(d:HandPose,cx:Float,cy:Float,cz:Float) {
        val pts=d.points
        val next=HandMath.handTurn(pts)
        val left=pts[5]-pts[0]
        val right=pts[17]-pts[0]
        // A nearly collinear palm cannot tell us which face is facing the camera.
        if (initialized && (next==null || left.cross(right).length()<.00080f)) {
            time=0L
            pending=null
            return
        }
        val turn=next ?: Quat()
        // Require a second observation before trusting a near-instant palm flip.
        if (initialized && similarity(rotation,turn)<.65f &&
            (pending?.let { similarity(it,turn) } ?: 0f)<.86f) {
            pending=turn
            time=0L
            return
        }
        pending=null
        val elapsed=(d.timeNs-time)/1e9f
        val rate=if(time>0L && elapsed in .008f.. .120f) 1f/elapsed else 0f
        time=d.timeNs
        rotation=turn
        if(!initialized) shown=turn
        val inv=turn.conjugate()
        for(i in pts.indices) {
            val p=pts[i]
            local.x=p.x-cx; local.y=p.y-cy; local.z=p.z-cz
            inv.rotate(local,local)
            val old=target[i]
            val v=velocity[i]
            val finger=i>0 && i%4!=1
            val f=if(finger) rate else 0f
            v.x=(local.x-old.x)*f; v.y=(local.y-old.y)*f; v.z=(local.z-old.z)*f
            old.set(local)
            if(!initialized) filtered[i].set(local)
        }
        initialized=true
    }

    fun draw(d:HandPose, centre:Vec3, cx:Float,cy:Float,cz:Float, dt:Float, now:Long,
             rejoining:Boolean, contact:Boolean, out:Array<Vec3>) {
        if (!initialized || d.reliable) measure(d,cx,cy,cz)
        val angle=2f*acos(similarity(shown,rotation))
        val tau=if(rejoining) .045f else .046f-.029f*(angle/.32f).coerceAtMost(1f)
        if (angle>.0001f) shown=shown.slerp(rotation,minOf(1f-exp(-dt/tau),20f*dt/angle))
        else shown=rotation

        val age=if (time>0L && !rejoining && !contact) (now-time)/1e9f else 0f

        for(i in out.indices) {
            val current=filtered[i]
            val goal=target[i]
            val v=velocity[i]
            val dx=goal.x-current.x; val dy=goal.y-current.y; val dz=goal.z-current.z
            val err=sqrt(dx*dx+dy*dy+dz*dz)
            val joint=when { i==0 || i%4==1 -> .85f; i%4==0 -> 1.2f; else -> 1f }
            val gain=((err-.0015f)*joint/.014f).coerceIn(0f,1f)
            val smooth=if(rejoining) .035f else .055f-(if(contact) .047f else .032f)*gain
            var k=1f-exp(-dt/smooth)
            var lead=0f
            if (age>0f && now-time<HandInput.INPUT_NS) {
                val speed=v.length()
                if (speed>.05f && speed<1.8f) {
                    val weight=((speed-.05f)/.16f).coerceIn(0f,1f)
                    // Bounded target relative to the measured joint. A repeat
                    // approaches that target, never adding to a previous lead.
                    val travel=minOf(.012f,age*speed*weight)
                    val forward=(dx*v.x+dy*v.y+dz*v.z)/speed
                    if (forward+travel>0f) {
                        // Limit the first step so the following redraws can move
                        // toward the same target without overshooting and recoiling.
                        val step=(speed*1.6f+.46f)*dt
                        k=minOf(1f-exp(-dt/(smooth*.74f)),step/(forward+travel))
                    }
                    lead=k*travel/speed
                }
            }
            current.x+=dx*k+v.x*lead
            current.y+=dy*k+v.y*lead
            current.z+=dz*k+v.z*lead
            val p=shown.rotate(current,out[i])
            p.x+=centre.x; p.y+=centre.y; p.z+=centre.z
        }
    }

    fun interrupt() { time=0L; pending=null }
    fun reset() { interrupt(); initialized=false }
}
