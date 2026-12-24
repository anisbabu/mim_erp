import type { Customer } from "@/lib/api";

/** A salesperson's Market Bill ledger, e.g. "MARKET BILL (CASH) (RUHUL)": the real buyer is typed as the client name. */
export function isMarketBill(c?: Customer): boolean {
  return !!c && c.name.toUpperCase().includes("MARKET BILL");
}

/** Customers a sale can be made to: a group (any customer with others under it) is only a heading, so it is left out. */
export function salesCustomers(all: Customer[]): Customer[] {
  const groups = new Set(all.map((c) => c.parentId).filter(Boolean));
  return all.filter((c) => !groups.has(c.id));
}
