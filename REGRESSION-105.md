# Input and tracking investigation

## Baseline

The GitHub Actions push runs [103](https://github.com/fln343/Star-os/actions/runs/50381158591) and [104](https://github.com/fln343/Star-os/actions/runs/50386148248) built ee08a5d and a88e7f4. Both actual commits compiled and passed their original Gradle JVM suites (401 and 409 tests respectively). A 104 debug APK launched in an x86-64 emulator. Reproducible pointer replay lives in InteractionReplay.kt and tools/replay_versions.py. The 103 adapter injects a deterministic clock, surface query, pointers and result list, without replacing the gesture code.

## Regression confirmed at the input boundary

* The wait for a fist fell from 350 to 240 ms. A 280 ms bend produced zero presses on 103 and one on 104. With only 140 ms of observed bend followed by 180 ms without fresh data, repeated renders produced a press only in 104.
* Grip hysteresis stays closed on an extended index with curled siblings. The flick code can emit a tap, then the shortened timer starts a grab. Extending the index once from a short curl produced one event on 103 and two on 104.
* Pinch thresholds, push distance, camera FPS and the MediaPipe settings did not change between these builds. Both accepted a single bad pinch, split a sustained pinch after one erroneous open result, initiated touch from an extrapolated fingertip and accepted pinch on the first frame back. These are inherited problems. The replay counts pointer events. Actual Android actions depend on hit testing and focus.
* Both called the gesture step with extrapolated rendering points on repeated render frames, advancing timers even with no new measurement. On loss, InputRouter sent ACTION_UP for a captured press and could complete a click or trash drop. A tracker reset also left the prediction and gesture histories alive on the render thread.
* The 104 identity matcher caps distance at 14 cm. On larger displacements it chooses by label alone, and simultaneous weak labels or a reversal can seed a second track. The resolver rejects very distant or malformed detections but lacks graded pose-quality checks. No raw hand-presence probability is exposed on a returned 21-point list. Handedness probability describes left/right only.
* In a 30 Hz sinusoid with 50 ms capture delay and 19 forced misses, mean absolute wrist error during scored tracking was 44.11 mm on 103 and 42.55 mm on 104. The scripted ±2 mm rest disturbance gave mean deviation of 1.09 and 0.58 mm respectively. Opacity jumps above 0.35 after warm-up fell from two to zero. Keep 104's rest-noise attenuation, crossing support, interrupted-grip continuity, non-stretch skinning and opacity ramp. These are test signals, not physical camera or headset measurements.
* The camera already used acquireLatestImage, one replaceable pending YUV buffer, a dedicated GPU/CPU worker and VIDEO mode. No detector reset was found on a normal empty inference. The original code did promote every GPU exception to permanent CPU fallback and recreated pose history on orientation/source changes. Camera2 requested maximum FPS without monitoring exposure. Queue, thermal and capture age must be measured independently from display alpha.

## Checkpoint 2

All 417 debug JVM tests passed. The ten negative replay sequences produced zero starts. The sustained pinch with a one-frame false opening produced one press, and deliberate push, flick, touch and grab produced one start each. Five 10-second runs at 10, 15, 20, 25 and 30 Hz produced 50 downs and 50 ups for 50 deliberate pinches. First observed pinch-to-press requires a second distinct sample, so the added delay is approximately one camera interval. A full grab from open activated in 360 ms on a 20 ms test clock, matching 103. A tightly closed fist already present at initial acquisition requires 300 ms of fresh evidence to support 104's existing object-grab test.

## Checkpoint 3

* The virtual rear camera on Android 10 advertised 30 FPS. Camera traces show a 33.33 ms sensor frame duration. The automatic performance preset had actually selected 15 Hz tracking despite the settings picker always highlighting 30. Correct the selected index and respect the chosen ceiling. Avoid burst catch-up and tolerate uneven delivery. A 30 Hz trace with ±3.5 ms of alternating timestamp error delivered all 150 test frames. The 60 Hz trace delivered 60/120 at the 30 Hz limit.
* Camera2 reports frame interval, exposure, ISO and optional midpoint timestamps. Apply a small supported automatic exposure bias only after repeated rapid movement with sufficient light, reverting in low light or if shutter duration does not respond. No manual ISO, shutter or ARCore request changes. The emulator confirmed exposure telemetry. Only the policy and metadata matching were tested for adjustment, so shortening real motion blur still needs a phone.
* Frame age, YUV plane sizes and acquisition order are validated. A single inference exception no longer removes GPU acceleration. Scene, pose and diagnostic exceptions never demote it. CPU is still selected at initialization failure or after two consecutive inference faults. The app retains the landmarker between misses. Source changes clear the render and interaction history.
* An early filter regressed on a two-hand VIDEO replay. The model's metric distance between the index and little finger bases contracted below 24 mm despite clearly separate image landmarks. Cross-checking both measurements rescued the hands. The rerun produced 114 detections, no rejections in 57 frames at fixed placement. At an image edge raw offscreen estimates can intentionally be suppressed. The two hands in this test photo are both right hands, so that clip tests continuity and multiplicity, not biological identity.
* The worker now separates the model's handedness vote from visibility, image coverage, joint distances and temporal plausibility. Require 0.72 to acquire, keep a moving palm down to 0.40 for at most 180 ms with the last good finger shape, and require at least 0.84 for interaction. These are heuristic quality scores. Per-side gap counters and a sequence number prevent a missed sample between two draws from completing a gesture.
* The ordinary 600 ms disappearance bound and held/overlap grace periods did not increase. A lone detection no longer grows into a solid hand during missing frames. Fade curves and the render-only lead stay independent of the press state. Model and camera logs are distinct from the controlled landmark replays. No physical exposure or user comfort result is implied.

## Checkpoint 4

Movement replays use the same stimulus and comparable UI clocks. For the sinusoid, camera timestamps precede display by 50 ms. The scoring excludes missing input and the first 140–155 ms of rejoining. The additional paths in MotionReplay include gaps and recovery. All distances below are millimetres.

| Controlled measurement | 103 | 104 | 105 |
| --- | ---: | ---: | ---: |
| Sinusoid mean absolute error | 44.11 | 42.55 | 17.84 |
| Sinusoid p95 | 86.40 | 80.58 | 33.50 |
| Rest with ±2 mm alternating disturbance | 1.089 | 0.577 | 0.407 |
| Noisy depth at rest | 0.924 | 0.924 | 0.802 |
| Noisy moving depth | 29.94 | 29.94 | 11.49 |
| Pinch-induced pointer drift at 45 cm with palm fixed, 30 Hz | 20.01 | 20.01 | 0 |
| 30 Hz mixed motion with dropped samples | 89.91 | 86.40 | 62.35 |
| Instant reversal every 300 ms, 30 Hz | 42.42 | 33.15 | 36.61 |
| Instant reversal every 300 ms, 15 Hz | 77.71 | 65.61 | 66.86 |

There is a trade-off on discontinuous reversals. Limiting frame-to-frame corrections at 60 Hz reduced the largest single step in the 30 Hz reversal trace from 168 mm (104) to 99 mm. This costs about 3.5 mm in mean reversal error compared with 104. All twelve additional mean position errors beat 103 in the controlled runs. Nothing here establishes human comfort. The lead uses a coherent acceleration trend and freezes at 80 ms or a travel budget of at most 90 mm. It never reaches the router. Selection uses aim before closing. While held, relative palm movement carries that ray so the pinch itself cannot scroll a page. Physical pinch position still controls two-hand resizing and 3D contact.

During an Android replay, masking the top of an extended index changed the estimated gap from 84.8 to 26.2 mm within 34 ms, followed by several apparent pinches. A simple two-frame gesture filter still pressed 2–3 times per clip. Checking the simultaneous discontinuity of index reach, separation, curled siblings and depth stopped these false activations. This can require reopening after an unusually fast, ambiguous close from a point. A subsequent gradual pinch triggers once in the recorded-sequence regression.

Replaying the cover case three times each at GPU 30, CPU 30 and CPU 15 resulted in 27/27 recovered gaps, no observed press, tap, extra hand or blank hand sample and no sampled opacity steps above 0.35. Longest loss to first returned observation was 136.72 ms. These use the real MediaPipe model on generated 640×480 YUV from static MediaPipe test photos, using an artificial mask and deterministic trajectory. GL samples are taken once per result. The three full masks per clip deliberately hide the entire photo for about 100 ms. This is not a live camera test.

Android view integration ran the recognizer and router against a test panel with ordinary Buttons and a ScrollView, plus the real Arabic keyboard. Five pinches made five clicks. A scroll moved 267 logical px without activating a button. A press lost over another button was cancelled. Two hands expanded the test panel from 1.50 to 2.74 m and eight distinct key presses inserted سلامسلام. The test isolates the panel under test and checks the actual click and text callbacks.

Two immediate post-install launches on the x86-64 Android 10 emulator hit a native allocator fault during startup, one in the MediaPipe GPU thread, another in the Android runtime on the hand worker. GPU causality is unproven. A worker-only startup marker lets the next launch select CPU after an interrupted GPU startup. This was observed in the log and the CPU session passed the UI tests. Delayed cold launches and a separate GPU run are checked again before delivery. No driver-level fix is claimed.

Reproduce JVM tests using the normal project toolchain and Gradle testDebugUnitTest. For the optical bench, first complete onboarding on a disposable emulator with a debug APK and enable hands. Run tools/qa_hands_105.ps1 with -Serial, -Photos (folder containing MediaPipe's pointing_up.jpg and right_hands.jpg), -Rate and optionally -CPU. Debug broadcasts and artificial inputs are absent from the release build.

## Checkpoint 5

A new 10,590 vertex mesh bakes in the finger pads, joint contours, thumb web and palm arch. The surface is a single closed component with every edge used twice. Offline topology weighting replaces runtime diffusion. The renderer corrects hinge volume, clamps segment length and angle, distributes remaining tip error along the chain, and translates the fitted hand at direct contact. Feedback brightness no longer keeps a lost hand visible. Low power mode softens grazing edges, although its reduced resolution still shows some stair steps.

Across seven stored MediaPipe photo poses, the mean of each mesh's 99th percentile absolute edge length change was 2.90, 2.52 and 1.57 mm for 103, 104 and 105. Average index joint mismatch before contact alignment was 0, 1.67 and 0.64 mm. Unconstrained 103 follows the raw skeleton exactly but stretches edges by up to 23.54 mm. With touch alignment, all 105 index joints were within 0.1 mm of their input locations. These are CPU rig comparisons via tools/replay_skin.py. They exclude the separate shader rest-shape offsets in 103/104 and do not measure real-world tracking precision.

Visual checks used rendered stereo frames on an Android 10 emulator in Palace, Cinema and Forest. Inspected open hands, individual folds, spread, pointing, pinching, fist, thumb, wrist rotation, both sides, shadow and solid, battery through quality profiles. An abrupt transition from two hands to a single turned wrist exposed a side mismatch at 130 degrees. Decaying the influence of the previous knuckle axis with distance and requiring concurrent observations to declare overlap fixed it on 25 angle/rate combinations and the emulator. Longest edge in a synthetic fist decreased from 16.13 mm during iteration to 8.43 mm. Test poses are diagnostic inputs, not camera footage.

## Gameplay continuity

The streaming path previously read the newest detector list independently and fell back to the gamepad as soon as a hand was absent. It now uses the display pose for the controller transform. Active grip ownership survives a short gap, while trigger authority is removed on missed or stale input and cannot rearm until an observed release. Both the controller position and orientation ease to the fallback after genuine loss. Missing or recovering hands cannot begin a new robot-scene grab or generate a high-speed impact from the recovery correction. 449 tests passed including the sword, grip, controller transition and re-entry tests. An 840 ms simulated gap in an established grip preserved full opacity. No live SteamVR server, headset or physical trigger was used.

## Checkpoint 6

Comfortable is the default. Balanced and Responsive shorten preparation, rearm, approach and pointing dwell without permitting single-sample presses. Across 10, 15, 20, 25 and 30 Hz synthetic sequences all three profiles preserved 150/150 intended clicks and releases in total without extra activations on single-frame noise. A settled pinch still needs two measurements, typically 33 ms apart at 30 Hz and 100 ms at 10 Hz. The pointer distinguishes hover, hold and drag. An intentional UI release can show confirmation. Cancelling a gesture does not produce the same confirmation.

Each profile passed the Android view test above, including eight Arabic letters and no unintended clicks. A separate stereo check found Android 10 emulator HWUI could keep presenting the initial home panel even after the underlying views had changed. On ranchu and goldfish API 29 the panel uses the software canvas. Both eyes then showed the settings followed by the library, with 50 surface updates for 64 view draws during the run. Physical phones retain the hardware path.

## Checkpoint 7

The final version comparison repeated the 17.84 mm fast-motion mean absolute error with 33.50 mm p95, 19 missing inputs and zero blank renders, large alpha changes or spurious edges. See tools/replay_versions.py. The filtered synthetic trace is in model space. It is independent of camera calibration.

Final emulator run of tools/qa_hands_105.ps1 with GPU and a 30 Hz ceiling follows. A result can be incomplete when masked. Sampling starts after acquisition. A frame dropped before a result is different from a tracked hand vanishing. The benchmark samples the display state at most once per detector result.

| Input | Results | Incomplete | Results sampled in GL | Missing / alpha steps | Median image error, px |
|---|---:|---:|---:|---:|---:|
| Still | 131 | 0 | 122 | 0 / 0 | 2.05 |
| Rapid | 153 | 0 | 143 | 0 / 0 | 2.49 |
| Reversal | 158 | 0 | 146 | 0 / 0 | 3.70 |
| Blur | 158 | 0 | 146 | 0 / 0 | 4.73 |
| Rotate | 157 | 0 | 145 | 0 / 0 | unavailable |
| Occlusion | 157 | 9 | 145 | 0 / 0 | 1.83 |
| Pair | 155 | 0 | 143 | 0 / 0 | unavailable |

All 3 full interruptions recovered, longest 106.59 ms. No observed side swaps or presses. 7 submitted frames in still and 1 in pair lacked results. The ceiling reduced to 25 Hz in still. 452 debug and 449 release unit tests passed with zero skips. Lint debug found zero errors and 35 warnings. These are different build variants of substantially the same tests.

Still required on phones with a viewer are low light and rolling shutter, side exits, crossing at depth, real grip fatigue and rapid repeated taps, arbitrary skin tones, handheld thermal soak, GPU driver recovery, live ARCore coexistence, live streaming, battery and end-to-end motion-to-photon measurement. Complete camera loss must fade. Input is disarmed during unreliable intervals. No model can recover hidden finger intent from an occluded camera.
