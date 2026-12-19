"""Compare the CPU rig and fitted tip locations on the same measured photo landmarks."""
import os, subprocess, sys, tempfile
from pathlib import Path
root = Path(__file__).resolve().parents[1]
path = Path(sys.argv[1]).resolve() if len(sys.argv)>1 else root
k = path/"app/src/main/java/com/staros/vr"
test = root/"app/src/test/java/com/staros/vr"
cp = os.environ["KOTLIN_CP"]
with tempfile.TemporaryDirectory() as tmp:
    out = Path(tmp)
    raw = (test/"RealHandsTest.kt").read_text(encoding="utf8")
    (out/"RealHandsTest.kt").write_text(raw[:raw.index("    @Test")]+"}\n",encoding="utf8")
    sources = [k/"vr/VrMath.kt",k/"vr/HandModel.kt",k/"input/HandMath.kt",k/"input/OneEuro.kt",
               test/"SkinReplay.kt",out/"RealHandsTest.kt"]
    subprocess.run(["java","-cp",cp,"org.jetbrains.kotlin.cli.jvm.K2JVMCompiler","-no-reflect",
                    "-no-stdlib","-classpath",cp,"-d",str(out),*map(str,sources)],check=True)
    subprocess.run(["java","-cp",str(out)+os.pathsep+cp,"com.staros.vr.SkinReplay",
                    str(path/"app/src/main/assets/handmesh/hand.bin")],check=True)
