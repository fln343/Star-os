# Star OS 1.0.105 • hand system
Local work is tracked against GitHub Actions build 103 (ee08a5d) and 104 (a88e7f4). Keep interaction facts separate from render-only estimates. No new OS features.

- [x] 1. Compare both builds and run identical regression sequences. Establish baseline and test tools.
- [x] 2. Guard press, touch, release, cancel, drag, resize and gesture arbitration against stale or ambiguous input.
- [x] 3. Investigate camera delivery, cadence, blur and detector state. Improve confidence, identity and fast-motion continuity. 433/433 tests passed. 57 two-hand frames replayed on Android with 114 accepted observations.
- [x] 4. Quantify pose accuracy, filtering, prediction bounds, latency and loss recovery. Verify CPU fallback and resource budgets. 439/439 tests passed. Checked GPU and CPU on the emulator, with real Android view callbacks.
- [x] 5. Improved the mesh, skinning and neutral materials. Inspected actual emulator frames. 446 tests passed.
- [x] 6. Tuned three response presets, hover and release. Confirmed 452 JVM tests, 15/15 Android button clicks and 24/24 Arabic letters. Inspected both eye views of the settings and library.
- [x] 7. Re-ran version replay, Android view, optical, stereo and regression checks. 452 debug and 449 release tests passed. See REGRESSION-105.md.
- [x] 8. Built and signed 1.0.105 locally. Checked the APK, three cold starts and two long dual-controller traces. Final counts were 454 debug and 451 release tests.

Source checkpoints are stored in local git. See RELEASE-105.md for the exact package and remaining hardware checks.
