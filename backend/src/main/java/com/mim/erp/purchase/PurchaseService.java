package com.mim.erp.purchase;

import com.mim.erp.accounting.AccountingService;
import com.mim.erp.accounting.AccountingService.Leg;
import com.mim.erp.accounting.BillService;
import com.mim.erp.accounting.LedgerService;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocNumberService;
import com.mim.erp.inventory.InventoryService;
import com.mim.erp.master.ProductRepository;
import com.mim.erp.master.SupplierRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Service
public class PurchaseService {

    private final PurchaseOrderRepository pos;
    private final PoLineRepository poLines;
    private final GoodsReceiptRepository grns;
    private final ProductRepository products;
    private final SupplierRepository suppliers;
    private final InventoryService inventory;
    private final AccountingService accounting;
    private final LedgerService ledgers;
    private final DocNumberService docNo;
    private final BillService bills;
    private final SupplierBillService supplierBills;
    private final PoStatusService poStatus;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public PurchaseService(PurchaseOrderRepository pos, PoLineRepository poLines,
                           GoodsReceiptRepository grns, ProductRepository products,
                           SupplierRepository suppliers,
                           InventoryService inventory, AccountingService accounting,
                           LedgerService ledgers, DocNumberService docNo, BillService bills,
                           SupplierBillService supplierBills, PoStatusService poStatus,
                           org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.bills = bills; this.supplierBills = supplierBills; this.poStatus = poStatus;
        this.pos = pos; this.poLines = poLines; this.grns = grns;
        this.products = products; this.suppliers = suppliers;
        this.inventory = inventory;
        this.accounting = accounting; this.ledgers = ledgers; this.docNo = docNo;
    }

    @Transactional
    public PurchaseOrder createPo(PurchaseDtos.CreatePoRequest req) {
        if (req.lines() == null || req.lines().isEmpty())
            throw new ApiException("A purchase invoice needs at least one line");

        PurchaseOrder po = new PurchaseOrder();
        // honour a manually-entered PO number; otherwise auto-generate one.
        String manual = req.manualPoNo() == null ? "" : req.manualPoNo().trim();
        if (manual.isEmpty()) {
            po.setPoNo(docNo.nextHash("PI", "PI"));
        } else {
            if (pos.existsByPoNo(manual))
                throw new ApiException("PI number '" + manual + "' is already in use");
            po.setPoNo(manual);
        }
        po.setSupplierId(req.supplierId());
        LocalDate orderDate = req.orderDate() != null ? req.orderDate() : LocalDate.now();
        if (orderDate.isAfter(LocalDate.now()))
            throw new ApiException("The purchase date can't be in the future");
        po.setOrderDate(orderDate);
        po.setNote(req.note());
        po.setPricePending(Boolean.TRUE.equals(req.pricePending()));

        int n = 1;
        for (var l : req.lines()) {
            if (po.isPricePending() && !l.freeProduct() && (l.unitPrice() == null || l.unitPrice().signum() <= 0))
                throw new ApiException("Prices not given yet: enter an estimated price above 0 on every line (the last purchase price is filled in)");
            PoLine line = new PoLine();
            line.setPo(po);
            line.setProductId(l.productId());
            line.setQtyOrdered(l.qty());
            line.setQtyBalance(l.qty());     // balance starts full
            line.setFreeProduct(l.freeProduct());
            // a free line carries no price; quantity still counts toward stock
            line.setUnitPrice(l.freeProduct() ? java.math.BigDecimal.ZERO
                : (l.unitPrice() == null ? java.math.BigDecimal.ZERO : l.unitPrice()));
            line.setLineNo(n++);
            po.getLines().add(line);
        }
        return pos.save(po);
    }

