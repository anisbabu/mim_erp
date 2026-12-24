package com.mim.erp.sales;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import com.mim.erp.accounting.AccountingService;
import com.mim.erp.accounting.AccountingService.Leg;
import com.mim.erp.accounting.VatService;
import com.mim.erp.auth.AppUser;
import com.mim.erp.auth.CurrentUserService;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocLinkSigner;
import com.mim.erp.common.DocNumberService;
import com.mim.erp.common.PdfKit;
import com.mim.erp.inventory.InventoryService;
import com.mim.erp.master.Customer;
import com.mim.erp.master.CustomerRepository;
import com.mim.erp.master.Product;
import com.mim.erp.master.ProductRepository;
import com.mim.erp.master.Warehouse;
import com.mim.erp.master.WarehouseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Sales engine. Handles both workflows:
 *   SO_FIRST : create order -> auto-split into per-warehouse delivery challans
 *   DC_FIRST : issue challans during the day -> consolidate into one order at day end
 *
 * Cross-cutting rules applied in both:
 *   - selling price must sit within the product's [priceLower, priceUpper] band,
 *     and never below FIFO cost, unless an override authoriser is supplied (logged)
 *   - credit sales checked against the party's credit limit, unless overridden (logged)
 *   - stock is deducted at the CHALLAN via FIFO; each DC line records its cost layer
 *   - accounting posts at delivery: Dr AR/Cash + Cr Sales, and Dr COGS + Cr Inventory
 *   - discountAmt is a flat gross discount per line; unitPrice on lines is the GROSS selling price
 */
@Service
public class SalesService {
    private static final Logger log = LoggerFactory.getLogger(SalesService.class);

    private final SalesOrderRepository orders;
    private final DeliveryChallanRepository challans;
    private final ProductRepository products;
    private final CustomerRepository customers;
    private final InventoryService inventory;
    private final AccountingService accounting;
    private final DocNumberService docNo;
    private final CurrentUserService currentUser;
    private final com.mim.erp.accounting.LedgerService ledgers;
    private final WarehouseRepository warehouses;
    private final SoStatusService soStatus;   // CLOSED once delivered and paid
    private final com.mim.erp.auth.AppUserRepository users;
    private final com.mim.erp.master.ShopRepository shops;
    private final VatService vat;
    private final DocLinkSigner linkSigner;
    private final String publicBaseUrl;
    private final com.mim.erp.accounting.CashService cashService;

    public SalesService(SalesOrderRepository orders, DeliveryChallanRepository challans,
                        ProductRepository products, CustomerRepository customers,
                        InventoryService inventory, AccountingService accounting,
                        DocNumberService docNo, CurrentUserService currentUser,
                        com.mim.erp.accounting.LedgerService ledgers,
                        WarehouseRepository warehouses,
                        com.mim.erp.auth.AppUserRepository users,
                        com.mim.erp.master.ShopRepository shops, VatService vat,
                        SoStatusService soStatus, DocLinkSigner linkSigner,
                        com.mim.erp.accounting.CashService cashService,
                        @Value("${mim.whatsapp.public-base-url}") String publicBaseUrl) {
        this.soStatus = soStatus;
        this.vat = vat;
        this.users = users;
        this.shops = shops;
        this.orders = orders; this.challans = challans; this.products = products;
        this.customers = customers; this.inventory = inventory;
        this.accounting = accounting; this.docNo = docNo; this.currentUser = currentUser;
        this.ledgers = ledgers; this.warehouses = warehouses;
        this.linkSigner = linkSigner; this.publicBaseUrl = DocLinkSigner.firstUrl(publicBaseUrl);
        this.cashService = cashService;
    }


    /**
     * Resolve which shop this sale belongs to, based on the logged-in user:
     *   SALESPERSON — forced to their single assigned shop (request value ignored)
     *   MANAGER, ACCOUNTS_OFFICER — must be one of their assigned shops
     *   ADMIN       — any shop (must be supplied)
     *   ACCOUNTANT  — cannot raise sales
     */
    private UUID resolveShop(UUID requestedShopId) {
        AppUser u = currentUser.me();
        switch (u.getRole()) {
            case "SALESPERSON" -> {
                if (u.getShopIds().size() != 1)
                    throw new ApiException("Your account isn't bound to exactly one shop — contact an admin");
                return u.getShopIds().iterator().next();
            }
            case "MANAGER", "ACCOUNTS_OFFICER" -> {
                if (u.getShopIds().isEmpty())
                    throw new ApiException("Your account isn't assigned to any shop — contact an admin");
                if (requestedShopId != null && !u.getShopIds().contains(requestedShopId))
                    throw new ApiException("That shop isn't one you manage");
                return requestedShopId != null ? requestedShopId : u.getShopIds().iterator().next();
            }
            case "ADMIN" -> {
                if (requestedShopId != null) return requestedShopId;
                if (!u.getShopIds().isEmpty()) return u.getShopIds().iterator().next();
                throw new ApiException("Assign at least one shop to your admin account to record sales");
            }
            default -> throw new ApiException(u.getRole() + " users cannot raise sales");
        }
    }

    /**
     * Resolve which salesperson this sale/challan is attributed to:
     *   SALESPERSON — always themselves (request value ignored)
     *   others      — must explicitly choose one (e.g. manager raising on someone's behalf)
     * A Market Bill ledger belongs to one salesperson, so its sales always count for that salesperson.
     */
    private UUID resolveSalesperson(UUID requested, UUID customerId) {
        UUID owner = marketBillSeller(customerId);
        if (owner != null) return owner;
        AppUser u = currentUser.me();
        if ("SALESPERSON".equals(u.getRole())) return u.getId();
        if (requested == null) throw new ApiException("Select a salesperson");
        // an accounts officer only keys in other people's sales
        if (users.findById(requested).map(x -> "ACCOUNTS_OFFICER".equals(x.getRole())).orElse(false))
            throw new ApiException("An accounts officer cannot be the salesperson. Choose who made the sale");
        return requested;
    }

    /** Market Bill ledgers ("MARKET BILL (CASH) (RUHUL)") hold a salesperson's sales to walk-in clients. */
    private static boolean isMarketBill(Customer c) {
        return c != null && c.getName() != null && c.getName().toUpperCase(Locale.ROOT).contains("MARKET BILL");
    }

    /** Login of the salesperson a Market Bill ledger (or its top group) belongs to; null when not one or not linked. */
    private UUID marketBillSeller(UUID customerId) {
        Customer c = customerId == null ? null : customers.findById(customerId).orElse(null);
        if (!isMarketBill(c)) return null;
        UUID employeeId = c.getSalespersonId() != null ? c.getSalespersonId()
            : com.mim.erp.master.CustomerHierarchy.resolveRoot(customers, c).getSalespersonId();
        if (employeeId == null) return null;
        return users.findAllByOrderByUsername().stream()
            .filter(u -> employeeId.equals(u.getEmployeeId()) && u.isActive()
                && !Set.of("ACCOUNTANT", "INVENTORY", "ACCOUNTS_OFFICER").contains(u.getRole()))
            .map(AppUser::getId).findFirst().orElse(null);
    }

