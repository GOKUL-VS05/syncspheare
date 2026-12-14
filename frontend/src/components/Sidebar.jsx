import { Link, NavLink, useLocation } from "react-router-dom";

export default function Sidebar({ open, collapsed, onClose, fileCount = null, onLogout }) {
  const location = useLocation();
  const dashboardActive = location.pathname === "/dashboard" && (!location.hash || location.hash === "#connected-devices");
  const filesActive = location.pathname === "/dashboard" && ["#files", "#upload"].includes(location.hash);
  const screenMirroringActive = ["/screen-mirroring", "/remote/screen"].includes(location.pathname);

  return (
    <>
      <aside className={`sidebar ${open ? "open" : ""} ${collapsed ? "collapsed" : ""}`}>
        <nav>
          <Link className={`side-link ${dashboardActive ? "active" : ""}`} to="/dashboard#connected-devices" onClick={onClose} title="Home">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><path d="M3 12l9-9 9 9M5 10v10h14V10" /></svg>
            <span className="side-label">Home</span>
          </Link>
          <Link className={`side-link ${filesActive ? "active" : ""}`} to="/dashboard#upload" onClick={onClose} title="Direct file transfer">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><path d="M14 3H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z M14 3v6h6" /></svg>
            <span className="side-label">Transfer files</span>
            {fileCount !== null && <span className="pill">{fileCount}</span>}
          </Link>
          <NavLink className={({ isActive }) => `side-link ${isActive ? "active" : ""}`} to="/remote" onClick={onClose} title="Remote access">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><rect x="4" y="4" width="16" height="12" rx="2" /><path d="M8 20h8M12 16v4" /></svg>
            <span className="side-label">Remote access</span>
          </NavLink>
          <NavLink className={`side-link ${screenMirroringActive ? "active" : ""}`} to="/screen-mirroring" onClick={onClose} title="Screen mirroring">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><rect x="3" y="4" width="18" height="14" rx="2" /><path d="M8 21h8M12 18v3" /></svg>
            <span className="side-label">Screen mirroring</span>
          </NavLink>
          <NavLink className={({ isActive }) => `side-link ${isActive ? "active" : ""}`} to="/clipbox" onClick={onClose} title="Clipbox">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><rect x="5" y="4" width="14" height="17" rx="2" /><path d="M9 4.5V3h6v1.5M9 9h6M9 13h6M9 17h4" /></svg>
            <span className="side-label">Clipbox</span>
          </NavLink>
          <button
            className="side-link side-action side-logout"
            type="button"
            onClick={() => {
              onClose?.();
              onLogout?.();
            }}
          >
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><path d="M9 4H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h4M16 16l4-4-4-4M20 12H9" /></svg>
            <span className="side-label">Logout</span>
          </button>
        </nav>
      </aside>
      {open && <div className="scrim" onClick={onClose} />}
    </>
  );
}
