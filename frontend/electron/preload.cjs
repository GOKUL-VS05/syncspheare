const { contextBridge, ipcRenderer } = require("electron");
contextBridge.exposeInMainWorld("electronAPI", {
  apiBaseUrl: process.env.SYNCSPHERE_API_URL || "",
  setClipboard: text => ipcRenderer.send("set-clipboard", text),
  showNotification: (title, body) => ipcRenderer.send("syncsphere:show-notification", { title, body }),
  onClipboardFromWindows: cb => ipcRenderer.on("clipboard-from-windows", (_, text) => cb(text)),
  onRequestAndroidClipboard: cb => ipcRenderer.on("request-android-clipboard", cb)
});
