package com.mim.erp.master;

import com.mim.erp.common.ApiException;
import com.mim.erp.common.PictureStore;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/master")
public class MasterController {

    private final ProductRepository products;
    private final WarehouseRepository warehouses;
    private final SupplierRepository suppliers;
    private final SupplierGroupRepository supplierGroups;
    private final ShopRepository shops;
    private final CustomerRepository customers;
    private final JdbcTemplate jdbc;
    private final ProductGroupRepository productGroups;
    private final BrandRepository brands;
    private final ColorCodeRepository colorCodes;
    private final CustomerPapersRepository papers;
    private final PictureStore pictures;
    private final com.mim.erp.accounting.LedgerService ledgers;

    public MasterController(ProductRepository products, WarehouseRepository warehouses,
                            SupplierRepository suppliers, SupplierGroupRepository supplierGroups,
                            ShopRepository shops, CustomerRepository customers, JdbcTemplate jdbc,
                            ProductGroupRepository productGroups, BrandRepository brands, ColorCodeRepository colorCodes, CustomerPapersRepository papers,
                            PictureStore pictures, com.mim.erp.accounting.LedgerService ledgers) {
        this.ledgers = ledgers;
        this.papers = papers; this.pictures = pictures;
        this.productGroups = productGroups; this.brands = brands; this.colorCodes = colorCodes;
        this.jdbc = jdbc;
        this.products = products; this.warehouses = warehouses;
        this.suppliers = suppliers; this.supplierGroups = supplierGroups;
        this.shops = shops; this.customers = customers;
    }

    // ---- reads ----
    @GetMapping("/products")   @Cacheable(value = MasterCache.NAME, key = "'products'")   public List<Product>   products()   { return products.findAllByOrderByCreatedAtDesc(); }
    @GetMapping("/warehouses") @Cacheable(value = MasterCache.NAME, key = "'warehouses'") public List<Warehouse> warehouses() { return warehouses.findAll(); }
    @GetMapping("/suppliers")  @Cacheable(value = MasterCache.NAME, key = "'suppliers'")  public List<Supplier>  suppliers()  { return suppliers.findAll(); }
    @GetMapping("/product-groups") @Cacheable(value = MasterCache.NAME, key = "'product-groups'") public List<ProductGroup> productGroups() { return productGroups.findAllByOrderByNameAsc(); }
    @GetMapping("/brands")     @Cacheable(value = MasterCache.NAME, key = "'brands'")     public List<Brand>     brands()     { return brands.findAllByOrderByNameAsc(); }
    @GetMapping("/color-codes") @Cacheable(value = MasterCache.NAME, key = "'color-codes'") public List<ColorCode> colorCodes() { return colorCodes.findAllByOrderByNameAsc(); }
    @GetMapping("/supplier-groups") @Cacheable(value = MasterCache.NAME, key = "'supplier-groups'") public List<SupplierGroup> supplierGroups() { return supplierGroups.findAll(); }
    @GetMapping("/shops")      @Cacheable(value = MasterCache.NAME, key = "'shops'")      public List<Shop>      shops()      { return shops.findAll(); }
    @GetMapping("/customers")  @Cacheable(value = MasterCache.NAME, key = "'customers'")  public List<Customer>  customers()  { return customers.findAllByOrderByCreatedAtDesc(); }

    // ---- create ----
    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PostMapping("/products")
    public Product saveProduct(@RequestBody Product p) {
        checkBand(p.getPriceLower(), p.getPriceUpper()); checkListPrice(p.getListPrice());
        p.setName(upper(p.getName())); p.setFullName(upper(p.getFullName())); p.setManufacturer(upper(p.getManufacturer()));
        Product saved = products.save(p);
        auditBand(saved.getId(), null, null, saved.getPriceLower(), saved.getPriceUpper());
        return saved;
    }
    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PostMapping("/suppliers")
    public Supplier saveSupplier(@RequestBody Supplier s) {
        checkCreditAmount(s);
        if (s.getCode() == null || s.getCode().isBlank()) s.setCode(nextSupplierCode());
        s.setName(upper(s.getName()));
        return suppliers.save(s);
    }

