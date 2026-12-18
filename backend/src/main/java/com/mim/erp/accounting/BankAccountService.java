package com.mim.erp.accounting;

import com.mim.erp.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Bank accounts: the one list every module picks a bank from. Each bank account owns a ledger — normal accounts
 * under Bank Accounts (A-BK), overdrafts under Loan Accounts (L-LN) — and every posting stays on that ledger, so
 * this adds the bank's details without changing any balance or report.
 */
@Service
public class BankAccountService {
    private static final Set<String> KINDS = Set.of("CURRENT", "SAVINGS", "OD", "FDR");

    private final BankAccountRepository banks;
    private final AccountRepository accounts;
    private final AccountGroupRepository groups;
    private final LedgerService ledgers;
    private final FinancialYearRepository years;
    private final JdbcTemplate jdbc;

    public BankAccountService(BankAccountRepository banks, AccountRepository accounts, AccountGroupRepository groups,
                              LedgerService ledgers, FinancialYearRepository years, JdbcTemplate jdbc) {
        this.banks = banks; this.accounts = accounts; this.groups = groups;
        this.ledgers = ledgers; this.years = years; this.jdbc = jdbc;
    }

    public record SaveRequest(String bankName, String branch, String accountName, String accountNo, String kind,
                              String routingNo, BigDecimal odLimit, String note, Boolean active, Boolean defaultDeposit,
                              BigDecimal openingBalance) {}

