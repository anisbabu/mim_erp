package com.mim.erp.auth;

import java.util.Set;
import java.util.UUID;

public class AuthDtos {
    public record LoginRequest(String username, String password) {}
    public record LoginResponse(String token, String username, String fullName,
                                String role, Set<UUID> shopIds, boolean superAdmin) {}
    public record CreateUserRequest(String username, String password, String fullName,
                                    String mobile, String role, Set<UUID> shopIds) {}
    public record UserView(UUID id, String username, String fullName, String fullNameBn, String mobile, String role,
                           boolean active, Set<UUID> shopIds, boolean superAdmin, UUID employeeId, UUID discountAccountId) {}
    public record UpdateUserRequest(String username, String password, String fullName, String fullNameBn, String mobile, String role, Set<UUID> shopIds, Boolean active,
                                    String employeeId, String discountAccountId) {}   // the two ids: null = unchanged, "" = unlink
}
