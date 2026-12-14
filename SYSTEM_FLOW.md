# SyncSphere system flow

## User flow

```mermaid
flowchart TD
    A[Open SyncSphere] --> B{Have an account?}
    B -- No --> C[Register]
    C --> D[Log in]
    B -- Yes --> D
    D --> E{Android paired?}
    E -- No --> H[Pairing-only panel at top of Dashboard]
    H --> W[Show one QR and one-time code]
    W --> X[Android claims pairing]
    X --> Z[Store paired device token and shared capability]
    E -- Yes --> A1[Dashboard and app features]
    Z --> A1
    A1 --> F[Upload and manage shared files]
    F --> Q[Android uses its paired account token]
    Q --> R[Upload from phone or download shared files]
    A1 --> G[Manage or unlink phone from dashboard panel]
    A1 --> I[Remote access]
    A1 --> Y[Clipbox]
    I --> J[Connect using saved pairing]
    J --> K[Android chooses Screen Share]
    K --> L[Approve screen capture]
    L --> M[WebRTC screen stream]
    M --> T{Remote control wanted?}
    T -- Yes --> U[Enable control on desktop and Android]
    U --> V[Use tap, swipe, keyboard, and system keys]
    Y --> N[Join paired room automatically]
    N --> O[Share text and clipboard across devices]
    F --> P[Log out]
    G --> P
    M --> P
    O --> P
```

## Request and connection flow

```mermaid
flowchart LR
    Browser[React / Electron frontend] -->|REST + JWT| API[Spring Boot API]
    API -->|JPA| DB[(MySQL)]
    Browser -->|Authenticated JSON WebSocket| API
    Phone[Android app] -->|Authenticated JSON WebSocket| API
    API -->|WebRTC offer, answer, ICE| Browser
    API -->|WebRTC offer, answer, ICE| Phone
    Phone -. screen video via WebRTC .-> Browser
```

## Page layout

After login, an account without a paired Android device sees only the pairing panel at the top of the Dashboard. Once paired, the panel remains first on the Dashboard for device management, and signed-in pages use the same responsive shell: a top bar with account actions, a sidebar for Dashboard, Upload, My files, Remote access, and Clipbox, and a page area that fills the remaining space. On narrow screens, the sidebar becomes a menu drawer. The selected route or dashboard section is highlighted, and the dashboard shows the current file count next to My files.

| Page | Route | Main actions |
| --- | --- | --- |
| Login | `/` | Sign in or open registration |
| Register | `/register` | Create an account, then return to login |
| Dashboard | `/dashboard` | Pair or manage Android first, then upload, search, and manage files |
| Remote access | `/remote` | Start a session with the paired Android phone, view screen and send input |
| Clipbox | `/clipbox` | Automatically join the paired room and share clips |

Pairing challenges expire after five minutes and can be claimed once. Completed pairings and Android's account-scoped file token persist until the device is unlinked. File sharing uses the same authenticated `/api/files` endpoints on desktop and Android. Android uploads from its document picker, lists shared files, and saves downloads to the device without a second login.
