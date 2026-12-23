-- Purchase with the price not given yet: goods come on the supplier's challan with qty only; the bill and the
-- real prices come later. Until then the stock is valued at an estimated price (the last purchase price).

-- the supplier has not given prices on this purchase invoice
alter table purchase_order add column price_pending boolean not null default false;

-- a receipt line still at the estimated price; billed_price = the real price once the bill is entered
alter table grn_line add column price_pending boolean not null default false;
alter table grn_line add column billed_price numeric(14,4);

-- the supplier's delivery challan number
alter table goods_receipt add column supplier_challan_no varchar(60);

-- a transfer-in layer remembers the layer it came from, so a later price fix can follow the stock
alter table stock_layer add column source_layer_id uuid references stock_layer(id);
create index stock_layer_source_idx on stock_layer(source_layer_id) where source_layer_id is not null;

-- each cost change made when a bill fixed an estimated price, so cancelling the bill can put it back
create table price_fix (
    id          uuid primary key default gen_random_uuid(),
    bill_id     uuid not null references supplier_bill(id),
    grn_line_id uuid not null references grn_line(id),
    layer_id    uuid references stock_layer(id),
    dc_line_id  uuid references dc_line(id),
    delta       numeric(14,4) not null,          -- added to unit_cost
    created_at  timestamptz not null default now()
);
create index price_fix_bill_idx on price_fix(bill_id);

-- progress gains the number of receipt lines still at an estimated price (receipt not billed yet)
create or replace view po_progress as
select p.id as po_id, p.supplier_id, p.status,
       case when bool_and(l.qty_balance = l.qty_ordered) then 'PENDING'
            when bool_and(l.qty_balance = 0) then 'DONE' else 'PARTIAL' end as receipt_status,
       coalesce((select sum(gb.to_bill) from grn_billing gb
                 where gb.po_id = p.id and gb.bill_id is null and gb.to_bill > 0), 0) as unbilled,
       coalesce((select sum(o.amount) from supplier_bill_open o where o.po_id = p.id), 0) as billed,
       coalesce((select sum(o.open_amount) from supplier_bill_open o where o.po_id = p.id), 0) as remaining,
       (select count(*) from grn_line gl join goods_receipt g on g.id = gl.grn_id join grn_billing gb on gb.grn_id = g.id
         where g.po_id = p.id and gl.price_pending and gl.billed_price is null and gb.bill_id is null) as price_pending_lines,
       (select string_agg(g.supplier_challan_no, ', ' order by g.receipt_date, g.grn_no) from goods_receipt g
         where g.po_id = p.id and g.supplier_challan_no is not null) as challans
from purchase_order p join po_line l on l.po_id = p.id
group by p.id, p.supplier_id, p.status;