    private static final Pattern SUPPLIER_CODE = Pattern.compile("^SUP-(\\d+)$");
    private static void checkCreditAmount(Supplier s) {
        if (s.getCreditAmount() != null && s.getCreditAmount().signum() < 0) throw new ApiException("Credit amount can't be negative");
    }

    private String nextSupplierCode() {
        int max = 0;
        for (Supplier s : suppliers.findAll()) {
            if (s.getCode() == null) continue;
            Matcher m = SUPPLIER_CODE.matcher(s.getCode());
            if (m.matches()) max = Math.max(max, Integer.parseInt(m.group(1)));
        }
        return String.format("SUP-%04d", max + 1);
    }
    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PostMapping("/supplier-groups") public SupplierGroup saveSupplierGroup(@RequestBody SupplierGroup g) { g.setName(upper(g.getName())); return supplierGroups.save(g); }
    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @Transactional
    @PostMapping("/customers")
    public Customer saveCustomer(@RequestBody Customer c, @RequestParam(defaultValue = "false") boolean groupOnly) {
        c.setId(null);   // create only: sales staff may call this, and must not be able to overwrite a customer
        if (CustomerPapers.blank(c.getName())) throw new ApiException("Name is required");
        c.setName(upper(c.getName()));
        // a group is only a heading over its customers: no mobile, no papers
        if (!groupOnly) {
            if (CustomerPapers.blank(c.getMobile())) throw new ApiException("Mobile is required");
            if ("PARTY".equals(c.getType()))
                (c.getPapers() == null ? new CustomerPapers() : c.getPapers()).requireComplete();
        }
        checkCustomerHierarchy(c);
        Customer saved = customers.saveAndFlush(c);
        savePapers(saved.getId(), c.getPapers());
        return saved;
    }

    /** null = the form did not send them: leave what is stored. */
    private void savePapers(UUID customerId, CustomerPapers p) {
        if (p == null) return;
        if (p.getDob() != null && p.getDob().isAfter(LocalDate.now())) throw new ApiException("Date of birth can't be in the future");
        if (p.getSecurityChequeAmount() != null && p.getSecurityChequeAmount().signum() < 0) throw new ApiException("Cheque amount can't be negative");
        p.setCustomerId(customerId);
        papers.save(p);
        pictures.save(PictureStore.Owner.CUSTOMER, customerId, "PHOTO", p.getCustomerPicture());
        pictures.save(PictureStore.Owner.CUSTOMER, customerId, "CHEQUE", p.getChequePicture());
    }

    @GetMapping("/customers/{id}/papers")
    public CustomerPapers customerPapers(@PathVariable UUID id) {
        CustomerPapers p = papers.findById(id).orElseGet(CustomerPapers::new);
        p.setCustomerId(id);
        p.setHasCustomerPicture(pictures.exists(PictureStore.Owner.CUSTOMER, id, "PHOTO"));
        p.setHasChequePicture(pictures.exists(PictureStore.Owner.CUSTOMER, id, "CHEQUE"));
        return p;
    }

    /** kind = PHOTO | CHEQUE */
    @GetMapping("/customers/{id}/papers/picture/{kind}")
    public ResponseEntity<byte[]> customerPicture(@PathVariable UUID id, @PathVariable String kind) {
        return pictures.response(PictureStore.Owner.CUSTOMER, id, kind);
    }

    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PostMapping("/warehouses") public Warehouse saveWarehouse(@RequestBody Warehouse w) { w.setName(upper(w.getName())); return warehouses.save(w); }
    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PostMapping("/shops")      public Shop      saveShop(@RequestBody Shop s)           { checkShop(s); s.setName(upper(s.getName())); return withCash(shops.save(s)); }

    /** Every shop has its own cash ledger, named after it. */
    private Shop withCash(Shop s) { ledgers.renameShopCash(s.getId()); return s; }

