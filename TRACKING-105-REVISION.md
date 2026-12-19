# Star OS 1.0.105 revision, Android version code 107

## Reproduction

Use the same InteractionReplay and MotionReplay input trajectories against builds 103 (ee08a5d), 104 (a88e7f4), the original 105 (7636cc4) and this revision. The comparisons are local synthetic measurements. They cannot establish camera-to-display latency on a phone.

| Scenario | 103 | 104 | Original 105 | Revision |
|---|---:|---:|---:|---:|
| Press edges on a brief 280 ms curl | 0 | 1 | 0 | 0 |
| Press edges after 140 ms closed and then no new result | 0 | 1 | 0 | 0 |
| Press edges on one erroneous pinch sample | 1 | 1 | 0 | 0 |
| Press edges on one intended flick | 2 | 2 | 1 | 1 |
| Rapid motion, mean absolute horizontal wrist error (mm) | 44.11 | 42.55 | 17.84 | 17.84 |
| Rapid motion, opacity changes over 0.35 | 2 | 0 | 0 | 0 |
| Largest step on lost30 trajectory (mm) | 322.39 | 338.19 | 98.75 | 98.75 |

Rapid motion uses 30 Hz landmarks with 50 ms delay, 60 Hz rendering and 19 deliberate misses. Its position metric excludes the gaps and early recovery. The separate lost30 test covers recovery. Requiring two measured samples adds a confirmation interval to pinching, typically 33 ms at 30 Hz and up to 100 ms at 10 Hz in these trials. Ten of ten deliberate pinches released correctly at each of 10, 15, 20, 25 and 30 Hz.

## Android tests

Run testDebugUnitTest, testReleaseUnitTest and lintDebug, then install the debug APK on a disposable Android emulator. With camera permission granted, use tools/qa_hands_105.ps1 with -Serial, -Photos (MediaPipe pointing_up.jpg and right_hands.jpg), -Rate 30 and -Response 0. Repeat with -CPU -Rate 15 -Response 1, then run the UI sequence with -Response 2. The debug harness uses the real input router and Android views. Its gesture inputs are scripted.

For the edge stress test, set lookYaw and lookPitch to 0, handCeiling to 15, then replay pointing_up.jpg with feedCase rapid, feedScale 0.83, feedY 0.5 and feedMs 5400 at feedX 0.29, 0.265 and 0.245 in sequence. The GPU run uses a moving photo converted to YUV and the Android MediaPipe model. The revision retains the original loss timeouts.

| Near-edge GPU run | Incomplete results | Extra detections | Single-hand identity changes | Longest observed recovery | Sharp opacity changes |
|---|---:|---:|---:|---:|---:|
| Original 105 | 57/244 | 16 | 34 | 237 ms | 1 |
| Revision, before visual changes | 13/245 | 0 | 0 | 205 ms | 0 |
| Revision, final | 12/245 | 0 | 0 | 137 ms | 0 |

In the final edge run all nine gaps recovered. The three median lateral wrist errors relative to the initial detection were 5.88, 7.17 and 8.38 input pixels, compared with 7.77, 8.46 and 8.98 previously. The 30 Hz rapid trial gave 158/158 complete results, median inference 13.88 ms and median lateral error 2.39 pixels. Intentional occlusion produced three gaps with nine incomplete results and a maximum recovery time of 104 ms.

The CPU 15 Hz rapid trial gave 82/82 complete results, median inference 24.67 ms and median error 4.16 pixels. Four isolated losses during blur and three gaps during deliberate occlusion all recovered within 138 ms. Neither CPU nor GPU runs had missing hands or opacity steps in the sampled display data. These checks sample the latest GL state after warm-up once per result. They do not inspect every displayed frame. The identity change counter applies to single-hand runs. The two-hand crossing and reversal tests check identities using labelled landmarks.

All three response profiles delivered the expected button indices [2,2,2,2,2,1,3,2,1,2], one long press, a sustained fist grab, one cancellation, a 267 px scroll, a two-handed resize and eight Arabic key presses. No extra clicks were observed. Tests also cover loss during contact, a rapid reach versus a depth spike, reversal with inconsistent labels and partial thumb occlusion during grasp.

The API 29 x86_64 emulator had an intermittent native allocation crash when starting the graph during graphics initialization. The revision staggers startup on that emulator only. Five subsequent cold starts succeeded. A physical phone is still needed to verify its sensor exposure, thermal behavior, lighting, latency and actual hand motion.
