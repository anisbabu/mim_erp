-- Bank accounts master: one row per bank account, each tied to its own ledger (the ledger keeps every posting,
-- so balances and reports are unchanged). Normal accounts sit under Bank Accounts (A-BK); overdrafts (OD) are
-- money owed to the bank and sit under Loan Accounts (L-LN).
CREATE TABLE bank_account (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    account_id   UUID NOT NULL UNIQUE REFERENCES account(id),
    bank_name    VARCHAR(120) NOT NULL,
    branch       VARCHAR(120),
    account_name VARCHAR(120),                 -- name the bank holds the account under
    account_no   VARCHAR(60),
    kind         VARCHAR(12) NOT NULL DEFAULT 'CURRENT'
                 CHECK (kind IN ('CURRENT', 'SAVINGS', 'OD', 'FDR')),
    routing_no   VARCHAR(20),
    od_limit     NUMERIC(16, 2),               -- overdraft only: how far below zero the bank allows
    note         VARCHAR(255),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Existing bank ledgers, and the overdraft ledgers under Loan Accounts: the account number is split off the name
-- ("Uttara Bank 1537 12200211772" -> bank Uttara Bank, number 1537 12200211772). Ledger names are not touched.
INSERT INTO bank_account (account_id, bank_name, account_no, kind)
SELECT a.id,
       coalesce(nullif(trim(both ' -' from regexp_replace(a.name, '[\s\-]*(\(|A/C[\s\-]*|OD[\s\-]*)?[0-9][0-9 \-]*\)?\s*$', '', 'i')), ''), a.name),
       nullif(trim(both ' -()' from substring(a.name from '([0-9][0-9 \-]*)\)?\s*$')), ''),
       CASE WHEN g.code = 'L-LN' THEN 'OD' ELSE 'CURRENT' END
FROM account a JOIN account_group g ON g.id = a.group_id
WHERE g.code = 'A-BK' OR (g.code = 'L-LN' AND a.name ~* '(^|[^a-z])OD([^a-z]|$)');
