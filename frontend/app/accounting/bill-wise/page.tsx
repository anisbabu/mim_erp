"use client";
import { Fragment, useEffect, useMemo, useState } from "react";
import DateInput from "@/components/DateInput";
import PageHeader from "@/components/PageHeader";
import SearchSelect, { type Option } from "@/components/SearchSelect";
import TopMessage from "@/components/TopMessage";
import { ReportTitle, Toolbar, savePdf } from "@/components/reports/ReportKit";
import { endpoints, fmtDate, type BillWiseReport, type Customer, type Supplier, type SupplierGroup } from "@/lib/api";
import { fmtDrCr, fmtMoney, today } from "@/lib/fmt";
import { downloadXlsx, type XlsxRow } from "@/lib/xlsx";
import { useI18n } from "@/lib/i18n";
import IconButton from "@/components/IconButton";

/** Bill wise details: open bills on a date, the payments against each, party and group totals, days overdue. */
export default function BillWisePage() {
  const { t, lang, dn, dnBoth } = useI18n();
  const [type, setType] = useState<"SUPPLIER" | "CUSTOMER">("SUPPLIER");
  const [asOf, setAsOf] = useState(today());
  const [groupId, setGroupId] = useState("");
  const [partyId, setPartyId] = useState("");
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [customers, setCustomers] = useState<Customer[]>([]);
  const [groups, setGroups] = useState<SupplierGroup[]>([]);
  const [rep, setRep] = useState<BillWiseReport | null>(null);
  const [err, setErr] = useState("");

  useEffect(() => {
    endpoints.suppliers().then(setSuppliers).catch((e) => setErr(e.message));
    endpoints.supplierGroups().then(setGroups).catch((e) => setErr(e.message));
    endpoints.customers().then(setCustomers).catch((e) => setErr(e.message));
  }, []);

  const query = `type=${type}&asOf=${asOf}${partyId ? `&partyId=${partyId}` : ""}${groupId ? `&groupId=${groupId}` : ""}`;
  useEffect(() => {
    if (!asOf) return;
    let stop = false;
    setRep(null); setErr("");
    endpoints.billWise(query).then((r) => { if (!stop) setRep(r); }).catch((e) => { if (!stop) setErr(e.message); });
    return () => { stop = true; };
  }, [query, asOf]);

  const sup = type === "SUPPLIER";
  const partyOpts: Option[] = useMemo(() => [{ value: "", label: sup ? t("All suppliers") : t("All customers") },
    ...(sup ? suppliers.filter((s) => !groupId || s.groupId === groupId) : customers)
      .map((p) => ({ value: p.id, label: dn(p), sublabel: p.code, keywords: dnBoth(p) }))],
  [sup, suppliers, customers, groupId, dn, dnBoth, t]);
  const groupOpts: Option[] = useMemo(() => [{ value: "", label: t("All groups") }, ...groups.map((g) => ({ value: g.id, label: dn(g), keywords: dnBoth(g) }))],
    [groups, dn, dnBoth, t]);

  const pick = (x: { name?: string | null; nameBn?: string | null }) => (lang === "bn" && x.nameBn) || x.name || t("No group");
  // a bill is credit for a supplier and debit for a customer; payments the other way round
  const sides = (billed: number | null, paid: number | null) => (sup ? [paid, billed] : [billed, paid]);
  const signed = (n: number) => (sup ? -Number(n) : Number(n));
  const file = `bill-wise-${type.toLowerCase()}-${asOf}${lang === "bn" ? "-bn" : ""}`;

  const Figures = ({ billed, paid, balance, days }: { billed: number | null; paid: number | null; balance?: number; days?: number }) => (<>
    {sides(billed, paid).map((v, i) => <td key={i} className="n">{v == null ? "" : fmtMoney(v)}</td>)}
    <td className="n">{balance == null ? "" : fmtDrCr(signed(balance))}</td>
    <td className="n" style={days ? { color: "var(--role-danger)" } : undefined}>{days ?? ""}</td>
  </>);

  function excel() {
    if (!rep) return;
    const rows: XlsxRow[] = [
      { cells: [t("Bill wise details")], bold: true }, [`${t("As at")} ${fmtDate(rep.asOf)}`], [],
      { cells: [t("Group"), sup ? t("Supplier") : t("Customer"), t("Bill no"), t("Ref no"), t("Bill date"), t("Due date"), t("Payment date"),
        t("Debit"), t("Credit"), t("Balance"), t("Overdue (days)")], bold: true }];
    const nums = (b: number | null, p: number | null, bal?: number) => [...sides(b, p).map((v) => (v == null ? "" : Number(v))), bal == null ? "" : signed(bal)];
    rep.groups.forEach((g) => {
      g.parties.forEach((p) => {
        const who = [pick(g), pick(p)];
        p.bills.forEach((b) => {
          rows.push([...who, b.docNo, b.ref, fmtDate(b.date), fmtDate(b.dueDate), "", ...nums(b.amount, null, b.payments.length ? undefined : b.balance), b.overdueDays]);
          b.payments.forEach((m) => rows.push([...who, m.docNo, m.ref, "", "", fmtDate(m.date), ...nums(null, m.amount)]));
          if (b.payments.length) rows.push({ cells: [...who, t("Bill total"), "", "", "", "", ...nums(b.amount, b.paid, b.balance)], bold: true });
        });
        p.advances.forEach((a) => rows.push([...who, a.docNo, t("Advance"), "", "", fmtDate(a.date), ...nums(null, a.amount, -a.amount)]));
        if (Number(p.settled) > 0) rows.push([...who, t("Bills paid in full"), "", "", "", "", ...nums(p.settled, p.settled)]);
        rows.push({ cells: [...who, t("Party total"), "", "", "", "", ...nums(p.billed, p.paid, p.balance)], bold: true });
      });
      if (g.parties.length > 1) rows.push({ cells: [pick(g), t("Group total"), "", "", "", "", "", ...nums(g.billed, g.paid, g.balance)], bold: true });
    });
    rows.push({ cells: [t("Grand total"), "", "", "", "", "", "", ...nums(rep.billed, rep.paid, rep.balance)], bold: true });
    downloadXlsx(`${file}.xlsx`, rows, "Bill wise");
  }

  return (
    <div>
      <style>{".rpt th { white-space: normal; }"}</style>
      <div className="no-print">
        <PageHeader crumbs={["Accounting", "Reports"]} title={t("Bill wise details")}
          subtitle={t("Every open bill on a date, with the payments against it and the days overdue.")}
          actions={<IconButton kind="excel" title={t("Download Excel")} disabled={!rep} onClick={excel} />} />
      </div>
      <Toolbar onPdf={rep ? () => savePdf(() => endpoints.reportPdfQuery("reports/bill-wise", query, lang), `${file}.pdf`, setErr) : undefined}>
        <div className="field"><label>{t("Party type")}</label>
          <div className="flex gap-1">
            {(["SUPPLIER", "CUSTOMER"] as const).map((k) => (
              <button key={k} type="button" aria-pressed={type === k} className={type === k ? "btn" : "btn-ghost"}
                onClick={() => { setType(k); setPartyId(""); setGroupId(""); }}>{k === "SUPPLIER" ? t("Supplier") : t("Customer")}</button>))}
          </div></div>
        <div className="field"><label>{t("As at")}</label>
          <DateInput className="inp" value={asOf} onChange={(e) => setAsOf(e.target.value)} /></div>
        {sup && <div className="field" style={{ minWidth: 260 }}><label>{t("Supplier group")}</label>
          <SearchSelect options={groupOpts} value={groupId} onChange={(v) => { setGroupId(v); setPartyId(""); }} placeholder={t("All groups")} /></div>}
        <div className="field" style={{ minWidth: 300 }}><label>{sup ? t("Supplier") : t("Customer")}</label>
          <SearchSelect options={partyOpts} value={partyId} onChange={setPartyId} placeholder={t("Search…")} /></div>
      </Toolbar>
      <TopMessage err={err} />
      <div className="report-sheet">
        <ReportTitle name={t("Bill wise details")} period={`${t("As at")} ${fmtDate(asOf)}`} />
        {!rep && !err && <p className="muted text-sm">{t("Loading…")}</p>}
        {rep && <div className="table-wrap">
          <table className="rpt" style={{ minWidth: lang === "bn" ? 1150 : 1040 }}>
            <colgroup><col /><col />{(lang === "bn" ? [108, 108, 112, 150, 150, 178, 90] : [96, 96, 110, 130, 130, 155, 86]).map((w, i) => <col key={i} style={{ width: w }} />)}</colgroup>
            <thead><tr>
              <th className="l">{t("Bill no")}</th><th className="l">{t("Ref no")}</th><th className="l">{t("Bill date")}</th>
              <th className="l">{t("Due date")}</th><th className="l">{t("Payment date")}</th>
              <th className="n">{t("Debit")}</th><th className="n">{t("Credit")}</th><th className="n">{t("Balance")}</th>
              <th className="n">{t("Overdue (days)")}</th>
            </tr></thead>
            <tbody>
              {rep.groups.length === 0 && <tr><td colSpan={9} className="l muted">{t("Nothing outstanding.")}</td></tr>}
              {rep.groups.map((g, gi) => (
                <Fragment key={gi}>
                  <tr className="grp"><td colSpan={9} className="l">{pick(g)}</td></tr>
                  {g.parties.map((p) => (
                    <Fragment key={p.partyId}>
                      <tr><td colSpan={9} className="l font-semibold" style={{ paddingLeft: 18 }}>{pick(p)}</td></tr>
                      {p.bills.map((b, i) => (
                        <Fragment key={i}>
                          <tr><td className="l" style={{ paddingLeft: 28 }} title={b.docNo}>{b.docNo}</td><td className="l" title={b.ref ?? ""}>{b.ref}</td>
                            <td className="l">{fmtDate(b.date)}</td><td className="l">{fmtDate(b.dueDate)}</td><td />
                            <Figures billed={b.amount} paid={null} balance={b.payments.length ? undefined : b.balance} days={b.overdueDays} /></tr>
                          {b.payments.map((m, j) => (
                            <tr key={j}><td className="l" style={{ paddingLeft: 28 }} title={m.docNo}>{m.docNo}</td><td className="l" title={m.ref ?? ""}>{m.ref}</td>
                              <td /><td /><td className="l">{fmtDate(m.date)}</td><Figures billed={null} paid={m.amount} /></tr>))}
                          {b.payments.length > 0 && <tr className="font-semibold"><td colSpan={5} className="l" style={{ paddingLeft: 28 }}>{t("Bill total")}</td>
                            <Figures billed={b.amount} paid={b.paid} balance={b.balance} /></tr>}
                        </Fragment>))}
                      {p.advances.map((a, i) => (
                        <tr key={`a${i}`}><td className="l" style={{ paddingLeft: 28 }} title={a.docNo}>{a.docNo}</td><td className="l">{t("Advance")}</td>
                          <td /><td /><td className="l">{fmtDate(a.date)}</td><Figures billed={null} paid={a.amount} balance={-a.amount} /></tr>))}
                      {Number(p.settled) > 0 && <tr className="muted"><td colSpan={5} className="l" style={{ paddingLeft: 28 }}>{t("Bills paid in full")}</td>
                        <Figures billed={p.settled} paid={p.settled} /></tr>}
                      <tr className="font-semibold"><td colSpan={5} className="l" style={{ paddingLeft: 18 }}>{t("Party total")}</td>
                        <Figures billed={p.billed} paid={p.paid} balance={p.balance} /></tr>
                    </Fragment>))}
                  {g.parties.length > 1 && <tr className="grp"><td colSpan={5} className="l">{t("Group total")}: {pick(g)}</td>
                    <Figures billed={g.billed} paid={g.paid} balance={g.balance} /></tr>}
                </Fragment>))}
            </tbody>
            {rep.groups.length > 0 && <tfoot><tr><td colSpan={5} className="l">{t("Grand total")}</td>
              <Figures billed={rep.billed} paid={rep.paid} balance={rep.balance} /></tr></tfoot>}
          </table>
        </div>}
      </div>
    </div>
  );
}
