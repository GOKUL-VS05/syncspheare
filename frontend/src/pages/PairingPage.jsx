import { useCallback } from "react";
import { useNavigate } from "react-router-dom";
import Pairing from "./Pairing.jsx";
import { logout } from "../services/authService.js";

export default function PairingPage() {
  const navigate = useNavigate();
  const onPairedChange = useCallback(value => {
    if (value) navigate("/dashboard", { replace: true });
  }, [navigate]);

  const handleLogout = () => {
    logout();
    navigate("/login", { replace: true });
  };

  return (
    <main className="pairing-page">
      <button className="btn pairing-page-logout" type="button" onClick={handleLogout}>
        Log out
      </button>
      <Pairing onPairedChange={onPairedChange} />
    </main>
  );
}