    /**
     * Receive goods against a PO into ONE warehouse, together with the supplier's bill.
     * Rules enforced:
     *  - received qty per line must be > 0 and <= the line's open balance
     *  - billed price defaults to the PO price; a different price needs an approver (logged on the GRN)
     *  - freight is added to the stock cost (landed cost), shared across lines by value
     *  - each received line reduces the PO-line balance and creates a FIFO layer at landed cost
     *  - posts Dr Inventory / Cr 2010 Goods received, not billed (and Cr Cash for freight paid to a carrier)
     *  - with the supplier's bill no. (or createBill) the supplier bill is posted too, moving the value
     *    from 2010 to the supplier; it is due on dueDate, else bill date (or receipt date) + credit days
     *  - the PO closes only once everything is received, billed and paid (PoStatusService)
     */
    @Transactional
    public GoodsReceipt receive(UUID poId, PurchaseDtos.ReceiveRequest req) {
        PurchaseOrder po = pos.findById(poId)
            .orElseThrow(() -> new ApiException("Purchase Invoice not found"));
        if (!"OPEN".equals(po.getStatus()))
            throw new ApiException("Purchase Invoice is not open");
        if (req.warehouseId() == null)
            throw new ApiException("Select a warehouse to receive into");

        GoodsReceipt grn = new GoodsReceipt();
        grn.setGrnNo(docNo.nextShort("GRN", 5));
        grn.setPoId(poId);
        grn.setWarehouseId(req.warehouseId());
        LocalDate received = req.receiptDate() == null ? LocalDate.now() : req.receiptDate();
        if (received.isAfter(LocalDate.now())) throw new ApiException("The receipt date can't be in the future");
        if (po.getOrderDate() != null && received.isBefore(po.getOrderDate()))
            throw new ApiException("Goods can't be received before the order date " + com.mim.erp.common.PdfKit.date(po.getOrderDate()));
        accounting.assertPeriodOpen(received);
        grn.setReceiptDate(received);
        boolean pending = po.isPricePending();
        if (pending && ((req.billNo() != null && !req.billNo().isBlank()) || Boolean.TRUE.equals(req.createBill())))
            throw new ApiException("The supplier has not given prices on this order - receive the goods now and enter the bill later in \"Supplier bill (prices)\"");
        if (pending && req.vat() != null && req.vat().signum() != 0)
            throw new ApiException("Input VAT is entered with the supplier bill, not with goods at an estimated price");
        String challan = req.supplierChallanNo() == null ? "" : req.supplierChallanNo().trim();
        grn.setSupplierChallanNo(challan.isEmpty() ? null : challan.length() > 60 ? challan.substring(0, 60) : challan);
        applyBill(grn, po.getSupplierId(), pending ? null : req.billNo(), pending ? null : req.billDate(), req.dueDate());

        BigDecimal freight = req.freight() == null ? BigDecimal.ZERO : req.freight().setScale(2, RoundingMode.HALF_UP);
        if (freight.signum() < 0) throw new ApiException("Freight can't be negative");
        grn.setFreight(freight);
        grn.setFreightOnBill(req.freightOnBill() == null || req.freightOnBill());

        BigDecimal totalValue = BigDecimal.ZERO;
        boolean priceChanged = false;

        for (var rl : req.lines()) {
            if (rl.qtyReceived() == null || rl.qtyReceived().signum() <= 0) continue; // skip blanks
            PoLine poLine = poLines.findById(rl.poLineId())
                .orElseThrow(() -> new ApiException("PI line not found"));

            // received qty can be <= balance, never more
            if (rl.qtyReceived().compareTo(poLine.getQtyBalance()) > 0)
                throw new ApiException("Receive qty (" + rl.qtyReceived() +
                    ") exceeds open balance (" + poLine.getQtyBalance() + ")");

            // the supplier's billed price; a free line stays free
            // price not given yet: the PO's estimated price, fixed later from the bill
            BigDecimal price = poLine.isFreeProduct() || pending || rl.billPrice() == null ? poLine.getUnitPrice() : rl.billPrice();
            if (price.signum() < 0) throw new ApiException("Billed price can't be negative");
            if (price.compareTo(poLine.getUnitPrice()) != 0) priceChanged = true;

            // reduce balance
            poLine.setQtyBalance(poLine.getQtyBalance().subtract(rl.qtyReceived()));

            // what actually arrived — defaults to the ordered product, may be a
            // different SKU (colour/substitute) received at the PO line's price
            UUID receivedProductId = rl.receivedProductId() != null
                ? rl.receivedProductId() : poLine.getProductId();
            if (!receivedProductId.equals(poLine.getProductId())) {
                var sub = products.findById(receivedProductId).orElseThrow(() -> new ApiException("Product not found"));
                if (!po.getSupplierId().equals(sub.getSupplierId()))
                    throw new ApiException("\"" + (sub.getFullName() != null ? sub.getFullName() : sub.getName())
                        + "\" is not a product of this order's supplier");
            }

            // grn line
            GrnLine gl = new GrnLine();
            gl.setGrn(grn);
            gl.setPoLineId(poLine.getId());
            gl.setReceivedProductId(receivedProductId);
            gl.setQtyReceived(rl.qtyReceived());
            gl.setUnitPrice(price);
            gl.setPricePending(pending && !poLine.isFreeProduct());
            grn.getLines().add(gl);

            totalValue = totalValue.add(rl.qtyReceived().multiply(price).setScale(2, RoundingMode.HALF_UP));
        }

        if (grn.getLines().isEmpty())
            throw new ApiException("Nothing to receive — enter a quantity on at least one line");
        if (priceChanged) {
            if (req.priceApprovedBy() == null || req.priceApprovedBy().isBlank())
                throw new ApiException("The billed price differs from the PI price - name who approved it");
            grn.setPriceApprovedBy(req.priceApprovedBy().trim());
        }
        grn.setGoodsValue(totalValue);
        BigDecimal inputVat = req.vat() == null ? BigDecimal.ZERO : req.vat().setScale(2, RoundingMode.HALF_UP);
        if (inputVat.signum() < 0 || inputVat.compareTo(totalValue) > 0)
            throw new ApiException("Input VAT must be between 0 and the goods value");
        grn.setVat(inputVat);
        // the VAT inside the billed prices is claimed back, so it is not part of the stock cost
        BigDecimal exVat = totalValue.signum() == 0 ? BigDecimal.ONE
            : totalValue.subtract(inputVat).divide(totalValue, 10, RoundingMode.HALF_UP);

        // landed cost: freight shared by line value (by quantity when everything is free)
        BigDecimal weightTotal = totalValue.signum() > 0 ? totalValue
            : grn.getLines().stream().map(GrnLine::getQtyReceived).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal freightLeft = freight;
        for (int i = 0; i < grn.getLines().size(); i++) {
            GrnLine gl = grn.getLines().get(i);
            BigDecimal value = gl.getQtyReceived().multiply(gl.getUnitPrice()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal weight = totalValue.signum() > 0 ? value : gl.getQtyReceived();
            BigDecimal share = i == grn.getLines().size() - 1 ? freightLeft
                : freight.multiply(weight).divide(weightTotal, 2, RoundingMode.HALF_UP).min(freightLeft);
            freightLeft = freightLeft.subtract(share);
            gl.setUnitCost(value.multiply(exVat).add(share).divide(gl.getQtyReceived(), 4, RoundingMode.HALF_UP));
        }

        GoodsReceipt saved = grns.save(grn);

        // create FIFO cost layers for what actually arrived, at landed cost
        for (GrnLine gl : saved.getLines()) {
            inventory.addLayer(gl.getReceivedProductId(), req.warehouseId(), gl.getId(),
                gl.getQtyReceived(), gl.getUnitCost(), saved.getReceiptDate(),
                saved.getReceiptDate(), "GRN", saved.getId());
        }

        // accounting: Dr Inventory (goods ex VAT + freight), Dr Input VAT / Cr 2010 for what the supplier
        // will bill, Cr Cash for carrier freight.
        // Free-only receipts with no freight carry zero value, so no journal entry is posted.
        BigDecimal payable = totalValue.add(saved.isFreightOnBill() ? freight : BigDecimal.ZERO);
        BigDecimal stock = totalValue.subtract(inputVat).add(freight);
        if (stock.add(inputVat).signum() > 0) {
            List<Leg> legs = new java.util.ArrayList<>();
            if (stock.signum() > 0) legs.add(Leg.debit("1200", stock));          // Inventory
            if (inputVat.signum() > 0) legs.add(Leg.debit(com.mim.erp.accounting.VatService.INPUT_VAT, inputVat));
            if (payable.signum() > 0)
                legs.add(Leg.credit(SupplierBillService.GRNI, payable));
            if (!saved.isFreightOnBill() && freight.signum() > 0)
                legs.add(Leg.credit("1000", freight));                             // carrier paid in cash
            accounting.post(saved.getReceiptDate(), "Goods receipt " + saved.getGrnNo()
                + (saved.getBillNo() == null ? "" : " - bill " + saved.getBillNo()), "GRN", saved.getId(), legs);
        }

        // the supplier's bill came with the goods: post it now (blank flag = when a bill no. is given)
        boolean billNow = !pending && (req.createBill() != null ? req.createBill() : saved.getBillNo() != null);
        if (billNow && payable.signum() > 0) {
            if (saved.getBillNo() == null) throw new ApiException("Enter the supplier's bill number, or untick 'bill came with the goods'");
            supplierBills.create(new SupplierBillService.CreateRequest(saved.getBillNo(),
                saved.getBillDate() != null ? saved.getBillDate() : saved.getReceiptDate(), saved.getDueDate(), null,
                List.of(new SupplierBillService.Line(saved.getId(), null))));
        }
        poStatus.refresh(poId, null);
        return saved;
    }

    /** Set the supplier invoice details on a GRN; due date defaults to bill date (or receipt date) + credit days. */
    private void applyBill(GoodsReceipt grn, UUID supplierId, String billNo, LocalDate billDate, LocalDate dueDate) {
        if (billDate != null && billDate.isAfter(LocalDate.now())) throw new ApiException("The bill date can't be in the future");
        int days = suppliers.findById(supplierId).map(s -> s.getCreditDays()).orElse(0);
        LocalDate base = billDate != null ? billDate : grn.getReceiptDate();
        LocalDate due = dueDate != null ? dueDate : base.plusDays(days);
        if (due.isBefore(base)) throw new ApiException("The due date can't be before the bill date");
        grn.setBillNo(billNo == null || billNo.isBlank() ? null : billNo.trim());
        grn.setBillDate(billDate);
        grn.setDueDate(due);
    }

    /**
     * Key or correct the supplier's invoice no., date and due date after receipt. Amounts are posted and
     * can't change here; the open bill in the supplier's account takes the new reference and due date.
     */
    @Transactional
    public GoodsReceipt updateBill(UUID grnId, PurchaseDtos.BillDetails b) {
        GoodsReceipt grn = grns.findById(grnId).orElseThrow(() -> new ApiException("Goods receipt not found"));
        PurchaseOrder po = pos.findById(grn.getPoId()).orElseThrow();
        if (b.billNo() == null || b.billNo().isBlank()) throw new ApiException("Enter the supplier's bill number");
        applyBill(grn, po.getSupplierId(), b.billNo(), b.billDate(), b.dueDate());
        GoodsReceipt saved = grns.saveAndFlush(grn);
        if (!supplierBills.isBilled(saved.getId())) {          // keying the bill now posts it
            supplierBills.create(new SupplierBillService.CreateRequest(saved.getBillNo(),
                saved.getBillDate() != null ? saved.getBillDate() : saved.getReceiptDate(), saved.getDueDate(), null,
                List.of(new SupplierBillService.Line(saved.getId(), null))));
        } else {
            bills.retagGrn(saved.getId());                     // receipts billed on the GRN before V79
            supplierBills.retag(saved.getId(), saved.getBillNo(), saved.getDueDate());
        }
        return saved;
    }

    /** Build the side-by-side view for the receive screen. */
    @Transactional(readOnly = true)
    public java.util.List<PurchaseDtos.ReceiptView> receiptHistory(UUID poId) {
        var result = new java.util.ArrayList<PurchaseDtos.ReceiptView>();
        for (GoodsReceipt grn : grns.findByPoIdOrderByReceiptDateAsc(poId)) {
            for (GrnLine gl : grn.getLines()) {
                String name = products.findById(gl.getReceivedProductId())
                    .map(p -> p.getFullName() != null ? p.getFullName() : p.getName()).orElse("—");
                result.add(new PurchaseDtos.ReceiptView(
                    grn.getGrnNo(), grn.getReceiptDate(), name, grn.getWarehouseId(), gl.getQtyReceived(),
                    grn.getSupplierChallanNo()));
            }
        }
        return result;
    }

    @Transactional(readOnly = true)
    public PurchaseDtos.PoView view(UUID poId) {
        PurchaseOrder po = pos.findById(poId)
            .orElseThrow(() -> new ApiException("Purchase Invoice not found"));
        var lines = po.getLines().stream().map(l -> {
            String name = products.findById(l.getProductId())
                .map(p -> p.getFullName() != null ? p.getFullName() : p.getName()).orElse("?");
            return PurchaseDtos.PoLineView.of(l, name);
        }).toList();
        return new PurchaseDtos.PoView(po.getId(), po.getPoNo(), po.getSupplierId(),
            null, po.getStatus(), lines, po.isPricePending());
    }

    /** POs with something still to receive (an OPEN PO may be fully received but not yet billed or paid). */
    @Transactional(readOnly = true)
    public List<PurchaseOrder> openOrders() {
        return pos.findByStatusOrderByCreatedAtDescPoNoDesc("OPEN").stream()
            .filter(po -> po.getLines().stream().anyMatch(l -> l.getQtyBalance().signum() > 0)).toList();
    }

    /** Receipt / bill / payment progress of every PO, for the PO list. */
    public java.util.Collection<java.util.Map<String, Object>> progress() { return poStatus.progress(null).values(); }

    /** Supplier-wise PO report: one row per PO line (cancelled POs left out) with the quantity ordered,
     *  received so far and still to come, the product type (BOARD / HARDWARE) and the receipts (challans) that
     *  brought it as "GRN no|receipt date|qty" joined by ';'. Optional supplier and order-date range. */
    public List<java.util.Map<String, Object>> supplierPoReport(UUID supplierId, java.time.LocalDate from, java.time.LocalDate to) {
        return jdbc.queryForList("""
            select s.id as supplier_id, s.code as supplier_code, s.name as supplier_name, s.name_bn as supplier_name_bn,
                   po.id as po_id, po.po_no, po.order_date::text as order_date, po.status,
                   p.id as product_id, coalesce(p.full_name, p.name) as product_name, p.name_bn as product_name_bn, p.unit,
                   p.type as product_type, coalesce(g.grns, '') as grns,
                   l.qty_ordered as ordered, coalesce(g.received, 0) as received, l.qty_closed as closed,
                   greatest(l.qty_ordered - coalesce(g.received, 0) - l.qty_closed, 0) as balance
            from po_line l
            join purchase_order po on po.id = l.po_id
            join supplier s on s.id = po.supplier_id
            join product p on p.id = l.product_id
            left join (select x.po_line_id, sum(x.qty) as received,
                              string_agg(x.grn_no || '|' || x.receipt_date || '|' || x.qty, ';' order by x.receipt_date, x.grn_no)
                                  filter (where x.qty > 0) as grns
                       from (select gl.po_line_id, gr.grn_no, gr.receipt_date::text as receipt_date, sum(gl.qty_received) as qty
                             from grn_line gl join goods_receipt gr on gr.id = gl.grn_id
                             group by gl.po_line_id, gr.grn_no, gr.receipt_date) x
                       group by x.po_line_id) g on g.po_line_id = l.id
            where po.status <> 'CANCELLED'
              and (?::uuid is null or po.supplier_id = ?::uuid)
              and (?::date is null or po.order_date >= ?::date)
              and (?::date is null or po.order_date <= ?::date)
            order by s.name, po.order_date, po.po_no, l.line_no nulls last
            """, supplierId, supplierId, from, from, to, to);
    }
    /** Newest POs first for the list view. */
    public List<PurchaseOrder> allOrders()  { return pos.findAllByOrderByStatusDescCreatedAtDescPoNoDesc(); }

    /** Every product's unit price on its most recent purchase order line (free lines excluded), so a new
     *  PO can default to what was last paid for it. */
    public java.util.Map<UUID, java.math.BigDecimal> lastPrices() {
        java.util.Map<UUID, java.math.BigDecimal> out = new java.util.LinkedHashMap<>();
        for (java.util.Map<String, Object> r : jdbc.queryForList("""
                -- a price-not-given line counts at the price the bill brought, once billed
                select distinct on (l.product_id) l.product_id,
                       coalesce((select max(gl.billed_price) from grn_line gl where gl.po_line_id = l.id), l.unit_price) as unit_price
                from po_line l join purchase_order po on po.id = l.po_id
                where not l.free_product and po.status <> 'CANCELLED'
                order by l.product_id, po.order_date desc, po.created_at desc
            """))
            out.put((UUID) r.get("product_id"), (java.math.BigDecimal) r.get("unit_price"));
        return out;
    }

    /** Full details for the PO details page — header, supplier name, lines and totals. */
    @Transactional(readOnly = true)
    public PurchaseDtos.PoDetails viewDetails(UUID poId) {
        PurchaseOrder po = pos.findById(poId)
            .orElseThrow(() -> new ApiException("Purchase Invoice not found"));
        String supplierName = po.getSupplierId() == null ? "—"
            : suppliers.findById(po.getSupplierId()).map(s -> s.getName()).orElse("—");
        // mutable accumulators (BigDecimal is immutable; the array trick keeps them in scope for the lambda)
        java.math.BigDecimal[] totalQty = { java.math.BigDecimal.ZERO };
        java.math.BigDecimal[] totalValue = { java.math.BigDecimal.ZERO };
        var lines = po.getLines().stream().map(l -> {
            String name = products.findById(l.getProductId())
                .map(p -> p.getFullName() != null ? p.getFullName() : p.getName()).orElse("?");
            totalQty[0] = totalQty[0].add(l.getQtyOrdered());
            // free lines carry zero price; including them leaves totalValue unchanged
            if (l.getUnitPrice() != null) {
                totalValue[0] = totalValue[0].add(l.getQtyOrdered().multiply(l.getUnitPrice()));
            }
            return PurchaseDtos.PoLineView.of(l, name);
        }).toList();
        return new PurchaseDtos.PoDetails(po.getId(), po.getPoNo(), po.getSupplierId(),
            supplierName, po.getOrderDate(), po.getStatus(), po.getNote(),
            lines, totalQty[0], totalValue[0],
            poStatus.progress(List.of(po.getId())).get(po.getId()), receiptsWithBills(po.getId()),
            po.getRevision(), po.getChangeReason(),
            po.getSupplierId() == null ? null : suppliers.findById(po.getSupplierId()).map(s -> s.getCode()).orElse(null),
            po.isPricePending());
    }

    private static String reason(String r) {
        if (r == null || r.isBlank()) throw new ApiException("Write the reason for the change");
        String s = r.trim();
        return s.length() > 255 ? s.substring(0, 255) : s;
    }

    private PurchaseOrder openPo(UUID poId) {
        PurchaseOrder po = pos.findById(poId).orElseThrow(() -> new ApiException("Purchase Invoice not found"));
        if (!"OPEN".equals(po.getStatus()))
            throw new ApiException("Purchase Invoice " + po.getPoNo() + " is " + po.getStatus().toLowerCase() + " and can't be changed");
        return po;
    }

    private boolean anyReceived(PurchaseOrder po) {
        return !grns.findByPoIdOrderByReceiptDateAsc(po.getId()).isEmpty();
    }

    /**
     * Edit an open purchase order. Nothing received: everything can change. Partly received: what has
     * arrived is fixed - supplier and date stay, a received line keeps its product and can't go below what
     * came; the rest (remaining qty, price for what is still to come, new lines) can change. Fully received:
     * no edits (use a purchase return or correct the supplier bill). Goods receipts keep their own prices,
     * so nothing posted changes.
     */
    @Transactional
    public PurchaseOrder editPo(UUID poId, PurchaseDtos.EditPoRequest req) {
        PurchaseOrder po = openPo(poId);
        String why = reason(req.reason());
        boolean received = anyReceived(po);
        if (received && po.getLines().stream().allMatch(l -> l.getQtyBalance().signum() == 0))
            throw new ApiException("Everything on " + po.getPoNo() + " has been received - use a purchase return instead");
        if (req.lines() == null || req.lines().isEmpty())
            throw new ApiException("A purchase invoice needs at least one line");

        String no = req.poNo() == null ? "" : req.poNo().trim();
        if (!no.isEmpty() && !no.equals(po.getPoNo())) {
            if (pos.existsByPoNo(no)) throw new ApiException("PI number '" + no + "' is already in use");
            po.setPoNo(no);
        }
        if (req.supplierId() != null && !req.supplierId().equals(po.getSupplierId())) {
            if (received) throw new ApiException("Goods have been received on this order, so the supplier can't change");
            po.setSupplierId(req.supplierId());
        }
        if (req.orderDate() != null && !req.orderDate().equals(po.getOrderDate())) {
            if (req.orderDate().isAfter(LocalDate.now())) throw new ApiException("The purchase date can't be in the future");
            if (received) throw new ApiException("Goods have been received on this order, so the purchase date can't change");
            po.setOrderDate(req.orderDate());
        }
        po.setNote(req.note());
        if (req.pricePending() != null && req.pricePending() != po.isPricePending()) {
            if (received) throw new ApiException("Goods have been received on this order, so 'prices not given' can't change");
            po.setPricePending(req.pricePending());
        }

        java.util.Map<UUID, PoLine> old = new java.util.HashMap<>();
        po.getLines().forEach(l -> old.put(l.getId(), l));
        java.util.Set<UUID> kept = new java.util.HashSet<>();
        List<PoLine> added = new java.util.ArrayList<>();
        for (var l : req.lines()) {
            if (l.productId() == null) throw new ApiException("Select a product on every line");
            if (l.qty() == null || l.qty().signum() <= 0) throw new ApiException("Enter a quantity above 0 on every line");
            BigDecimal price = l.freeProduct() ? BigDecimal.ZERO : l.unitPrice() == null ? BigDecimal.ZERO : l.unitPrice();
            if (price.signum() < 0) throw new ApiException("The price can't be negative");
            if (po.isPricePending() && !l.freeProduct() && price.signum() == 0)
                throw new ApiException("Prices not given yet: enter an estimated price above 0 on every line");
            String name = products.findById(l.productId()).map(p -> p.getFullName() != null ? p.getFullName() : p.getName()).orElse("?");
            if (l.id() == null) {
                PoLine n = new PoLine();
                n.setPo(po); n.setProductId(l.productId()); n.setQtyOrdered(l.qty()); n.setQtyBalance(l.qty());
                n.setFreeProduct(l.freeProduct()); n.setUnitPrice(price);
                added.add(n);
                continue;
            }
            PoLine line = old.get(l.id());
            if (line == null) throw new ApiException("PI line not found");
            if (!kept.add(line.getId())) throw new ApiException("A PI line is listed twice");
            BigDecimal got = line.received();
            if (got.signum() > 0 && !line.getProductId().equals(l.productId()))
                throw new ApiException(name + " has already been received, so its product can't change");
            BigDecimal ordered = l.qty().subtract(line.getQtyClosed());
            if (ordered.compareTo(got) < 0)
                throw new ApiException(name + ": " + got.stripTrailingZeros().toPlainString()
                    + " have already been received, so the quantity can't be less than that");
            line.setProductId(l.productId());
            line.setQtyOrdered(l.qty());
            line.setQtyBalance(ordered.subtract(got));
            line.setFreeProduct(l.freeProduct());
            line.setUnitPrice(price);   // later receipts take the new price; earlier ones keep their own
        }
        for (PoLine line : List.copyOf(po.getLines())) {
            if (kept.contains(line.getId())) continue;
            if (line.received().signum() > 0) {
                String name = products.findById(line.getProductId()).map(p -> p.getFullName() != null ? p.getFullName() : p.getName()).orElse("?");
                throw new ApiException(name + " has already been received, so it can't be removed");
            }
            po.getLines().remove(line);
        }
        po.getLines().addAll(added);
        int n = 1;
        for (PoLine line : po.getLines()) line.setLineNo(n++);
        po.setRevision(po.getRevision() + 1);
        po.setChangeReason(why);
        PurchaseOrder saved = pos.saveAndFlush(po);
        poStatus.refresh(poId, null);
        return saved;
    }

    /** Cancel an order nothing has been received on. It stays in the list as CANCELLED, so no number goes missing. */
    @Transactional
    public PurchaseOrder cancelPo(UUID poId, String reason) {
        PurchaseOrder po = openPo(poId);
        String why = reason(reason);
        if (anyReceived(po))
            throw new ApiException("Goods have been received on " + po.getPoNo() + " - use \"Close the rest\" instead");
        po.setStatus("CANCELLED");
        po.setChangeReason(why);
        return pos.save(po);
    }

    /**
     * The rest of a partly received order will never come: what is still to receive is closed. The order then
     * closes once its receipts are billed and paid.
     */
    @Transactional
    public PurchaseOrder closeRest(UUID poId, String reason) {
        PurchaseOrder po = openPo(poId);
        String why = reason(reason);
        if (!anyReceived(po)) throw new ApiException("Nothing has been received on " + po.getPoNo() + " - cancel it instead");
        if (po.getLines().stream().allMatch(l -> l.getQtyBalance().signum() == 0))
            throw new ApiException("Everything on " + po.getPoNo() + " has been received");
        for (PoLine l : po.getLines()) {
            l.setQtyClosed(l.getQtyClosed().add(l.getQtyBalance()));
            l.setQtyBalance(BigDecimal.ZERO);
        }
        po.setChangeReason(why);
        PurchaseOrder saved = pos.saveAndFlush(po);
        poStatus.refresh(poId, null);   // closes it if every receipt is already billed and paid
        saved.setStatus(jdbc.queryForObject("select status from purchase_order where id = ?", String.class, poId));
        return saved;
    }

    /** The PO's receipts, each with its supplier bill and what is paid on it. */
    private List<java.util.Map<String, Object>> receiptsWithBills(UUID poId) {
        return jdbc.queryForList("""
            select g.id as grn_id, g.grn_no, g.receipt_date, gb.to_bill, b.id as bill_id, b.bill_no, b.supplier_invoice_no,
                   b.due_date, b.total, coalesce(o.open_amount, 0) as open_amount
            from goods_receipt g join grn_billing gb on gb.grn_id = g.id
            left join supplier_bill b on b.id = gb.bill_id
            left join supplier_bill_open o on o.bill_id = b.id
            where g.po_id = ?
            order by g.receipt_date, g.grn_no
        """, poId);
    }
}
