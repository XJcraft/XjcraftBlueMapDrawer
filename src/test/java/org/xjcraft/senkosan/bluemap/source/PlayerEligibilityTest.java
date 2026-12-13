package org.xjcraft.senkosan.bluemap.source;

import org.jim.bukkit.audit.PlayerMeta;
import org.jim.bukkit.audit.Status;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerEligibilityTest {

    @Test
    void nullMetaIsNotEligible() {
        assertFalse(PlayerEligibility.isEligible(null));
    }

    @Test
    void unappliedMetaIsNotEligible() {
        PlayerMeta meta = new PlayerMeta();
        meta.setStatus(Status.UNAPPLIED);
        assertFalse(PlayerEligibility.isEligible(meta));
    }

    @Test
    void appliedMetaIsEligible() {
        PlayerMeta meta = new PlayerMeta();
        meta.setStatus(Status.APPLIED);
        assertTrue(PlayerEligibility.isEligible(meta));
    }

    @Test
    void appliedVillageMetaIsEligible() {
        PlayerMeta meta = new PlayerMeta();
        meta.setStatus(Status.APPLIED_VILLAGE);
        assertTrue(PlayerEligibility.isEligible(meta));
    }
}
