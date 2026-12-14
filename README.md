# SyncSphere

SyncSphere is a file sharing and device pairing project with a React/Electron frontend, Spring Boot backend, and Android client.

## Backend setup
The backend uses MySQL. Create a database named `syncsphere`, then configure the database credentials before starting the server. Set up the persistent Windows JWT signing key below once.

```powershell
$env:DB_URL = "jdbc:mysql://127.0.0.1:3306/syncsphere?useSSL=false&serverTimezone=UTC"
$env:DB_USERNAME = "root"
$env:DB_PASSWORD = "<your MySQL password>"
Set-Location D:\PROJECT\backend
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run
```

The datasource settings are shared by all Spring Boot services through
`spring.datasource.*`; credentials are read from environment variables and are
not stored in the source tree. Set these variables in the same PowerShell
window used to run Maven. Flyway creates the tables on an empty database and
Hibernate validates the schema at startup. Existing databases are baselined by
Flyway. Keep `useSSL=false` only for a database on the same machine; use a
TLS-enabled connection URL for remote MySQL.

The API listens on `http://localhost:8080`.

For internet access, put the backend behind HTTPS and WebSocket reverse proxying. A minimal Nginx setup is:

```nginx
location /api/ { proxy_pass http://127.0.0.1:8080/api/; proxy_set_header Host $host; proxy_set_header X-Forwarded-Proto https; }
location /ws { proxy_pass http://127.0.0.1:8080/ws; proxy_http_version 1.1; proxy_set_header Upgrade $http_upgrade; proxy_set_header Connection "upgrade"; proxy_set_header Host $host; }
```

Then set `APP_PUBLIC_WS_URL=wss://your-domain.example/ws` and
`APP_ALLOWED_ORIGINS=https://your-domain.example`. Open TCP 443 publicly; keep
port 8080 private. Configure TURN with short-lived credentials rather than a
permanent username/password in the APK or frontend bundle.

All desktop WebSocket features—including pairing, Remote Access, Clipbox, and the WebSocket test page—automatically ask the backend for a phone-reachable WebSocket URL. When no override is configured, the backend selects a private IPv4 address from the host network interfaces. For a public domain, reverse proxy, or a machine with multiple network interfaces, set `APP_PUBLIC_WS_URL` (for example, `wss://sync.example.com/ws`).

Native JSON WebSocket connections at `/ws` require a valid account or
paired-device bearer token. Clients authenticate with an `AUTH` frame, then
subscribe to authorized destinations and send feature messages as JSON frames.
Room subscriptions are checked against the paired account. For a cross-origin
frontend, set `APP_ALLOWED_ORIGINS` to the exact allowed browser origins
separated by `|`, for example
`https://sync.example.com|https://www.sync.example.com`. Do not use `*` for
public deployments.

On Windows, `JWT_SECRET` must be available every time the backend starts. To create and persist a strong secret once for your Windows user without printing it or adding it to the repository, run this in PowerShell:

```powershell
$bytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
[Environment]::SetEnvironmentVariable("JWT_SECRET", [Convert]::ToBase64String($bytes), "User")
```

Restart VS Code after setting a user-level variable so its integrated terminals inherit it. Keep the database username and password configured in the PowerShell window used to run the backend.

## Frontend setup

```powershell
cd frontend
npm install
npm run dev
```

The Vite server listens on `http://localhost:5173` and proxies `/api` requests to the backend. To run the Electron client during development, use `npm run electron:dev`. For security, desktop pairing is session-only: a fresh app session or logout requires a new Android QR/code pairing before paired features unlock. Browser login uses an HttpOnly JWT cookie; the JWT is not stored in localStorage. API-changing requests use the XSRF-TOKEN cookie/header pair.

To build the standalone Windows Electron app folder, run `npm install` after
cloning and then `npm run electron:build`. The packaged app is written to
`frontend\\release\\win-unpacked`. When it loads the local UI, set
`SYNCSPHERE_API_URL` to the deployed API base URL ending in `/api`; alternatively,
set `SYNCSPHERE_URL` to the hosted frontend URL. The app does not include the
Spring backend or MySQL. Use the hosted frontend URL when possible; a local
Electron UI calling a remote API also needs the backend CORS allow-list
configured for the Electron `null` origin.

## IDE project sync

After changing `backend/pom.xml`, reload the Maven project in VS Code. After changing Android Gradle files, reload the Android Gradle project or use **Sync Project with Gradle Files** in Android Studio. An IDE warning that a Java file is not on the classpath can indicate a stale project model; verify Android compilation from the project root with `.\android\gradlew.bat -p android :app:compileDebugJavaWithJavac`.

