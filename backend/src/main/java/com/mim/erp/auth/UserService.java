package com.mim.erp.auth;

import com.mim.erp.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class UserService {

    private final AppUserRepository users;
    private final PasswordEncoder encoder;
    private final JdbcTemplate jdbc;

    public UserService(AppUserRepository users, PasswordEncoder encoder, JdbcTemplate jdbc) {
        this.users = users; this.encoder = encoder; this.jdbc = jdbc;
    }

    @Transactional
    public AppUser create(String username, String password, String fullName,
                          String mobile, String role, Set<UUID> shopIds) {
        if (username == null || username.isBlank())
            throw new ApiException("Username is required");
        if (password == null || password.length() < 6)
            throw new ApiException("Password must be at least 6 characters");
        if (users.findByUsername(username).isPresent())
            throw new ApiException("Username already taken");

        Set<UUID> shops = shopIds == null ? new HashSet<>() : shopIds;

        // shop-assignment rules per role
        switch (role) {
            case "SALESPERSON" -> {
                if (shops.size() != 1)
                    throw new ApiException("A salesperson must be assigned to exactly one shop");
                if (fullName == null || fullName.isBlank())
                    throw new ApiException("A salesperson's name is required");
                if (mobile == null || mobile.isBlank())
                    throw new ApiException("A salesperson's mobile number is required");
            }
            case "MANAGER" -> {
                if (shops.isEmpty())
                    throw new ApiException("A manager must be assigned to at least one shop");
            }
            case "ACCOUNTS_OFFICER" -> {
                if (shops.isEmpty())
                    throw new ApiException("An accounts officer must be assigned to at least one shop");
            }
            case "ADMIN", "ACCOUNTANT", "INVENTORY" -> shops = new HashSet<>(); // company-wide, no binding
            default -> throw new ApiException("Unknown role: " + role);
        }

        AppUser u = new AppUser();
        u.setUsername(username);
        u.setPasswordHash(encoder.encode(password));
        u.setFullName(fullName);
        u.setMobile(mobile);
        u.setRole(role);
        u.setShopIds(shops);
        return users.save(u);
    }

    @Transactional
    public AppUser update(UUID id, String username, String password, String fullName, String fullNameBn, String mobile, String role, Set<UUID> shopIds, Boolean active, String employeeId,
                          String discountAccountId) {
        AppUser u = users.findById(id)
            .orElseThrow(() -> new ApiException("User not found"));
        if (u.isSuperAdmin() && !actingIsSuperAdmin())
            throw new ApiException("Only the super admin can change this account");

        if (username != null && !username.isBlank() && !username.equals(u.getUsername())) {
            if (users.findByUsername(username).isPresent())
                throw new ApiException("Username already taken");
            u.setUsername(username);
        }

        Set<java.util.UUID> shops = shopIds == null ? new HashSet<>() : shopIds;
        switch (role) {
            case "SALESPERSON" -> {
                if (shops.size() != 1)
                    throw new ApiException("A salesperson must be assigned to exactly one shop");
            }
            case "MANAGER" -> {
                if (shops.isEmpty())
                    throw new ApiException("A manager must be assigned to at least one shop");
            }
            case "ACCOUNTS_OFFICER" -> {
                if (shops.isEmpty())
                    throw new ApiException("An accounts officer must be assigned to at least one shop");
            }
            case "ADMIN", "ACCOUNTANT", "INVENTORY" -> shops = new HashSet<>();
            default -> throw new ApiException("Unknown role: " + role);
        }
        if (password != null && password.length() >= 6)
            u.setPasswordHash(encoder.encode(password));
        else if (password != null && !password.isEmpty())
            throw new ApiException("Password must be at least 6 characters");
        if (fullName != null) u.setFullName(fullName);
        if (fullNameBn != null) u.setFullNameBn(fullNameBn.isBlank() ? null : fullNameBn.trim());
        if (mobile != null) u.setMobile(mobile);
        if ("SALESPERSON".equals(role)) {
            if (u.getFullName() == null || u.getFullName().isBlank())
                throw new ApiException("A salesperson's name is required");
            if (u.getMobile() == null || u.getMobile().isBlank())
                throw new ApiException("A salesperson's mobile number is required");
        }
        u.setRole(role);
        u.setShopIds(shops);
        if (active != null) u.setActive(active);
        if (employeeId != null) {
            UUID emp = employeeId.isBlank() ? null : UUID.fromString(employeeId);
            if (emp != null && users.findAll().stream().anyMatch(x -> emp.equals(x.getEmployeeId()) && !x.getId().equals(u.getId())))
                throw new ApiException("This employee is already linked to another user");
            u.setEmployeeId(emp);
        }
        if (discountAccountId != null) {
            UUID ledger = discountAccountId.isBlank() ? null : UUID.fromString(discountAccountId);
            // Discount Allowed (5500) is the discount on receipts: counting it as trade discount would mix the two
            if (ledger != null && !ledger.equals(u.getDiscountAccountId()) && jdbc.update("""
                    update account set trade_discount = true
                    where id = ? and active and code <> '5500' and group_id = (select group_id from account where code = '5500')
                """, ledger) == 0)
                throw new ApiException("Choose an active ledger from the Discount group");
            u.setDiscountAccountId(ledger);
        }
        return users.save(u);
    }

    /** True when the signed-in user is a super admin (checked in the DB, not the token). */
    private boolean actingIsSuperAdmin() {
        var a = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (a == null || !(a.getPrincipal() instanceof AuthPrincipal p)) return false;
        return users.findById(p.userId()).map(AppUser::isSuperAdmin).orElse(false);
    }

    public List<AppUser> list() { return users.findAllByOrderByUsername(); }
}
