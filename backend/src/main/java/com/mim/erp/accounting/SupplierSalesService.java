package com.mim.erp.accounting;

import com.mim.erp.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * What each customer bought, split by the supplier the goods came from. The bills are those of the sales register,
 * so the two reports always agree: goods (after discount) + transport and lifting = the bills; returns come off after that.
 */
@Service
public class SupplierSalesService {

    static final String NO_SUPPLIER = "NO SUPPLIER";

    private final JdbcTemplate jdbc;
    private final ReportService reports;
    private final CreditCustomerService creditCustomers;

    public SupplierSalesService(JdbcTemplate jdbc, ReportService reports, CreditCustomerService creditCustomers) {
        this.jdbc = jdbc; this.reports = reports; this.creditCustomers = creditCustomers;
    }

    /** One product on one bill; amount is after discount. */
    record Line(LocalDate date, String billNo, String name, String nameBn, BigDecimal qty, BigDecimal rate, BigDecimal discount, BigDecimal amount) {}

    record Supplier(String name, int bills, BigDecimal qty, BigDecimal amount, List<Line> lines) {}

    record Month(int year, int month, int bills, BigDecimal qty, BigDecimal amount) {}

    record Customer(UUID id, String code, String name, String nameBn, String mobile, int bills, BigDecimal qty, BigDecimal goods,
                    BigDecimal transport, BigDecimal returns, BigDecimal net, List<Supplier> suppliers, List<Month> months) {}

    /** details = every bill line under its supplier; separate = one PDF per customer, in a zip. */
    public record PdfRequest(List<UUID> customerIds, LocalDate from, LocalDate to, boolean details, boolean separate) {}

    /** Customers with sales in the period, A to Z, without the bill lines. credit = the credit customers only. */
    public List<Map<String, Object>> list(LocalDate from, LocalDate to, boolean credit) {
        Set<UUID> wanted = new HashSet<>();
        if (credit) for (Map<String, Object> c : creditCustomers.list(to)) wanted.add((UUID) c.get("id"));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Customer c : customers(from, to, null)) {
            if (credit && !wanted.contains(c.id())) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.id()); m.put("code", c.code()); m.put("name", c.name()); m.put("nameBn", c.nameBn());
            m.put("bills", c.bills()); m.put("qty", c.qty()); m.put("goods", c.goods());
            m.put("transport", c.transport()); m.put("returns", c.returns()); m.put("net", c.net());
            m.put("suppliers", c.suppliers().stream().map(s -> Map.of("name", s.name(), "bills", s.bills(), "qty", s.qty(), "amount", s.amount())).toList());
            out.add(m);
        }
        return out;
    }

    /** One PDF with every chosen customer from a new page, or a zip with a PDF for each. */
    public byte[] print(PdfRequest r, boolean bn) {
        if (r.customerIds() == null || r.customerIds().isEmpty()) throw new ApiException("Choose at least one customer");
        if (r.from() == null || r.to() == null) throw new ApiException("Choose the dates");
        List<Customer> chosen = customers(r.from(), r.to(), r.customerIds());
        if (chosen.isEmpty()) throw new ApiException("No sales to the chosen customers in this period");
        if (!r.separate()) return OfficeReportPdf.supplierSales(chosen, r.from(), r.to(), r.details(), bn);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (Customer c : chosen) {   // the code keeps two customers of the same name apart
                zip.putNextEntry(new ZipEntry((c.name() + " " + c.code()).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", "-").trim() + ".pdf"));
                zip.write(OfficeReportPdf.supplierSales(List.of(c), r.from(), r.to(), r.details(), bn));
                zip.closeEntry();
            }
        } catch (java.io.IOException e) {
            throw new ApiException("Could not create the files: " + e.getMessage());
        }
        return out.toByteArray();
    }

    /** ids null = every customer. */
    @SuppressWarnings("unchecked")
    List<Customer> customers(LocalDate from, LocalDate to, Collection<UUID> ids) {
        Map<UUID, List<Map<String, Object>>> bills = new LinkedHashMap<>();
        for (Map<String, Object> b : ReportService.billsInOrder(reports.salesRegister(from, to, "ALL", ids)))
            bills.computeIfAbsent((UUID) b.get("customerId"), k -> new ArrayList<>()).add(b);
        Map<UUID, BigDecimal> returns = new HashMap<>();
        jdbc.query("select customer_id, sum(goods_value) as v from sales_return where return_date between ?::date and ?::date group by customer_id",
            rs -> { returns.put(rs.getObject("customer_id", UUID.class), rs.getBigDecimal("v")); }, from.toString(), to.toString());

        List<Customer> out = new ArrayList<>();
        bills.forEach((id, list) -> {
            Map<String, List<Line>> bySupplier = new HashMap<>();
            Map<String, List<Line>> byMonth = new TreeMap<>();
            BigDecimal transport = BigDecimal.ZERO;
            for (Map<String, Object> b : list) {
                transport = transport.add((BigDecimal) b.get("transport"));
                LocalDate day = LocalDate.parse((String) b.get("date"));
                for (Map<String, Object> l : (List<Map<String, Object>>) b.get("lines")) {
                    BigDecimal discount = (BigDecimal) l.get("discount");
                    Line x = new Line(day, String.valueOf(b.get("refNo")), (String) l.get("name"), (String) l.get("nameBn"),
                        (BigDecimal) l.get("qty"), (BigDecimal) l.get("rate"), discount, ((BigDecimal) l.get("amount")).subtract(discount));
                    String tag = (String) l.get("supplier");
                    bySupplier.computeIfAbsent(tag == null || tag.isBlank() ? NO_SUPPLIER : tag.trim().toUpperCase(Locale.ROOT), k -> new ArrayList<>()).add(x);
                    byMonth.computeIfAbsent(day.toString().substring(0, 7), k -> new ArrayList<>()).add(x);
                }
            }
            List<Supplier> suppliers = new ArrayList<>();
            bySupplier.forEach((name, ls) -> suppliers.add(new Supplier(name, billCount(ls), qty(ls), amount(ls), ls)));
            suppliers.sort(Comparator.comparing(Supplier::amount).reversed().thenComparing(Supplier::name));
            List<Month> months = byMonth.entrySet().stream().map(e -> new Month(Integer.parseInt(e.getKey().substring(0, 4)),
                Integer.parseInt(e.getKey().substring(5)), billCount(e.getValue()), qty(e.getValue()), amount(e.getValue()))).toList();
            Map<String, Object> first = list.get(0);
            BigDecimal goods = suppliers.stream().map(Supplier::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal back = returns.getOrDefault(id, BigDecimal.ZERO);
            out.add(new Customer(id, (String) first.get("customerCode"), (String) first.get("customer"), (String) first.get("customerBn"),
                (String) first.get("customerMobile"), list.size(), suppliers.stream().map(Supplier::qty).reduce(BigDecimal.ZERO, BigDecimal::add), goods,
                transport, back, goods.add(transport).subtract(back), suppliers, months));
        });
        out.sort(Comparator.comparing((Customer c) -> c.name().toUpperCase(Locale.ROOT)).thenComparing(Customer::code));
        return out;
    }

    private static int billCount(List<Line> l) { return (int) l.stream().map(Line::billNo).distinct().count(); }
    static BigDecimal qty(List<Line> l) { return l.stream().map(Line::qty).reduce(BigDecimal.ZERO, BigDecimal::add); }
    static BigDecimal amount(List<Line> l) { return l.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add); }
}
