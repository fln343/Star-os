"""Run the same landmarks through historical HandInput code without modifying either checkout.
Uses a Kotlin 2 compiler classpath with Kotlin stdlib + dependencies. Set KOTLIN_CP.
For 103, expose a deterministic clock/list input like 104.advance and inject pointer dependencies.
Android GL, MotionEvent dispatch and detection are not part of this particular measurement.
"""
import os, subprocess, tempfile, sys
from pathlib import Path
root=Path(__file__).resolve().parents[1]
k=Path("app/src/main/java/com/staros/vr")
suite=root/"app/src/test/java/com/staros/vr/InteractionReplay.kt"
def run(path):
    src=path/k
    with tempfile.TemporaryDirectory() as tmp:
        out=Path(tmp)
        def get(p): return (src/p).read_text(encoding='utf-8')
        def put(file,text): (out/file).write_text(text,encoding='utf-8')
        h=get("input/HandInput.kt")
        if "internal fun advance(" not in h:
            assert "class HandInput(private val router: InputRouter)" in h
            h=h.replace("class HandInput(private val router: InputRouter)", "class HandInput(leftPointer: Pointer, rightPointer: Pointer,private val touchable: (Vec3,Vec3)->Float?)")
            h=h.replace("router.left","leftPointer").replace("router.right","rightPointer").replace("router.touchable","touchable")
            h=h[:h.index("    fun update(tracker:")]+"""
    fun advance(hands:List<HandPose>,head:Vec3,headQ:Quat,dt:Float,now:Long) {
        val dev:List<HandPose>? = null
        val tracker: Any? = this
""" + h[h.index("        if (hands !== lastHands)"):]
            h=h.replace("SystemClock.uptimeMillis()", "nowNs / 1_000_000L")
        else:
            h=h[:h.index("    fun update(tracker:")]+h[h.index("    private val devTracks"):]
            h="\n".join(l for l in h.splitlines() if "constructor(router: InputRouter)" not in l)
        put("HandInput.kt",h.replace("import android.os.SystemClock",""))
        r=get("input/InputRouter.kt")
        p=get("input/HandTracker.kt")
        put("Types.kt", """package com.staros.vr.input
import com.staros.vr.vr.Vec3
class Panel
"""+r[r.index("class Pointer("):r.index("\n}",r.index("class Pointer("))+2]+"\n"+
            p[p.index("class HandPose("):p.index("\n}",p.index("class HandPose("))+2])
        sources=[str(src/f) for f in ["vr/VrMath.kt","input/OneEuro.kt","input/HandMath.kt","input/HandSides.kt","input/PressEdge.kt","input/HandIntent.kt","input/HandConfidence.kt","input/HandMotion.kt"] if (src/f).is_file()]
        cp=os.environ["KOTLIN_CP"]
        subprocess.run(["java","-cp",cp,"org.jetbrains.kotlin.cli.jvm.K2JVMCompiler","-no-reflect","-no-stdlib","-classpath",cp,"-d",str(out),str(suite),str(suite.with_name("MotionReplay.kt")),*sources,str(out/"Types.kt"),str(out/"HandInput.kt")],check=True)
        subprocess.run(["java","-cp",str(out)+os.pathsep+cp,"com.staros.vr.InteractionReplay"],check=True)
if __name__=="__main__":
    run(Path(sys.argv[1]).resolve() if len(sys.argv)>1 else root)
