# Mans Downloader Pro (Android)

تطبيق تحميل فيديوهات مبني على yt-dlp (مكتبة `youtubedl-android`) و FFmpeg، بواجهة عربية.

## المميزات الحالية
- لصق رابط أو استقباله من زر المشاركة (Share) في أندرويد.
- معاينة الفيديو جوه التطبيق قبل التحميل.
- اختيار الجودة والصيغة.
- تحميل مباشر إلى مجلد التنزيلات في الجهاز (MediaStore).

## البناء
المشروع يُبنى تلقائياً عبر GitHub Actions عند كل تعديل على `main`، والـAPK يظهر في تبويب **Actions** كـArtifact.
وعند إنشاء Tag بشكل `v*` يتم نشر **Release** يحتوي على الـAPK.

بناء يدوي محلي:
```
./gradlew :app:assembleDebug
```
(أو `gradle :app:assembleDebug` مع Gradle 8.7 و JDK 17 و Android SDK 34)

## المعماريات المدعومة
`arm64-v8a` و `armeabi-v7a` فقط (بدون x86/x86_64).
