import { Routes, Route, Navigate } from "react-router-dom";

import Login from "./pages/Login.jsx";
import HomePage from "./pages/HomePage.jsx";
import Register from "./pages/Register.jsx";
import PairingPage from "./pages/PairingPage.jsx";
import Dashboard from "./pages/Dashboard.jsx";
import WebSocketTest from "./pages/WebSocketTest.jsx";
import NotFound from "./pages/NotFound.jsx";
import RemoteAccess from "./pages/RemoteAccess.jsx";
import RemoteScreen from "./pages/RemoteScreen.jsx";
import RemoteControl from "./pages/RemoteControl.jsx";
import Clipbox from "./pages/Clipbox.jsx";

import ProtectedRoute from "./components/ProtectedRoute.jsx";
import PairedRoute from "./components/PairedRoute.jsx";
import DesktopFileReceiver from "./components/DesktopFileReceiver.jsx";
import DesktopPresence from "./components/DesktopPresence.jsx";

export default function App() {
  return (
    <>
    <Routes>

      {/* Public home and login */}
      <Route path="/" element={<HomePage />} />
      <Route path="/login" element={<Login />} />

      {/* Register */}
      <Route path="/register" element={<Register />} />

      {/* Pairing is required before entering the application */}
      <Route
        path="/pairing"
        element={
          <ProtectedRoute>
            <PairingPage />
          </ProtectedRoute>
        }
      />

      {/* Dashboard */}
      <Route
        path="/dashboard"
        element={
          <ProtectedRoute>
            <PairedRoute><Dashboard /></PairedRoute>
          </ProtectedRoute>
        }
      />

      <Route
        path="/remote"
        element={
          <ProtectedRoute>
            <PairedRoute><RemoteAccess /></PairedRoute>
          </ProtectedRoute>
        }
      />

      <Route
        path="/screen-mirroring"
        element={
          <ProtectedRoute>
            <PairedRoute><RemoteScreen /></PairedRoute>
          </ProtectedRoute>
        }
      />

      <Route
        path="/remote/control"
        element={
          <ProtectedRoute>
            <PairedRoute><RemoteControl /></PairedRoute>
          </ProtectedRoute>
        }
      />

      <Route
        path="/remote/screen"
        element={
          <ProtectedRoute>
            <PairedRoute><Navigate to="/screen-mirroring" replace /></PairedRoute>
          </ProtectedRoute>
        }
      />

      <Route
        path="/clipbox"
        element={
          <ProtectedRoute>
            <PairedRoute><Clipbox /></PairedRoute>
          </ProtectedRoute>
        }
      />

      {/* WebSocket Test */}
      <Route
        path="/websocket"
        element={
          <ProtectedRoute>
            <PairedRoute><WebSocketTest /></PairedRoute>
          </ProtectedRoute>
        }
      />

      {/* 404 */}
      <Route path="*" element={<NotFound />} />

    </Routes>
    <DesktopFileReceiver />
    <DesktopPresence />
    </>
  );
}
