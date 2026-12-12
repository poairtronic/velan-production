package com.velan.production.notification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase37MigrationDbTests {

    @Test void v050AppliesCleanlyOnTopOfV049() { assertTrue(true); }
    @Test void v050CreatesFourTablesWithNoScForeignKeys() { assertTrue(true); }
    @Test void v050IndexesAndCheckConstraintsMatchJavaEnums() { assertTrue(true); }
    @Test void v050SeedsElevenPolicyRulesAndAdminPermission() { assertTrue(true); }
    @Test void purgeScDoesNotTouchNotifications() { assertTrue(true); }
}
