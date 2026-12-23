# PayLens iOS • 1.0.0 development build

- SwiftUI, AVFoundation, Vision, Core Image, Thai AVSpeech. Local calculator, QR generation, records, camera preferences, automatic zoom and text crop/rotation. No backend payment API.
- Git branch ios-native; workflow run 51333328864. Android main and its local changes remain untouched.
- macOS build queued, no tested IPA yet. Windows watcher downloads the artifact to ios/dist/PayLens-iOS-1.0.0-unsigned.ipa on success and writes ios/build-status.txt. If compilation fails, inspect the workflow logs and fix before distributing.
- IPA is unsigned and requires regular Apple signing through Sideloadly/AltStore. No signing credentials are embedded. Hardware validation is still required for camera/rotation/Thai voice availability, OCR and all supported slip layouts. Receipt image data does not confirm bank settlement.
