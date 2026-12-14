"use client";
import DateInput from "@/components/DateInput";
import Select from "@/components/Select";

import { useCallback, useEffect, useMemo, useState } from "react";
import { endpoints, type Employee, type Shop } from "@/lib/api";
import { useI18n, DICT } from "@/lib/i18n";
import { EditIcon, TrashIcon } from "@/components/Icons";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import TopMessage from "@/components/TopMessage";
import PictureField from "@/components/PictureField";
import { Wallet, IdCard, FileText } from "lucide-react";
import { followBanglaName } from "@/lib/banglaName";

const EMPTY: Partial<Employee> = {
  basicSalary: 0, dailyConveyance: 0, transport: 0, active: true, salesperson: false,
};

const DESIGNATIONS = [
  "Owner / Proprietor", "Managing Director (MD)", "Director (Operations)", "General Manager (GM)",
  "Manager (Sales)", "Manager (Accounts)", "Manager (Finance)", "Manager (Store)", "Manager (Store/Inventory)", "Manager",
  "Deputy Manager (Sales)", "Deputy Manager (Accounts)",
  "Assistant Manager (Sales)", "Assistant Manager (Store)", "Assistant Manager",
  "Marketing Manager (Sales)", "Marketing Officer (Sales)", "Marketing Officer",
  "Officer (Sales)", "Assistant Officer (Sales)", "Executive Officer (Accounts)", "Accounts Assistant",
  "Accountant", "Cashier", "Salesperson", "Purchase Officer", "Office Assistant", "Computer Operator",
  "Store Incharge", "Store Assistant Incharge", "Store Assistant", "Delivery Supervisor", "Driver",
  "Labourer (Loader/Unloader)", "Security Guard", "Office Peon / Cleaner",
];

