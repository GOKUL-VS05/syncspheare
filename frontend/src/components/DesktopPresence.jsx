import { useEffect } from "react";
import { sendDesktopHeartbeat } from "../services/desktopPresence.js";

export default function DesktopPresence() {
  useEffect(() => {
    const heartbeat = () => {
      void sendDesktopHeartbeat().catch(error => {
        console.error("Could not update this desktop's presence.", error);
      });
    };
    heartbeat();
    const timer = window.setInterval(heartbeat, 10000);
    return () => window.clearInterval(timer);
  }, []);

  return null;
}
