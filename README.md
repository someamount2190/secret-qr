# Secret QR

Turn a private message into one or more QR code pages you can print or share, and scan them
back into the original text. Encryption is by passphrase. There are no accounts, no servers,
and no network access of any kind. The passphrase is the only secret, and the QR pages reveal
nothing about it or about each other.

> Status: pre-alpha. The crypto and round-trip are covered by tests, but the app has not yet
> been through a full external security review. Treat it as a working prototype.

<p align="center">
  <img src="docs/screenshots/02-compose.png" width="240" alt="Compose a message and passphrase" />
  <img src="docs/screenshots/04-qr-page.png" width="240" alt="Generated encrypted QR page with save and share" />
  <img src="docs/screenshots/05-receive.png" width="240" alt="Receive tab: scan or upload pages" />
</p>

## Why

Sometimes you want to hand someone a secret on paper, or through a channel you do not trust,
without standing up a server or trusting a messaging app. Secret QR encrypts the message on
your device, renders the ciphertext as plain QR images, and lets the other person turn those
images back into text only if they know the shared passphrase. The pages can travel by print,
photo, screenshot, or any app, and they stay opaque the whole way.

## How it works

### Create

1. Enter a passphrase and type your message.
2. The message is encrypted with AES-256-GCM. The key is derived from the passphrase with
   PBKDF2-HMAC-SHA256 (120,000 iterations) using a random per-message salt.
3. The resulting opaque blob is split into a deterministic, numbered set of QR pages and
   rendered as scannable images. Save them to the gallery (Pictures/SecretQR) or share the
   page images through any app.

### Receive

1. Capture every page. Scan with the camera, or upload saved page images from the device
   (several at once). Pages can arrive in any order, and progress shows "page X / Y".
2. Once all pages are in, the encrypted message is held on-device and the app asks for the
   passphrase.
3. Enter the passphrase and decrypt. Decryption runs only at that point. A wrong passphrase
   fails closed because the GCM tag will not authenticate, and the captured pages stay held
   so you can retry.

### Wire format

Each QR page's text is:

```
SQR1: + Base64( [2B pageIdx][2B pageCount][chunk bytes] )
```

The encrypted blob carried across the pages is:

```
[1B version][16B salt][12B GCM IV][ciphertext + 16B GCM tag]
```

Nothing identifying is written into the blob: no passphrase hint, no sender, no metadata.

## Security notes

- Key derivation is PBKDF2, which is strong but only as strong as the passphrase. Use a long,
  unguessable one. There is intentionally no recovery: lose the passphrase, lose the message.
- Derived keys and plaintext byte arrays are zeroed (`fill(0)`) immediately after use.
- The main window sets `FLAG_SECURE`, so decrypted text and secret-bearing QR pages stay out
  of OS screenshots, screen recordings, and the recents thumbnail. Saving and sharing go
  through MediaStore and the system share sheet, which are explicit user actions the flag does
  not block.
- The app performs no networking. Sharing or printing the pages is always an explicit user
  action through the Android share sheet.

## Architecture

```
app/src/main/kotlin/com/secretqr/app/
  MainActivity.kt              Compose host, sets FLAG_SECURE
  crypto/SecretCipher.kt       passphrase AES-256-GCM encrypt and decrypt
  qr/QrPaging.kt               message to QR-page framing plus QR bitmap encode and decode
  qr/QrFiles.kt                save QR images to the gallery and share them as image files
  ui/SecretQrViewModel.kt      create and receive state machine (blob held until passphrase)
  ui/SecretQrScreen.kt         Compose UI
  ui/theme/Theme.kt            terminal-style dark palette
app/src/test/...               JVM unit tests for the cipher
app/src/androidTest/...        end-to-end round-trip tests (device or emulator)
```

Design choices worth calling out:

- No dependency injection framework, no database, and no network layer, because the app has
  no persistence and no remote anything by design. Collaborators are still passed by hand
  where it helps testing: `SecretQrViewModel` takes its `SecretCipher` and IO dispatcher as
  constructor parameters with production defaults.
- The cipher is pure `javax.crypto`, so it unit-tests on the local JVM for fast feedback. The
  QR page framing uses Android's `Base64`, so the full round-trip test runs as an instrumented
  test on a device or emulator.

## Build

Requires the Android SDK (compileSdk 34) and JDK 17. `local.properties` points Gradle at the
SDK and is machine-specific and gitignored.

```
./gradlew assembleDebug          # build the debug APK
./gradlew installDebug           # install on a connected device or emulator
./gradlew testDebugUnitTest      # run the JVM cipher tests
./gradlew connectedAndroidTest   # run the round-trip tests on a device or emulator
```

The debug APK lands at `app/build/outputs/apk/debug/app-debug.apk`.

- minSdk 24, targetSdk 34, compileSdk 34
- Jetpack Compose (Material3), ZXing core for QR encode and decode, and
  `com.journeyapps:zxing-android-embedded` for camera scanning.
- Permissions: camera (scanning only) and, on Android 9 and below, WRITE_EXTERNAL_STORAGE to
  save into the gallery. From Android 10 the scoped MediaStore save needs no permission, and
  picking saved QR images to upload uses the system document picker, which needs no permission.

## Screens

| | |
|---|---|
| ![Create](docs/screenshots/01-create.png) | ![Compose](docs/screenshots/02-compose.png) |
| Create tab: passphrase and message | Message composed, ready to generate |
| ![Generated](docs/screenshots/03-generated.png) | ![QR page](docs/screenshots/04-qr-page.png) |
| Encrypted QR page produced | Save or share the page images |

## License

MIT. See [LICENSE](LICENSE).
