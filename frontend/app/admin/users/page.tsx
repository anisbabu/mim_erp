"use client";

import { useEffect, useState } from "react";
import Select from "@/components/Select";
import { endpoints, type UserView, type Shop, type Role, type Employee, type Account } from "@/lib/api";
import { EditIcon } from "@/components/Icons";
import { useI18n } from "@/lib/i18n";
import TopMessage from "@/components/TopMessage";
import { Pencil, UserPlus } from "lucide-react";
import { followBanglaName } from "@/lib/banglaName";

export default function UsersPage() {
  const { t, dn } = useI18n();
  const roleLabel = (r: string) => t(r === "ACCOUNTS_OFFICER" ? "Accounts Officer" : r[0] + r.slice(1).toLowerCase());
  const [users, setUsers] = useState<UserView[]>([]);
  const [q, setQ] = useState("");
  const [shops, setShops] = useState<Shop[]>([]);
  const [employees, setEmployees] = useState<Employee[]>([]);
  const [editEmployeeId, setEditEmployeeId] = useState("");   // HR employee this login is: their customers on the sales screen

  const [discountLedgers, setDiscountLedgers] = useState<Account[]>([]);   // the ledgers beside Discount Allowed (5500)
  const [editDiscountId, setEditDiscountId] = useState("");   // where the discount on this person's sales is booked

  // create form
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [fullName, setFullName] = useState("");
  const [mobile, setMobile] = useState("");
  const [role, setRole] = useState<Role>("SALESPERSON");
  const [shopIds, setShopIds] = useState<string[]>([]);
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [busy, setBusy] = useState(false);

  // edit state
  const [editUser, setEditUser] = useState<UserView | null>(null);
  const [editUsername, setEditUsername] = useState("");
  const [editPassword, setEditPassword] = useState("");
  const [editFullName, setEditFullName] = useState("");
  const [editFullNameBn, setEditFullNameBn] = useState("");
  const [editMobile, setEditMobile] = useState("");
  const [editRole, setEditRole] = useState<Role>("SALESPERSON");
  const [editShopIds, setEditShopIds] = useState<string[]>([]);
  const [editActive, setEditActive] = useState(true);
  const [editMsg, setEditMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [editBusy, setEditBusy] = useState(false);

  const load = () => endpoints.users().then(setUsers).catch(() => {});
  useEffect(() => {
    load();
    endpoints.shops()
      .then((s) => setShops([...s].sort((a, b) => (a.code ?? "").localeCompare(b.code ?? ""))))
      .catch(() => {});
    endpoints.employees().then((e) => setEmployees([...e].sort((a, b) => dn(a).localeCompare(dn(b))))).catch(() => {});
    endpoints.accounts().then((a) => {
      const group = a.find((x) => x.code === "5500")?.groupId;
      setDiscountLedgers(a.filter((x) => group && x.groupId === group && x.code !== "5500").sort((x, y) => dn(x).localeCompare(dn(y))));
    }).catch(() => {});
  }, []);   // eslint-disable-line react-hooks/exhaustive-deps
  const empName = (id?: string) => { const e = employees.find((x) => x.id === id); return e ? dn(e) : ""; };

  const bindsShops = role === "SALESPERSON" || role === "MANAGER" || role === "ACCOUNTS_OFFICER";
  const single = role === "SALESPERSON";
  const editBindsShops = editRole === "SALESPERSON" || editRole === "MANAGER" || editRole === "ACCOUNTS_OFFICER";
  const editSingle = editRole === "SALESPERSON";

  function toggleShop(id: string) {
    if (single) { setShopIds([id]); return; }
    setShopIds((s) => (s.includes(id) ? s.filter((x) => x !== id) : [...s, id]));
  }

  function toggleEditShop(id: string) {
    if (editSingle) { setEditShopIds([id]); return; }
    setEditShopIds((s) => (s.includes(id) ? s.filter((x) => x !== id) : [...s, id]));
  }

  function openEdit(u: UserView) {
    setEditUser(u);
    setEditUsername(u.username);
    setEditPassword("");
    setEditFullName(u.fullName ?? "");
    setEditFullNameBn(u.fullNameBn ?? "");
    setEditMobile(u.mobile ?? "");
    setEditRole(u.role);
    setEditShopIds([...u.shopIds]);
    setEditActive(u.active);
    setEditEmployeeId(u.employeeId ?? "");
    setEditDiscountId(u.discountAccountId ?? "");
    setEditMsg(null);
  }

  function cancelEdit() {
    setEditUser(null);
    setEditMsg(null);
  }


  async function submit() {
    setMsg(null);
    if (!username.trim() || password.length < 6) {
      setMsg({ kind: "err", text: t("Username required and password at least 6 characters.") }); return;
    }
    if (role === "SALESPERSON" && shopIds.length !== 1) {
      setMsg({ kind: "err", text: t("A salesperson needs exactly one shop.") }); return;
    }
    if (role === "MANAGER" && shopIds.length === 0) {
      setMsg({ kind: "err", text: t("A manager needs at least one shop.") }); return;
    }
    if (role === "ACCOUNTS_OFFICER" && shopIds.length === 0) {
      setMsg({ kind: "err", text: t("An accounts officer needs at least one shop.") }); return;
    }
    if (role === "SALESPERSON" && (!fullName.trim() || !mobile.trim())) {
      setMsg({ kind: "err", text: t("A salesperson's name and mobile number are required.") }); return;
    }
    setBusy(true);
    try {
      await endpoints.createUser({
        username: username.trim(), password, fullName, mobile, role,
        shopIds: bindsShops ? shopIds : [],
      });
      setMsg({ kind: "ok", text: `${t("User")} ${username} ${t("created.")}` });
      setUsername(""); setPassword(""); setFullName(""); setMobile(""); setShopIds([]);
      load();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); } finally { setBusy(false); }
  }

  async function saveEdit() {
    if (!editUser) return;
    setEditMsg(null);
    if (editRole === "SALESPERSON" && editShopIds.length !== 1) {
      setEditMsg({ kind: "err", text: t("A salesperson needs exactly one shop.") }); return;
    }
    if (editRole === "MANAGER" && editShopIds.length === 0) {
      setEditMsg({ kind: "err", text: t("A manager needs at least one shop.") }); return;
    }
    if (editRole === "ACCOUNTS_OFFICER" && editShopIds.length === 0) {
      setEditMsg({ kind: "err", text: t("An accounts officer needs at least one shop.") }); return;
    }
    if (editRole === "SALESPERSON" && (!editFullName.trim() || !editMobile.trim())) {
      setEditMsg({ kind: "err", text: t("A salesperson's name and mobile number are required.") }); return;
    }
    setEditBusy(true);
    try {
      await endpoints.updateUser(editUser.id, {
        username: editUsername.trim() || undefined,
        password: editPassword || undefined,
        fullName: editFullName,
        fullNameBn: editFullNameBn,
        mobile: editMobile,
        role: editRole,
        shopIds: editBindsShops ? editShopIds : [],
        active: editActive,
        employeeId: editEmployeeId,
        discountAccountId: editDiscountId,
      });
      setMsg({ kind: "ok", text: t("Saved.") });   // on the page: the drawer closes
      load(); setEditUser(null); setEditMsg(null);
    } catch (e: any) { setEditMsg({ kind: "err", text: e.message }); } finally { setEditBusy(false); }
  }

  const shopName = (id: string) => { const s = shops.find((x) => x.id === id); return s ? dn(s) : id; };

  // every typed word must be found somewhere in the row: name, username, mobile, role, shop or status
  const words = q.toLowerCase().split(/\s+/).filter(Boolean);
  const shown = users.filter((u) => {
    const text = [u.username, u.fullName, u.fullNameBn, u.mobile, u.mobile?.replace(/\D/g, ""), u.role, roleLabel(u.role),
      u.active ? t("active") : t("disabled"), ...(u.shopIds.length ? u.shopIds.map(shopName) : [t("company-wide")])]
      .filter(Boolean).join(" ").toLowerCase();
    return words.every((w) => text.includes(w));
  });

  return (
    <div>
      <h1 className="page-title mb-1">{t("Users")}</h1>
      <p className="text-sm text-[#6b6960] mb-6">
        {t("Create accounts and bind them to shops. A salesperson is locked to one shop; managers can cover several; admins and accountants work company-wide.")}
      </p>

      {/* create form */}
      <div className="border border-line rounded-xl bg-white p-4 mb-6">
        <div className="section-label tone-ok mb-4"><UserPlus size={16} />{t("New user")}</div>
        <div className="grid grid-cols-2 gap-3">
          <div>
            <label className="text-xs text-[#6b6960]">{t("Username")}</label>
            <input autoFocus className="inp mt-1" value={username} onChange={(e) => setUsername(e.target.value)} />
          </div>
          <div>
            <label className="text-xs text-[#6b6960]">{t("Full name")}{single && <span className="req">*</span>}</label>
            <input className="inp mt-1" value={fullName} onChange={(e) => setFullName(e.target.value)} />
          </div>
          <div>
            <label className="text-xs text-[#6b6960]">{t("Mobile")}{single && <span className="req">*</span>}</label>
            <input className="inp mt-1" value={mobile} onChange={(e) => setMobile(e.target.value)} />
          </div>
          <div>
            <label className="text-xs text-[#6b6960]">{t("Password")}</label>
            <input className="inp mt-1" type="password" value={password} onChange={(e) => setPassword(e.target.value)} />
          </div>
          <div>
            <label className="text-xs text-[#6b6960]">{t("Role")}</label>
            <Select className="inp mt-1" value={role}
              onChange={(e) => { setRole(e.target.value as Role); setShopIds([]); }}>
              <option value="SALESPERSON">{t("Salesperson")}</option>
              <option value="MANAGER">{t("Manager")}</option>
              <option value="ACCOUNTANT">{t("Accountant")}</option>
              <option value="ACCOUNTS_OFFICER">{t("Accounts Officer")}</option>
              <option value="INVENTORY">{t("Inventory")}</option>
              <option value="ADMIN">{t("Admin")}</option>
            </Select>
          </div>
        </div>

        {bindsShops && (
          <div className="mt-4">
            <label className="text-xs text-[#6b6960]">
              {single ? t("Assigned shop (pick one)") : t("Assigned shops (pick one or more)")}
            </label>
            <div className="flex flex-wrap gap-2 mt-2">
              {shops.map((s) => {
                const on = shopIds.includes(s.id);
                return (
                  <button key={s.id} onClick={() => toggleShop(s.id)} type="button"
                    className="px-3 py-1.5 rounded-lg text-sm border transition-colors"
                    style={{ background: on ? "#ecfdf5" : "#fff", color: on ? "var(--brand)" : "#374151",
                             borderColor: on ? "#14b8a6" : "#e5e7eb", fontWeight: on ? 600 : 500 }}>
                    {dn(s)}
                  </button>
                );
              })}
            </div>
          </div>
        )}
        {!bindsShops && (
          <div className="mt-3 text-[12px] text-[#6b6960]">
            {t(role === "ADMIN" ? "Admins" : role === "INVENTORY" ? "Inventory users" : "Accountants")} {t("have company-wide access — no shop binding.")}
          </div>
        )}

        <div className="mt-4 flex items-center gap-3">
          <button className="btn" onClick={submit} disabled={busy}>{busy ? t("Creating…") : t("Create user")}</button>
          <TopMessage msg={msg} />
        </div>
      </div>

      {/* edit panel */}
      {editUser && (
        <div className="border border-brand rounded-xl bg-white p-4 mb-6">
          <div className="section-label tone-warn mb-4"><Pencil size={16} />
            {t("Editing")} <span className="font-mono normal-case">{editUser.username}</span>
          </div>
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="text-xs text-[#6b6960]">{t("Username")}</label>
              <input className="inp mt-1 font-mono" value={editUsername} onChange={(e) => setEditUsername(e.target.value)} />
            </div>
            <div>
              <label className="text-xs text-[#6b6960]">{t("Full name")}{editSingle && <span className="req">*</span>}</label>
              <input className="inp mt-1" value={editFullName} onChange={(e) => {
                setEditFullName(e.target.value);
                setEditFullNameBn(followBanglaName({ name: editFullName, nameBn: editFullNameBn }, e.target.value) ?? "");
              }} />
            </div>
            <div>
              <label className="text-xs text-[#6b6960]">{t("Full name (Bangla)")} ({t("auto")})</label>
              <input className="inp mt-1" value={editFullNameBn} onChange={(e) => setEditFullNameBn(e.target.value)} />
            </div>
            <div>
              <label className="text-xs text-[#6b6960]">{t("Mobile")}{editSingle && <span className="req">*</span>}</label>
              <input className="inp mt-1" value={editMobile} onChange={(e) => setEditMobile(e.target.value)} />
            </div>
            <div>
              <label className="text-xs text-[#6b6960]">{t("Employee")}</label>
              <Select className="inp mt-1" value={editEmployeeId} onChange={(e) => setEditEmployeeId(e.target.value)}>
                <option value="">{t("Not linked")}</option>
                {employees.filter((e) => e.id === editEmployeeId || !users.some((u) => u.employeeId === e.id))
                  .map((e) => <option key={e.id} value={e.id}>{dn(e)} ({e.code})</option>)}
              </Select>
            </div>
            <div>
              <label className="text-xs text-[#6b6960]">{t("Discount ledger")}</label>
              <Select className="inp mt-1" value={editDiscountId} onChange={(e) => setEditDiscountId(e.target.value)}
                title={t("Discount on this person's sales goes to this ledger.")}>
                <option value="">{t("Sales Discount (common)")}</option>
                {discountLedgers.filter((a) => a.id === editDiscountId || a.active !== false)
                  .map((a) => <option key={a.id} value={a.id}>{dn(a)} ({a.code})</option>)}
              </Select>
            </div>
            <div>
              <label className="text-xs text-[#6b6960]">{t("New password")} <span className="text-[#aaa]">{t("(leave blank to keep)")}</span></label>
              <input className="inp mt-1" type="password" value={editPassword} onChange={(e) => setEditPassword(e.target.value)} placeholder="••••••" />
            </div>
            <div>
              <label className="text-xs text-[#6b6960]">{t("Role")}</label>
              <Select className="inp mt-1" value={editRole}
                onChange={(e) => { setEditRole(e.target.value as Role); setEditShopIds([]); }}>
                <option value="SALESPERSON">{t("Salesperson")}</option>
                <option value="MANAGER">{t("Manager")}</option>
                <option value="ACCOUNTANT">{t("Accountant")}</option>
              <option value="ACCOUNTS_OFFICER">{t("Accounts Officer")}</option>
                <option value="INVENTORY">{t("Inventory")}</option>
                <option value="ADMIN">{t("Admin")}</option>
              </Select>
            </div>
            <div className="flex items-center gap-2 pt-4">
              <input id="editActive" type="checkbox" checked={editActive}
                onChange={(e) => setEditActive(e.target.checked)} className="w-4 h-4" />
              <label htmlFor="editActive" className="text-sm">{t("Active")}</label>
            </div>
          </div>

          {editBindsShops && (
            <div className="mt-4">
              <label className="text-xs text-[#6b6960]">
                {editSingle ? t("Assigned shop (pick one)") : t("Assigned shops (pick one or more)")}
              </label>
              <div className="flex flex-wrap gap-2 mt-2">
                {shops.map((s) => {
                  const on = editShopIds.includes(s.id);
                  return (
                    <button key={s.id} onClick={() => toggleEditShop(s.id)} type="button"
                      className="px-3 py-1.5 rounded-lg text-sm border"
                      style={{ background: on ? "#1d5e4f" : "#fff", color: on ? "#fff" : "#1c1b19",
                               borderColor: on ? "#1d5e4f" : "#d8d4ca" }}>
                      {dn(s)}
                    </button>
                  );
                })}
              </div>
            </div>
          )}
          {!editBindsShops && (
            <div className="mt-3 text-[12px] text-[#6b6960]">
              {t(editRole === "ADMIN" ? "Admins" : editRole === "INVENTORY" ? "Inventory users" : "Accountants")} {t("have company-wide access — no shop binding.")}
            </div>
          )}

          <div className="mt-4 flex items-center gap-3">
            <button className="btn" onClick={saveEdit} disabled={editBusy}>{editBusy ? t("Saving…") : t("Save")}</button>
            <button className="btn-ghost" onClick={cancelEdit}>{t("Cancel")}</button>
            <TopMessage msg={editMsg} />
          </div>
        </div>
      )}

      {/* user list */}
      <div className="mb-3 flex items-center gap-3">
        <input className="inp" type="search" name="user-list-search" autoComplete="off" style={{ maxWidth: 320 }}
          placeholder={t("Search…")} aria-label={t("Search…")} value={q} onChange={(e) => setQ(e.target.value)} />
        <span className="chip">{words.length ? `${shown.length} / ${users.length}` : users.length}</span>
      </div>
      <div className="border border-line rounded-xl bg-white overflow-hidden">
        <div className="table-wrap">
        <table className="tbl">
          <thead><tr><th>{t("Username")}</th><th>{t("Name")}</th><th>{t("Mobile")}</th><th>{t("Employee")}</th><th>{t("Discount ledger")}</th><th>{t("Role")}</th><th>{t("Shops")}</th><th>{t("Status")}</th><th></th></tr></thead>
          <tbody>
            {shown.map((u) => (
              <tr key={u.id} className={editUser?.id === u.id ? "bg-teal-50" : ""}>
                <td className="font-mono text-[13px]">{u.username}</td>
                <td>{u.fullName ?? "—"}</td>
                <td className="text-[13px]">{u.mobile ?? "—"}</td>
                <td className="text-[13px]">{empName(u.employeeId) || "—"}</td>
                <td className="text-[13px]">{(() => { const a = discountLedgers.find((x) => x.id === u.discountAccountId); return a ? dn(a) : "—"; })()}</td>
                <td className="text-xs">{roleLabel(u.role)}</td>
                <td className="text-[13px]">
                  {u.shopIds.length === 0
                    ? <span className="text-[#6b6960]">{t("company-wide")}</span>
                    : u.shopIds.map(shopName).join(", ")}
                </td>
                <td>
                  <span className={u.active ? "text-[#1d5e4f]" : "text-[#9a2b22]"}>
                    {u.active ? t("active") : t("disabled")}
                  </span>
                </td>
                <td>
                  <button className="btn-icon btn-icon-edit" title={t("Edit")} onClick={() => openEdit(u)}><EditIcon /></button>
                </td>
              </tr>
            ))}
            {words.length > 0 && shown.length === 0 && <tr><td colSpan={9} className="muted text-sm">{t("No matches")}</td></tr>}
          </tbody>
        </table>
        </div>
      </div>
    </div>
  );
}