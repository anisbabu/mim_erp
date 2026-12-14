import type { Customer } from "@/lib/api";

/** Customers a sale can be made to: a group (any customer with others under it) is only a heading, so it is left out. */
export function salesCustomers(all: Customer[]): Customer[] {
  const groups = new Set(all.map((c) => c.parentId).filter(Boolean));
  return all.filter((c) => !groups.has(c.id));
}
