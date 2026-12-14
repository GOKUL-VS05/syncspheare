import { Link } from "react-router-dom";
import logo from "../assets/logo.svg";

export default function Navbar({ email, onLogout, onMenu, sidebarCollapsed, onToggleSidebar }) {
  return (
    <header className="navbar">
      <button className="icon-btn menu-btn" onClick={onMenu} aria-label="Open menu">
        <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"><path d="M4 6h16M4 12h16M4 18h16" /></svg>
      </button>
      <div className="brand">
        <button
          className="brand-logo-toggle"
          type="button"
          onClick={onToggleSidebar}
          aria-label={sidebarCollapsed ? "Expand sidebar" : "Collapse sidebar"}
          title={sidebarCollapsed ? "Expand sidebar" : "Collapse sidebar"}
        >
          <img src={logo} alt="" width="30" height="30" />
        </button>
        <Link to="/dashboard#connected-devices" aria-label="Home">SyncSphere</Link>
      </div>
      <div className="nav-right">
        <span className="nav-email" title={email}>{email}</span>
        <button className="btn btn-ghost" onClick={onLogout}>Log out</button>
      </div>
    </header>
  );
}
