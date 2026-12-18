"use client";

import { createContext, useContext, useEffect, useState, type ReactNode } from "react";
import { usePathname, useRouter } from "next/navigation";
import { endpoints, setToken, loadToken, type Me } from "@/lib/api";

type AuthState = {
  user: Me | null;
  ready: boolean;
  activeShopId: string | null;
  setActiveShopId: (id: string) => void;
  login: (username: string, password: string) => Promise<void>;
  logout: () => void;
};

const AuthCtx = createContext<AuthState | null>(null);
const SHOP_KEY = "mim_active_shop";

export function useAuth() {
  const v = useContext(AuthCtx);
  if (!v) throw new Error("useAuth must be used inside <AuthProvider>");
  return v;
}

const AFTER_LOGIN_KEY = "mim.afterLogin";
/** Locked after this long with no mouse, key, touch or scroll in any tab: signed out, and the next sign-in returns to the page. */
const IDLE_MS = 10 * 60 * 1000;
const LAST_ACTIVE_KEY = "mim.lastActive";   // shared by every tab, so working in one keeps the others open
export const IDLE_LOCK_KEY = "mim.idleLocked";   // read by the login page to say why
const idleTooLong = () => Date.now() - Number(localStorage.getItem(LAST_ACTIVE_KEY) || Date.now()) > IDLE_MS;

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<Me | null>(null);
  const [ready, setReady] = useState(false);
  const [activeShopId, setActiveShopIdState] = useState<string | null>(null);
  const router = useRouter();
  const pathname = usePathname();

  // persist the chosen shop so a reload keeps the same scope
  function setActiveShopId(id: string) {
    setActiveShopIdState(id);
    if (typeof window !== "undefined") localStorage.setItem(SHOP_KEY, id);
  }

  // default the active shop to the saved one (if still assigned) else the first
  function applyUser(m: Me | null) {
    setUser(m);
    if (m && m.shopIds.length > 0) {
      const saved = typeof window !== "undefined" ? localStorage.getItem(SHOP_KEY) : null;
      setActiveShopIdState(saved && m.shopIds.includes(saved) ? saved : m.shopIds[0]);
    } else {
      setActiveShopIdState(null);
      if (typeof window !== "undefined") localStorage.removeItem(SHOP_KEY);
    }
  }

  // on mount, if we have a stored token, fetch the profile
  useEffect(() => {
    const t = loadToken();
    if (!t) { setReady(true); return; }
    if (idleTooLong()) {   // the app was left open (or closed) longer than the lock time: sign in again
      sessionStorage.setItem(IDLE_LOCK_KEY, "1");
      setToken(null); setReady(true); return;
    }
    localStorage.setItem(LAST_ACTIVE_KEY, String(Date.now()));
    endpoints.me()
      .then((m) => applyUser(m))
      .catch(() => setToken(null))
      .finally(() => setReady(true));
  }, []);

  // lock after IDLE_MS without use: any activity in any tab counts
  useEffect(() => {
    if (!user) return;
    let last = 0;
    const touch = () => {
      const now = Date.now();
      if (now - last < 5000) return;   // write at most every few seconds
      last = now;
      localStorage.setItem(LAST_ACTIVE_KEY, String(now));
    };
    touch();
    const events = ["mousemove", "mousedown", "keydown", "touchstart", "scroll", "wheel"] as const;
    events.forEach((e) => window.addEventListener(e, touch, { passive: true }));
    const timer = window.setInterval(() => {
      if (!idleTooLong()) return;
      sessionStorage.setItem(IDLE_LOCK_KEY, "1");
      if (window.location.pathname !== "/login") sessionStorage.setItem(AFTER_LOGIN_KEY, window.location.pathname);
      logout();
    }, 15000);
    return () => { events.forEach((e) => window.removeEventListener(e, touch)); window.clearInterval(timer); };
  }, [user]);   // eslint-disable-line react-hooks/exhaustive-deps

  // gate: bounce unauthenticated users to /login (except the login page itself)
  useEffect(() => {
    if (!ready) return;
    // /c/… is the customer's own page from a WhatsApp link: no login
    if (!user && pathname !== "/login" && !pathname.startsWith("/c/")) {
      // a page opened while signed out (e.g. a scanned gate-pass QR): come back to it after signing in
      if (pathname !== "/") sessionStorage.setItem(AFTER_LOGIN_KEY, pathname);
      router.replace("/login");
    }
    if (user && pathname === "/login") {
      // back to the page that was open: a scanned gate pass, or the page the idle lock closed
      const back = sessionStorage.getItem(AFTER_LOGIN_KEY);
      sessionStorage.removeItem(AFTER_LOGIN_KEY);
      router.replace(back && back.startsWith("/") && !back.startsWith("//") && back !== "/login" ? back : "/");
    }
  }, [ready, user, pathname, router]);

  async function login(username: string, password: string) {
    const m = await endpoints.login(username, password);
    if (m.token) setToken(m.token);
    localStorage.setItem(LAST_ACTIVE_KEY, String(Date.now()));
    sessionStorage.removeItem(IDLE_LOCK_KEY);
    applyUser(m);   // the gate effect above then leaves /login for the page to return to
  }

  function logout() {
    // tell the server first (activity log); the request reads the token before it is cleared below
    endpoints.logout().catch(() => {});
    setToken(null);
    applyUser(null);
    router.replace("/login");
  }

  return (
    <AuthCtx.Provider value={{ user, ready, activeShopId, setActiveShopId, login, logout }}>
      {children}
    </AuthCtx.Provider>
  );
}