export default function EmployeesPage() {
  const { t, dn, dnBoth, lang } = useI18n();
  const [rows, setRows] = useState<Employee[]>([]);
  const [shops, setShops] = useState<Shop[]>([]);
  const [f, setF] = useState<Partial<Employee>>({ ...EMPTY });
  const [editId, setEditId] = useState<string | null>(null);
  const [q, setQ] = useState("");
  const [status, setStatus] = useState<"ALL" | "ACTIVE" | "INACTIVE" | "SALES">("ALL");
  const [msg, setMsg] = useState<{ kind: "ok" | "err"; text: string } | null>(null);

  const load = () => endpoints.employees().then(setRows).catch(() => {});
  useEffect(() => { load(); endpoints.shops().then(setShops).catch(() => {}); }, []);
  function reset() { setF({ ...EMPTY }); setEditId(null); }

  const shopOpts: Option[] = useMemo(
    () => shops.map((s) => ({ value: s.id, label: dn(s), sublabel: s.code, keywords: dnBoth(s) })), [shops, dn, dnBoth]);
  const shopName = (id?: string) => { const s = shops.find((x) => x.id === id); return s ? dn(s) : "—"; };
  const designationOpts: Option[] = useMemo(
    () => DESIGNATIONS.map((d) => ({ value: d, label: t(d), keywords: `${DICT[d]?.en ?? d} ${DICT[d]?.bn ?? ""}` })), [t]);

  const loadPhoto = useCallback(() => endpoints.employeePhoto(editId!), [editId]);
  const num = (v: any) => Number(v) || 0;
  const isMarketing = (f.designation ?? "").trim().toLowerCase().startsWith("marketing officer");
  const gross = num(f.basicSalary) + num(f.dailyConveyance) + (isMarketing ? num(f.transport) : 0);

  async function save() {
    setMsg(null);
    if (!f.code || !f.name) { setMsg({ kind: "err", text: t("Code and name are required.") }); return; }
    const body: Partial<Employee> = {
      ...f,
      basicSalary: num(f.basicSalary), dailyConveyance: num(f.dailyConveyance),
      transport: isMarketing ? num(f.transport) : 0,
    };
    try {
      if (editId) await endpoints.updateEmployee(editId, body);
      else await endpoints.saveEmployee(body);
      setMsg({ kind: "ok", text: t("Saved.") }); reset(); load();
    } catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }
  async function remove(id: string) {
    if (!confirm(t("Confirm delete?"))) return;
    try { await endpoints.deleteEmployee(id); setMsg({ kind: "ok", text: t("Deleted.") }); load(); }
    catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }
  function edit(e: Employee) { setF({ ...e }); setEditId(e.id); window.scrollTo({ top: 0, behavior: "smooth" }); }
  async function downloadPdf(id: string) {
    try { window.open(URL.createObjectURL(await endpoints.employeePdf(id, lang)), "_blank"); }
    catch (e: any) { setMsg({ kind: "err", text: e.message }); }
  }

  const filtered = useMemo(() => {
    const s = q.trim().toLowerCase();
    const byStatus = status === "ALL"
      ? [...rows].sort((a, b) => Number(a.active === b.active ? 0 : a.active ? -1 : 1))
      : status === "SALES" ? rows.filter((r) => r.active && r.salesperson)
      : rows.filter((r) => r.active === (status === "ACTIVE"));
    if (!s) return byStatus;
    return byStatus.filter((r) => [r.code, r.name, r.nameBn, r.designation, r.mobile]
      .filter(Boolean).some((v) => v!.toLowerCase().includes(s)));
  }, [q, rows, status]);
  const activeCount = rows.filter((r) => r.active).length;

  return (
    <div>
      <h1 className="page-title mb-5">{t("Employees")}</h1>

      <div className="card p-5 mb-6">
        {/* identity */}
        <div className="form-grid cols-3">
          <div className="field"><label>{t("Code")}</label>
            <input autoFocus className="inp" value={f.code ?? ""} onChange={(e) => setF({ ...f, code: e.target.value })} /></div>
          <div className="field"><label>{t("Name")}</label>
            <input className="inp" value={f.name ?? ""} onChange={(e) => setF((prev) => ({ ...prev, name: e.target.value, nameBn: followBanglaName(prev, e.target.value) }))} /></div>
          <div className="field"><label>{t("Name (Bangla)")} ({t("auto")})</label>
            <input className="inp" value={f.nameBn ?? ""} onChange={(e) => setF({ ...f, nameBn: e.target.value })} /></div>
          <div className="field"><label>{t("Designation")}</label>
            <SearchSelect options={designationOpts} value={f.designation ?? ""}
              onChange={(v) => setF({ ...f, designation: v, designationBn: DICT[v]?.bn ?? f.designationBn })}
              placeholder={t("Search…")} /></div>
          <div className="field"><label>{t("Designation")} ({t("Name (Bangla)")})</label>
            <input className="inp" value={f.designationBn ?? ""} onChange={(e) => setF({ ...f, designationBn: e.target.value })} /></div>
          <div className="field"><label>{t("Shop")}</label>
            <SearchSelect options={shopOpts} value={f.shopId ?? ""} onChange={(v) => setF({ ...f, shopId: v })} placeholder={t("Search…")} /></div>
          <div className="field"><label>{t("Mobile")}</label>
            <input className="inp" value={f.mobile ?? ""} onChange={(e) => setF({ ...f, mobile: e.target.value })} /></div>
          <div className="field"><label>{t("Joining date")}</label>
            <DateInput className="inp" value={f.joiningDate ?? ""} onChange={(e) => setF({ ...f, joiningDate: e.target.value })} /></div>
          <div className="field"><label>{t("NID")}</label>
            <input className="inp" value={f.nid ?? ""} onChange={(e) => setF({ ...f, nid: e.target.value })} /></div>
          <div className="field"><label>{t("Date of birth")}</label>
            <DateInput className="inp" value={f.dob ?? ""} onChange={(e) => setF({ ...f, dob: e.target.value })} /></div>
          <div className="field"><label>{t("Blood group")}</label>
            <Select className="inp" value={f.bloodGroup ?? ""} onChange={(e) => setF({ ...f, bloodGroup: e.target.value })}>
              <option value="">—</option>
              {["A+", "A-", "B+", "B-", "AB+", "AB-", "O+", "O-"].map((g) => <option key={g} value={g}>{g}</option>)}
            </Select></div>
          <div className="field"><label>{t("Emergency contact")}</label>
            <input className="inp" value={f.emergencyContact ?? ""} onChange={(e) => setF({ ...f, emergencyContact: e.target.value })} /></div>
          <div className="field"><label>{t("Present address")}</label>
            <input className="inp" value={f.presentAddress ?? ""} onChange={(e) => setF({ ...f, presentAddress: e.target.value })} /></div>
          <div className="field"><label>{t("Permanent address")}</label>
            <input className="inp" value={f.permanentAddress ?? ""} onChange={(e) => setF({ ...f, permanentAddress: e.target.value })} /></div>
          <div className="field"><label>{t("Status")}</label>
            <Select className="inp" value={f.active === false ? "INACTIVE" : "ACTIVE"} onChange={(e) => setF({ ...f, active: e.target.value === "ACTIVE" })}>
              <option value="ACTIVE">{t("Active")}</option><option value="INACTIVE">{t("Inactive")}</option>
            </Select></div>
          <div className="field"><label>{t("Salesperson")}</label>
            <label style={{ display: "flex", alignItems: "center", gap: 8, minHeight: 36, cursor: "pointer", color: "var(--text)", fontWeight: 400, fontSize: 14 }}>
              <input type="checkbox" style={{ width: 18, height: 18 }} checked={!!f.salesperson} onChange={(e) => setF({ ...f, salesperson: e.target.checked })} />
              {t("This employee is a salesperson")}</label></div>
          <PictureField key={editId ?? "new"} label={t("Employee picture")} value={f.photo} onChange={(v) => setF((x) => ({ ...x, photo: v }))}
            load={editId ? loadPhoto : undefined} />
          {f.active === false && (
            <div className="field"><label>{t("Exit date")}</label>
              <DateInput className="inp" value={f.exitDate ?? ""} onChange={(e) => setF({ ...f, exitDate: e.target.value })} /></div>
          )}
        </div>

        {/* bio-data */}
        <div className="section-label tone-info mt-5 mb-3"><IdCard size={16} />{t("Bio-data")}</div>
        <div className="form-grid cols-3">
          <div className="field"><label>{t("Father's name")}</label>
            <input className="inp" value={f.fatherName ?? ""} onChange={(e) => setF({ ...f, fatherName: e.target.value })} /></div>
          <div className="field"><label>{t("Mother's name")}</label>
            <input className="inp" value={f.motherName ?? ""} onChange={(e) => setF({ ...f, motherName: e.target.value })} /></div>
          <div className="field"><label>{t("Religion")}</label>
            <input className="inp" value={f.religion ?? ""} onChange={(e) => setF({ ...f, religion: e.target.value })} /></div>
          <div className="field"><label>{t("Nationality")}</label>
            <input className="inp" value={f.nationality ?? ""} onChange={(e) => setF({ ...f, nationality: e.target.value })} /></div>
          <div className="field"><label>{t("Height")}</label>
            <input className="inp" value={f.height ?? ""} onChange={(e) => setF({ ...f, height: e.target.value })} /></div>
          <div className="field"><label>{t("Educational qualification")}</label>
            <input className="inp" value={f.educationalQualification ?? ""} onChange={(e) => setF({ ...f, educationalQualification: e.target.value })} /></div>
          <div className="field" style={{ gridColumn: "span 2" }}><label>{t("Job experience")}</label>
            <input className="inp" value={f.jobExperience ?? ""} onChange={(e) => setF({ ...f, jobExperience: e.target.value })} /></div>
        </div>

        {/* salary profile */}
        <div className="section-label tone-info mt-5 mb-3"><Wallet size={16} />{t("Salary profile")}</div>
        <div className="form-grid cols-4">
          <div className="field"><label>{t("Basic salary")}</label>
            <input className="inp num" type="number" value={f.basicSalary ?? 0} onChange={(e) => setF({ ...f, basicSalary: Number(e.target.value) })} /></div>
          <div className="field"><label>{t("Daily Conveyance / Tiffin (Per Day)")}</label>
            <input className="inp num" type="number" value={f.dailyConveyance ?? 0} onChange={(e) => setF({ ...f, dailyConveyance: Number(e.target.value) })} /></div>
          <div className="field"><label>{t("Transport allowance")}</label>
            <input className="inp num" type="number" disabled={!isMarketing} value={isMarketing ? f.transport ?? 0 : 0}
              onChange={(e) => setF({ ...f, transport: Number(e.target.value) })} />
            <div className="h-4 leading-4 text-xs" style={{ color: "var(--muted)" }}>
              {!isMarketing && t("Marketing Officer designation only")}
            </div></div>
          <div className="field"><label>{t("Gross salary")}</label>
            <input className="inp num" value={gross.toFixed(2)} readOnly /></div>
        </div>

        <div className="mt-4 flex items-center gap-2">
          <button className="btn" onClick={save}>{editId ? t("Update") : t("Add")}</button>
          {editId && <button className="btn-ghost" onClick={reset}>{t("Cancel")}</button>}
          <TopMessage msg={msg} />
        </div>
      </div>

      <div className="mb-3 flex items-center gap-3 flex-wrap">
        <input className="inp" style={{ maxWidth: 320 }} placeholder={t("Search…")} value={q} onChange={(e) => setQ(e.target.value)} />
        {([["ALL", t("All"), rows.length, "tone-all"], ["ACTIVE", t("Active"), activeCount, "tone-ok"],
           ["INACTIVE", t("Inactive"), rows.length - activeCount, "tone-bad"],
           ["SALES", t("Salesperson"), rows.filter((r) => r.active && r.salesperson).length, "tone-all"]] as const).map(([k, label, n, tone]) => (
          <button key={k} type="button" className={`filter-btn ${tone}${status === k ? " on" : ""}`} onClick={() => setStatus(k)}>
            {label} <span className="n">{n}</span>
          </button>
        ))}
      </div>

      <div className="card table-wrap">
        <table className="tbl">
          <thead><tr>
            <th>{t("Code")}</th><th>{t("Name")}</th><th>{t("Designation")}</th><th>{t("Shop")}</th>
            <th>{t("Mobile")}</th><th className="text-right">{t("Gross salary")}</th><th>{t("Status")}</th><th className="text-right">{t("Actions")}</th>
          </tr></thead>
          <tbody>
            {filtered.map((e) => (
              <tr key={e.id}>
                <td className="font-mono text-[13px]">{e.code}</td>
                <td>{dn(e)}{e.salesperson && <span className="chip ml-2">{t("Salesperson")}</span>}</td>
                <td>{e.designation ? dn({ name: e.designation, nameBn: e.designationBn }) : "—"}</td>
                <td>{shopName(e.shopId)}</td>
                <td className="text-xs">{e.mobile ?? "—"}</td>
                <td className="num">{Number(e.grossSalary ?? 0).toFixed(2)}</td>
                <td><span className="chip" style={{ fontWeight: 600, color: e.active ? "var(--role-save)" : "var(--role-danger)",
                  background: `color-mix(in srgb, ${e.active ? "var(--role-save)" : "var(--role-danger)"} 12%, transparent)` }}>
                  {e.active ? t("Active") : t("Inactive")}</span></td>
                <td className="text-right whitespace-nowrap">
                  <button className="btn-icon mr-1" title={t("Download PDF")} onClick={() => downloadPdf(e.id)}><FileText size={14} /></button>
                  <button className="btn-icon btn-icon-edit mr-1" title={t("Edit")} onClick={() => edit(e)}><EditIcon /></button>
                  <button className="btn-icon btn-icon-del" title={t("Delete")} onClick={() => remove(e.id)}><TrashIcon /></button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}
