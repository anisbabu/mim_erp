package com.mim.erp.accounting;

import com.mim.erp.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Credit customers with their balance on a date, and the owner's New Year letter: dues cleared, or the amount still due. */
@Service
public class CreditCustomerService {

    private final JdbcTemplate jdbc;
    private final OfficeReportService office;

    public CreditCustomerService(JdbcTemplate jdbc, OfficeReportService office) { this.jdbc = jdbc; this.office = office; }

    /** due = true: the letter that states the amount owed; false: the one that thanks for clearing all dues. */
    public record LetterRequest(List<UUID> customerIds, LocalDate letterDate, LocalDate paidUpTo, boolean letterhead, boolean due) {}

    /**
     * Every party customer, A to Z. Left out: group headings (customers other customers sit under) unless they have
     * a balance of their own, and Market Bill ledgers, which hold a salesperson's walk-in sales, not a customer.
     * balance is positive when the customer owes us. lastSale is the last bill made on credit, if any.
     */
    public List<Map<String, Object>> list(LocalDate asOf) {
        return jdbc.queryForList("""
            select c.id, c.code, c.name, c.name_bn as "nameBn", c.mobile,
                   g.id as "groupId", g.name as "group", g.name_bn as "groupBn",
                   coalesce(b.balance, 0) as balance, b.last_sale::text as "lastSale"
            from customer c
            left join customer g on g.id = c.parent_id
            left join (select party_id, sum(case kind when 'BILL' then amount else -amount end) as balance,
                              max(doc_date) filter (where kind = 'BILL' and source_type in ('SALES_DELIVERY','SALES_INVOICE')) as last_sale
                       from party_item where party_type = 'CUSTOMER' and doc_date <= ?::date group by party_id) b on b.party_id = c.id
            where c.type = 'PARTY' and upper(c.name) not like '%MARKET BILL%'
              and (b.party_id is not null or not exists (select 1 from customer k where k.parent_id = c.id))
            order by c.name, c.code
        """, asOf.toString());
    }

    /** One page per customer. Refused as a whole when the letter would be untrue for any of them on the paid-up-to date. */
    public byte[] letters(LetterRequest r) {
        if (r.customerIds() == null || r.customerIds().isEmpty()) throw new ApiException("Choose at least one customer");
        LocalDate upTo = r.paidUpTo() == null ? LocalDate.now() : r.paidUpTo();
        if (upTo.isAfter(LocalDate.now())) throw new ApiException("The balance date cannot be in the future");
        Set<UUID> wanted = new HashSet<>(r.customerIds());
        List<Map<String, Object>> chosen = list(upTo).stream().filter(c -> wanted.contains((UUID) c.get("id"))).toList();
        if (chosen.size() != wanted.size()) throw new ApiException("Some of the chosen customers are not credit customers");
        List<String> wrong = chosen.stream().filter(c -> (((BigDecimal) c.get("balance")).signum() > 0) != r.due()).map(c -> (String) c.get("name")).toList();
        if (!wrong.isEmpty())
            throw new ApiException((r.due() ? "This letter states an amount due, but these customers owe nothing: "
                    : "This letter says all dues are paid, but these customers still owe money: ")
                + String.join(", ", wrong.subList(0, Math.min(5, wrong.size()))) + (wrong.size() > 5 ? " and " + (wrong.size() - 5) + " more" : ""));
        Map<UUID, CustomerLetterPdf.Summary> summaries = summaries(upTo);
        // the summary comes from the ledger, the balance from the open bills: never print a letter in which they differ
        List<String> differ = chosen.stream().filter(c -> {
            CustomerLetterPdf.Summary s = summaries.get((UUID) c.get("id"));
            return (s == null ? BigDecimal.ZERO : s.closing()).compareTo((BigDecimal) c.get("balance")) != 0;
        }).map(c -> (String) c.get("name")).toList();
        if (!differ.isEmpty())
            throw new ApiException("The ledger does not agree with the open bills for: " + String.join(", ", differ.subList(0, Math.min(5, differ.size()))));
        List<CustomerLetterPdf.Letter> letters = chosen.stream().map(c -> {
            String bn = (String) c.get("nameBn");
            return new CustomerLetterPdf.Letter(bn == null || bn.isBlank() ? (String) c.get("name") : bn, r.due() ? (BigDecimal) c.get("balance") : null,
                summaries.get((UUID) c.get("id")));
        }).toList();
        return CustomerLetterPdf.render(letters, r.letterDate() == null ? LocalDate.now() : r.letterDate(), upTo, r.letterhead());
    }

    /**
     * All business with each customer from the day the books start to {@code upTo}, as in the debtor wise report.
     * What was bought before that day is known only as an opening balance, so the letter prints the period.
     * Customers with no entries are left out.
     */
    Map<UUID, CustomerLetterPdf.Summary> summaries(LocalDate upTo) {
        LocalDate start = jdbc.queryForObject("""
            select coalesce((select min(f.start_date) from financial_year f
                             where exists (select 1 from opening_balance o where o.financial_year_id = f.id)),
                            (select min(entry_date) from journal_entry))
        """, LocalDate.class);
        LocalDate from = start == null || start.isAfter(upTo) ? upTo : start;
        Map<UUID, CustomerLetterPdf.Summary> out = new HashMap<>();
        for (Map<String, Object> g : OfficeReportService.rowsOf(Map.of("rows", office.debtorProfit(from, upTo, null).get("groups"))))
            for (Map<String, Object> r : OfficeReportService.rowsOf(g))
                out.put((UUID) r.get("id"), new CustomerLetterPdf.Summary(from,
                    ((BigDecimal) r.get("bill")).subtract((BigDecimal) r.get("returns")), (BigDecimal) r.get("collection"),
                    (BigDecimal) r.get("closing")));
        return out;
    }
}