    /** Add a product group; a name that already exists (any case) returns the existing one. */
    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PostMapping("/product-groups")
    public ProductGroup saveProductGroup(@RequestBody ProductGroup in) {
        String name = upper(in.getName());
        if (name == null || name.isBlank()) throw new ApiException("Group name is required");
        if (name.length() > 100) throw new ApiException("Group name is too long (max 100 characters)");
        return productGroups.findByNameIgnoreCase(name).orElseGet(() -> {
            ProductGroup g = new ProductGroup();
            g.setName(name);
            return productGroups.save(g);
        });
    }

    /** Add a brand; a name that already exists (any case) returns the existing one. */
    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PostMapping("/brands")
    public Brand saveBrand(@RequestBody Brand in) {
        String name = upper(in.getName());
        if (name == null || name.isBlank()) throw new ApiException("Brand name is required");
        if (name.length() > 100) throw new ApiException("Brand name is too long (max 100 characters)");
        return brands.findByNameIgnoreCase(name).orElseGet(() -> {
            Brand b = new Brand();
            b.setName(name);
            return brands.save(b);
        });
    }

    /** Add a colour code; one that already exists (any case) returns the existing one. */
    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PostMapping("/color-codes")
    public ColorCode saveColorCode(@RequestBody ColorCode in) {
        String name = in.getName() == null ? "" : upper(in.getName().trim());
        if (name.isEmpty()) throw new ApiException("Color Code is required");
        if (name.length() > 40) throw new ApiException("Color Code is too long (max 40 characters)");
        return colorCodes.findByNameIgnoreCase(name).orElseGet(() -> {
            ColorCode c = new ColorCode();
            c.setName(name);
            return colorCodes.save(c);
        });
    }

    private static String upper(String s) { return s == null ? null : s.trim().toUpperCase(Locale.ROOT); }

    /** A blank Bangla name on edit means "not touched" — keep the stored one. */
    private static String keepBn(String in, String current) {
        return in == null || in.isBlank() ? current : in.trim();
    }

    private static void maxLength(String label, String value, int max) {
        if (value != null && value.length() > max) throw new ApiException(label + " is too long (max " + max + " characters)");
    }

