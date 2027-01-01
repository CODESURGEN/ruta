package dev.codesurgen.ruta

import kotlin.system.exitProcess

object BrandThemeTest {
    private fun check(ok: Boolean, msg: String) {
        if (!ok) {
            System.err.println("FAIL BrandThemeTest: $msg")
            exitProcess(1)
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        // 1. Resolution: disconnected / unknown / null -> Ruta fallback; connected -> brand scheme.
        check(BrandThemeRegistry.resolve(connected = false, brand = Brand.HERO_VIDA).id == BrandThemeRegistry.RUTA_ID,
            "Disconnected state must use Ruta fallback")
        check(BrandThemeRegistry.resolve(connected = true, brand = null).id == BrandThemeRegistry.RUTA_ID,
            "Unknown/null brand must use Ruta fallback")
        check(BrandThemeRegistry.resolve(connected = true, brand = Brand.HERO_VIDA).id == "hero_vida",
            "Connected Hero VIDA must resolve hero_vida")
        check(BrandThemeRegistry.resolve(connected = true, brand = Brand.TVS_IQUBE).id == "tvs_iqube",
            "Connected TVS iQube must resolve tvs_iqube")
        // A -> B -> disconnect sequence
        val stepA = BrandThemeRegistry.resolve(connected = true, brand = Brand.HERO_VIDA)
        val stepB = BrandThemeRegistry.resolve(connected = true, brand = Brand.TVS_IQUBE)
        val stepOff = BrandThemeRegistry.resolve(connected = false, brand = Brand.TVS_IQUBE)
        check(stepA.id == "hero_vida" && stepB.id == "tvs_iqube" && stepOff.id == BrandThemeRegistry.RUTA_ID,
            "A -> B -> disconnect must transition hero_vida -> tvs_iqube -> ruta")
        check(BrandThemeRegistry.of("unknown_brand_xyz").id == BrandThemeRegistry.RUTA_ID,
            "Unknown brand id must fall back to Ruta")
        check(BrandThemeRegistry.BRANDS.size == 8, "Expected 8 registered scooter brands")
        check(BrandThemeRegistry.BRANDS.all { it.monogram.isNotBlank() && it.displayName.isNotBlank() },
            "All registered brands must have display name and monogram")
        check(BrandThemeRegistry.RUTA_BADGE_BG == 0xFFB7F36B.toInt() && BrandThemeRegistry.RUTA_BADGE_INK == 0xFF0E1A12.toInt(),
            "Fixed Ruta badge colors must remain #B7F36B and #0E1A12")

        // 2. WCAG contrast check across Ruta fallback and all 8 brands in both dark and light schemes.
        val all = listOf(BrandThemeRegistry.RUTA_DEFAULT) + BrandThemeRegistry.BRANDS
        for (spec in all) {
            for (p in listOf(spec.dark, spec.light)) {
                val tag = "${spec.id} (${if (p.isDark) "dark" else "light"})"
                check(BrandThemeRegistry.contrastRatio(p.onSurface, p.surface) >= 4.5, "$tag onSurface/surface")
                check(BrandThemeRegistry.contrastRatio(p.onSurfaceVariant, p.surfaceContainerHigh) >= 4.5, "$tag onSurfaceVariant/surfaceContainerHigh")
                check(BrandThemeRegistry.contrastRatio(p.onPrimary, p.primary) >= 4.5, "$tag onPrimary/primary")
                check(BrandThemeRegistry.contrastRatio(p.onPrimaryContainer, p.primaryContainer) >= 4.5, "$tag onPrimaryContainer/primaryContainer")
                check(BrandThemeRegistry.contrastRatio(p.onSecondaryContainer, p.secondaryContainer) >= 4.5, "$tag onSecondaryContainer/secondaryContainer")
                check(BrandThemeRegistry.contrastRatio(p.onTertiaryContainer, p.tertiaryContainer) >= 4.5, "$tag onTertiaryContainer/tertiaryContainer")
                check(BrandThemeRegistry.contrastRatio(p.onWarningContainer, p.warningContainer) >= 4.5, "$tag onWarningContainer/warningContainer")
                check(BrandThemeRegistry.contrastRatio(p.onErrorContainer, p.errorContainer) >= 4.5, "$tag onErrorContainer/errorContainer")
                check(BrandThemeRegistry.contrastRatio(p.primary, p.background) >= 3.0, "$tag primary/background")
                check(BrandThemeRegistry.contrastRatio(p.tertiary, p.surface) >= 3.0, "$tag tertiary/surface")
                check(BrandThemeRegistry.contrastRatio(p.error, p.surface) >= 3.0, "$tag error/surface")
            }
        }
        println("BrandThemeTest: all checks passed (${all.size} themes x 2 schemes)")
    }
}
