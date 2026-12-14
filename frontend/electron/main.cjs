const fs = require("fs");
const path = require("path");
const {
  app,
  BrowserWindow,
  globalShortcut,
  clipboard,
  ipcMain,
  Notification,
  dialog
} = require("electron");

let win;

function safeFileName(fileName) {
  const name = path.basename(String(fileName || "download").replace(/\\/g, "/"))
    .replace(/[<>:"|?*\x00-\x1f]/g, "_")
    .trim();
  return name || "download";
}

function uniqueDownloadPath(fileName) {
  const directory = path.join(app.getPath("downloads"), "SyncSphere");
  fs.mkdirSync(directory, { recursive: true });

  const safeName = safeFileName(fileName);
  const extension = path.extname(safeName);
  const base = path.basename(safeName, extension);
  let destination = path.join(directory, safeName);
  let suffix = 1;
  while (fs.existsSync(destination)) {
    destination = path.join(directory, `${base} (${suffix++})${extension}`);
  }
  return destination;
}

function showNotification(title, body) {
  if (Notification.isSupported()) {
    new Notification({ title, body }).show();
  }
}

function createWindow() {
  if (app.isPackaged && !process.env.SYNCSPHERE_URL && !process.env.SYNCSPHERE_API_URL) {
    dialog.showErrorBox(
      "SyncSphere server is not configured",
      "Set SYNCSPHERE_URL to a hosted frontend or SYNCSPHERE_API_URL to the hosted API ending in /api."
    );
    app.quit();
    return;
  }

  win = new BrowserWindow({
    width: 1400,
    height: 900,
    webPreferences: {
      preload: path.join(__dirname, "preload.cjs"),
      contextIsolation: true,
      nodeIntegration: false
    }
  });
  win.webContents.session.on("will-download", (event, item) => {
    let destination;
    try {
      destination = uniqueDownloadPath(item.getFilename());
      item.setSavePath(destination);
    } catch (error) {
      console.error("Could not prepare the SyncSphere download folder.", error);
      showNotification("File transfer failed", "Could not save the file to Downloads/SyncSphere.");
      item.cancel();
      return;
    }
    item.once("done", (_downloadEvent, state) => {
      if (state === "completed") {
        showNotification(
          "File received",
          `${path.basename(destination)} saved to Downloads/SyncSphere.`
        );
      } else if (state === "interrupted") {
        showNotification("File transfer failed", `Could not save ${path.basename(destination)}.`);
      }
    });
  });
  if (process.env.SYNCSPHERE_URL) {
    win.loadURL(process.env.SYNCSPHERE_URL);
  } else if (app.isPackaged) {
    win.loadFile(path.join(__dirname, "..", "dist", "index.html"));
  } else {
    win.loadURL("http://localhost:5173/");
  }
}

if (process.platform === "win32") app.setAppUserModelId("com.syncsphere.desktop");

app.whenReady().then(() => {
  createWindow();
  globalShortcut.register("CommandOrControl+Shift+C", () =>
    win?.webContents.send("clipboard-from-windows", clipboard.readText()));
  globalShortcut.register("CommandOrControl+Shift+V", () =>
    win?.webContents.send("request-android-clipboard"));
  ipcMain.on("set-clipboard", (_, text) => clipboard.writeText(String(text || "")));
  ipcMain.on("syncsphere:show-notification", (_, payload) => {
    showNotification(String(payload?.title || "SyncSphere"), String(payload?.body || ""));
  });
});

app.on("will-quit", () => globalShortcut.unregisterAll());