    private static void checkShop(Shop s) {
        maxLength("Code", s.getCode(), 20);
        maxLength("Name", s.getName(), 120);
        maxLength("Name (Bangla)", s.getNameBn(), 200);
        maxLength("Mobile", s.getMobile(), 120);
        maxLength("Address", s.getAddress(), 255);
        maxLength("Location", s.getLocation(), 255);
        maxLength("Email", s.getEmail(), 120);
        maxLength("Website", s.getWebsite(), 120);
        if (s.getEmail() != null && !s.getEmail().isBlank() && !s.getEmail().trim().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))
            throw new ApiException("Email is not correct");
        if (s.getMonthlyTarget() != null && s.getMonthlyTarget().signum() < 0)
            throw new ApiException("Monthly target cannot be negative");
        if (s.getPettyCashFloat() != null && s.getPettyCashFloat().signum() < 0)
            throw new ApiException("Petty cash float cannot be negative");
    }

    // ---- update ----
    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PutMapping("/shops/{id}")
    public Shop updateShop(@PathVariable UUID id, @RequestBody Shop in) {
        Shop s = shops.findById(id).orElseThrow(() -> new ApiException("Shop not found"));
        checkShop(in);
        s.setCode(in.getCode());
        s.setName(upper(in.getName()));
        s.setNameBn(keepBn(in.getNameBn(), s.getNameBn()));
        s.setPrimaryLine(in.getPrimaryLine());
        s.setAddress(in.getAddress());
        s.setMobile(in.getMobile());
        s.setLocation(in.getLocation());
        s.setEmail(in.getEmail());
        s.setWebsite(in.getWebsite());
        s.setMonthlyTarget(in.getMonthlyTarget());
        s.setPettyCashFloat(in.getPettyCashFloat());
        return withCash(shops.save(s));
    }

    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PutMapping("/warehouses/{id}")
    public Warehouse updateWarehouse(@PathVariable UUID id, @RequestBody Warehouse in) {
        Warehouse w = warehouses.findById(id).orElseThrow(() -> new ApiException("Warehouse not found"));
        w.setCode(in.getCode());
        w.setName(upper(in.getName()));
        w.setNameBn(keepBn(in.getNameBn(), w.getNameBn()));
        w.setAddress(in.getAddress());
        return warehouses.save(w);
    }

    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PutMapping("/products/{id}")
    public Product updateProduct(@PathVariable UUID id, @RequestBody Product in) {
        Product p = products.findById(id).orElseThrow(() -> new ApiException("Product not found"));
        checkBand(in.getPriceLower(), in.getPriceUpper()); checkListPrice(in.getListPrice());
        BigDecimal oldLower = p.getPriceLower(), oldUpper = p.getPriceUpper();
        p.setSku(in.getSku()); p.setName(upper(in.getName())); p.setNameBn(keepBn(in.getNameBn(), p.getNameBn())); p.setType(in.getType());
        p.setThicknessMm(in.getThicknessMm()); p.setThicknessLabel(in.getThicknessLabel()); p.setUnit(in.getUnit());
        p.setPriceLower(in.getPriceLower()); p.setPriceUpper(in.getPriceUpper()); p.setListPrice(in.getListPrice());
        if (in.getTaxRate() != null && (in.getTaxRate().signum() < 0 || in.getTaxRate().compareTo(new java.math.BigDecimal("100")) > 0))
            throw new ApiException("VAT rate must be between 0 and 100");
        p.setTaxRate(in.getTaxRate());
        p.setSupplierId(in.getSupplierId()); p.setCategory(in.getCategory()); p.setColor(in.getColor()); p.setColorCode(in.getColorCode());
        p.setProductGroupId(in.getProductGroupId());
        p.setSupplierTag(in.getSupplierTag());
        p.setManufacturer(upper(in.getManufacturer()));
        p.setSide(in.getSide());
        p.setEdgingSize(in.getEdgingSize());
        p.setFullName(upper(in.getFullName()));
        p.setComments(in.getComments());
        p.setActive(in.isActive());
        p.setService(in.isService());
        p.setDamage(in.isDamage());
        Product saved = products.save(p);
        if (!sameMoney(oldLower, saved.getPriceLower()) || !sameMoney(oldUpper, saved.getPriceUpper()))
            auditBand(saved.getId(), oldLower, oldUpper, saved.getPriceLower(), saved.getPriceUpper());
        return saved;
    }

    /** One selling price and/or list price for many products; a price left out stays as it is. old* = what the user saw on screen. */
    public record BulkPriceItem(UUID id, BigDecimal oldLower, BigDecimal oldUpper, BigDecimal oldList) {}
    public record BulkPriceReq(BigDecimal price, BigDecimal listPrice, List<BulkPriceItem> items) {}

    /** Sets low = high = price, and the list price, on every listed product, or on none of them if one no longer has the price the user saw. */
    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @Transactional
    @PostMapping("/products/bulk-price")
    public Map<String, Object> bulkPrice(@RequestBody BulkPriceReq req) {
        BigDecimal price = req.price(), list = req.listPrice();
        if (price == null && list == null) throw new ApiException("Enter a new selling price or list price.");
        for (BigDecimal v : new BigDecimal[]{price, list}) {
            if (v == null) continue;
            if (v.signum() <= 0) throw new ApiException("Price must be above 0");
            if (v.stripTrailingZeros().scale() > 2) throw new ApiException("Price can have at most 2 decimals");
        }
        if (req.items() == null || req.items().isEmpty()) throw new ApiException("Select at least one product");
        Map<UUID, BulkPriceItem> seen = new HashMap<>();
        for (BulkPriceItem i : req.items()) {
            if (i.id() == null) throw new ApiException("Product not found");
            if (seen.put(i.id(), i) != null) throw new ApiException("The same product is listed twice");
        }

        List<Product> rows = products.lockAllByIdIn(seen.keySet());
        if (rows.size() != seen.size()) throw new ApiException("Product not found");
        for (Product p : rows) {
            BulkPriceItem was = seen.get(p.getId());
            if (!sameMoney(p.getPriceLower(), was.oldLower()) || !sameMoney(p.getPriceUpper(), was.oldUpper())
                || (list != null && !sameMoney(p.getListPrice(), was.oldList())))
                throw new ApiException("Prices were changed by someone else. Nothing was saved. Check the list and try again.");
        }
        int updated = 0;
        for (Product p : rows) {
            BigDecimal oldLower = p.getPriceLower(), oldUpper = p.getPriceUpper();
            boolean newBand = price != null && !(sameMoney(oldLower, price) && sameMoney(oldUpper, price));
            boolean newList = list != null && !sameMoney(p.getListPrice(), list);
            if (!newBand && !newList) continue;
            if (newBand) { p.setPriceLower(price); p.setPriceUpper(price); }
            if (newList) p.setListPrice(list);
            products.save(p);
            if (newBand) auditBand(p.getId(), oldLower, oldUpper, price, price);
            updated++;
        }
        return Map.of("updated", updated);
    }

    /** Who changed a product's selling price band, newest first. */
    @GetMapping("/products/{id}/price-history")
    public List<Map<String, Object>> priceHistory(@PathVariable UUID id) {
        return jdbc.queryForList(
            "select old_lower as \"oldLower\", old_upper as \"oldUpper\", new_lower as \"newLower\", "
          + "new_upper as \"newUpper\", changed_by as \"changedBy\", changed_at as \"changedAt\" "
          + "from product_price_audit where product_id = ? order by changed_at desc", id);
    }

    private static void checkBand(BigDecimal lower, BigDecimal upper) {
        if ((lower != null && lower.signum() < 0) || (upper != null && upper.signum() < 0))
            throw new ApiException("Price limits cannot be negative");
        if (lower != null && upper != null && lower.compareTo(upper) > 0)
            throw new ApiException("Lower price limit (" + lower + ") cannot be above the upper limit (" + upper + ")");
    }

    private static void checkListPrice(BigDecimal price) {
        if (price != null && price.signum() < 0) throw new ApiException("List price cannot be negative");
    }

    private static boolean sameMoney(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private void auditBand(UUID productId, BigDecimal oldLower, BigDecimal oldUpper, BigDecimal newLower, BigDecimal newUpper) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        String who = a != null && a.getPrincipal() instanceof com.mim.erp.auth.AuthPrincipal p ? p.username() : null;
        jdbc.update("insert into product_price_audit (product_id, old_lower, old_upper, new_lower, new_upper, changed_by) "
            + "values (?,?,?,?,?,?)", productId, oldLower, oldUpper, newLower, newUpper, who);
    }

    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PutMapping("/suppliers/{id}")
    public Supplier updateSupplier(@PathVariable UUID id, @RequestBody Supplier in) {
        Supplier s = suppliers.findById(id).orElseThrow(() -> new ApiException("Supplier not found"));
        s.setCode(in.getCode()); s.setName(upper(in.getName())); s.setNameBn(keepBn(in.getNameBn(), s.getNameBn()));
        s.setMobile(in.getMobile()); s.setMobile2(in.getMobile2()); s.setMobile3(in.getMobile3());
        s.setAddress(in.getAddress()); s.setGroupId(in.getGroupId());
        if (in.getCreditDays() < 0) throw new ApiException("Credit days can't be negative");
        s.setCreditDays(in.getCreditDays());
        checkCreditAmount(in);
        s.setCreditAmount(in.getCreditAmount());
        return suppliers.save(s);
    }

    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @PutMapping("/supplier-groups/{id}")
    public SupplierGroup updateSupplierGroup(@PathVariable UUID id, @RequestBody SupplierGroup in) {
        SupplierGroup g = supplierGroups.findById(id).orElseThrow(() -> new ApiException("Supplier group not found"));
        g.setCode(in.getCode()); g.setName(upper(in.getName())); g.setNameBn(keepBn(in.getNameBn(), g.getNameBn()));
        return supplierGroups.save(g);
    }

    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @Transactional
    @PutMapping("/customers/{id}")
    public Customer updateCustomer(@PathVariable UUID id, @RequestBody Customer in) {
        Customer c = customers.findById(id).orElseThrow(() -> new ApiException("Customer not found"));
        c.setCode(in.getCode()); c.setName(upper(in.getName())); c.setNameBn(keepBn(in.getNameBn(), c.getNameBn())); c.setType(in.getType());
        c.setMobile(in.getMobile()); c.setAddress(in.getAddress()); c.setAddressBn(in.getAddressBn());
        c.setOtherPhones(in.getOtherPhones()); c.setFax(in.getFax()); c.setEmail(in.getEmail()); c.setContactPerson(in.getContactPerson());
        c.setParentId(in.getParentId());
        c.setCreditLimit(in.getCreditLimit()); c.setCreditDays(in.getCreditDays()); c.setSalespersonId(in.getSalespersonId());
        c.setDeliveryAddress(in.getDeliveryAddress());
        c.setDeliveryLandmark(in.getDeliveryLandmark());
        c.setDeliveryContactName(in.getDeliveryContactName());
        c.setDeliveryContactPhone(in.getDeliveryContactPhone());
        c.setDeliveryNote(in.getDeliveryNote());
        c.setDeliveryMapLink(in.getDeliveryMapLink());
        checkCustomerHierarchy(c);
        Customer saved = customers.saveAndFlush(c);
        savePapers(id, in.getPapers());
        return saved;
    }

    /** Validates/normalises the Group-Sister Concern-Site chain: a customer can't be its own
     *  ancestor; credit limit + salesperson live only on the root, a PARTY root must have both,
     *  and a PARTY descendant inherits them (never stores its own). */
    private void checkCustomerHierarchy(Customer c) {
        if (c.getParentId() != null && c.getParentId().equals(c.getId()))
            throw new ApiException("A customer cannot be its own parent");
        Customer root = CustomerHierarchy.resolveRoot(customers, c);
        boolean isRoot = c.getParentId() == null;
        if (!"PARTY".equals(c.getType())) { c.setSalespersonId(null); return; }   // a cash customer has no salesperson
        if (isRoot) {
            if (c.getCreditLimit() == null) throw new ApiException("Party customers need a credit limit");
            if (c.getSalespersonId() == null) throw new ApiException("Party customers need a salesperson");
        } else {
            if (root.getCreditLimit() == null || root.getSalespersonId() == null)
                throw new ApiException("Set credit limit and salesperson on the top-level group first");
            c.setCreditLimit(java.math.BigDecimal.ZERO); c.setCreditDays(0); c.setSalespersonId(null); // 0 = not applicable (columns are NOT NULL)
        }
    }

    // ---- delete (guards against rows still referenced by transactions) ----
    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @DeleteMapping("/shops/{id}")
    public void deleteShop(@PathVariable UUID id) { guardedDelete(() -> shops.deleteById(id), "shop"); }

    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @DeleteMapping("/warehouses/{id}")
    public void deleteWarehouse(@PathVariable UUID id) { guardedDelete(() -> warehouses.deleteById(id), "warehouse"); }

    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @DeleteMapping("/products/{id}")
    public void deleteProduct(@PathVariable UUID id) { guardedDelete(() -> products.deleteById(id), "product"); }

    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @DeleteMapping("/suppliers/{id}")
    public void deleteSupplier(@PathVariable UUID id) { guardedDelete(() -> suppliers.deleteById(id), "supplier"); }

    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @DeleteMapping("/supplier-groups/{id}")
    public void deleteSupplierGroup(@PathVariable UUID id) { guardedDelete(() -> supplierGroups.deleteById(id), "supplier group"); }

    @CacheEvict(cacheNames = MasterCache.NAME, allEntries = true)
    @DeleteMapping("/customers/{id}")
    public void deleteCustomer(@PathVariable UUID id) { guardedDelete(() -> customers.deleteById(id), "customer"); }

    private void guardedDelete(Runnable delete, String what) {
        try {
            delete.run();
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException("Cannot delete this " + what + " — it is already used by other records. Deactivate it instead.");
        }
    }
}