    /**
     * Every bank account with its ledger and balance in the current financial year. Balance is what the bank
     * holds for us; on an overdraft it is what we owe the bank (both shown as a positive number when normal).
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(boolean activeOnly) {
        FinancialYear fy = years.findByIsCurrentTrue().orElse(null);
        String fyId = fy == null ? null : fy.getId().toString();
        String start = fy == null ? "1900-01-01" : fy.getStartDate().toString();
        String end = fy == null ? "2999-12-31" : fy.getEndDate().toString();
        return jdbc.queryForList("""
            select b.id, b.account_id, a.code, a.name as ledger_name, b.bank_name, b.branch, b.account_name, b.account_no,
                   b.kind, b.routing_no, b.od_limit, b.note, a.active, a.default_deposit,
                   (case when b.kind = 'OD' then -1 else 1 end) * (coalesce(ob.debit,0) - coalesce(ob.credit,0)) as opening_balance,
                   (case when b.kind = 'OD' then -1 else 1 end)
                     * (coalesce(ob.debit,0) - coalesce(ob.credit,0) + coalesce(mv.debit,0) - coalesce(mv.credit,0)) as balance
            from bank_account b join account a on a.id = b.account_id
            left join opening_balance ob on ob.account_id = a.id and ob.financial_year_id = ?::uuid
            left join (select jl.account_id, sum(jl.debit) debit, sum(jl.credit) credit
                       from journal_line jl join journal_entry je on je.id = jl.journal_id
                       where je.entry_date between ?::date and ?::date group by jl.account_id) mv on mv.account_id = a.id
            where (? = false or a.active)
            order by (b.kind = 'OD'), a.default_deposit desc, b.bank_name, b.account_no
        """, fyId, start, end, activeOnly);
    }

    @Transactional
    public Map<String, Object> save(UUID id, SaveRequest r) {
        String bankName = clean(r.bankName());
        if (bankName == null) throw new ApiException("Enter the bank name");
        String kind = r.kind() == null ? "CURRENT" : r.kind().trim().toUpperCase();
        if (!KINDS.contains(kind)) throw new ApiException("Pick the account type");
        boolean od = "OD".equals(kind);
        if (od && Boolean.TRUE.equals(r.defaultDeposit())) throw new ApiException("An overdraft can't be the default bank");
        if (r.odLimit() != null && r.odLimit().signum() < 0) throw new ApiException("The overdraft limit can't be negative");
        String accountNo = clean(r.accountNo());
        String ledgerName = bankName + (od ? " OD" : "") + (accountNo == null ? "" : " " + accountNo);
        if (ledgerName.length() > 120) ledgerName = ledgerName.substring(0, 120);

        BankAccount b;
        Account a;
        if (id == null) {
            String head = od ? "L-LN" : "A-BK";
            AccountGroup g = groups.findByCode(head).orElseThrow(() -> new ApiException("Account head " + head + " is missing"));
            a = new Account();
            a.setCode(nextCode(head));
            a.setName(ledgerName);
            a.setGroupId(g.getId());
            a.setDefaultDeposit(Boolean.TRUE.equals(r.defaultDeposit()));
            a = ledgers.createLedger(a);
            b = new BankAccount();
            b.setAccountId(a.getId());
        } else {
            b = banks.findById(id).orElseThrow(() -> new ApiException("Bank account not found"));
            if (od != "OD".equals(b.getKind()))
                throw new ApiException("An account can't change between overdraft and bank account - add a new one instead");
            a = accounts.findById(b.getAccountId()).orElseThrow(() -> new ApiException("Ledger not found"));
            Account in = new Account();
            in.setName(ledgerName);
            in.setDescription(a.getDescription());
            in.setActive(r.active() == null ? a.isActive() : r.active());
            in.setDefaultDeposit(r.defaultDeposit() == null ? a.isDefaultDeposit() : r.defaultDeposit());
            if (!in.isActive() && in.isDefaultDeposit()) throw new ApiException("The default bank can't be made inactive - pick another default first");
            a = ledgers.updateLedger(a.getId(), in);
        }
        b.setBankName(bankName);
        b.setBranch(clean(r.branch()));
        b.setAccountName(clean(r.accountName()));
        b.setAccountNo(accountNo);
        b.setKind(kind);
        b.setRoutingNo(clean(r.routingNo()));
        b.setOdLimit(od ? r.odLimit() : null);
        b.setNote(clean(r.note()));
        b = banks.save(b);
        banks.flush();
        accounts.flush();   // the new ledger must be in the database before the opening balance row points at it
        if (r.openingBalance() != null) setOpening(a.getId(), od, r.openingBalance());
        final UUID saved = b.getId();
        return list(false).stream().filter(m -> saved.equals(m.get("id"))).findFirst().orElseThrow();
    }

    /** Opening balance in the current financial year: money in the bank, or on an overdraft the amount owed. */
    private void setOpening(UUID accountId, boolean od, BigDecimal amount) {
        FinancialYear fy = years.findByIsCurrentTrue().orElseThrow(() -> new ApiException("No current financial year set"));
        if ("CLOSED".equals(fy.getStatus())) throw new ApiException("The financial year is closed");
        BigDecimal dr = od ? amount.negate() : amount;   // a bank holding money is a debit; an overdraft owed is a credit
        BigDecimal debit = dr.signum() > 0 ? dr : BigDecimal.ZERO, credit = dr.signum() < 0 ? dr.negate() : BigDecimal.ZERO;
        int n = jdbc.update("update opening_balance set debit = ?, credit = ? where financial_year_id = ? and account_id = ?",
            debit, credit, fy.getId(), accountId);
        if (n == 0 && dr.signum() != 0)
            jdbc.update("insert into opening_balance (id, financial_year_id, account_id, debit, credit) values (gen_random_uuid(), ?, ?, ?, ?)",
                fy.getId(), accountId, debit, credit);
    }

    /** Next ledger code under a head, in its own style: A-BK-016, L-LN-024. */
    private String nextCode(String head) {
        Integer max = jdbc.queryForObject(
            "select max(substring(code from '-([0-9]+)$')::int) from account where code ~ ('^' || ? || '-[0-9]+$')",
            Integer.class, head);
        int n = max == null ? 1 : max + 1;
        String code = String.format("%s-%03d", head, n);
        while (accounts.findByCode(code).isPresent()) code = String.format("%s-%03d", head, ++n);
        return code;
    }

    private static String clean(String s) { return s == null || s.isBlank() ? null : s.trim(); }
}
