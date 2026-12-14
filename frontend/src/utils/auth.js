const SESSION_KEY = "syncsphere_authenticated";
const EMAIL_KEY = "syncsphere_account_email";

// Browser credentials live in the HttpOnly syncsphere_session cookie. The
// frontend only keeps non-sensitive UI state here; it never stores the JWT.
export const getToken = () => null;
export const setToken = (token) => {
  sessionStorage.setItem(SESSION_KEY, "1");
  const p = token ? payload(token) : null;
  if (p?.sub) sessionStorage.setItem(EMAIL_KEY, p.sub);
  localStorage.removeItem("syncsphere_token");
};
export const clearToken = () => {
  sessionStorage.removeItem(SESSION_KEY);
  sessionStorage.removeItem(EMAIL_KEY);
  localStorage.removeItem("syncsphere_token");
};

function payload(token) {
  try {
    return JSON.parse(atob(token.split(".")[1].replace(/-/g, "+").replace(/_/g, "/")));
  } catch {
    return null;
  }
}

export function isTokenValid(token = getToken()) {
  if (!token) return sessionStorage.getItem(SESSION_KEY) === "1";
  const p = payload(token);
  if (!p) return false;
  return !p.exp || p.exp * 1000 > Date.now();
}

export function getEmailFromToken(token = getToken()) {
  return (token && payload(token)?.sub) || sessionStorage.getItem(EMAIL_KEY) || "";
}
