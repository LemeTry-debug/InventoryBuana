package com.thelight.inventorybuanaapp

enum class AppRole(val displayName: String) {
    DIRECTOR("Direktur"),
    MANAGER("Manager"),
    EMPLOYEE("Karyawan");

    companion object {
        fun from(value: String?): AppRole? =
            entries.firstOrNull { it.displayName.equals(value?.trim(), ignoreCase = true) }
    }
}

object RolePolicy {
    fun canManageInventory(role: AppRole): Boolean =
        (role == AppRole.DIRECTOR) || (role == AppRole.MANAGER)

    fun canDeleteInventory(role: AppRole): Boolean =
        role == AppRole.DIRECTOR || role == AppRole.MANAGER

    fun canManageEmployees(role: AppRole): Boolean = role == AppRole.DIRECTOR

    fun canViewReports(role: AppRole): Boolean =
        role == AppRole.DIRECTOR || role == AppRole.MANAGER

    fun canAdjustStock(@Suppress("UNUSED_PARAMETER") role: AppRole): Boolean = true
}

object StockMath {
    fun scaledQuantity(quantity: Int, multiplier: Int): Int? {
        if (quantity <= 0 || multiplier <= 0) return null
        val result = quantity.toLong() * multiplier.toLong()
        return result.takeIf { it <= Int.MAX_VALUE }?.toInt()
    }

    fun updatedStock(currentStock: Int, change: Int): Int? {
        if (currentStock < 0) return null
        val result = currentStock.toLong() + change.toLong()
        return result.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
    }
}
