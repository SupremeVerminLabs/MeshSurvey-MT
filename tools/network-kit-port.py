# Copies the kit's three JVM tests into the app's desktop test source set with only mechanical changes:
# each main() gets its own name, and kit-relative paths go through kitDir() / the build directory.
# NetworkKitTest repeats this transform and fails if the copies drift from the kit.
import sys, pathlib
kit, out = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
names = {"Parity": "kitParity", "BridgeCheck": "kitBridgeCheck", "Render": "kitRender"}
for f, fn in names.items():
    s = (kit / "tests" / (f + ".kt")).read_text()
    s = s.replace("fun main()", "fun " + fn + "()")
    s = s.replace('File("reference/', 'File(kitDir(),"reference/').replace('File("proof")', 'File(kitProof())').replace('File("proof/', 'File(kitProof(),"')
    (out / ("Kit" + f + ".kt")).write_text(s)
