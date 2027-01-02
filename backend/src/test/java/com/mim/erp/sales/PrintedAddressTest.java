package com.mim.erp.sales;

import com.mim.erp.master.Customer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Which address an invoice, challan or token carries: Bangla whenever one is known. */
class PrintedAddressTest {
    private static Customer customer(String en, String bn) {
        Customer c = new Customer(); c.setAddress(en); c.setAddressBn(bn); return c;
    }
    private static SalesOrder order(String en, String bn) {
        SalesOrder so = new SalesOrder(); so.setDeliveryAddress(en); so.setDeliveryAddressBn(bn); return so;
    }

    @Test
    void banglaFirst() {
        Customer c = customer("Banani, Dhaka", "বনানী, ঢাকা");
        assertEquals("বনানী, ঢাকা", SalesService.printedAddress(null, c));
        assertEquals("বনানী, ঢাকা", SalesService.printedAddress(order(null, null), c));
        assertEquals("মিরপুর", SalesService.printedAddress(order("Mirpur", "মিরপুর"), c));
        // an older sale without Bangla, sent to the customer's own address
        assertEquals("বনানী, ঢাকা", SalesService.printedAddress(order("banani, dhaka", null), c));
    }

    @Test
    void neverAnotherPlace() {
        // the sale went elsewhere: the customer's own Bangla address would be wrong
        assertEquals("Mirpur", SalesService.printedAddress(order("Mirpur", " "), customer("Banani", "বনানী")));
        assertEquals("Banani", SalesService.printedAddress(null, customer("Banani", null)));
        assertNull(SalesService.printedAddress(null, null));
    }
}
