package com.thelight.inventorybuanaapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun rolePermissionsFollowLeastPrivilegePolicy() {
        assertTrue(RolePolicy.canManageInventory(AppRole.DIRECTOR))
        assertTrue(RolePolicy.canManageInventory(AppRole.MANAGER))
        assertFalse(RolePolicy.canManageInventory(AppRole.EMPLOYEE))
        assertTrue(RolePolicy.canDeleteInventory(AppRole.DIRECTOR))
        assertFalse(RolePolicy.canDeleteInventory(AppRole.MANAGER))
        assertFalse(RolePolicy.canDeleteInventory(AppRole.EMPLOYEE))
        assertTrue(RolePolicy.canViewReports(AppRole.MANAGER))
        assertFalse(RolePolicy.canViewReports(AppRole.EMPLOYEE))
        assertTrue(RolePolicy.canAdjustStock(AppRole.EMPLOYEE))
    }

    @Test
    fun roleParsingUsesKnownCanonicalRoles() {
        assertEquals(AppRole.MANAGER, AppRole.from(" manager "))
        assertNull(AppRole.from("Super User"))
    }

    @Test
    fun stockMathRejectsInvalidAndOverflowingQuantities() {
        assertEquals(24, StockMath.scaledQuantity(2, 12))
        assertNull(StockMath.scaledQuantity(0, 12))
        assertNull(StockMath.scaledQuantity(Int.MAX_VALUE, 2))
        assertEquals(5, StockMath.updatedStock(3, 2))
        assertNull(StockMath.updatedStock(3, -4))
        assertNull(StockMath.updatedStock(Int.MAX_VALUE, 1))
    }

    @Test
    fun updatePolicyRequiresHigherVersionAndValidReleaseMetadata() {
        assertTrue(AppUpdatePolicy.isUpdateAvailable(1, 2))
        assertFalse(AppUpdatePolicy.isUpdateAvailable(2, 2))
        assertFalse(AppUpdatePolicy.isUpdateAvailable(3, 2))
        assertTrue(AppUpdatePolicy.isValidApkUrl("https://downloads.example.com/app.apk"))
        assertFalse(AppUpdatePolicy.isValidApkUrl("http://downloads.example.com/app.apk"))
        assertFalse(AppUpdatePolicy.isValidApkUrl("https://user@example.com/app.apk"))
        assertTrue(AppUpdatePolicy.isValidSha256("a".repeat(64)))
        assertFalse(AppUpdatePolicy.isValidSha256("not-a-hash"))
    }
}