## Android

Open the `android` directory in Android Studio and run the app on a device or emulator. Android currently has no sign-in screen. Pair directly using the desktop's one-time QR or 8-digit fallback code; the backend links the phone to the desktop account that created the challenge. The QR/code expire after five minutes and can be used once. Paired-device credentials expire after 30 days and are revoked immediately when the device is unpaired. Phones paired before this expiry requirement was introduced must be paired again after upgrading the backend. The QR supplies the desktop's detected WebSocket address, which Android uses for pairing. For the fallback code, enter the desktop server address shown below the QR. Android cannot infer a desktop's new DHCP address automatically; after that address changes, tap **Pair a new device** on the paired Android device and scan a fresh desktop pairing QR. A QR for the same account updates the saved server address; a QR for a different account prompts before unlinking the current pairing and switching accounts. Android stores pairing credentials for connection approval and the peer-to-peer signaling room. Use **Disconnect and unpair** on Android or **Unlink** on desktop to remove the pairing; an unpaired device can then be paired to another account. Debug builds allow cleartext connections for local development; release builds require HTTPS/WSS endpoints.

After pairing, the first session is established automatically on both devices and the Android Pair device page lists desktop installations linked to the account, not other Android phones. Each desktop row shows **Connected**, **Paired · Not connected**, or **Paired · Offline**; presence expires if the desktop stops sending heartbeats. Desktops appear after running the updated desktop app while signed in. Later sessions can be started with **Connect** on a specific online desktop row; the other device must approve the request. **Pair a new device** opens the QR scanner for a desktop pairing QR. When connected, swipe left or right across a feature page to move between Pair device, Remote Access, Screen Mirroring, Clipbox, and Files; the feature tabs remain available for direct navigation. Remote Access and Clipbox reuse the pairing. The Android **Files** tab uses the pairing room for direct transfers. The Remote Access button opens a separate window with remote controls and the live phone screen. **Screen Mirroring** is also available as a separate dashboard page for dedicated viewing. Automatic first connection does not start screen sharing: Android still requires an explicit action and screen-capture approval; the SyncSphere accessibility service is also required for control, and remote-control consent starts enabled but can be turned off. Stopping a desktop session ends screen sharing on the phone.

File transfers use a WebRTC DataChannel between paired devices and are limited to 5,000,000,000 bytes (5 GB) per file. The backend relays only WebRTC offer/answer signaling; file contents are not uploaded or retained by SyncSphere. WebRTC encrypts DataChannel traffic with DTLS. On the desktop, choose a paired phone under **Direct file transfer**. On Android, open **Files** and choose a file to send to the desktop. The sending screen has a **Cancel transfer** button while sending. Received files are saved to `Downloads/SyncSphere`; the Android app posts a completion notification and Electron saves desktop downloads there with a notification. Both devices must be online at the same time. STUN is used by default; configure TURN below if the devices cannot establish a direct connection through their networks. This replaces the former server-backed file list—there is no cloud file storage or offline delivery.

For Android Remote Access across different networks, configure TURN when building the app. STUN remains enabled and is tried first; TURN is used when a direct WebRTC path cannot be established. Keep these values outside the repository by placing them in the user Gradle properties file (`%USERPROFILE%\\.gradle\\gradle.properties`) or by passing them to Gradle:

```properties
TURN_URL=turns:turn.example.com:5349?transport=tcp
TURN_USERNAME=<short-lived TURN username>
TURN_CREDENTIAL=<short-lived TURN credential>
BACKEND_WS_URL=wss://sync.example.com/ws
```

The equivalent environment variables are `SYNCSPHERE_TURN_URL`, `SYNCSPHERE_TURN_USERNAME`, `SYNCSPHERE_TURN_CREDENTIAL`, and `SYNCSPHERE_BACKEND_WS_URL`. Build with `android\\gradlew.bat :app:assembleDebug`; do not commit TURN credentials. The TURN server only relays WebRTC media/data; the Android WebSocket signaling URL must still be reachable separately. Static TURN credentials compiled into a public frontend or APK can be extracted; use short-lived credentials for a public service.

For the desktop WebRTC peer, set the same TURN values in `frontend\\.env` as `VITE_TURN_URL`, `VITE_TURN_USERNAME`, and `VITE_TURN_CREDENTIAL`, then rebuild the frontend. For devices on different networks, also set `APP_PUBLIC_WS_URL` to a public `wss://` endpoint and expose both the API and `/ws` through the reverse proxy. A private LAN URL such as `ws://192.168.x.x:8080/ws` cannot work across the internet.
#   s y n c s p h e a r e  
 #   s y n c s p h e a r e  
 