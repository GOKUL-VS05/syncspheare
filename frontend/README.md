# SyncSphere Frontend

React 19 + Vite + React Router + Axios.

## Run

1. Start the Spring Boot backend on http://localhost:8080.
2. In this folder:

```
npm install
npm run dev
```

Open http://localhost:5173.

Vite proxies `/api` to `http://localhost:8080` (see `vite.config.js`), so no CORS setup is needed in development. To point at a different backend, change the proxy target.

## Structure

- `src/services/api.js` - single Axios instance, attaches the JWT, redirects to login on 401
- `src/services/authService.js`, `fileService.js` - API calls
- `src/hooks` - `useAuth`, `useFiles`
- `src/components` - Navbar, Sidebar, UploadForm, FileCard, FileTable, ProtectedRoute, LoadingSpinner
- `src/pages` - Login, Register, Dashboard, RemoteAccess, RemoteScreen, Clipbox, NotFound

## Backend contract

- `POST /api/auth/login` returns `{ "token": "..." }`
- `GET /api/files` returns an array of files with `fileName`, `fileSize`, `uploadTime` (also accepts `filename`/`name`, `size`, `uploadedAt`)
- Download and delete use the file name: `/api/files/download/{filename}`, `/api/files/delete/{filename}`
- Cross-device features use the native JSON WebSocket at `/ws` (`APP_PUBLIC_WS_URL` configures the advertised address). The client authenticates with an `AUTH` frame, subscribes to authorized `/topic/...` destinations, and sends JSON `SEND` frames to `/app/...` destinations. Open `/clipbox` from the dashboard navigation and join the same room code on the other device. Room data is held in backend memory, with a maximum of 10 devices and 30 clips per room; it expires 30 minutes after the last device leaves. Room codes are shared access, so do not put secrets in a room.
- The Android app registers its manufacturer/model in the dashboard's Connected Devices list while it is connected to a Clipbox room. Set the same backend address in the app; phones on Wi-Fi should use the computer's LAN IP, not `localhost`.
- Remote Access opens a separate window with remote controls and the live phone screen. **Screen mirroring** is also a separate dashboard page for dedicated viewing. Use the Pair device QR to fill the Android backend address and room/session code; the desktop WebSocket URL is detected automatically unless manually overridden. QR pairing codes grant access to the selected room/session; share them only with trusted people.