    // ===================================================================
    // WORKFLOW 1 — SO_FIRST: order first, then per-warehouse challans
    // ===================================================================
    @Transactional
    public SalesDtos.OrderResult createOrder(SalesDtos.CreateOrderRequest req) {
        if (req.allocations() == null || req.allocations().isEmpty())
            throw new ApiException("A sales order needs at least one allocation");

        UUID shopId = resolveShop(req.shopId());
        UUID salespersonId = resolveSalesperson(req.salespersonId(), req.customerId());

        checkNotGroup(req.customerId());
        // validate GROSS unit price against band (discount is separately authorised via discountBy)
        for (var a : req.allocations())
            validatePrice(a.productId(), a.warehouseId(), a.unitPrice(), req.priceOverrideBy());

        BigDecimal orderValue = req.allocations().stream()
            .map(a -> lineNet(a.qty(), a.unitPrice(), a.discountAmt()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        if ("CREDIT".equals(req.paymentMode()))
            checkCredit(req.customerId(), orderValue, req.creditOverrideBy());

        SalesOrder so = new SalesOrder();
        so.setSoNo(docNo.nextHash("SI", "SO"));
        so.setShopId(shopId);
        so.setCustomerId(req.customerId());
        so.setSalespersonId(salespersonId);
        so.setWorkflow("SO_FIRST");
        so.setPaymentMode(req.paymentMode());
        so.setStatus("CONFIRMED");
        so.setOrderDate(LocalDate.now());
        so.setCreditOverrideBy(req.creditOverrideBy());
        so.setDiscountBy(req.discountBy());
        BigDecimal soTransport = req.transportAndLifting() != null ? req.transportAndLifting() : BigDecimal.ZERO;
        so.setTransportAndLifting(soTransport);
        so.setLifting(liftingPart(req.lifting(), soTransport));
        so.setDeliveryAddress(blankToNull(req.deliveryAddress()));
        so.setDeliveryMobile(blankToNull(req.deliveryMobile()));
        so.setClientName(blankToNull(req.clientName()));
        so.setCashAccount(blankToNull(req.cashAccount()));
        int ln = 1;
        boolean anyPending = false, anyDelivered = false;
        // the part taken today is delivered from its warehouse; the rest stays pending on the same line
        List<SalesDtos.Allocation> deliverNow = new ArrayList<>();
        for (var a : req.allocations()) {
            if (a.warehouseId() == null && a.deliverQty() != null && a.deliverQty().signum() > 0)
                throw new ApiException("Choose a warehouse for the quantity taken now");
            BigDecimal now = a.deliverNow();
            if (now.signum() < 0 || now.compareTo(a.qty()) > 0)
                throw new ApiException("Take-now quantity must be between 0 and the ordered quantity");
            BigDecimal pending = a.qty().subtract(now);
            anyPending   |= pending.signum() > 0;
            anyDelivered |= now.signum() > 0;
            if (now.signum() > 0) {
                BigDecimal disc = a.discountAmt() == null || now.compareTo(a.qty()) == 0 ? a.discountAmt()
                    : a.discountAmt().multiply(now).divide(a.qty(), 2, RoundingMode.HALF_UP);
                deliverNow.add(new SalesDtos.Allocation(a.productId(), a.warehouseId(), now, a.unitPrice(), disc,
                    a.groupNo(), a.groupName(), a.groupNameBn(), a.groupQty(), a.serviceCost(), a.serviceSupplierId()));
            }
            SoLine sl = new SoLine();
            sl.setSo(so);
            sl.setProductId(a.productId());
            sl.setQty(a.qty());
            sl.setUnitPrice(a.unitPrice());
            sl.setDiscountAmt(a.discountAmt() != null ? a.discountAmt() : BigDecimal.ZERO);
            sl.setQtyPending(pending);
            sl.setVatRate(vat.rateFor(a.productId()));
            sl.setPriceOverrideBy(overrideFor(a.productId(), a.warehouseId(), a.unitPrice(), req.priceOverrideBy()));
            sl.setLineNo(ln++);
            sl.setGroupNo(a.groupNo());
            sl.setGroupName(a.groupName());
            sl.setGroupNameBn(a.groupNameBn());
            sl.setGroupQty(a.groupQty());
            sl.setServiceCost(a.serviceCost());
            sl.setServiceSupplierId(a.serviceSupplierId());
            so.getLines().add(sl);
        }
        orders.save(so);

        Map<UUID, List<SalesDtos.Allocation>> byWarehouse = deliverNow.stream()
            .collect(Collectors.groupingBy(SalesDtos.Allocation::warehouseId));

        List<UUID> challanIds = new ArrayList<>();
        List<DcLine> deliveredLines = new ArrayList<>();
        BigDecimal totalCost = BigDecimal.ZERO, deliveredVat = BigDecimal.ZERO, deliveredDiscount = BigDecimal.ZERO;

        for (var entry : byWarehouse.entrySet()) {
            DeliveryChallan dc = buildAndDeliver(so.getId(), shopId, req.customerId(), salespersonId,
                entry.getKey(), entry.getValue(), req.discountBy(), req.priceOverrideBy());
            challanIds.add(dc.getId());
            deliveredVat = deliveredVat.add(challanVat(dc));
            deliveredDiscount = deliveredDiscount.add(challanDiscount(dc));
            for (DcLine dl : dc.getLines()) {
                totalCost = totalCost.add(dl.getQty().multiply(dl.getUnitCost()));
            }
            deliveredLines.addAll(dc.getLines());
        }

        BigDecimal totalValue = orderValue.add(soTransport);
        BigDecimal deliveredValue = deliverNow.stream()
            .map(a -> lineNet(a.qty(), a.unitPrice(), a.discountAmt()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        so.setStatus(!anyPending ? "DELIVERED" : anyDelivered ? "PARTIALLY_DELIVERED" : "PENDING");
        postSale(so, totalValue, anyPending ? deliveredValue.add(soTransport) : totalValue, deliveredVat,
            deliveredDiscount, soTransport, deliveredLines);
        closeIfPaid(so);

        return new SalesDtos.OrderResult(so.getId(), so.getSoNo(), challanIds, totalValue, totalCost);
    }

    /** All lines of a sales order — surfaced for the orders list / fulfillment screen. */
    @Transactional(readOnly = true)
    public List<SalesDtos.SoLineView> orderLines(UUID soId) {
        SalesOrder so = orders.findById(soId)
            .orElseThrow(() -> new ApiException("Sales order not found"));
        Set<UUID> pids = so.getLines().stream().map(SoLine::getProductId).collect(Collectors.toSet());
        Map<UUID, Product> byId = new HashMap<>();
        products.findAllById(pids).forEach(p -> byId.put(p.getId(), p));
        return so.getLines().stream()
            .map(sl -> {
                Product p = byId.get(sl.getProductId());
                String name = p != null ? (p.getFullName() != null ? p.getFullName() : p.getName()) : "—";
                return new SalesDtos.SoLineView(sl.getId(), sl.getProductId(), name,
                    sl.getQty(), sl.getQtyPending(), sl.getUnitPrice(), p != null && p.isService());
            })
            .toList();
    }

    /** Every pickup (delivery challan) issued under an order, chronologically — for the pickup-history view. */
    @Transactional(readOnly = true)
    public List<SalesDtos.PickupView> orderPickups(UUID soId) {
        List<DeliveryChallan> dcs = challans.findBySoIdWithLines(soId).stream()
            .filter(dc -> !"CANCELLED".equals(dc.getStatus())).toList();

        Set<UUID> pids = dcs.stream().flatMap(dc -> dc.getLines().stream().map(DcLine::getProductId))
            .collect(Collectors.toSet());
        Map<UUID, String> productNames = new HashMap<>();
        products.findAllById(pids).forEach(p -> productNames.put(p.getId(), p.getFullName() != null ? p.getFullName() : p.getName()));

        Set<UUID> wids = dcs.stream().map(DeliveryChallan::getWarehouseId)
            .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, String> warehouseNames = new HashMap<>();
        warehouses.findAllById(wids).forEach(w -> warehouseNames.put(w.getId(), w.getName()));

        return dcs.stream()
            .sorted(Comparator.comparing(DeliveryChallan::getChallanDate)
                .thenComparing(DeliveryChallan::getDcNo, Comparator.nullsLast(Comparator.naturalOrder())))
            .map(dc -> {
                Map<UUID, BigDecimal> qtyByProduct = new LinkedHashMap<>();
                for (DcLine l : dc.getLines())
                    qtyByProduct.merge(l.getProductId(), l.getQty(), BigDecimal::add);
                List<SalesDtos.PickupLine> lines = qtyByProduct.entrySet().stream()
                    .map(e -> new SalesDtos.PickupLine(e.getKey(), productNames.getOrDefault(e.getKey(), "—"), e.getValue()))
                    .toList();
                String whName = dc.getWarehouseId() != null ? warehouseNames.getOrDefault(dc.getWarehouseId(), "—") : "—";
                return new SalesDtos.PickupView(dc.getId(), dc.getDcNo(), dc.getChallanDate(), whName, lines, dc.getTokenNo());
            })
            .toList();
    }

    /**
     * Fulfil part or all of an order's outstanding (backordered) lines now that stock
     * exists. Deducts FIFO stock per chosen warehouse, creates a delivery challan per
     * warehouse, and posts the revenue and cost of what is delivered now.
     */
    @Transactional
    public SalesOrder fulfillOrder(UUID soId, SalesDtos.FulfillRequest req) {
        if (req.lines() == null || req.lines().isEmpty())
            throw new ApiException("Select at least one line to fulfil");

        SalesOrder so = orders.findById(soId)
            .orElseThrow(() -> new ApiException("Sales order not found"));
        if ("CANCELLED".equals(so.getStatus())) throw new ApiException(so.getSoNo() + " is cancelled");
        Map<UUID, SoLine> byId = so.getLines().stream()
            .collect(Collectors.toMap(SoLine::getId, sl -> sl));

        Map<UUID, List<SalesDtos.Allocation>> byWarehouse = new LinkedHashMap<>();
        Map<UUID, BigDecimal> fulfilledBySoLine = new LinkedHashMap<>();
        for (var fl : req.lines()) {
            SoLine sl = byId.get(fl.soLineId());
            if (sl == null) throw new ApiException("Line does not belong to this order");
            if (fl.warehouseId() == null) throw new ApiException("Choose a warehouse to fulfil " + sl.getProductId());
            if (fl.qty() == null || fl.qty().signum() <= 0) throw new ApiException("Quantity to fulfil must be positive");
            if (fl.qty().compareTo(sl.getQtyPending()) > 0)
                throw new ApiException("Cannot fulfil more than the pending quantity for this line");

            BigDecimal disc = sl.getQty().signum() == 0 ? BigDecimal.ZERO
                : sl.getDiscountAmt().multiply(fl.qty()).divide(sl.getQty(), 2, RoundingMode.HALF_UP);
            var alloc = new SalesDtos.Allocation(sl.getProductId(), fl.warehouseId(), fl.qty(), sl.getUnitPrice(), disc,
                sl.getGroupNo(), sl.getGroupName(), sl.getGroupNameBn(), sl.getGroupQty(),
                sl.getServiceCost(), sl.getServiceSupplierId());
            byWarehouse.computeIfAbsent(fl.warehouseId(), k -> new ArrayList<>()).add(alloc);
            fulfilledBySoLine.merge(fl.soLineId(), fl.qty(), BigDecimal::add);
        }

        // Revenue is earned as goods leave: each challan books its own value. The delivery that completes
        // the order books whatever is still unbooked (pro-rata discount rounding). Orders booked in full
        // under the old revenue-at-order rule have nothing left, so they are never booked twice.
        boolean completes = so.getLines().stream().allMatch(sl ->
            sl.getQtyPending().subtract(fulfilledBySoLine.getOrDefault(sl.getId(), BigDecimal.ZERO)).signum() == 0);
        BigDecimal unbooked = orderTotal(so).subtract(ledgers.revenueBooked("SALES_DELIVERY", List.of(so.getId())))
            .max(BigDecimal.ZERO);
        String customerLedger = ledgers.customerLedger(so.getCustomerId()).getCode();
        int remaining = byWarehouse.size();
        for (var entry : byWarehouse.entrySet()) {
            DeliveryChallan dc = buildAndDeliver(so.getId(), so.getShopId(), so.getCustomerId(),
                so.getSalespersonId(), entry.getKey(), entry.getValue(), so.getDiscountBy(), null);
            BigDecimal dcValue = challanValue(dc);
            BigDecimal revenue = --remaining == 0 && completes ? unbooked : dcValue.min(unbooked);
            unbooked = unbooked.subtract(revenue);
            // VAT in the part booked now, at the challan's own VAT share
            BigDecimal vatNow = dcValue.signum() == 0 ? BigDecimal.ZERO
                : challanVat(dc).multiply(revenue).divide(dcValue, 2, RoundingMode.HALF_UP);
            BigDecimal discNow = dcValue.signum() == 0 ? BigDecimal.ZERO
                : challanDiscount(dc).multiply(revenue).divide(dcValue, 2, RoundingMode.HALF_UP);
            List<Leg> legs = new ArrayList<>();
            if (revenue.signum() > 0) {
                legs.add(Leg.debit(customerLedger, revenue));   // on a cash order this settles the advance
                addSale(legs, revenue, vatNow, discNow, BigDecimal.ZERO);
            }
            legs.addAll(costLegs(dc.getLines()));
            if (!legs.isEmpty())
                accounting.post(dc.getChallanDate(), "Delivery " + dc.getDcNo() + " against " + so.getSoNo(),
                    "SALES_DELIVERY", so.getId(), legs);
        }

        for (var e : fulfilledBySoLine.entrySet()) {
            SoLine sl = byId.get(e.getKey());
            sl.setQtyPending(sl.getQtyPending().subtract(e.getValue()));
        }

        boolean anyPending = so.getLines().stream().anyMatch(sl -> sl.getQtyPending().signum() > 0);
        boolean allPending = so.getLines().stream().allMatch(sl -> sl.getQtyPending().compareTo(sl.getQty()) == 0);
        so.setStatus(!anyPending ? "DELIVERED" : allPending ? "PENDING" : "PARTIALLY_DELIVERED");
        return closeIfPaid(so);
    }

    /** Write the order's delivery status, then let it close if every invoice on it is already settled (e.g. cash). */
    private SalesOrder closeIfPaid(SalesOrder so) {
        SalesOrder saved = orders.saveAndFlush(so);
        if (soStatus.refresh(saved.getId(), null) > 0)
            saved.setStatus(soStatus.status(saved.getId()));   // keep the entity in step, so the flush does not undo it
        return saved;
    }

    // ===================================================================
    // WORKFLOW 2 — DC_FIRST: issue a challan now (single warehouse)
    // ===================================================================
    @Transactional
    public DeliveryChallan issueChallan(SalesDtos.IssueChallanRequest req) {
        if (req.warehouseId() == null)
            throw new ApiException("A challan must ship from one warehouse");
        checkNotGroup(req.customerId());
        UUID shopId = resolveShop(req.shopId());
        UUID salespersonId = resolveSalesperson(req.salespersonId(), req.customerId());
        for (var a : req.allocations()) {
            if (!req.warehouseId().equals(a.warehouseId()))
                throw new ApiException("All challan lines must be from the challan's warehouse");
            validatePrice(a.productId(), req.warehouseId(), a.unitPrice(), req.priceOverrideBy());
        }
        DeliveryChallan dc = buildAndDeliver(null, shopId, req.customerId(), salespersonId,
            req.warehouseId(), req.allocations(), req.discountBy(), req.priceOverrideBy());

        // the sale is earned on the challan date: revenue and cost post together, so a challan not yet
        // consolidated at month-end never shows cost without its sale
        BigDecimal value = challanValue(dc);
        List<Leg> legs = new ArrayList<>();
        if (value.signum() > 0) {
            legs.add(Leg.debit(ledgers.customerLedger(dc.getCustomerId()).getCode(), value));
            addSale(legs, value, challanVat(dc), challanDiscount(dc), BigDecimal.ZERO);
        }
        legs.addAll(costLegs(dc.getLines()));
        if (!legs.isEmpty())
            accounting.post(dc.getChallanDate(), "Delivery " + dc.getDcNo(), "SALES_DELIVERY", dc.getId(), legs);

        return dc;
    }

    /** All ISSUED challan lines for a customer — shown in the consolidation review form. */
    @Transactional(readOnly = true)
    public List<SalesDtos.ChallanLineView> openChallanLines(UUID customerId) {
        List<DeliveryChallan> open = challans.findByCustomerIdAndStatusAndSoIdIsNull(customerId, "ISSUED");
        List<SalesDtos.ChallanLineView> result = new java.util.ArrayList<>();
        for (DeliveryChallan dc : open) {
            for (DcLine dl : dc.getLines()) {
                Product p = products.findById(dl.getProductId()).orElse(null);
                String name = p != null && p.getFullName() != null ? p.getFullName()
                    : (p != null ? p.getName() : "?");
                result.add(new SalesDtos.ChallanLineView(
                    dl.getId(), dc.getDcNo(), dc.getTokenNo(), dl.getProductId(), name,
                    dc.getWarehouseId(),
                    dl.getQty(), dl.getUnitPrice(), dl.getUnitCost(),
                    dl.getDiscountAmt() != null ? dl.getDiscountAmt() : BigDecimal.ZERO,
                    p != null ? p.getPriceLower() : null,
                    p != null ? p.getPriceUpper() : null));
            }
        }
        return result;
    }

    /** Day-end: consolidate a customer's ISSUED challans into one SO + post revenue. */
    @Transactional
    public SalesDtos.OrderResult consolidate(SalesDtos.ConsolidateRequest req) {
        LocalDate today = LocalDate.now();
        List<DeliveryChallan> open = challans.findByCustomerIdAndStatusAndSoIdIsNull(req.customerId(), "ISSUED");
        if (open.isEmpty())
            throw new ApiException("No open challans to consolidate for this customer");

        // build override map keyed by dcLineId
        Map<UUID, SalesDtos.LineOverride> overrides = req.lineOverrides() != null
            ? req.lineOverrides().stream().collect(Collectors.toMap(SalesDtos.LineOverride::dcLineId, x -> x))
            : Map.of();

        BigDecimal totalValue = BigDecimal.ZERO, totalCost = BigDecimal.ZERO;
        SalesOrder so = new SalesOrder();
        so.setSoNo(docNo.nextHash("SI", "SO"));
        so.setShopId(open.get(0).getShopId());
        so.setCustomerId(req.customerId());
        so.setSalespersonId(open.get(0).getSalespersonId());
        so.setWorkflow("DC_FIRST");
        so.setPaymentMode(req.paymentMode());
        so.setCashAccount(blankToNull(req.cashAccount()));
        so.setStatus("INVOICED");
        so.setOrderDate(today);
        so.setCreditOverrideBy(req.creditOverrideBy());
        BigDecimal transport = req.transportAndLifting() != null ? req.transportAndLifting() : BigDecimal.ZERO;
        so.setTransportAndLifting(transport);
        so.setLifting(liftingPart(req.lifting(), transport));

        int ln = 1;
        BigDecimal totalVat = BigDecimal.ZERO, totalDiscount = BigDecimal.ZERO;
        for (DeliveryChallan dc : open) {
            for (DcLine dl : dc.getLines()) {
                SalesDtos.LineOverride ov = overrides.get(dl.getId());
                BigDecimal unitPrice = ov != null ? ov.unitPrice() : dl.getUnitPrice();
                BigDecimal discountAmt = ov != null ? ov.discountAmt()
                    : (dl.getDiscountAmt() != null ? dl.getDiscountAmt() : BigDecimal.ZERO);
                SoLine sl = new SoLine();
                sl.setSo(so);
                sl.setProductId(dl.getProductId());
                sl.setDcId(dc.getId());
                sl.setQty(dl.getQty());
                sl.setUnitPrice(unitPrice);
                sl.setDiscountAmt(discountAmt);
                sl.setVatRate(dl.getVatRate());
                // stock is already consumed here, so only the band is judged (no warehouse -> no cost check)
                sl.setPriceOverrideBy(overrideFor(dl.getProductId(), null, unitPrice, req.priceOverrideBy()));
                sl.setLineNo(ln++);
                so.getLines().add(sl);
                BigDecimal net = lineNet(dl.getQty(), unitPrice, discountAmt);
                totalValue = totalValue.add(net);
                totalVat = totalVat.add(VatService.inside(net, dl.getVatRate()));
                totalDiscount = totalDiscount.add(discountAmt == null ? BigDecimal.ZERO : discountAmt);
                totalCost  = totalCost.add(dl.getQty().multiply(dl.getUnitCost()));
            }
        }

        totalValue = totalValue.add(transport);
        // the challans already booked their sale; the invoice only adds transport and any price changes
        // made at consolidation (challans issued before this rule booked nothing, so all of it)
        List<UUID> dcIds = open.stream().map(DeliveryChallan::getId).toList();
        BigDecimal adjust = totalValue.subtract(ledgers.revenueBooked("SALES_DELIVERY", dcIds));
        BigDecimal vatAdjust = totalVat.subtract(ledgers.vatBooked("SALES_DELIVERY", dcIds));
        BigDecimal discountAdjust = totalDiscount.subtract(ledgers.discountBooked("SALES_DELIVERY", dcIds));

        if ("CREDIT".equals(req.paymentMode()))
            checkCredit(req.customerId(), adjust.max(BigDecimal.ZERO), req.creditOverrideBy());

        orders.save(so);

        for (DeliveryChallan dc : open) {
            dc.setSoId(so.getId());
            dc.setStatus("CONSOLIDATED");
        }
        challans.saveAll(open);

        // cash invoice: the money taken settles the receivable the challans raised
        String customerLedger = ledgers.customerLedger(so.getCustomerId()).getCode();
        boolean cash = !"CREDIT".equals(req.paymentMode());
        BigDecimal customerNet = cash ? adjust.subtract(totalValue) : adjust;
        List<Leg> legs = new ArrayList<>();
        if (cash && totalValue.signum() > 0)
            legs.add(Leg.debit(cashService.resolveAccount(req.paymentMode(), req.cashAccount()), totalValue));
        addSale(legs, adjust, vatAdjust, discountAdjust, transport);
        if (customerNet.signum() > 0) legs.add(Leg.debit(customerLedger, customerNet));
        if (customerNet.signum() < 0) legs.add(Leg.credit(customerLedger, customerNet.negate()));
        if (!legs.isEmpty())
            accounting.post(today, "Invoice (consolidated) " + so.getSoNo(), "SALES_INVOICE", so.getId(), legs);
        closeIfPaid(so);

        return new SalesDtos.OrderResult(so.getId(), so.getSoNo(),
            open.stream().map(DeliveryChallan::getId).toList(), totalValue, totalCost);
    }

    // ===================================================================
    // reads for the UI
    // ===================================================================
    /** A salesperson sees only their own orders; other roles see everything. */
    public java.util.List<SalesOrder> allOrders() {
        AppUser u = currentUser.me();
        return "SALESPERSON".equals(u.getRole())
            ? orders.findBySalespersonIdOrderByOrderDateDescCreatedAtDescSoNoDesc(u.getId())
            : orders.findAllByOrderByOrderDateDescCreatedAtDescSoNoDesc();
    }

    public java.util.List<DeliveryChallan> openChallans() {
        return challans.findByStatusAndSoIdIsNull("ISSUED");
    }

    /** A salesperson sees only their own challans; other roles see everything. */
    public java.util.List<DeliveryChallan> allChallans() {
        AppUser u = currentUser.me();
        return "SALESPERSON".equals(u.getRole())
            ? challans.findBySalespersonIdOrderByChallanDateDescTokenNoDesc(u.getId())
            : challans.findAllByOrderByChallanDateDescTokenNoDesc();
    }

    // ===================================================================
    // EDIT / CANCEL / CLOSE an order (Manager, Admin): only what has not been delivered changes
    // ===================================================================

    private static BigDecimal delivered(SoLine l) { return l.getQty().subtract(l.getQtyPending()); }

    private static String reason(String r) {
        if (r == null || r.isBlank()) throw new ApiException("Write the reason for the change");
        String s = r.trim();
        return s.length() > 255 ? s.substring(0, 255) : s;
    }

    private String productName(UUID id) {
        return products.findById(id).map(p -> p.getFullName() != null ? p.getFullName() : p.getName()).orElse("?");
    }

    /** An order first sale with something still to deliver. */
    private SalesOrder editableOrder(UUID soId) {
        SalesOrder so = orders.findById(soId).orElseThrow(() -> new ApiException("Sales order not found"));
        if ("CANCELLED".equals(so.getStatus())) throw new ApiException(so.getSoNo() + " is cancelled");
        if (!"SO_FIRST".equals(so.getWorkflow()))
            throw new ApiException(so.getSoNo() + " is a day-end sale: everything on it is delivered - use a sales return instead");
        if (so.getLines().stream().noneMatch(l -> l.getQtyPending().signum() > 0))
            throw new ApiException("Everything on " + so.getSoNo() + " has been delivered - use a sales return instead");
        return so;
    }

    /** What the edit screen needs: the order with each line's delivered and still-to-deliver quantity. */
    @Transactional(readOnly = true)
    public Map<String, Object> editView(UUID soId) {
        SalesOrder so = orders.findById(soId).orElseThrow(() -> new ApiException("Sales order not found"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("soId", so.getId()); m.put("soNo", so.getSoNo()); m.put("customerId", so.getCustomerId());
        m.put("customerName", customers.findById(so.getCustomerId()).map(Customer::getName).orElse("?"));
        m.put("workflow", so.getWorkflow()); m.put("paymentMode", so.getPaymentMode()); m.put("status", so.getStatus());
        m.put("orderDate", so.getOrderDate());
        m.put("transportAndLifting", so.getTransportAndLifting()); m.put("lifting", so.getLifting());
        m.put("revision", so.getRevision()); m.put("changeReason", so.getChangeReason());
        List<Map<String, Object>> lines = new ArrayList<>();
        for (SoLine l : so.getLines()) {
            Map<String, Object> x = new LinkedHashMap<>();
            Product p = products.findById(l.getProductId()).orElse(null);
            x.put("id", l.getId()); x.put("productId", l.getProductId());
            x.put("productName", p == null ? "?" : p.getFullName() != null ? p.getFullName() : p.getName());
            x.put("service", p != null && p.isService());
            x.put("qty", l.getQty()); x.put("qtyPending", l.getQtyPending()); x.put("delivered", delivered(l));
            x.put("unitPrice", l.getUnitPrice()); x.put("discountAmt", l.getDiscountAmt());
            x.put("groupName", l.getGroupName());
            lines.add(x);
        }
        m.put("lines", lines);
        boolean open = !"CANCELLED".equals(so.getStatus()) && "SO_FIRST".equals(so.getWorkflow())
            && so.getLines().stream().anyMatch(l -> l.getQtyPending().signum() > 0);
        m.put("editable", open);
        m.put("anyDelivered", so.getLines().stream().anyMatch(l -> delivered(l).signum() > 0));
        return m;
    }

    /**
     * Edit what has not been delivered. Nothing delivered: customer, products, quantities, prices, discount and
     * transport can change. Partly delivered: a delivered line keeps its product and price and can't go below
     * what went out; the rest can change and lines can be added. Money already taken is not changed: on a cash
     * sale a lower total leaves the difference on the customer's account (to refund or use later), a higher
     * total leaves it to be received. A new customer takes over everything this order put on the old one's
     * account (reversed and posted again); a transport change is booked on the customer's account.
     */
    @Transactional
    public SalesOrder editOrder(UUID soId, SalesDtos.EditOrderRequest req) {
        SalesOrder so = editableOrder(soId);
        String why = reason(req.reason());
        boolean anyDelivered = so.getLines().stream().anyMatch(l -> delivered(l).signum() > 0);
        if (req.lines() == null || req.lines().isEmpty()) throw new ApiException("A sale needs at least one product");
        BigDecimal before = orderTotal(so);
        BigDecimal oldTransport = so.getTransportAndLifting() == null ? BigDecimal.ZERO : so.getTransportAndLifting();
        UUID oldCustomer = so.getCustomerId();
        boolean newCustomer = req.customerId() != null && !req.customerId().equals(oldCustomer);
        if (newCustomer) {
            if (anyDelivered) throw new ApiException("Goods have been delivered on this sale, so the customer can't change");
            checkNotGroup(req.customerId());
            customers.findById(req.customerId()).orElseThrow(() -> new ApiException("Customer not found"));
        }

        Map<UUID, SoLine> old = new HashMap<>();
        so.getLines().forEach(l -> old.put(l.getId(), l));
        Set<UUID> kept = new HashSet<>();
        List<SoLine> added = new ArrayList<>();
        for (var e : req.lines()) {
            if (e.productId() == null) throw new ApiException("Select a product on every line");
            String name = productName(e.productId());
            if (e.qty() == null || e.qty().signum() <= 0) throw new ApiException(name + ": enter a quantity above 0");
            BigDecimal price = e.unitPrice() == null ? BigDecimal.ZERO : e.unitPrice();
            BigDecimal disc = e.discountAmt() == null ? BigDecimal.ZERO : e.discountAmt();
            if (price.signum() < 0 || disc.signum() < 0) throw new ApiException(name + ": price and discount can't be negative");
            SoLine line = e.id() == null ? null : old.get(e.id());
            if (e.id() != null && line == null) throw new ApiException("Sale line not found");
            BigDecimal got = line == null ? BigDecimal.ZERO : delivered(line);
            if (got.signum() > 0) {
                if (!kept.add(line.getId())) throw new ApiException("A sale line is listed twice");
                if (!line.getProductId().equals(e.productId()))
                    throw new ApiException(name + " has already been delivered, so its product can't change");
                if (price.compareTo(line.getUnitPrice()) != 0)
                    throw new ApiException(name + " has already been delivered, so its price can't change");
                if (e.qty().compareTo(got) < 0)
                    throw new ApiException(name + ": " + got.stripTrailingZeros().toPlainString()
                        + " have already been delivered, so the quantity can't be less than that");
                if (e.qty().compareTo(line.getQty()) != 0)   // the flat discount follows the quantity
                    line.setDiscountAmt(line.getDiscountAmt().multiply(e.qty()).divide(line.getQty(), 2, RoundingMode.HALF_UP));
                line.setQty(e.qty());
                line.setQtyPending(e.qty().subtract(got));
                continue;
            }
            Product p = products.findById(e.productId()).orElseThrow(() -> new ApiException("Product not found"));
            boolean changed = line == null || !line.getProductId().equals(e.productId()) || line.getUnitPrice().compareTo(price) != 0;
            if (changed) {
                if (p.isService() && (line == null || !line.getProductId().equals(e.productId())))
                    throw new ApiException(name + " is a service - add it on a new sale");
                validatePrice(e.productId(), null, price, req.priceOverrideBy());
            }
            if (disc.compareTo(lineNet(e.qty(), price, BigDecimal.ZERO)) > 0)
                throw new ApiException(name + ": the discount can't be more than the line total");
            if (line == null) {
                line = new SoLine();
                line.setSo(so);
                added.add(line);
            } else if (!kept.add(line.getId())) throw new ApiException("A sale line is listed twice");
            if (!e.productId().equals(line.getProductId())) line.setVatRate(vat.rateFor(e.productId()));
            line.setProductId(e.productId());
            line.setQty(e.qty());
            line.setQtyPending(e.qty());
            line.setUnitPrice(price);
            line.setDiscountAmt(disc);
            if (changed) line.setPriceOverrideBy(overrideFor(e.productId(), null, price, req.priceOverrideBy()));
        }
        for (SoLine line : List.copyOf(so.getLines())) {
            if (kept.contains(line.getId())) continue;
            if (delivered(line).signum() > 0)
                throw new ApiException(productName(line.getProductId()) + " has already been delivered, so it can't be removed");
            so.getLines().remove(line);
        }
        so.getLines().addAll(added);
        int n = 1;
        for (SoLine line : so.getLines()) line.setLineNo(n++);

        BigDecimal transport = req.transportAndLifting() == null ? oldTransport : req.transportAndLifting();
        if (transport.signum() < 0) throw new ApiException("Transport and lifting cannot be negative");
        so.setTransportAndLifting(transport);
        so.setLifting(req.transportAndLifting() == null ? so.getLifting() : liftingPart(req.lifting(), transport));

        if (newCustomer) {
            so.setCustomerId(req.customerId());
            UUID seller = marketBillSeller(req.customerId());
            if (seller != null) so.setSalespersonId(seller);
        }
        BigDecimal after = orderTotal(so);
        if ("CREDIT".equals(so.getPaymentMode()) && (newCustomer || after.compareTo(before) > 0))
            checkCredit(so.getCustomerId(), newCustomer ? after : after.subtract(before), req.creditOverrideBy());
        if (newCustomer) so.setCreditOverrideBy(req.creditOverrideBy());

        boolean anyPending = so.getLines().stream().anyMatch(l -> l.getQtyPending().signum() > 0);
        so.setStatus(!anyPending ? "DELIVERED" : anyDelivered ? "PARTIALLY_DELIVERED" : "PENDING");
        so.setRevision(so.getRevision() + 1);
        so.setChangeReason(why);
        orders.saveAndFlush(so);

        LocalDate today = LocalDate.now();
        if (newCustomer) {   // what the order put on the old customer's account moves to the new one
            String from = ledgers.customerLedger(oldCustomer).getCode(), to = ledgers.customerLedger(so.getCustomerId()).getCode();
            for (UUID je : ledgers.standingEntries("SALES_DELIVERY", so.getId())) {
                List<Leg> legs = accounting.legsOf(je).stream()
                    .map(l -> l.accountCode().equals(from) ? new Leg(to, l.debit(), l.credit()) : l).toList();
                accounting.reverse(je, "customer changed on " + so.getSoNo() + " - " + why, today);
                accounting.post(today, "Sale " + so.getSoNo() + " (customer changed)", "SALES_DELIVERY", so.getId(), legs);
            }
        }
        BigDecimal diff = transport.subtract(oldTransport);
        if (diff.signum() != 0) {
            List<Leg> legs = new ArrayList<>();
            String customerLedger = ledgers.customerLedger(so.getCustomerId()).getCode();
            if (diff.signum() > 0) legs.add(Leg.debit(customerLedger, diff)); else legs.add(Leg.credit(customerLedger, diff.negate()));
            addSale(legs, diff, BigDecimal.ZERO, BigDecimal.ZERO, diff);
            accounting.post(today, "Transport changed on " + so.getSoNo() + " - " + why, "SALES_DELIVERY", so.getId(), legs);
        }
        return closeIfPaid(so);
    }

    /** Cancel a sale nothing has been delivered on: everything it posted is reversed (cash taken goes back). */
    @Transactional
    public SalesOrder cancelOrder(UUID soId, String reason) {
        SalesOrder so = editableOrder(soId);
        String why = reason(reason);
        if (so.getLines().stream().anyMatch(l -> delivered(l).signum() > 0))
            throw new ApiException("Goods have been delivered on " + so.getSoNo() + " - use \"Close the rest\" instead");
        for (UUID je : ledgers.standingEntries("SALES_DELIVERY", so.getId()))
            accounting.reverse(je, "sale " + so.getSoNo() + " cancelled - " + why, LocalDate.now());
        so.setStatus("CANCELLED");
        so.setChangeReason(why);
        return orders.saveAndFlush(so);
    }

    /**
     * What has not been delivered will never go: undelivered lines are removed and part-delivered lines come
     * down to what went out. On a cash sale the money taken for the rest stays on the customer's account.
     */
    @Transactional
    public SalesOrder closeRest(UUID soId, String reason) {
        SalesOrder so = editableOrder(soId);
        String why = reason(reason);
        if (so.getLines().stream().noneMatch(l -> delivered(l).signum() > 0))
            throw new ApiException("Nothing has been delivered on " + so.getSoNo() + " - cancel it instead");
        for (SoLine line : List.copyOf(so.getLines())) {
            BigDecimal got = delivered(line);
            if (got.signum() == 0) { so.getLines().remove(line); continue; }
            if (line.getQtyPending().signum() > 0) {
                line.setDiscountAmt(line.getDiscountAmt().multiply(got).divide(line.getQty(), 2, RoundingMode.HALF_UP));
                line.setQty(got);
                line.setQtyPending(BigDecimal.ZERO);
            }
        }
        int n = 1;
        for (SoLine line : so.getLines()) line.setLineNo(n++);
        so.setStatus("DELIVERED");
        so.setChangeReason(why);
        return closeIfPaid(so);
    }

    // ===================================================================
    // invoice PDF
    // ===================================================================
    @Transactional(readOnly = true)
    public byte[] generateInvoicePdf(UUID soId, boolean bn) {
        SalesOrder so = orders.findById(soId)
            .orElseThrow(() -> new ApiException("Sales order not found"));

        var custOpt = customers.findById(so.getCustomerId());
        DeliveryInfo delivery = resolveDelivery(so, custOpt.orElse(null));

        try {
            return renderSlips(bn, List.of(new SlipPage((doc, writer, kit) -> {

            String mark = "CANCELLED".equals(so.getStatus()) ? " - " + kit.l("CANCELLED")
                : so.getRevision() > 0 ? " - " + kit.l("REVISED") : "";
            doc.add(kit.title(kit.l("SALES INVOICE") + mark, 13, Color.BLACK, Element.ALIGN_CENTER, 0, 6));

            // meta: invoice details, customer and salesperson in one compact grid
            // payment mode and "discount by" are not printed (the balance box already says cash or credit)
            String[][] invFacts = {{"Invoice No", PdfKit.docNo(so.getSoNo())}, {"Date", PdfKit.date(so.getOrderDate())}};
            doc.add(slipMeta(kit, bn, invFacts, custOpt.orElse(null), so.getSalespersonId(), so.getShopId(),
                null, delivery));

            // every token this invoice covers, just above the lines: "Against Ref: 12, 13" (token numbers —
            // the customer holds the token; an old challan with no token falls back to its challan number)
            String dcNos = challans.findBySoIdWithLines(soId).stream()
                .filter(dc -> !"CANCELLED".equals(dc.getStatus()))
                .map(dc -> dc.getTokenNo() != null ? dc.getTokenNo() : dc.getDcNo()).filter(Objects::nonNull).distinct()
                .sorted(Comparator.comparing(SalesService::shortDocNo, Comparator.comparingLong(n -> n.matches("\\d+") ? Long.parseLong(n) : Long.MAX_VALUE)))
                .map(SalesService::shortDocNo).collect(Collectors.joining(", "));
            if (!dcNos.isEmpty())
                doc.add(kit.para(kit.l("Against Ref") + ": " + dcNos, true, false, 9, Color.BLACK, Element.ALIGN_LEFT, 0, 4));

            // line items: # | Product | Qty | Unit Price | Total (discount, if any, is one row under the lines)
            // grouped by (challan, product) — never blend rates from different challans into one averaged
            // figure; same product at the same rate within one challan still merges (that only happens when
            // FIFO split one allocation across cost layers at an unchanged price)
            List<PricedLine> lines = wholeOrderPricedLines(so, bn);
            BigDecimal transport = so.getTransportAndLifting() != null ? so.getTransportAndLifting() : BigDecimal.ZERO;
            BigDecimal grandTotal = pricedLinesTable(doc, kit, lines, transport, so.getLifting(), true);

            balanceBox(doc, kit, bn, so.getCustomerId(), so.getId(), so.getOrderDate(), so.getPaymentMode(), grandTotal);
            })));
        } catch (Exception e) {
            log.error("generateInvoicePdf failed for SO {}", soId, e);
            throw new ApiException("Failed to generate invoice: " + e.getMessage());
        }
    }

    // ===================================================================
    // order challan PDF (all challans for one SO combined)
    // ===================================================================

    @Transactional(readOnly = true)
    public byte[] generateOrderChallanPdf(UUID soId, boolean bn, List<UUID> dcIds) {
        SalesOrder so = orders.findById(soId)
            .orElseThrow(() -> new ApiException("Sales order not found"));

        List<DeliveryChallan> dcList = onlyChallans(challans.findBySoIdWithLines(soId), dcIds);
        if (dcList.isEmpty()) throw new ApiException("No challans found for this order");

        var custOpt = customers.findById(so.getCustomerId());
        DeliveryInfo delivery = resolveDelivery(so, custOpt.orElse(null));

        // collect all product ids
        Set<UUID> pids = dcList.stream()
            .flatMap(dc -> dc.getLines().stream().map(DcLine::getProductId))
            .collect(Collectors.toSet());
        Map<UUID, String> productNames = new HashMap<>();
        Map<UUID, String> productUnits = new HashMap<>();
        products.findAllById(pids).forEach(p -> {
            productNames.put(p.getId(), pname(bn, p));
            productUnits.put(p.getId(), p.getUnit());
        });

        // products and quantities only, no warehouse: the same product from two warehouses is one row
        List<QtyLine> qtyLines = qtyLines(dcList, productNames, productUnits, Map.of(), bn);
        try {
            return renderSlips(bn, List.of(new SlipPage((doc, writer, kit) -> {

            doc.add(kit.title(kit.l("DELIVERY CHALLAN"), 13, Color.BLACK, Element.ALIGN_CENTER, 0, 2));
            // one number per delivery: an order collected in parts, or from two warehouses, has several
            doc.add(kit.title(kit.l("Challan No") + ": " + dcList.stream().sorted(Comparator.comparing(DeliveryChallan::getTokenNo))
                .map(d -> PdfKit.docNo(d.getDcNo())).collect(Collectors.joining(", ")), 11, Color.BLACK, Element.ALIGN_CENTER, 0, 6));

            // meta
            doc.add(slipMeta(kit, bn, new String[][]{
                    {"Sales Invoice", PdfKit.docNo(so.getSoNo())},
                    {"Date", PdfKit.date(so.getOrderDate())}},
                custOpt.orElse(null), so.getSalespersonId(), so.getShopId(), null, delivery));

            // goods and quantities only — no prices, no warehouse on the customer's challan
            qtyLinesTable(doc, kit, qtyLines);
            doc.add(kit.para(kit.l("Thank you for your business with us."), false, true, 9, Color.BLACK, Element.ALIGN_CENTER, 18, 0));

            })));
        } catch (Exception e) {
            log.error("generateOrderChallanPdf failed for SO {}", soId, e);
            throw new ApiException("Failed to generate challan PDF: " + e.getMessage());
        }
    }

    // ===================================================================
    // challan PDF
    // ===================================================================

    @Transactional(readOnly = true)
    public byte[] generateChallanPdf(UUID dcId, boolean bn) {
        DeliveryChallan dc = challans.findByIdWithLines(dcId)
            .orElseThrow(() -> new ApiException("Challan not found"));

        SalesOrder dcSo = dc.getSoId() != null ? orders.findById(dc.getSoId()).orElse(null) : null;
        var custOpt = customers.findById(dc.getCustomerId());
        DeliveryInfo delivery = resolveDelivery(dcSo, custOpt.orElse(null));

        Set<UUID> pids = dc.getLines().stream().map(DcLine::getProductId).collect(Collectors.toSet());
        Map<UUID, String> productNames = new HashMap<>();
        Map<UUID, String> productUnits = new HashMap<>();
        products.findAllById(pids).forEach(p -> {
            productNames.put(p.getId(), pname(bn, p));
            productUnits.put(p.getId(), p.getUnit());
        });

        // products and quantities only — no prices, no warehouse
        List<QtyLine> qtyLines = qtyLines(List.of(dc), productNames, productUnits, Map.of(), bn);
        try {
            return renderSlips(bn, List.of(new SlipPage((doc, writer, kit) -> {

            doc.add(kit.title(kit.l("DELIVERY CHALLAN"), 13, Color.BLACK, Element.ALIGN_CENTER, 0, 2));
            doc.add(kit.title(kit.l("Challan No") + ": " + PdfKit.docNo(dc.getDcNo()), 11, Color.BLACK, Element.ALIGN_CENTER, 0, 6));

            // meta
            String[] date = {"Date", PdfKit.date(dc.getChallanDate())};
            doc.add(slipMeta(kit, bn, dcSo != null ? new String[][]{{"Sales Invoice", PdfKit.docNo(dcSo.getSoNo())}, date} : new String[][]{date},
                custOpt.orElse(null),
                dc.getSalespersonId() != null ? dc.getSalespersonId() : dcSo != null ? dcSo.getSalespersonId() : null,
                dc.getShopId(),
                null,   // the customer's challan shows no warehouse; the token carries it
                delivery));

            // goods and quantities only — no prices on a challan
            qtyLinesTable(doc, kit, qtyLines);
            doc.add(kit.para(kit.l("Thank you for your business with us."), false, true, 9, Color.BLACK, Element.ALIGN_CENTER, 18, 0));

            })));
        } catch (Exception e) {
            log.error("generateChallanPdf failed for DC {}", dcId, e);
            throw new ApiException("Failed to generate challan PDF: " + e.getMessage());
        }
    }

    // ===================================================================
    // warehouse dispatch token PDF
    // ===================================================================

    @Transactional(readOnly = true)
    public byte[] generateWarehouseTokenPdf(UUID soId, boolean bn, List<UUID> dcIds) {
        SalesOrder so = orders.findById(soId)
            .orElseThrow(() -> new ApiException("Sales order not found"));

        List<DeliveryChallan> dcList = onlyChallans(challans.findBySoIdWithLines(soId), dcIds);
        if (dcList.isEmpty()) throw new ApiException("No challans found for this order");
        return tokenPdf(so, dcList, bn, true);
    }

    /** File names: Invoice-000023.pdf, Token-000024.pdf, challan-000027.pdf; several pickups in one file: Token-000024-000025.pdf. */
    @Transactional(readOnly = true)
    public String invoiceFileName(UUID soId) {
        return fileName("Invoice", List.of(orders.findById(soId).orElseThrow(() -> new ApiException("Sales order not found")).getSoNo()));
    }

    @Transactional(readOnly = true)
    public String orderTokenFileName(UUID soId, List<UUID> dcIds) {
        return fileName("Token", onlyChallans(challans.findBySoIdWithLines(soId), dcIds).stream().map(DeliveryChallan::getTokenNo).toList());
    }

    @Transactional(readOnly = true)
    public String orderChallanFileName(UUID soId, List<UUID> dcIds) {
        return fileName("challan", onlyChallans(challans.findBySoIdWithLines(soId), dcIds).stream().map(DeliveryChallan::getDcNo).toList());
    }

    @Transactional(readOnly = true)
    public String tokenFileName(UUID dcId) {
        return fileName("Token", List.of(challans.findById(dcId).orElseThrow(() -> new ApiException("Challan not found")).getTokenNo()));
    }

    @Transactional(readOnly = true)
    public String challanFileName(UUID dcId) {
        return fileName("challan", List.of(challans.findById(dcId).orElseThrow(() -> new ApiException("Challan not found")).getDcNo()));
    }

    /** The running number at the end of each document number: SO-2026-000023 and SI#000023 both give 000023. */
    static String fileName(String kind, List<String> docNos) {
        return kind + "-" + docNos.stream().map(n -> n.replaceAll("^.*\\D", "")).distinct().sorted().collect(Collectors.joining("-")) + ".pdf";
    }

    /** dcIds = only these challans of the order (the pickup just made from "Take Now"); null/empty = all. */
    private static List<DeliveryChallan> onlyChallans(List<DeliveryChallan> all, List<UUID> dcIds) {
        if (dcIds != null && !dcIds.isEmpty()) return all.stream().filter(dc -> dcIds.contains(dc.getId())).toList();
        return all.stream().filter(dc -> !"CANCELLED".equals(dc.getStatus())).toList();   // a changed token is not printed again
    }

    /** Dispatch token for one pickup only — a customer who collects an order in parts gets a token per pickup. */
    @Transactional(readOnly = true)
    public byte[] generateChallanTokenPdf(UUID dcId, boolean bn) {
        DeliveryChallan dc = challans.findByIdWithLines(dcId)
            .orElseThrow(() -> new ApiException("Challan not found"));
        if (dc.getSoId() == null) throw new ApiException("This challan is not under a sales order yet");
        SalesOrder so = orders.findById(dc.getSoId())
            .orElseThrow(() -> new ApiException("Sales order not found"));
        return tokenPdf(so, List.of(dc), bn, true);
    }

    /** Current collection state of a challan's gate pass — null means not yet picked up. */
    @Transactional(readOnly = true)
    /** What the gate phone shows after a QR scan: the token, its goods, and whether they were already taken. */
    public Map<String, Object> gateView(UUID dcId) {
        DeliveryChallan dc = challans.findById(dcId).orElseThrow(() -> new ApiException("Challan not found"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dcNo", PdfKit.docNo(dc.getDcNo()));
        m.put("tokenNo", dc.getTokenNo() == null ? null : PdfKit.docNo(dc.getTokenNo()));
        m.put("soNo", dc.getSoId() == null ? null : orders.findById(dc.getSoId()).map(so -> PdfKit.docNo(so.getSoNo())).orElse(null));
        var sp = dc.getSalespersonId() == null ? null : users.findById(dc.getSalespersonId()).orElse(null);
        m.put("salesperson", sp == null ? null : (sp.getFullName() != null && !sp.getFullName().isBlank() ? sp.getFullName() : sp.getUsername()));
        m.put("salespersonMobile", sp == null || sp.getMobile() == null || sp.getMobile().isBlank() ? null : sp.getMobile().trim());
        m.put("challanDate", dc.getChallanDate());
        m.put("status", dc.getStatus());
        var c = dc.getCustomerId() == null ? null : customers.findById(dc.getCustomerId()).orElse(null);
        m.put("customer", c == null ? null : c.getName());
        m.put("customerBn", c == null ? null : c.getNameBn());
        var w = dc.getWarehouseId() == null ? null : warehouses.findById(dc.getWarehouseId()).orElse(null);
        m.put("warehouse", w == null ? null : w.getName());
        m.put("warehouseBn", w == null ? null : w.getNameBn());
        Map<UUID, BigDecimal> qty = new LinkedHashMap<>(), disc = new HashMap<>(), price = new HashMap<>();
        for (DcLine l : dc.getLines()) {
            qty.merge(l.getProductId(), l.getQty(), BigDecimal::add);
            disc.merge(l.getProductId(), l.getDiscountAmt() == null ? BigDecimal.ZERO : l.getDiscountAmt(), BigDecimal::add);
            price.putIfAbsent(l.getProductId(), l.getUnitPrice());
        }
        Map<UUID, Product> prods = new HashMap<>();
        products.findAllById(qty.keySet()).forEach(p -> prods.put(p.getId(), p));
        List<Map<String, Object>> items = new ArrayList<>();
        qty.forEach((pid, q) -> {
            Product p = prods.get(pid);
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("productId", pid);
            it.put("unitPrice", price.get(pid));
            it.put("discountAmt", disc.get(pid));
            it.put("product", p == null ? "?" : p.getName());
            it.put("productBn", p == null ? null : p.getNameBn());
            it.put("unit", p == null ? null : p.getUnit());
            it.put("qty", q);
            items.add(it);
        });
        m.put("items", items);
        m.put("collectedAt", dc.getCollectedAt());
        m.put("dcId", dc.getId());
        UUID me = null;
        try { me = currentUser.principal().userId(); } catch (ApiException ignored) { }
        m.put("canChange", me != null && me.equals(dc.getSalespersonId()) && dc.getCollectedAt() == null
            && !"CANCELLED".equals(dc.getStatus()) && dc.getSoId() != null);
        m.put("warehouseId", dc.getWarehouseId());
        var by = dc.getCollectedBy() == null ? null : users.findById(dc.getCollectedBy()).orElse(null);
        m.put("collectedBy", by == null ? null : (by.getFullName() != null ? by.getFullName() : by.getUsername()));
        return m;
    }

    /**
     * Warehouse staff confirm the pickup (role checked in SecurityConfig). First call stamps the time and the
     * user; later calls change nothing, so the same token or a photo of it can't be used to collect goods twice.
     */
    @Transactional
    public Map<String, Object> markCollected(UUID dcId) {
        DeliveryChallan dc = challans.findByIdForUpdate(dcId).orElseThrow(() -> new ApiException("Challan not found"));
        if ("CANCELLED".equals(dc.getStatus())) throw new ApiException("This token is cancelled — do not hand over the goods");
        if (dc.getCollectedAt() == null) {
            dc.setCollectedAt(OffsetDateTime.now());
            dc.setCollectedBy(currentUser.principal().userId());
            challans.save(dc);
        }
        return gateView(dcId);
    }

    /**
     * The customer at the warehouse wants different goods before picking up. Only the salesperson who made the
     * sale may do it, and only while the token is not picked up. In one go: the old token is cancelled (its goods
     * go back into the stock layers they came from and what it booked is taken back), its products come off the
     * sale, the new products go on (same price and credit checks as Edit sale), and a new token is issued from
     * the same warehouse. Money already taken is not changed, as in Edit sale.
     */
    @Transactional
    public Map<String, Object> changeTokenProducts(UUID dcId, SalesDtos.ChangeTokenRequest req) {
        DeliveryChallan dc = challans.findByIdForUpdate(dcId).orElseThrow(() -> new ApiException("Token not found"));
        UUID me = currentUser.principal().userId();
        if (dc.getSalespersonId() == null || !dc.getSalespersonId().equals(me))
            throw new ApiException("Only the salesperson who made this sale can change its products");
        if ("CANCELLED".equals(dc.getStatus())) throw new ApiException("This token is already cancelled");
        if (dc.getCollectedAt() != null) throw new ApiException("The goods on this token have been taken - use a sales return instead");
        if (dc.getSoId() == null) throw new ApiException("This is a day-end challan - change it with a sales return");
        SalesOrder so = orders.findById(dc.getSoId()).orElseThrow(() -> new ApiException("Sales order not found"));
        if (!"SO_FIRST".equals(so.getWorkflow()))
            throw new ApiException(so.getSoNo() + " is a day-end sale - use a sales return instead");
        if ("CANCELLED".equals(so.getStatus())) throw new ApiException(so.getSoNo() + " is cancelled");
        String why = reason(req.reason());
        if (req.lines() == null || req.lines().isEmpty()) throw new ApiException("Add at least one product for the new token");
        String tokenNo = dc.getTokenNo() == null ? dc.getDcNo() : PdfKit.docNo(dc.getTokenNo());
        LocalDate today = LocalDate.now();

        // 1. undo the token: stock back to its layers, and take back what it booked (sale and cost)
        for (DcLine l : dc.getLines())
            if (l.getStockLayerId() != null) inventory.returnToLayer(l.getStockLayerId(), l.getQty(), dc.getId());
        BigDecimal value = challanValue(dc);
        List<Leg> booked = new ArrayList<>();
        if (value.signum() > 0) {
            booked.add(Leg.debit(ledgers.customerLedger(so.getCustomerId()).getCode(), value));
            addSale(booked, value, challanVat(dc), challanDiscount(dc), BigDecimal.ZERO);
        }
        booked.addAll(costLegs(dc.getLines()));
        if (!booked.isEmpty())
            accounting.post(today, "Token " + tokenNo + " cancelled on " + PdfKit.docNo(so.getSoNo()) + " (product changed) - " + why,
                "SALES_DELIVERY", so.getId(), booked.stream().map(x -> new Leg(x.accountCode(), x.credit(), x.debit())).toList());
        dc.setStatus("CANCELLED");
        challans.save(dc);

        // the token's quantities go back to "to deliver" on the sale lines they came from
        Map<UUID, BigDecimal> back = new LinkedHashMap<>();
        for (DcLine l : dc.getLines()) back.merge(l.getProductId(), l.getQty(), BigDecimal::add);
        Map<UUID, BigDecimal> remove = new HashMap<>(back);   // per sale line: how much comes off it
        Map<UUID, BigDecimal> offLine = new HashMap<>();
        for (SoLine sl : so.getLines()) {
            BigDecimal want = remove.getOrDefault(sl.getProductId(), BigDecimal.ZERO);
            BigDecimal take = want.min(delivered(sl));
            if (take.signum() <= 0) continue;
            sl.setQtyPending(sl.getQtyPending().add(take));
            offLine.put(sl.getId(), take);
            remove.put(sl.getProductId(), want.subtract(take));
        }
        if (remove.values().stream().anyMatch(v -> v.signum() > 0))
            throw new ApiException("This token does not match its sale - ask the manager");
        orders.saveAndFlush(so);

        // 2. the sale: the old token's products come off, the new ones go on (Edit sale rules and checks)
        List<SalesDtos.EditLine> lines = new ArrayList<>();
        for (SoLine sl : so.getLines()) {
            BigDecimal qty = sl.getQty().subtract(offLine.getOrDefault(sl.getId(), BigDecimal.ZERO));
            if (qty.signum() <= 0) continue;
            BigDecimal disc = sl.getQty().signum() == 0 ? BigDecimal.ZERO
                : sl.getDiscountAmt().multiply(qty).divide(sl.getQty(), 2, RoundingMode.HALF_UP);
            lines.add(new SalesDtos.EditLine(sl.getId(), sl.getProductId(), qty, sl.getUnitPrice(), disc));
        }
        Set<UUID> before = so.getLines().stream().map(SoLine::getId).collect(Collectors.toSet());
        for (var n : req.lines()) lines.add(new SalesDtos.EditLine(null, n.productId(), n.qty(), n.unitPrice(), n.discountAmt()));
        editOrder(so.getId(), new SalesDtos.EditOrderRequest(null, lines, null, null,
            "Token " + tokenNo + " changed - " + why, null, null));

        // 3. a new token for the new products, from the same warehouse
        SalesOrder edited = orders.findById(so.getId()).orElseThrow();
        List<SalesDtos.FulfillLine> take = edited.getLines().stream().filter(sl -> !before.contains(sl.getId()))
            .map(sl -> new SalesDtos.FulfillLine(sl.getId(), dc.getWarehouseId(), sl.getQty())).toList();
        fulfillOrder(so.getId(), new SalesDtos.FulfillRequest(take));
        DeliveryChallan fresh = challans.findBySoIdWithLines(so.getId()).stream()
            .filter(x -> !"CANCELLED".equals(x.getStatus()) && !x.getId().equals(dc.getId()))
            .max(Comparator.comparing(x -> x.getTokenNo() == null ? "" : x.getTokenNo()))
            .orElseThrow(() -> new ApiException("The new token was not made"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dcId", fresh.getId());
        m.put("tokenNo", fresh.getTokenNo() == null ? null : PdfKit.docNo(fresh.getTokenNo()));
        m.put("gateToken", linkSigner.sign("DC_VERIFY", fresh.getId(), List.of(), "en", Duration.ofDays(3650)));
        return m;
    }

    private byte[] tokenPdf(SalesOrder so, List<DeliveryChallan> dcList, boolean bn, boolean withVerifyQr) {
        // collect all product names
        Set<UUID> pids = dcList.stream()
            .flatMap(dc -> dc.getLines().stream().map(DcLine::getProductId))
            .collect(Collectors.toSet());
        Map<UUID, String> productNames = new HashMap<>();
        Map<UUID, String> productUnits = new HashMap<>();
        products.findAllById(pids).forEach(p -> {
            productNames.put(p.getId(), pname(bn, p));
            productUnits.put(p.getId(), p.getUnit());
        });

        // collect warehouse names
        Set<UUID> wids = dcList.stream().map(DeliveryChallan::getWarehouseId)
            .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, String> warehouseNames = new HashMap<>();
        warehouses.findAllById(wids).forEach(w -> warehouseNames.put(w.getId(), nm(bn, w.getNameBn(), w.getName())));

        // group pages by warehouse (all pickups from one warehouse together), oldest pickup first within each
        dcList = dcList.stream()
            .sorted(Comparator.comparing((DeliveryChallan dc) ->
                    warehouseNames.getOrDefault(dc.getWarehouseId(), ""), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(DeliveryChallan::getChallanDate)
                .thenComparing(DeliveryChallan::getTokenNo))
            .toList();

        var custOpt = customers.findById(so.getCustomerId());
        DeliveryInfo delivery = resolveDelivery(so, custOpt.orElse(null));

        try {
            // one page per warehouse pickup
            List<SlipPage> pages = new ArrayList<>();
            for (DeliveryChallan dc : dcList) {
                pages.add(new SlipPage((doc, writer, kit) -> {
                Color teal = PdfKit.TINT;
                String whName = dc.getWarehouseId() != null
                    ? warehouseNames.getOrDefault(dc.getWarehouseId(), "—") : "—";

                // header

                doc.add(kit.title(kit.l("TOKEN"), 13, Color.BLACK, Element.ALIGN_CENTER, 0, 2));
                doc.add(kit.title(kit.l("Token No") + ": " + PdfKit.docNo(dc.getTokenNo()), 11, Color.BLACK, Element.ALIGN_CENTER, 0, 6));

                // warehouse badge
                PdfPTable badge = new PdfPTable(1);
                badge.setWidthPercentage(100);
                badge.setSpacingAfter(6);
                PdfPCell bc = kit.cell(bn ? kit.l("WAREHOUSE") + ": " + whName : "WAREHOUSE: " + whName.toUpperCase(), true, 10, PdfKit.INK,
                    Element.ALIGN_CENTER, kit.pageWidth(), 3);
                bc.setBackgroundColor(teal);
                bc.setPadding(3);
                bc.setVerticalAlignment(Element.ALIGN_MIDDLE);
                centerInk(bc, bn ? kit.l("WAREHOUSE") + ": " + whName : "WAREHOUSE");
                bc.setBorder(Rectangle.NO_BORDER);
                badge.addCell(bc);
                doc.add(badge);

                // dense grid (the warehouse is already in the badge above)
                doc.add(slipMeta(kit, bn, new String[][]{
                        {"Sales Invoice", PdfKit.docNo(so.getSoNo())},
                        {"Date", PdfKit.date(dc.getChallanDate())}},
                    custOpt.orElse(null), so.getSalespersonId(), so.getShopId(), null, delivery));

                // goods and quantities only — no prices on a token; the warehouse is in the badge above
                qtyLinesTable(doc, kit, qtyLines(List.of(dc), productNames, productUnits, Map.of(), bn));

                String noteText = bn ? String.format(kit.l("dispatch note"), whName)
                    : "* This token authorises dispatch from " + whName + " only. Do not release without this token.";
                doc.add(kit.para(noteText, false, true, 8, Color.BLACK, Element.ALIGN_CENTER, 16, 0));

                if (withVerifyQr) {
                    if (dc.getCollectedAt() != null) {
                        String stampText = (bn ? kit.l("ALREADY COLLECTED") + " — " : "ALREADY COLLECTED — ")
                            + dc.getCollectedAt().atZoneSameInstant(java.time.ZoneId.systemDefault())
                                .format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
                        PdfPTable stamp = new PdfPTable(1);
                        stamp.setWidthPercentage(100);
                        stamp.setSpacingBefore(6);
                        stamp.setSpacingAfter(6);
                        PdfPCell sc = kit.cell(stampText, true, 10, Color.WHITE, Element.ALIGN_CENTER, kit.pageWidth(), 5);
                        sc.setBackgroundColor(new Color(0xC0, 0x1C, 0x28));
                        sc.setPadding(5);
                        sc.setBorder(Rectangle.NO_BORDER);
                        stamp.addCell(sc);
                        doc.add(stamp);
                    }
                    try {
                        String verifyUrl = publicBaseUrl + "/public/dc/"
                            + linkSigner.sign("DC_VERIFY", dc.getId(), List.of(), "en", Duration.ofDays(3650));
                        QRCodeWriter qrWriter = new QRCodeWriter();
                        BitMatrix matrix = qrWriter.encode(verifyUrl, BarcodeFormat.QR_CODE, 160, 160);
                        ByteArrayOutputStream qrOut = new ByteArrayOutputStream();
                        javax.imageio.ImageIO.write(MatrixToImageWriter.toBufferedImage(matrix), "PNG", qrOut);
                        Image qr = Image.getInstance(qrOut.toByteArray());
                        qr.scaleToFit(70, 70);
                        qr.setAlignment(Image.ALIGN_CENTER);
                        doc.add(qr);
                        doc.add(kit.para(bn ? kit.l("scan to verify pickup") : "Scan to verify / confirm pickup",
                            false, true, 7, Color.GRAY, Element.ALIGN_CENTER, 2, 0));
                    } catch (Exception qe) {
                        log.warn("QR generation failed for DC {}", dc.getId(), qe);
                    }
                }
                }));
            }
            return renderSlips(bn, pages);
        } catch (Exception e) {
            throw new ApiException("Failed to generate warehouse token: " + e.getMessage());
        }
    }

    // ===================================================================
    // shared helpers
    // ===================================================================

    /** Build a single-warehouse challan, consuming FIFO layers for each line. */
    private DeliveryChallan buildAndDeliver(UUID soId, UUID shopId, UUID customerId, UUID salespersonId,
                                            UUID warehouseId, List<SalesDtos.Allocation> allocs,
                                            String discountBy, String priceOverrideBy) {
        DeliveryChallan dc = new DeliveryChallan();
        dc.setDcNo(docNo.nextHash("CN", "DC"));
        dc.setTokenNo(docNo.nextHash("TN", "SC"));
        dc.setSoId(soId);
        dc.setShopId(shopId);
        dc.setCustomerId(customerId);
        dc.setSalespersonId(salespersonId);
        dc.setWarehouseId(warehouseId);
        dc.setChallanDate(LocalDate.now());
        dc.setDiscountBy(discountBy);
        dc.setDiscountSale(allocs.stream().anyMatch(a -> a.discountAmt() != null && a.discountAmt().signum() > 0));
        dc = challans.save(dc);   // id first, so stock movements can reference the challan

        for (var a : allocs) {
            BigDecimal totalDisc = a.discountAmt() != null ? a.discountAmt() : BigDecimal.ZERO;
            // judged before FIFO consumes the layer, same state validatePrice saw
            String lineOverride = overrideFor(a.productId(), warehouseId, a.unitPrice(), priceOverrideBy);
            BigDecimal vatRate = vat.rateFor(a.productId());   // the tax point is the delivery
            Product product = products.findById(a.productId())
                .orElseThrow(() -> new ApiException("Product not found"));

            if (product.isService()) {
                // labor/service line (e.g. Pasting): no stock layer, no FIFO. Its cost isn't ours — it's
                // what we owe the outside vendor who actually does the work, typed in at sale time.
                if (a.serviceSupplierId() == null)
                    throw new ApiException("Choose who does the work for " + product.getName());
                if (a.serviceCost() == null || a.serviceCost().signum() <= 0)
                    throw new ApiException("Enter what we pay them for " + product.getName());
                DcLine dl = new DcLine();
                dl.setDc(dc);
                dl.setProductId(a.productId());
                dl.setStockLayerId(null);
                dl.setQty(a.qty());
                dl.setUnitCost(a.serviceCost());
                dl.setUnitPrice(a.unitPrice());
                dl.setPriceOverrideBy(lineOverride);
                dl.setDiscountAmt(totalDisc);
                dl.setVatRate(vatRate);
                dl.setGroupNo(a.groupNo());
                dl.setGroupName(a.groupName());
                dl.setGroupNameBn(a.groupNameBn());
                dl.setGroupQty(a.groupQty());
                dl.setServiceSupplierId(a.serviceSupplierId());
                dc.getLines().add(dl);
                continue;
            }

            var consumptions = inventory.consumeFifo(a.productId(), warehouseId, a.qty(), "SALE", dc.getId());
            BigDecimal discAssigned = BigDecimal.ZERO;
            for (int ci = 0; ci < consumptions.size(); ci++) {
                var c = consumptions.get(ci);
                DcLine dl = new DcLine();
                dl.setDc(dc);
                dl.setProductId(a.productId());
                dl.setStockLayerId(c.stockLayerId());
                dl.setQty(c.qty());
                dl.setUnitCost(c.unitCost());
                dl.setUnitPrice(a.unitPrice());
                dl.setPriceOverrideBy(lineOverride);
                // distribute flat discount proportionally; last layer gets rounding remainder
                BigDecimal layerDisc;
                if (ci == consumptions.size() - 1) {
                    layerDisc = totalDisc.subtract(discAssigned);
                } else {
                    layerDisc = totalDisc.multiply(c.qty()).divide(a.qty(), 2, RoundingMode.HALF_UP);
                    discAssigned = discAssigned.add(layerDisc);
                }
                dl.setDiscountAmt(layerDisc);
                dl.setVatRate(vatRate);
                dl.setGroupNo(a.groupNo());
                dl.setGroupName(a.groupName());
                dl.setGroupNameBn(a.groupNameBn());
                dl.setGroupQty(a.groupQty());
                dc.getLines().add(dl);
            }
        }
        return challans.save(dc);
    }

    /**
     * SO_FIRST at order time. Revenue is booked only for what leaves today (plus transport); the rest
     * is booked by each later delivery. Cash taken for goods still to come is held on the customer's
     * ledger as an advance, which those deliveries then settle.
     */
    private void postSale(SalesOrder so, BigDecimal total, BigDecimal earned, BigDecimal earnedVat,
                          BigDecimal earnedDiscount, BigDecimal transport, List<DcLine> deliveredLines) {
        List<Leg> legs = new ArrayList<>();
        if ("CREDIT".equals(so.getPaymentMode())) {
            if (earned.signum() > 0) legs.add(Leg.debit(ledgers.customerLedger(so.getCustomerId()).getCode(), earned));
        } else {
            if (total.signum() > 0)
                legs.add(Leg.debit(cashService.resolveAccount(so.getPaymentMode(), so.getCashAccount()), total));
            BigDecimal advance = total.subtract(earned);
            if (advance.signum() > 0)
                legs.add(Leg.credit(ledgers.customerLedger(so.getCustomerId()).getCode(), advance));
        }
        addSale(legs, earned, earnedVat, earnedDiscount, transport);
        legs.addAll(costLegs(deliveredLines));
        if (!legs.isEmpty())
            accounting.post(so.getOrderDate(), "Sale " + so.getSoNo(), "SALES_DELIVERY", so.getId(), legs);
    }

    /** Dr/Cr legs for what a batch of delivered lines cost. A stocked line hits COGS/Inventory as always;
     *  a Service line (e.g. Pasting) has no stock — its typed cost is owed to whichever outside vendor did
     *  the work, so it's debited to Subcontract/Service Cost and credited straight to that vendor's own
     *  payable ledger (the same per-supplier subledger a Purchase supplier bill posts to). */
    private List<Leg> costLegs(List<DcLine> lines) {
        List<Leg> legs = new ArrayList<>();
        BigDecimal stockCost = lines.stream().filter(l -> l.getStockLayerId() != null)
            .map(l -> l.getQty().multiply(l.getUnitCost())).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (stockCost.signum() > 0) {
            legs.add(Leg.debit("5000", stockCost));
            legs.add(Leg.credit("1200", stockCost));
        }
        Map<UUID, BigDecimal> byVendor = lines.stream().filter(l -> l.getServiceSupplierId() != null)
            .collect(Collectors.groupingBy(DcLine::getServiceSupplierId,
                Collectors.reducing(BigDecimal.ZERO, l -> l.getQty().multiply(l.getUnitCost()), BigDecimal::add)));
        BigDecimal serviceCost = byVendor.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (serviceCost.signum() > 0) legs.add(Leg.debit("5050", serviceCost));
        byVendor.forEach((supplierId, amt) -> {
            if (amt.signum() > 0) legs.add(Leg.credit(ledgers.supplierLedger(supplierId).getCode(), amt));
        });
        return legs;
    }

    static final String SALES = "4000", SALES_DISCOUNT = "4010", TRANSPORT_RECOVERED = "4400";

    /**
     * Book what the customer owes for a sale (VAT-inclusive, after discount, plus transport) on its own ledgers:
     *   Cr Sales (4000)           goods at list price, ex VAT
     *   Dr Sales Discount (4010)  the trade discount given
     *   Cr Output VAT (2100)      the VAT inside the price
     *   Cr Transport recovered (4400)
     * A negative amount (a price cut at consolidation) posts the other way.
     */
    private static void addSale(List<Leg> legs, BigDecimal total, BigDecimal vat, BigDecimal discount, BigDecimal transport) {
        BigDecimal t = transport == null ? BigDecimal.ZERO : transport, d = discount == null ? BigDecimal.ZERO : discount;
        signedCredit(legs, SALES, total.subtract(t).subtract(vat).add(d));
        signedCredit(legs, SALES_DISCOUNT, d.negate());
        signedCredit(legs, VatService.OUTPUT_VAT, vat);
        signedCredit(legs, TRANSPORT_RECOVERED, t);
    }

    private static void signedCredit(List<Leg> legs, String code, BigDecimal amount) {
        if (amount.signum() > 0) legs.add(Leg.credit(code, amount));
        if (amount.signum() < 0) legs.add(Leg.debit(code, amount.negate()));
    }

    /** Trade discount on a challan's lines. */
    private static BigDecimal challanDiscount(DeliveryChallan dc) {
        return dc.getLines().stream().map(l -> l.getDiscountAmt() == null ? BigDecimal.ZERO : l.getDiscountAmt())
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** VAT inside a challan's lines, at the rate captured on each line. */
    private static BigDecimal challanVat(DeliveryChallan dc) {
        return dc.getLines().stream()
            .map(l -> VatService.inside(lineNet(l.getQty(), l.getUnitPrice(), l.getDiscountAmt()), l.getVatRate()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** The lifting part of a sale's transport & lifting total; null when the two were not typed separately. */
    private static BigDecimal liftingPart(BigDecimal lifting, BigDecimal total) {
        if (lifting != null && (lifting.signum() < 0 || lifting.compareTo(total) > 0))
            throw new ApiException("Transport and lifting cannot be negative");
        return lifting;
    }

    /** Net value of an order: lines after discount, plus transport. */
    private static BigDecimal orderTotal(SalesOrder so) {
        BigDecimal t = so.getLines().stream()
            .map(sl -> lineNet(sl.getQty(), sl.getUnitPrice(), sl.getDiscountAmt()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        return t.add(so.getTransportAndLifting() == null ? BigDecimal.ZERO : so.getTransportAndLifting());
    }

    /** Net value of a challan's lines after discount. */
    private static BigDecimal challanValue(DeliveryChallan dc) {
        return dc.getLines().stream()
            .map(l -> lineNet(l.getQty(), l.getUnitPrice(), l.getDiscountAmt()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Price band + below-cost guard. Requires override authoriser if breached. */
    private void validatePrice(UUID productId, UUID warehouseId, BigDecimal price, String overrideBy) {
        Product p = products.findById(productId)
            .orElseThrow(() -> new ApiException("Product not found"));

        if (warehouseId != null) {
            BigDecimal avail = inventory.available(productId, warehouseId);
            if (avail.signum() == 0)
                throw new ApiException("No stock of " + p.getName() + " in the selected warehouse");
        }

        String why = priceBreach(p, warehouseId, price);
        if (why != null && (overrideBy == null || overrideBy.isBlank()))
            throw new ApiException("Price " + price + " out of band (" + why +
                ") — manager override required");
    }

    /**
     * Why a gross unit price needs an override, or null when it is fine: outside the product's
     * band, or below the FIFO cost of the layer that would be sold next (only when a warehouse is known).
     */
    private String priceBreach(Product p, UUID warehouseId, BigDecimal price) {
        StringBuilder why = new StringBuilder();
        if (p.getPriceLower() != null && price.compareTo(p.getPriceLower()) < 0)
            why.append("below lower limit ").append(p.getPriceLower()).append("; ");
        if (p.getPriceUpper() != null && price.compareTo(p.getPriceUpper()) > 0)
            why.append("above upper limit ").append(p.getPriceUpper()).append("; ");
        if (warehouseId != null) {
            BigDecimal cost = inventory.nextFifoCost(p.getId(), warehouseId);
            if (cost != null && price.compareTo(cost) < 0)
                why.append("below FIFO cost ").append(cost.setScale(2, RoundingMode.HALF_UP)).append("; ");
        }
        return why.length() == 0 ? null : why.toString();
    }

    /** The override authoriser to store on a line: only when that line's price really needed one. */
    private String overrideFor(UUID productId, UUID warehouseId, BigDecimal price, String overrideBy) {
        if (overrideBy == null || overrideBy.isBlank()) return null;
        Product p = products.findById(productId).orElse(null);
        return p != null && priceBreach(p, warehouseId, price) != null ? overrideBy : null;
    }

    /** A group (a customer with others under it) is only a heading: sales go to the customers under it. */
    private void checkNotGroup(UUID customerId) {
        if (customerId != null && customers.existsByParentId(customerId))
            throw new ApiException(customers.findById(customerId).map(Customer::getName).orElse("This customer")
                + " is a customer group. Select a customer under it.");
    }

    /** Credit limit (amount) check. */
    private void checkCredit(UUID customerId, BigDecimal newValue, String overrideBy) {
        Customer c = customers.findById(customerId)
            .orElseThrow(() -> new ApiException("Customer not found"));
        if (!"PARTY".equals(c.getType()))
            throw new ApiException("Credit sales are only allowed for party/company customers");

        // credit limit lives on the Group (root of the Group/Sister Concern/Site chain); outstanding
        // is checked against the whole group's balance, not just this one site's
        Customer root = com.mim.erp.master.CustomerHierarchy.resolveRoot(customers, c);
        List<UUID> subtree = customers.findSubtreeIds(root.getId());
        BigDecimal outstanding = ledgers.customerBalance(subtree).add(ledgers.undeliveredCreditOrders(subtree));
        BigDecimal projected = outstanding.add(newValue);
        if (root.getCreditLimit() != null && projected.compareTo(root.getCreditLimit()) > 0
                && (overrideBy == null || overrideBy.isBlank())) {
            throw new ApiException("Credit limit exceeded for " + root.getName() + ": outstanding " + outstanding +
                " + " + newValue + " = " + projected + " > limit " + root.getCreditLimit() +
                " — manager override required");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Delivery contact for a document: the order's override, else the customer's own. */
    private record DeliveryInfo(String mobile, String address, String clientName) {}
    private DeliveryInfo resolveDelivery(SalesOrder so, Customer c) {
        String mobile  = (so != null && so.getDeliveryMobile()  != null) ? so.getDeliveryMobile()  : (c != null ? c.getMobile()  : null);
        String address = (so != null && so.getDeliveryAddress() != null) ? so.getDeliveryAddress() : (c != null ? c.getAddress() : null);
        return new DeliveryInfo(mobile, address, so != null ? so.getClientName() : null);
    }

    /** Net line value = qty × unitPrice − flat discount amount. */
    /**
     * Net value of one line, worked from the figures as they are stored (qty, price and discount
     * columns hold 2 decimals) and rounded per line exactly like the invoice PDF. The screen can send
     * prices such as 2371.7647; posting the unrounded value left the ledger 1 paisa off the invoice.
     */
    private static BigDecimal lineNet(BigDecimal qty, BigDecimal unitPrice, BigDecimal discountAmt) {
        BigDecimal gross = money(qty).multiply(money(unitPrice)).setScale(2, RoundingMode.HALF_UP);
        return discountAmt == null ? gross : gross.subtract(money(discountAmt));
    }

    private static BigDecimal money(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_UP); }

    /**
     * Bangla text cells are an image whose blank leading/descender space sits below the ink, so a
     * middle-aligned image looks high next to Latin text. Move the padding from bottom to top to compensate.
     */
    private static void centerInk(PdfPCell c, String text) {
        if (!com.mim.erp.common.BanglaPdf.hasBengali(text)) return;
        float d = Math.min(2.3f, c.getPaddingBottom());
        c.setPaddingTop(c.getPaddingTop() + d);
        c.setPaddingBottom(c.getPaddingBottom() - d);
    }

    /** Invoice body cell: vertically centred so top and bottom padding match. */
    private static void midCell(PdfPTable t, PdfKit kit, String text, int align, float colWidth) {
        midCell(t, kit, text, align, colWidth, null);
    }

    private static void midCell(PdfPTable t, PdfKit kit, String text, int align, float colWidth, Color bg) {
        PdfPCell c = kit.cell(text != null ? text : "", false, 9, Color.BLACK, align, colWidth, 4);
        c.setVerticalAlignment(Element.ALIGN_MIDDLE);
        if (bg != null) c.setBackgroundColor(bg);
        centerInk(c, text);
        t.addCell(c);
    }

    /** Label/value pairs in a borderless 2-column block; width is the width of the outer cell. */
    /** One label-across-four-columns + amount row at the foot of the invoice table. */
    private static void summaryRow(PdfPTable tbl, PdfKit kit, String label, String amount, boolean bold,
                                   float labelW, float amountW) {
        PdfPCell lc = kit.cell(label, bold, 9, Color.BLACK, Element.ALIGN_RIGHT, labelW, 5);
        lc.setColspan(4);
        lc.setHorizontalAlignment(Element.ALIGN_RIGHT);
        lc.setPadding(5);
        lc.setVerticalAlignment(Element.ALIGN_MIDDLE);
        centerInk(lc, label);
        tbl.addCell(lc);
        PdfPCell vc = kit.cell(amount, bold, 9, Color.BLACK, Element.ALIGN_RIGHT, amountW, 5);
        vc.setHorizontalAlignment(Element.ALIGN_RIGHT);
        vc.setPadding(5);
        vc.setPaddingRight(4);   // same right edge as the line amounts above it
        vc.setVerticalAlignment(Element.ALIGN_MIDDLE);
        tbl.addCell(vc);
    }

    /** Row of the separate account box; the bold last row (balance due) is highlighted. */
    private static void acctRow(PdfPTable t, PdfKit kit, String label, String amount, boolean strong,
                                float labelW, float amountW) {
        Color teal = PdfKit.TINT;
        Color fg = strong ? PdfKit.INK : Color.BLACK;
        PdfPCell lc = kit.cell(label, strong, 9, fg, Element.ALIGN_LEFT, labelW, 5);
        PdfPCell vc = kit.cell(amount, strong, 9, fg, Element.ALIGN_RIGHT, amountW, 5);
        lc.setHorizontalAlignment(Element.ALIGN_LEFT);
        vc.setHorizontalAlignment(Element.ALIGN_RIGHT);
        if (strong) { lc.setBackgroundColor(teal); vc.setBackgroundColor(teal); }
        lc.setVerticalAlignment(Element.ALIGN_MIDDLE);
        centerInk(lc, label);
        vc.setVerticalAlignment(Element.ALIGN_MIDDLE);
        t.addCell(lc);
        t.addCell(vc);
    }

    /** One challan row: product (or Set) and quantity; {@code warehouse} non-null = list it under that warehouse heading. */
    private record QtyLine(String warehouse, String name, BigDecimal qty, String unit) {}

    /**
     * Challan rows from these challans, in the order given: one row per product per warehouse. Detail lines
     * of a Set collapse into the one Set row the customer bought. {@code whNames} empty = no warehouse headings.
     */
    private static List<QtyLine> qtyLines(List<DeliveryChallan> dcs, Map<UUID, String> productNames,
                                          Map<UUID, String> productUnits, Map<UUID, String> whNames, boolean bn) {
        record Key(UUID whId, UUID productId, Integer groupNo) {}
        java.util.LinkedHashMap<Key, QtyLine> rows = new java.util.LinkedHashMap<>();
        for (DeliveryChallan dc : dcs) {
            String wh = whNames.isEmpty() ? null : whNames.getOrDefault(dc.getWarehouseId(), "—");
            UUID whKey = whNames.isEmpty() ? null : dc.getWarehouseId();   // no headings = merge across warehouses
            for (DcLine l : dc.getLines()) {
                Integer gno = l.getGroupNo();
                if (gno != null) {
                    String name = bn && l.getGroupNameBn() != null && !l.getGroupNameBn().isBlank()
                        ? l.getGroupNameBn() : l.getGroupName();
                    rows.putIfAbsent(new Key(whKey, null, gno), new QtyLine(wh, name, l.getGroupQty(), bn ? "সেট" : "Set"));
                } else {
                    UUID pid = l.getProductId();
                    rows.merge(new Key(whKey, pid, null),
                        new QtyLine(wh, productNames.getOrDefault(pid, "—"), l.getQty(), productUnits.get(pid)),
                        (x, y) -> new QtyLine(x.warehouse(), x.name(), x.qty().add(y.qty()), x.unit()));
                }
            }
        }
        return new ArrayList<>(rows.values());
    }

    /** Challan table: # | Product | Qty. A shaded heading row starts each warehouse's goods. */
    private void qtyLinesTable(Document doc, PdfKit kit, List<QtyLine> lines) throws DocumentException {
        PdfPTable tbl = new PdfPTable(3);
        tbl.setWidthPercentage(100);
        tbl.setWidths(new float[]{24f, 268f, 80f});
        float[] colW = kit.cols(24f, 268f, 80f);
        String[] heads = {"#", "Product", "Qty"};
        for (int i = 0; i < heads.length; i++) {
            String headLabel = kit.l(heads[i]);
            float hPad = i == 0 ? 2f : 5f;
            PdfPCell h = kit.cell(headLabel, true, 9, PdfKit.INK, Element.ALIGN_CENTER, colW[i], hPad);
            h.setBackgroundColor(PdfKit.TINT);
            h.setHorizontalAlignment(Element.ALIGN_CENTER);
            h.setVerticalAlignment(Element.ALIGN_MIDDLE);
            h.setPaddingTop(5); h.setPaddingBottom(5); h.setPaddingLeft(hPad); h.setPaddingRight(hPad);
            centerInk(h, headLabel);
            tbl.addCell(h);
        }
        String lastWh = null;
        int serial = 0;
        for (QtyLine line : lines) {
            if (line.warehouse() != null && !line.warehouse().equals(lastWh)) {
                lastWh = line.warehouse();
                String label = kit.l("Warehouse") + ": " + lastWh;
                PdfPCell w = kit.cell(label, true, 9, Color.BLACK, Element.ALIGN_LEFT, colW[0] + colW[1] + colW[2], 5);
                w.setColspan(3);
                w.setBackgroundColor(new Color(238, 240, 246));
                w.setVerticalAlignment(Element.ALIGN_MIDDLE);
                centerInk(w, label);
                tbl.addCell(w);
            }
            midCell(tbl, kit, String.valueOf(++serial), Element.ALIGN_CENTER, colW[0]);
            midCell(tbl, kit, line.name(), Element.ALIGN_LEFT, colW[1]);
            midCell(tbl, kit, kit.qty(line.qty(), line.unit()), Element.ALIGN_CENTER, colW[2]);
        }
        tbl.setSpacingAfter(8);
        doc.add(tbl);
    }

    /** One priced product-table row, shared by the invoice, the challan and the token. {@code groupKey}
     *  controls shading (same key = same shade) — the originating challan for multi-challan documents,
     *  or the product id when there is nothing to group by. */
    private record PricedLine(String name, BigDecimal qty, String unit, BigDecimal grossTotal, BigDecimal discountAmt, Object groupKey) {}

    /**
     * Priced product table (# | Product | Qty | Unit Price | Gross Total) with discount/transport/TOTAL
     * rows at the foot — the table every priced document (invoice, challan, token) shares. {@code shade}
     * alternates background per distinct {@code groupKey} when there is more than one. Returns this
     * table's own grand total (just the lines passed in, plus {@code transport} — never the whole
     * order's total for a document that only prints part of it). {@code lifting} is the part of
     * {@code transport} that is lifting, printed on its own row; null = one combined row.
     */
    private BigDecimal pricedLinesTable(Document doc, PdfKit kit, List<PricedLine> lines, BigDecimal transport,
                                        BigDecimal lifting, boolean shade) throws DocumentException {
        Color teal = PdfKit.TINT;
        PdfPTable tbl = new PdfPTable(5);
        tbl.setWidthPercentage(100);
        tbl.setWidths(new float[]{24f, 186f, 52f, 50f, 60f});
        float[] colW = kit.cols(24f, 186f, 52f, 50f, 60f);
        tbl.setSpacingAfter(8);

        String[] heads = {"#", "Product", "Qty", "Unit Price", "Gross Total"};
        int[] aligns  = {Element.ALIGN_CENTER, Element.ALIGN_CENTER, Element.ALIGN_CENTER, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT};
        for (int i = 0; i < heads.length; i++) {
            String headLabel = i == 4 && kit.bn() ? "মোট" : kit.l(heads[i]);
            float hPad = i == 0 ? 2f : i == 2 ? 1f : (i == 3 || i == 4) ? 3f : 5f;
            PdfPCell h = kit.cell(headLabel, true, 9, PdfKit.INK, aligns[i], colW[i], hPad);
            h.setBackgroundColor(teal);
            h.setHorizontalAlignment(aligns[i]);
            h.setVerticalAlignment(Element.ALIGN_MIDDLE);
            h.setPaddingTop(5); h.setPaddingBottom(5); h.setPaddingLeft(hPad); h.setPaddingRight(hPad);
            centerInk(h, headLabel);
            tbl.addCell(h);
        }

        // shade alternate groups, only when there's more than one and the caller wants it
        Map<Object, Color> shadeByGroup = new HashMap<>();
        if (shade && lines.stream().map(PricedLine::groupKey).distinct().count() > 1) {
            Color light = new Color(238, 240, 246);
            boolean[] toggle = {false};
            for (PricedLine line : lines) {
                shadeByGroup.computeIfAbsent(line.groupKey(), k -> {
                    Color c = toggle[0] ? light : Color.WHITE;
                    toggle[0] = !toggle[0];
                    return c;
                });
            }
        }

        BigDecimal grossSum = BigDecimal.ZERO, discSum = BigDecimal.ZERO;
        int serial = 0;
        for (PricedLine line : lines) {
            BigDecimal unitPrice = line.qty().compareTo(BigDecimal.ZERO) == 0 ? BigDecimal.ZERO
                : line.grossTotal().divide(line.qty(), 2, RoundingMode.HALF_UP);
            grossSum = grossSum.add(line.grossTotal());
            discSum  = discSum.add(line.discountAmt());
            Color bg = shadeByGroup.get(line.groupKey());

            midCell(tbl, kit, String.valueOf(++serial), Element.ALIGN_CENTER, colW[0], bg);
            midCell(tbl, kit, line.name(), Element.ALIGN_LEFT, colW[1], bg);
            midCell(tbl, kit, kit.qty(line.qty(), line.unit()), Element.ALIGN_CENTER, colW[2], bg);
            midCell(tbl, kit, fmt(unitPrice), Element.ALIGN_RIGHT, colW[3], bg);
            midCell(tbl, kit, fmt(line.grossTotal()), Element.ALIGN_RIGHT, colW[4], bg);
        }

        float labelW = colW[0] + colW[1] + colW[2] + colW[3];
        BigDecimal grandTotal = grossSum.subtract(discSum);
        if (discSum.signum() > 0)
            summaryRow(tbl, kit, kit.l("Discount"), "-" + fmt(discSum), false, labelW, colW[4]);
        if (transport.signum() > 0) {
            if (lifting == null) {
                summaryRow(tbl, kit, kit.l("Transport & lifting"), fmt(transport), false, labelW, colW[4]);
            } else {
                BigDecimal carriage = transport.subtract(lifting);
                if (carriage.signum() > 0) summaryRow(tbl, kit, kit.l("Transport"), fmt(carriage), false, labelW, colW[4]);
                if (lifting.signum() > 0) summaryRow(tbl, kit, kit.l("Lifting"), fmt(lifting), false, labelW, colW[4]);
            }
            grandTotal = grandTotal.add(transport);
        }
        summaryRow(tbl, kit, kit.l("TOTAL"), fmt(grandTotal), true, labelW, colW[4]);
        tbl.setSpacingAfter(3);
        doc.add(tbl);
        return grandTotal;
    }

    /**
     * In-words line + Previous Balance / This Invoice / Balance Due box + "Thank you" footer — the
     * invoice's closing section, shared by every priced document so every page for one order shows
     * the exact same three figures (the order's whole running balance), regardless of which lines that
     * particular page's own product table shows above it.
     */
    private void balanceBox(Document doc, PdfKit kit, boolean bn, UUID customerId, UUID soId, LocalDate orderDate,
                             String paymentMode, BigDecimal grandTotal) throws DocumentException {
        String inWords = bn ? com.mim.erp.accounting.ChequeReceiptPdf.banglaWords(grandTotal) + "।"
            : invoiceWords(grandTotal);
        doc.add(kit.para(kit.l("Inword") + ": " + inWords, true, false, 9, Color.BLACK, Element.ALIGN_LEFT, 0, 4));

        BigDecimal[] bal = ledgers.customerBalanceAround(customerId, soId, orderDate);
        boolean credit = "CREDIT".equals(paymentMode);
        if (!credit) {
            // paid in full when saved, so the sale leaves the balance as it was. Day-end orders bill their challans
            // before the order exists: there the balance without this sale is the one after its invoice.
            boolean dayEnd = orders.findById(soId).map(o -> "DC_FIRST".equals(o.getWorkflow())).orElse(false);
            BigDecimal rest = bal[dayEnd ? 1 : 0];
            bal = new BigDecimal[]{rest, rest};
        }
        float boxW = kit.pageWidth() * 0.6f;
        PdfPTable acct = new PdfPTable(2);
        acct.setTotalWidth(boxW);
        acct.setLockedWidth(true);
        acct.setWidths(new float[]{3f, 2f});
        acct.setHorizontalAlignment(Element.ALIGN_RIGHT);
        acct.setSpacingBefore(6);
        acct.setSpacingAfter(8);
        acctRow(acct, kit, kit.l(bal[0].signum() < 0 ? "Advance Balance" : "Previous Balance"), fmt(bal[0].abs()), true, boxW * 0.6f, boxW * 0.4f);
        acctRow(acct, kit, kit.l(credit ? "This Invoice (On Credit)" : "This Invoice"), fmt(grandTotal), false, boxW * 0.6f, boxW * 0.4f);
        if (!credit)
            acctRow(acct, kit, PdfKit.date(orderDate) + "  " + kit.l("BANK".equals(paymentMode) ? "Bank Deposit" : "Cash Deposit"),
                fmt(grandTotal.negate()), false, boxW * 0.6f, boxW * 0.4f);
        acctRow(acct, kit, kit.l(bal[1].signum() < 0 ? "Advance Balance" : "Balance Due"), fmt(bal[1].abs()), true, boxW * 0.6f, boxW * 0.4f);
        doc.add(acct);

        doc.add(kit.para(kit.l("Thank you for your business with us."), false, true, 9, Color.BLACK, Element.ALIGN_CENTER, 18, 0));
    }

    /** This order's own priced lines, grouped by (challan, product) exactly like the invoice — used to
     *  get the order's whole grand total for the balance box on documents that only print part of the
     *  order's lines (one challan, or one pickup's token). */
    private List<PricedLine> wholeOrderPricedLines(SalesOrder so, boolean bn) {
        Set<UUID> pids = so.getLines().stream().map(SoLine::getProductId).collect(Collectors.toSet());
        Map<UUID, String> productNames = new HashMap<>();
        Map<UUID, String> productUnits = new HashMap<>();
        products.findAllById(pids).forEach(p -> {
            productNames.put(p.getId(), pname(bn, p));
            productUnits.put(p.getId(), p.getUnit());
        });
        record Key(UUID dcId, UUID productId, Integer groupNo) {}
        java.util.LinkedHashMap<Key, PricedLine> grouped = new java.util.LinkedHashMap<>();
        List<SoLine> sortedLines = so.getLines().stream()
            .sorted(Comparator.comparing(SoLine::getLineNo, Comparator.nullsLast(Integer::compareTo)))
            .toList();
        for (SoLine line : sortedLines) {
            UUID pid = line.getProductId();
            UUID dcId = line.getDcId();
            Integer gno = line.getGroupNo();
            BigDecimal lineGross = line.getQty().multiply(line.getUnitPrice()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineDisc = line.getDiscountAmt() != null ? line.getDiscountAmt() : BigDecimal.ZERO;
            if (gno != null) {
                // Master row: every Detail sharing this groupNo collapses into one customer-visible
                // line — its own name/qty, but amounts summed from all its real Detail rows.
                Key key = new Key(null, null, gno);
                String name = bn && line.getGroupNameBn() != null && !line.getGroupNameBn().isBlank()
                    ? line.getGroupNameBn() : line.getGroupName();
                String unit = bn ? "সেট" : "Set";
                grouped.merge(key, new PricedLine(name, line.getGroupQty(), unit, lineGross, lineDisc, gno),
                    (a, b) -> new PricedLine(a.name(), a.qty(), a.unit(), a.grossTotal().add(b.grossTotal()), a.discountAmt().add(b.discountAmt()), a.groupKey()));
            } else {
                UUID groupKey = dcId != null ? dcId : pid;
                Key key = new Key(dcId, pid, null);
                grouped.merge(key, new PricedLine(productNames.getOrDefault(pid, "—"), line.getQty(), productUnits.get(pid), lineGross, lineDisc, groupKey),
                    (a, b) -> new PricedLine(a.name(), a.qty().add(b.qty()), a.unit(), a.grossTotal().add(b.grossTotal()), a.discountAmt().add(b.discountAmt()), a.groupKey()));
            }
        }
        return new ArrayList<>(grouped.values());
    }

    /** The whole order's grand total (goods, net of discount, plus transport) — what the invoice bills
     *  in total, used as the balance box's "This Invoice" figure on every document for this order. */
    private BigDecimal wholeOrderGrandTotal(SalesOrder so, boolean bn) {
        BigDecimal grossSum = BigDecimal.ZERO, discSum = BigDecimal.ZERO;
        for (PricedLine l : wholeOrderPricedLines(so, bn)) {
            grossSum = grossSum.add(l.grossTotal());
            discSum  = discSum.add(l.discountAmt());
        }
        BigDecimal transport = so.getTransportAndLifting() != null ? so.getTransportAndLifting() : BigDecimal.ZERO;
        return grossSum.subtract(discSum).add(transport);
    }

    /**
     * Compact header grid shared by the invoice, challans and token. Document facts first (two per row), then
     * customer | salesperson name - mobile, their Bangla lines, customer contact, any extra facts, and the
     * delivery address across the full width. {@code docFacts}/{@code extra} are {label, value} pairs.
     */
    /** "DC-2026-002910" or "CN#002910" -> "2910"; any other format is returned unchanged. */
    static String shortDocNo(String no) {
        var m = java.util.regex.Pattern.compile("^[A-Z]+[-#](?:\\d{4}-)?(\\d+)$").matcher(no);
        return m.matches() ? String.valueOf(Long.parseLong(m.group(1))) : no;
    }

    /**
     * Slip header, the same on invoice, challan and token:
     *   left column  — document no, date, customer (Bangla name under the English one)
     *   right column — salesperson ("name - mobile"), branch name, then any extra facts
     *   full width   — customer mobile, then address; on a Market Bill sale one "Client Name" block instead:
     *                  ledger, client, address, mobile, one per line
     */
    private PdfPTable slipMeta(PdfKit kit, boolean bn, String[][] docFacts, Customer c, UUID salespersonId,
                               UUID shopId, String[][] rightExtra, DeliveryInfo delivery) {
        String mobile = delivery.mobile(), address = delivery.address();
        List<String[]> custNames = c == null ? Collections.singletonList(new String[]{"Customer", "—"})
            : nameRows("Customer", bn, c.getName(), c.getNameBn(), null);
        String spMobile = null;
        List<String[]> spNames = new ArrayList<>();
        for (String[] r : salespersonRows(bn, salespersonId)) {
            if ("Mobile".equals(r[0])) spMobile = r[1]; else spNames.add(r);
        }
        // salesperson name, mobile directly below it on its own line
        String spLine = spNames.isEmpty() ? "—" : spNames.get(0)[1];
        // the Bangla name goes in the same cell as the English one ("\n"), so it stays right under it
        // even when the other side of the row wraps onto a second line
        String custBn = custNames.size() > 1 ? "\n" + custNames.get(1)[1] : "";
        String spBn = !spNames.isEmpty() && spMobile != null && !"—".equals(spMobile) ? "\n" + spMobile : "";
        List<String[]> left = new ArrayList<>(List.of(docFacts));
        String branch = shopId == null ? null
            : shops.findById(shopId).map(s -> nm(bn, s.getNameBn(), s.getName())).orElse(null);
        List<String[]> right = new ArrayList<>();
        right.add(new String[]{"Salesperson", spLine + spBn});
        right.add(new String[]{"Branch Name", branch != null && !branch.isBlank() ? branch : "—"});
        if (rightExtra != null) right.addAll(List.of(rightExtra));

        // left and right columns are stacked independently, so a two-line salesperson on the right
        // does not stretch the "Invoice No" row and open a gap above "Date"
        float[] w = kit.cols(68f, 82f, 61f, 157f);
        PdfPTable t = new PdfPTable(4);
        t.setWidthPercentage(100);
        try { t.setWidths(new float[]{68f, 82f, 61f, 157f}); } catch (Exception ignored) { }
        t.addCell(metaColumn(kit, left, w[0], w[1]));
        t.addCell(metaColumn(kit, right, w[2], w[3]));
        if (isMarketBill(c)) {
            t.addCell(compactCell(kit, kit.l("Client Name"), true, w[0], 1));
            float valueW = w[1] + w[2] + w[3];
            PdfPTable lines = new PdfPTable(1);
            lines.addCell(compactCell(kit, custNames.get(0)[1], true, valueW, 1));
            for (String line : new String[]{delivery.clientName(), address, mobile})
                if (line != null && !line.isBlank()) lines.addCell(compactCell(kit, line.trim(), false, valueW, 1));
            PdfPCell block = new PdfPCell(lines);
            block.setBorder(Rectangle.NO_BORDER);
            block.setPadding(0);
            block.setColspan(3);
            t.addCell(block);
            t.setSpacingAfter(12);
            return t;
        }
        // everything about the customer sits together underneath, full width; labels centred on their value
        List<String[]> contact = List.of(
            new String[]{"Customer", custNames.get(0)[1] + custBn},
            new String[]{"Mobile", mobile != null && !mobile.isBlank() ? mobile : "—"},
            new String[]{"Address", address != null && !address.isBlank() ? address : "—"});
        for (String[] r : contact) {
            PdfPCell lc = compactCell(kit, kit.l(r[0]), true, w[0], 1);
            lc.setVerticalAlignment(Element.ALIGN_MIDDLE);
            t.addCell(lc);
            PdfPCell vc = compactCell(kit, r[1], boldValue(r[0]), w[1] + w[2] + w[3], 3);
            vc.setVerticalAlignment(Element.ALIGN_MIDDLE);
            t.addCell(vc);
        }
        t.setSpacingAfter(12);
        return t;
    }

    /** One side of the slip header: {label, value} rows packed tight, spanning two columns of the outer grid. */
    private static PdfPCell metaColumn(PdfKit kit, List<String[]> rows, float labelW, float valueW) {
        PdfPTable inner = new PdfPTable(2);
        inner.setWidthPercentage(100);
        try { inner.setWidths(new float[]{labelW, valueW}); } catch (Exception ignored) { }
        for (String[] r : rows) {
            inner.addCell(compactCell(kit, kit.l(r[0]), true, labelW, 1));
            inner.addCell(compactCell(kit, r[1], boldValue(r[0]), valueW, 1));
        }
        PdfPCell c = new PdfPCell(inner);
        c.setBorder(Rectangle.NO_BORDER);
        c.setPadding(0);
        c.setColspan(2);
        c.setVerticalAlignment(Element.ALIGN_TOP);
        return c;
    }

    /** Who the slip is for and who sold it stand out: their values print bold. */
    private static boolean boldValue(String label) {
        return "Customer".equals(label) || "Salesperson".equals(label);
    }

    private static final float META_PT = 8.5f;   // header grid text: four columns must fit the 5.5 in slip

    private static PdfPCell compactCell(PdfKit kit, String text, boolean bold, float width, int colspan) {
        if (text != null && text.contains("\n")) {
            // one inner row per line: each line picks its own font (Latin or Bangla) and they sit tight together
            PdfPTable lines = new PdfPTable(1);
            for (String line : text.split("\n")) {
                PdfPCell lc = kit.cell(line, bold, META_PT, Color.BLACK, Element.ALIGN_LEFT, width, 1.5f);
                lc.setBorder(Rectangle.NO_BORDER);
                lines.addCell(lc);
            }
            PdfPCell wrap = new PdfPCell(lines);
            wrap.setBorder(Rectangle.NO_BORDER);
            wrap.setColspan(colspan);
            return wrap;
        }
        PdfPCell c = kit.cell(text == null ? "" : text, bold, META_PT, Color.BLACK, Element.ALIGN_LEFT, width, 1.5f);
        c.setBorder(Rectangle.NO_BORDER);
        c.setColspan(colspan);
        c.setVerticalAlignment(Element.ALIGN_TOP);
        return c;
    }


    private static PdfPCell metaBlock(PdfKit kit, float width, String[][] rows) {
        float colW = (width - 4f) / 2f;
        PdfPTable inner = new PdfPTable(2);
        inner.setWidthPercentage(100);
        for (String[] row : rows) {
            PdfPCell k = kit.cell(kit.l(row[0]), true, 9, Color.BLACK, Element.ALIGN_LEFT, colW, 2);
            k.setBorder(Rectangle.NO_BORDER); k.setPaddingBottom(3); inner.addCell(k);
            PdfPCell v = kit.cell(row[1] != null ? row[1] : "", false, 9, Color.BLACK, Element.ALIGN_LEFT, colW, 2);
            v.setBorder(Rectangle.NO_BORDER); v.setPaddingBottom(3); inner.addCell(v);
        }
        PdfPCell wrap = new PdfPCell();
        wrap.setBorder(Rectangle.NO_BORDER);
        wrap.addElement(inner);
        return wrap;
    }

    /** Bangla name when printing Bangla and one exists, else the English name. */
    /**
     * Label/value rows for a bilingual name: the Bangla slip shows the Bangla name; the English slip shows
     * the English name with the Bangla name on the line just below it. `suffix` (e.g. a mobile number)
     * goes after the first line.
     */
    private static List<String[]> nameRows(String label, boolean bn, String name, String nameBn, String suffix) {
        boolean hasBn = nameBn != null && !nameBn.isBlank();
        String first = (bn && hasBn ? nameBn.trim() : (name != null ? name : "—")) + (suffix != null ? suffix : "");
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{label, first});
        if (!bn && hasBn && !nameBn.trim().equals(name)) rows.add(new String[]{"", nameBn.trim()});
        return rows;
    }

    private static List<String[]> customerRows(boolean bn, Customer c, DeliveryInfo d) {
        if (c == null) return Collections.singletonList(new String[]{"Customer", "—"});
        List<String[]> rows = new ArrayList<>(nameRows("Customer", bn, c.getName(), c.getNameBn(), null));
        // own row: a long name plus number wraps in a half-width column
        if (d != null && d.mobile() != null) rows.add(new String[]{"Contact", d.mobile()});
        return rows;
    }

    /** The salesperson on a slip; empty when the document has none. Name is English-only (no Bangla line). */
    private List<String[]> salespersonRows(boolean bn, UUID userId) {
        if (userId == null) return List.of();
        return users.findById(userId).map(u -> {
            List<String[]> rows = new ArrayList<>(nameRows("Salesperson", false,
                u.getFullName() != null && !u.getFullName().isBlank() ? u.getFullName() : u.getUsername(),
                null, null));
            rows.add(new String[]{"Mobile", u.getMobile() != null && !u.getMobile().isBlank() ? u.getMobile().trim() : "—"});
            return rows;
        }).orElse(List.of());
    }

    /** Writes the body of one slip page. */
    @FunctionalInterface
    private interface SlipBody { void write(Document doc, PdfWriter writer, PdfKit kit) throws Exception; }

    /** One printed slip page (no signature block: slips carry none). */
    private record SlipPage(SlipBody body) {}

    private static final float TALL = 14400f;        // largest page PDF allows; the body is measured on it

    /**
     * Renders slips onto pre-printed stationery: every page is exactly {@link PdfKit#slip()} and nothing
     * ever prints outside its margins. The body goes in at full size when it fits, otherwise it is laid out
     * wider and scaled down as a whole (fonts, padding, lines together) until it fits between the top and
     * bottom margins, still filling the full width. A body never runs onto a second page.
     */
    private static byte[] renderSlips(boolean bn, List<SlipPage> pages) throws Exception {
        Document doc = PdfKit.slip();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfWriter writer = PdfWriter.getInstance(doc, out);
        doc.open();
        PdfKit.printActualSize(writer);
        PdfKit kit = new PdfKit(bn, doc, writer);
        PdfContentByte cb = writer.getDirectContent();

        float left = doc.leftMargin(), top = doc.topMargin();
        float contentW = doc.right() - doc.left();
        boolean first = true;
        for (SlipPage p : pages) {
            if (!first) doc.newPage();
            first = false;
            float avail = doc.top() - doc.bottom();

            // lay the body out at a width that, once scaled, is exactly the printable width
            // (a wider layout wraps less, so the scale is found by a few rounds; the largest scale that fits wins)
            float s = 1f, best = 0f, h = 0f;
            byte[] body = null, bestBody = null;
            for (int i = 0; i < 8; i++) {
                float[] used = new float[1];
                body = measureBody(bn, p.body(), contentW / s, left, top, used);
                h = used[0];
                if (s * h <= avail + 0.01f && s > best) { best = s; bestBody = body; }
                float next = Math.min(1f, avail / h);
                if (Math.abs(next - s) < 0.003f) break;
                s = next;
            }
            if (bestBody != null) { s = best; body = bestBody; }
            else s = avail / h;   // no round fitted outright: shrink the last layout the rest of the way

            PdfImportedPage ip = writer.getImportedPage(new PdfReader(body), 1);
            // template point (left, TALL - top) lands on the slip's top-left margin corner
            cb.addTemplate(ip, s, 0, 0, s, left * (1 - s), doc.top() - s * (TALL - top));
            writer.setPageEmpty(false);
        }
        doc.close();
        return out.toByteArray();
    }

    /** Lays one slip body out on a very tall page of the given content width; reports the height it took. */
    private static byte[] measureBody(boolean bn, SlipBody body, float contentW, float left, float top,
                                      float[] usedHeight) throws Exception {
        Document doc = new Document(new Rectangle(contentW + 2 * left, TALL), left, left, top, 0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfWriter writer = PdfWriter.getInstance(doc, out);
        doc.open();
        body.write(doc, writer, new PdfKit(bn, doc, writer));
        usedHeight[0] = Math.max(1f, doc.top() - writer.getVerticalPosition(false));        doc.close();
        return out.toByteArray();
    }

    private static String[][] rowsArray(List<String[]> rows) { return rows.toArray(new String[0][]); }

    private static String nm(boolean bn, String nameBn, String name) {
        return bn && nameBn != null && !nameBn.isBlank() ? nameBn : name;
    }

    private static String pname(boolean bn, Product p) {
        return nm(bn, p.getNameBn(), p.getFullName() != null ? p.getFullName() : p.getName());
    }

    /** Invoice amount in words, e.g. "One Lac Two Thousand Eight Hundred Taka Only." (paisa, if any, before "Only"). */
    private static String invoiceWords(BigDecimal amount) {
        BigDecimal v = amount.setScale(2, RoundingMode.HALF_UP);
        BigDecimal taka = new BigDecimal(v.toBigInteger());
        int paisa = v.subtract(taka).movePointRight(2).intValue();
        String w = com.mim.erp.accounting.ChequeReceiptPdf.words(taka).replace("Lakh", "Lac") + " Taka";
        if (paisa > 0) w += " and " + com.mim.erp.accounting.ChequeReceiptPdf.words(BigDecimal.valueOf(paisa)) + " Paisa";
        return w + " Only.";
    }

    private static String fmt(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}