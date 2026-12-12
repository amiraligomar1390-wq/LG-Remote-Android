# LG Remote Android (fresh rebuild)

A native Android remote-control starter for LG webOS TVs.

## Build
Open this folder in Android Studio (Giraffe or newer), use JDK 17, then run:
`./gradlew assembleDebug`

If no Gradle wrapper is present, Android Studio can import the project and create/sync the wrapper, or use the included GitHub Actions workflow.

## Pairing
1. The phone and TV must be on the same local Wi-Fi network.
2. Enter the TV's current IP address.
3. Tap CONNECT.
4. Accept the connection request on the TV.
5. The app saves the returned client key for later connections.

## Notes
- Uses webOS SSAP over WebSocket and requests the pointer-input socket for directional keys.
- It tries secure port 3001 first and legacy port 3000 if the secure connection cannot be established.
- The TV's self-signed TLS certificate is accepted to support local pairing. This is a prototype trust policy; production apps should pin the TV certificate/fingerprint.
- Power key support depends on TV firmware and network-input permissions. Wake-from-off generally needs Wake-on-LAN and the TV's MAC address.
- webOS versions and firmware differ. Test on the target TV and use the on-screen status/log for diagnosis.
