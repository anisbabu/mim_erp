package com.mim.erp.sales;

import com.mim.erp.auth.AuthPrincipal;
import com.mim.erp.auth.CurrentUserService;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.PdfKit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * Sales Person Commission: every invoice in a period, grouped by the salesperson who made it, with its net amount
 * (goods less discount plus transport, as on the Sales register) and the commission at that salesperson's rate.
 * A salesperson sees only their own invoices; managers, accountants and admins see everyone.
 */
@Service
public class CommissionService {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final JdbcTemplate jdbc;
    private final CurrentUserService currentUser;

    public CommissionService(JdbcTemplate jdbc, CurrentUserService currentUser) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
    }

    public Map<String, Object> report(LocalDate from, LocalDate to, UUID salespersonId) {
        if (to.isBefore(from)) throw new ApiException("'To' date is before 'From' date");
        AuthPrincipal me = currentUser.principal();
        if ("SALESPERSON".equals(me.role())) salespersonId = me.userId();   // own sales only

        List<Object> args = new ArrayList<>(List.of(from.toString(), to.toString()));
        String who = "";
        if (salespersonId != null) { who = " and o.salesperson_id = ?"; args.add(salespersonId); }
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select o.id, o.so_no, o.order_date, o.salesperson_id,
                   coalesce(u.full_name, u.username) as sp_name, u.full_name_bn as sp_name_bn,
                   coalesce(nullif(u.mobile, ''), e.mobile) as sp_mobile, e.designation as sp_designation,
                   coalesce(sc.kind, 'PCT') as kind, coalesce(sc.rate, 0) as rate,
                   coalesce((select sum(l.qty * l.unit_price - coalesce(l.discount_amt, 0)) from so_line l where l.so_id = o.id), 0)
                     + coalesce(o.transport_and_lifting, 0) as net
            from sales_order o
            join app_user u on u.id = o.salesperson_id
            left join employee e on e.id = u.employee_id
            left join salesperson_commission sc on sc.user_id = o.salesperson_id
            where o.order_date between ?::date and ?::date and o.status not in ('DRAFT', 'CANCELLED')
            """ + who + """
             order by sp_name, o.salesperson_id, o.order_date, o.so_no
            """, args.toArray());

        Map<UUID, Map<String, Object>> groups = new LinkedHashMap<>();
        BigDecimal totNet = BigDecimal.ZERO, totCom = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            UUID sp = (UUID) r.get("salesperson_id");
            Map<String, Object> g = groups.computeIfAbsent(sp, k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("salespersonId", k);
                m.put("name", r.get("sp_name"));
                m.put("nameBn", r.get("sp_name_bn"));
                m.put("label", label((String) r.get("sp_name"), (String) r.get("sp_mobile"), (String) r.get("sp_designation")));
                m.put("labelBn", r.get("sp_name_bn") == null ? null
                    : label((String) r.get("sp_name_bn"), (String) r.get("sp_mobile"), (String) r.get("sp_designation")));
                m.put("kind", r.get("kind"));
                m.put("rate", r.get("rate"));
                m.put("rows", new ArrayList<Map<String, Object>>());
                m.put("net", BigDecimal.ZERO);
                m.put("commission", BigDecimal.ZERO);
                return m;
            });
            BigDecimal net = ((BigDecimal) r.get("net")).setScale(2, RoundingMode.HALF_UP);
            BigDecimal rate = (BigDecimal) r.get("rate");
            BigDecimal com = "FLAT".equals(r.get("kind")) ? rate
                : net.multiply(rate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("soId", r.get("id"));
            line.put("date", r.get("order_date").toString());
            line.put("invoiceNo", PdfKit.docNo((String) r.get("so_no")));
            line.put("kind", r.get("kind"));
            line.put("rate", rate);
            line.put("net", net);
            line.put("commission", com);
            @SuppressWarnings("unchecked") List<Map<String, Object>> list = (List<Map<String, Object>>) g.get("rows");
            list.add(line);
            g.put("net", ((BigDecimal) g.get("net")).add(net));
            g.put("commission", ((BigDecimal) g.get("commission")).add(com));
            totNet = totNet.add(net);
            totCom = totCom.add(com);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", from.toString());
        out.put("to", to.toString());
        out.put("groups", new ArrayList<>(groups.values()));
        out.put("count", rows.size());
        out.put("net", totNet);
        out.put("commission", totCom);
        return out;
    }

    /** "Arif (01332-553753)"; without a mobile the designation, e.g. "Boni Amin (Hardware Sales)". */
    static String label(String name, String mobile, String designation) {
        String m = mobile == null ? "" : mobile.replaceAll("[^0-9]", "");
        if (m.startsWith("880") && m.length() == 13) m = m.substring(2);
        String extra = m.length() == 11 ? m.substring(0, 5) + "-" + m.substring(5)
            : mobile != null && !mobile.isBlank() ? mobile.trim()
            : designation != null && !designation.isBlank() ? designation.trim() : null;
        return extra == null ? name : name + " (" + extra + ")";
    }

    /** Everyone who sells: salesperson logins, plus anyone with a sale in the last two years; with their rate. */
    public List<Map<String, Object>> rates() {
        return jdbc.queryForList("""
            select u.id as "userId", coalesce(u.full_name, u.username) as name, u.full_name_bn as "nameBn", u.role, u.active,
                   coalesce(sc.kind, 'PCT') as kind, coalesce(sc.rate, 0) as rate
            from app_user u left join salesperson_commission sc on sc.user_id = u.id
            where u.role = 'SALESPERSON'
               or exists (select 1 from sales_order o where o.salesperson_id = u.id and o.order_date > current_date - 730)
            order by u.active desc, coalesce(u.full_name, u.username)
            """);
    }

    public record RateRequest(UUID userId, String kind, BigDecimal rate) {}

    @Transactional
    public List<Map<String, Object>> saveRates(List<RateRequest> list) {
        for (RateRequest r : list) {
            String kind = "FLAT".equalsIgnoreCase(r.kind()) ? "FLAT" : "PCT";
            BigDecimal rate = r.rate() == null ? BigDecimal.ZERO : r.rate().setScale(2, RoundingMode.HALF_UP);
            if (r.userId() == null) throw new ApiException("Salesperson missing");
            if (rate.signum() < 0) throw new ApiException("Commission can't be negative");
            if ("PCT".equals(kind) && rate.compareTo(HUNDRED) > 0) throw new ApiException("Commission over 100%");
            jdbc.update("""
                insert into salesperson_commission (user_id, kind, rate, updated_at) values (?, ?, ?, now())
                on conflict (user_id) do update set kind = excluded.kind, rate = excluded.rate, updated_at = now()
                where salesperson_commission.kind <> excluded.kind or salesperson_commission.rate <> excluded.rate
                """, r.userId(), kind, rate);
        }
        return rates();
    }
}
