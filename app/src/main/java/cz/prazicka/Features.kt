package cz.prazicka

/**
 * Funkce, které jsou v kódu hotové, ale v této verzi aplikace vypnuté (verze 0.2 – ruční ovládání, spec 4.1).
 * Zapnou se v dalších verzích změnou na `true`.
 */
object Features {
    /** Spouštění receptur (nahrání do Portenty a poloautomat). Úpravy receptur fungují vždy. */
    const val RECIPE_START = false

    /** Řízení teploty během pražení (cílová teplota, „Řídit teplotou“). Předehřev PID používá vždy. */
    const val TEMP_CONTROL = false
}
