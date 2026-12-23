# APK output collection fix (V5)

The workflow now discovers APKs recursively under `engine/app/build/outputs/apk`, validates each candidate as a ZIP containing `AndroidManifest.xml`, and only then copies it to `dist/`. It prefers a Gradle output whose filename contains `universal`; if Gradle emits a single valid non-split APK under another filename, that valid APK is used as the universal/base APK. Invalid outputs are logged and never copied into `dist/`.

The verifier now prints the actual `unzip -t` diagnostics, file type, and first 32 bytes when a candidate is not a valid APK container. Signature verification remains mandatory.
