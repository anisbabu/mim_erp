"use client";
import Link from "next/link";
import { useI18n } from "@/lib/i18n";
import { useAuth } from "@/lib/auth";
import { appsFor } from "@/components/Shell";
import RoleDashboard from "@/components/RoleDashboard";

export default function Dashboard() {
  const { t } = useI18n();
  const { user } = useAuth();
  // home screen: one tile per app the role can open (the dashboard itself is not a tile)
  const apps = user ? appsFor(user.role, !!user.superAdmin).filter((a) => a.href !== "/") : [];
  return (
    <div>
      <div className="mt-4"><RoleDashboard /></div>
      <div className="o-home mt-4 mb-8">
        {apps.map((a) => (
          <Link key={a.label} href={a.href} className="o-app">
            <span className="o-app-icon" style={{ background: a.color }}><a.icon size={30} strokeWidth={1.7} /></span>
            <span className="o-app-label">{t(a.label)}</span>
          </Link>
        ))}
      </div>
    </div>
  );
}
