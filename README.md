# MyVPN

A simple local Android VPN app (no remote server) that filters traffic on-device using the Android `VpnService` API.

## Features
- On-device VPN (traffic handled locally)
- App-based rules and blocklist
- Foreground service with notification

## Build

### On-device (Buddy)
This project was built using the on-phone Android toolchain (`build-apk.sh`).

### Gradle (for F-Droid / standard builds)
```bash
./gradlew assembleRelease
```

Requires Android SDK / build-tools and JDK 17+.

## License
MIT - see [LICENSE](LICENSE).
