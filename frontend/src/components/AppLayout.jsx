import { useState } from "react";
import Navbar from "./Navbar.jsx";
import Sidebar from "./Sidebar.jsx";
import useAuth from "../hooks/useAuth.js";

export default function AppLayout({ children, fileCount = null }) {
  const { email, logout } = useAuth();
  const [menuOpen, setMenuOpen] = useState(false);
  const [sidebarCollapsed, setSidebarCollapsed] = useState(
    () => localStorage.getItem("syncsphere.sidebar.collapsed") === "1"
  );

  const toggleSidebar = () => {
    setSidebarCollapsed(current => {
      const next = !current;
      localStorage.setItem("syncsphere.sidebar.collapsed", next ? "1" : "0");
      return next;
    });
  };

  return (
    <div className={`shell ${sidebarCollapsed ? "sidebar-collapsed" : ""}`} id="top">
      <Navbar
        email={email}
        onLogout={logout}
        onMenu={() => setMenuOpen(open => !open)}
        sidebarCollapsed={sidebarCollapsed}
        onToggleSidebar={toggleSidebar}
      />
      <Sidebar
        open={menuOpen}
        collapsed={sidebarCollapsed}
        onClose={() => setMenuOpen(false)}
        fileCount={fileCount}
        onLogout={logout}
      />
      {children}
    </div>
  );
}
