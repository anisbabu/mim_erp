package com.mim.erp.master;

import com.mim.erp.common.ApiException;

/** Group / Sister Concern / Site: walks a customer's parentId chain up to its root. */
public final class CustomerHierarchy {
    private CustomerHierarchy() {}

    /** The topmost ancestor with no parent — a Group, or the customer itself when it has none. */
    public static Customer resolveRoot(CustomerRepository customers, Customer c) {
        Customer cur = c;
        int guard = 0;
        while (cur.getParentId() != null) {
            if (++guard > 20) throw new ApiException("Customer hierarchy is too deep or cyclic");
            cur = customers.findById(cur.getParentId())
                .orElseThrow(() -> new ApiException("Parent customer not found"));
            if (c.getId() != null && cur.getId().equals(c.getId()))
                throw new ApiException("Cannot set parent — would create a cycle");
        }
        return cur;
    }
}
