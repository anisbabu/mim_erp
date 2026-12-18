"use client";
import { useEffect, useState } from "react";
import { IDLE_LOCK_KEY, useAuth } from "@/lib/auth";
import { useI18n } from "@/lib/i18n";

export default function LoginPage() {
  const { login } = useAuth();
  const { t } = useI18n();
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [err, setErr] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [locked, setLocked] = useState(false);   // signed out by the 10-minute idle lock
  useEffect(() => { setLocked(sessionStorage.getItem(IDLE_LOCK_KEY) === "1"); }, []);

  async function submit() {
    setErr(null); setBusy(true);
    try { await login(username.trim(), password); }
    catch (e: any) { setErr(e.message || "Login failed"); }
    finally { setBusy(false); }
  }

  return (
    <div className="min-h-screen flex items-center justify-center bg-ash">
      <div className="w-full max-w-sm">
        <div className="text-center mb-6">
          <div className="text-2xl font-semibold tracking-tight" style={{ color: "var(--brand)" }}>MIM ERP</div>
          <div className="text-xs muted">{t("Board & Hardware")}</div>
        </div>
        <div className="card p-6">
          <h1 className="text-lg font-medium mb-4">{t("Sign in")}</h1>
          {locked && <div className="note mb-3 text-sm">{t("Locked after 10 minutes without use. Sign in again to continue.")}</div>}
          <div className="space-y-3">
            <div className="field"><label>{t("Username")}</label>
              <input className="inp" value={username} autoFocus
                onChange={(e) => setUsername(e.target.value)} /></div>
            <div className="field"><label>{t("Password")}</label>
              <input className="inp" type="password" value={password}
                onChange={(e) => setPassword(e.target.value)} /></div>
            <button className="btn w-full" onClick={submit} disabled={busy}>
              {busy ? "…" : t("Sign in")}
            </button>
            {err && <div className="text-sm" style={{ color: "#b3261e" }}>{err}</div>}
          </div>
        </div>
        <p className="text-[11px] text-[#8b929b] text-center mt-4">
          admin / admin123
        </p>
      </div>
    </div>
  );
}
