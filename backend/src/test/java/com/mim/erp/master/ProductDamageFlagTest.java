package com.mim.erp.master;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProductDamageFlagTest {

    private static boolean flagAfterSave(String name, boolean ticked) {
        Product p = new Product();
        p.setName(name);
        p.setDamage(ticked);
        p.flagDamageByName();
        return p.isDamage();
    }

    @Test
    void damageInNameSetsFlag() {
        assertEquals(true, flagAfterSave("18MM DAMAGE GARJON PLY (AHMED)", false));
        assertEquals(true, flagAfterSave("18mm damage garjon ply", false));
        assertEquals(true, flagAfterSave("FORMICA DAMAG 733 ALVINO OAK-GLOSSY (SUPER", false));
    }

    @Test
    void otherNamesKeepWhatTheUserTicked() {
        assertEquals(false, flagAfterSave("18MM GARJON PLY (AHMED)", false));
        assertEquals(true, flagAfterSave("18MM GARJON PLY (AHMED)", true));
        assertEquals(false, flagAfterSave(null, false));
    }
}
