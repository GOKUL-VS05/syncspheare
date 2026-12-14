import { Link } from "react-router-dom";
import logo from "../assets/logo.svg";

export default function HomePage() {
  return <main className="public-home">
    <header className="public-header">
      <Link className="public-brand" to="/" aria-label="SyncSphere home">
        <img src={logo} alt="" width="34" height="34" />
        <span>SyncSphere</span>
      </Link>
      <nav className="public-nav" aria-label="Public navigation">
        <a href="#how-it-works">How it works</a>
        <a href="#security">Security</a>
        <Link className="public-login" to="/login">Log in</Link>
      </nav>
    </header>

    <section className="public-hero">
      <div className="public-hero-copy">
        <p className="public-eyebrow">YOUR DEVICES, IN SYNC</p>
        <h1>One calm space for every screen.</h1>
        <p className="public-hero-text">Move files, mirror your Android phone, and control it from Windows with a secure one-time pairing.</p>
        <div className="public-actions">
          <Link className="public-primary" to="/register">Get started <span aria-hidden="true">↗</span></Link>
          <a className="public-secondary" href="#how-it-works">See how it works <span aria-hidden="true">▷</span></a>
        </div>
        <div className="public-trust">
          <span>⌗ One-time QR pairing</span>
          <span>✓ Private by design</span>
        </div>
      </div>

      <section className="public-product-preview" aria-label="SyncSphere desktop preview">
        <div className="public-window-bar"><i /><i /><i /><span>SyncSphere desktop</span></div>
        <div className="public-window">
          <aside className="public-preview-sidebar">
            <span className="public-preview-label">Workspace</span>
            <span className="public-preview-item active">⌂ Home</span>
            <span className="public-preview-item">↕ Files</span>
            <span className="public-preview-item">▣ Remote access</span>
          </aside>
          <div className="public-preview-main">
            <div className="public-preview-heading">
              <div><h2>Connected devices</h2><p>Your private device workspace</p></div>
              <span className="public-online"><i /> Online</span>
            </div>
            <div className="public-device-card">
              <div>
                <h3>Android phone</h3>
                <p>Ready for files, mirroring, clipboard, and remote control.</p>
                <span className="public-chip">↔ Paired securely</span>
              </div>
              <div className="public-phone" aria-label="Android phone preview">
                <span className="public-phone-top" />
                <div className="public-phone-screen"><span>Hello from desktop</span><span>Files are ready</span></div>
                <span className="public-phone-nav" />
              </div>
            </div>
            <div className="public-quick-actions">
              <div><b>◉</b><strong>Screen mirror</strong><span>View live</span></div>
              <div><b>⌁</b><strong>Remote access</strong><span>Control phone</span></div>
              <div><b>↑</b><strong>Share files</strong><span>Move instantly</span></div>
            </div>
          </div>
        </div>
      </section>
    </section>

    <section className="public-benefits" id="how-it-works" aria-label="SyncSphere benefits">
      <article><span>✦</span><div><h2>Simple to start</h2><p>Log in, scan once, and your devices are ready.</p></div></article>
      <article><span>◈</span><div><h2>Everything together</h2><p>Files, clipboard, mirroring, and control in one workspace.</p></div></article>
      <article id="security"><span>◆</span><div><h2>Built for trust</h2><p>Pairing, login, and permissions keep access in your hands.</p></div></article>
    </section>
  </main>;
}
