# Star OS 1.0.105

للتثبيت على الجوال حمّل [StarOS.apk من صفحة الإصدارات](https://github.com/fln343/Star-os/releases/latest) وتحقّق من رقم الإصدار. الحزمة المخصصة للهواتف مبنية على GitHub لمعالجات ARM. اسم الملف والبصمة أدناه يخصّان نسخة التحقق المحلية التي تشمل المحاكي. فعّل تتبّع اليد في إعدادات التحكم وابدأ بوضع «مريح». لا تحذف بياناتك إذا رفض أندرويد التحديث. تأكد أولًا من توقيع النسخة الموجودة على الجهاز.

## ما تغيّر

- كان زمن اعتماد القبضة في 104 أقصر من 103، وكان تكرار عرض نفس الإطار يقدّم مؤقّت الإيماءة. رجع زمن القبضة العادية إلى 350 ملّي ثانية، وصار الاعتماد على قياسات مستقلة.
- لتحديد عنصر، وجّه يدك ثم قرّب الإبهام والسبابة وافتحهما. للتمرير، استمر في القرص وحرّك الكف. للكتابة عن قرب، اقترب من أمام المفتاح ثم اسحب إصبعك قبل الحرف التالي.
- انفصل تنعيم العرض والتنبؤ بالحركة عن إنشاء الضغطات. أثناء الحجب القصير يحافظ النظام على شكل اليد ويتوقع انتقالها ضمن حد زمني ومكاني. عند عودة القياسات يخفّف قفزة الموضع. إذا استمر الفقد تتلاشى اليد.
- في مسار البث يظل الإمساك القائم خلال الانقطاع القصير. يتوقف أمر الزناد عند فقد القياس، ويحتاج إفلاتًا مرصودًا وضغطة جديدة. لا يستطيع التنبؤ أن يبدأ ضغطة.
- تحدّث شكل اليد الرمادية وأوزان المفاصل، وأضيفت إشارات للمؤشر أثناء الإشارة والضغط والسحب. إعداد الاستجابة يوفّر ثلاثة خيارات.

## حدود الاختبار

النتائج آلية وعلى محاكي أندرويد 10. تشمل صورًا حُرّكت برمجيًا وقياسات يد مسجّلة ومولّدة. لا توجد تجربة بكاميرا جوال حقيقية أو نظارة أو بث SteamVR حي. قد تتأثر النتيجة بالإضاءة وسرعة الغالق وخروج اليد من الصورة. يلزم اختبار على الهاتف قبل اعتماد النسخة للاستخدام العام.

## Local verification package

GitHub Actions builds a separate phone APK named StarOS.apk from the same Android sources and compiles the native bridge for the release. Use the digest on the GitHub release for that download. The table and launch results below describe the universal local test APK.

| Field | Verified value |
|---|---|
| APK | Star-OS-1.0.105.apk |
| App | com.staros.vr, 105, 1.0.105 |
| Build | R8 release, Android 8.0+ (API 26), target 35 |
| ABIs | arm64-v8a, armeabi-v7a, x86_64 |
| Size | 89,660,355 bytes |
| SHA-256 | ae5be63912432c8adcc592d581977178c17313aa38b4ca5355e75a6a73bae781 |
| Certificate SHA-256 | f3b50afe5902f250bc536fb34377ed25df963e3e4e6bad8ed7e954d9ef634bbb |

The project signs this release with its existing publicly checked-in debug key, matching the 104 APK. Treat this as a local test release. That shared key cannot establish publisher identity. No private production key was supplied. The checked-in certificate is used by both builds.

## Verification

- Verified the Android v2 signature with apksigner, alignment with zipalign and package metadata with aapt. Installed the supplied APK using adb install -r on an isolated x86_64 API 29 emulator. All three forced cold launches reached Camera2 and GPU inference. The activity also resumed in the same process with active Camera2 and inference. A memory snapshot at resume showed 106,711 KiB total PSS. The virtual camera had no actual hands.
- The release startup runs used a three-second pause between force-stop and launch. Earlier debug builds had two intermittent native startup crashes on the emulator. The successful runs do not rule out a driver issue. See REGRESSION-105.md.
- After the final controller tests, 454 debug and 451 release JVM tests passed with zero failures or skips. The two builds cover overlapping scenarios. Lint debug before these two extra tests reported 0 errors and 35 warnings.
- DualControllerReplayTest simulates a minute at each of 15 and 30 measurements per second with 60 Hz presentation and 35 ms delay. Alternating and simultaneous loss, changing list order, one continuous grip and a fresh trigger press every three seconds all ran through HandInput and StreamHand after side assignment. Per rate, both hands stayed fully visible in 3,564 scored frames after acquisition. One grip start and 20 trigger starts occurred. Maximum one-frame lateral change was 96.84 mm or less. Separate identity tests exercise detection order, rotation and crossings.
- In the final generated 640×480 rapid-motion GPU clip the median YUV conversion cost was 1.32 ms, inference 14.79 ms, queue 0.21 ms, resolution 0.11 ms, filtering 0.085 ms, skin preparation 0.079 ms and routing 0.138 ms. The two-hand median inference was 22.00 ms. These are individual software measurements. GPU completion, display scanout and motion-to-photon times remain unmeasured.
- See REGRESSION-105.md for the side-by-side source investigation, replay methods, false presses, blur, missed frames, recovery, motion accuracy, deformation, limitations and what to test on phones.

## Build notes

Use JDK 17, Android SDK 35 and the Gradle wrapper. The normal full build needs Rust 1.97.0, the Android Rust targets, cargo-ndk 4.1.2 and NDK 26.1.10909125 as configured in the repository workflow. With GITHUB_RUN_NUMBER unset the version defaults to 105. Gradle fetches and verifies the model on the build machine.

```sh
./gradlew testDebugUnitTest testReleaseUnitTest lintDebug assembleDebug assembleRelease -Pstar.emulator=true
```

Omit the emulator property for an ARM-only build. This local build reused the two unchanged ARM libstar_alvr.so binaries from the signed 104 APK in app/build/generated/alvrJni with the buildAlvr task excluded because the native Rust toolchain was unavailable. Both packaged binaries were compared byte-for-byte by SHA-256 to the corresponding 104 entries. The emulator ABI has no optional ALVR bridge. No claim is made for the native streaming path. The normal source build compiles that bridge.

## Phone acceptance checks

1. With Comfortable selected, perform 20 single taps, a sustained drag over buttons and repeated Arabic text entry. Check for unintended presses and missed releases before comparing the other presets.
2. Move both hands quickly into and out of overlap. Rotate a wrist and briefly cover the fingertips. Repeat in bright and dim rooms. Observe which physical hand retains each pointer.
3. Keep an active grip while changing direction. Cover a hand briefly, then for several seconds. Verify smooth re-entry, release on genuine loss and no reactivation while returning closed. Check the controller state with a live compatible stream.
4. Compare Camera2 with supported ARCore operation, GPU and CPU fallback, pause and resume, memory and temperature over a sustained session. The ARCore implementation was left unchanged.
