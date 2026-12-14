import axios from "axios";
import { getToken, clearToken } from "../utils/auth.js";

const apiBaseUrl = window.electronAPI?.apiBaseUrl || import.meta.env.VITE_API_BASE_URL || "/api";

const api = axios.create({
  baseURL: apiBaseUrl,
  withCredentials: true,
  xsrfCookieName: "XSRF-TOKEN",
  xsrfHeaderName: "X-XSRF-TOKEN"
});

function readCsrfCookie() {
  return document.cookie
    .split(";")
    .map(value => value.trim())
    .find(value => value.startsWith("XSRF-TOKEN="))
    ?.slice("XSRF-TOKEN=".length);
}

let csrfRequest = null;
async function ensureCsrfCookie() {
  if (readCsrfCookie()) return;
  if (!csrfRequest) {
    const csrfUrl = `${apiBaseUrl.replace(/\/$/, "")}/csrf`;
    csrfRequest = axios.get(csrfUrl, { withCredentials: true })
      .finally(() => { csrfRequest = null; });
  }
  await csrfRequest;
}

api.interceptors.request.use(async (config) => {
  const token = getToken();
  if (token) config.headers.Authorization = `Bearer ${token}`;
  const method = (config.method || "get").toLowerCase();
  if (!["get", "head", "options"].includes(method)) {
    await ensureCsrfCookie();
    const csrf = readCsrfCookie();
    if (csrf) config.headers["X-XSRF-TOKEN"] = decodeURIComponent(csrf);
  }
  return config;
});

api.interceptors.response.use(
  (res) => res,
  (error) => {
    const url = error.config?.url || "";
    if (error.response?.status === 401 && !url.includes("/auth/")) {
      clearToken();
      if (window.electronAPI) window.location.hash = "#/login";
      else window.location.href = "/login";
    }
    return Promise.reject(error);
  }
);

export default api;
