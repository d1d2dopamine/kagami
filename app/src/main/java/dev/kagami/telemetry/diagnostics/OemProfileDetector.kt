package dev.kagami.telemetry.diagnostics

import android.os.Build

enum class OemFamily(val displayName: String) {
    COLOROS_REALME("realme UI / ColorOS / OxygenOS"),
    HYPEROS_MIUI("HyperOS / MIUI"),
    ONE_UI("Samsung One UI"),
    ORIGINOS_FUNTOUCH("OriginOS / FuntouchOS"),
    EMUI_MAGIC("EMUI / MagicOS"),
    GENERIC_ANDROID("Android (AOSP / Pixel / общий профиль)")
}

data class OemGuidanceItem(
    val title: String,
    val detail: String,
    val critical: Boolean = true
)

data class OemDeviceProfile(
    val family: OemFamily,
    val manufacturer: String,
    val model: String,
    val androidVersion: String,
    val apiLevel: Int,
    val buildDisplay: String,
    val isCnBuildLikely: Boolean,
    val checklist: List<OemGuidanceItem>
)

object OemProfileDetector {
    fun detect(): OemDeviceProfile = detectFrom(
        manufacturer = Build.MANUFACTURER.orEmpty(),
        brand = Build.BRAND.orEmpty(),
        model = Build.MODEL.orEmpty(),
        display = Build.DISPLAY.orEmpty(),
        release = Build.VERSION.RELEASE.orEmpty(),
        apiLevel = Build.VERSION.SDK_INT
    )

    fun detectFrom(
        manufacturer: String,
        brand: String,
        model: String,
        display: String,
        release: String,
        apiLevel: Int
    ): OemDeviceProfile {
        val combined = "$manufacturer $brand".lowercase()
        val family = when {
            combined.contains("realme") || combined.contains("oppo") || combined.contains("oneplus") ->
                OemFamily.COLOROS_REALME
            combined.contains("xiaomi") || combined.contains("redmi") || combined.contains("poco") ->
                OemFamily.HYPEROS_MIUI
            combined.contains("samsung") ->
                OemFamily.ONE_UI
            combined.contains("vivo") || combined.contains("iqoo") ->
                OemFamily.ORIGINOS_FUNTOUCH
            combined.contains("huawei") || combined.contains("honor") ->
                OemFamily.EMUI_MAGIC
            else -> OemFamily.GENERIC_ANDROID
        }

        val isCn = display.contains("CN", ignoreCase = true) ||
            model.equals("RMX3706", ignoreCase = true)

        return OemDeviceProfile(
            family = family,
            manufacturer = manufacturer.ifBlank { "Android" },
            model = model.ifBlank { "Unknown" },
            androidVersion = release.ifBlank { apiLevel.toString() },
            apiLevel = apiLevel,
            buildDisplay = display,
            isCnBuildLikely = isCn,
            checklist = buildChecklist(family, apiLevel, isCn)
        )
    }

    private fun buildChecklist(
        family: OemFamily,
        apiLevel: Int,
        isCn: Boolean
    ): List<OemGuidanceItem> {
        val items = mutableListOf<OemGuidanceItem>()
        when (family) {
            OemFamily.COLOROS_REALME -> {
                items += OemGuidanceItem(
                    title = "Фоновая активность и автозапуск",
                    detail = "О приложении → Использование батареи: включите «Разрешить фоновую активность» и «Разрешить автозапуск»."
                )
                items += OemGuidanceItem(
                    title = "Не приостанавливать неиспользуемое приложение",
                    detail = "О приложении: выключите «Приостанавливать активность, если приложение не используется» — иначе система заморозит фоновый сбор."
                )
                if (isCn) {
                    items += OemGuidanceItem(
                        title = "Особенности CN-прошивки (Athena / Hans)",
                        detail = "kagami не держит постоянный сервис: система сама пишет UsageStats, а WorkManager забирает их короткими сессиями раз в 3 часа и на зарядке."
                    )
                }
            }
            OemFamily.HYPEROS_MIUI -> {
                items += OemGuidanceItem(
                    title = "Автозапуск и контроль активности",
                    detail = "О приложении → Контроль активности → «Нет ограничений», и включите «Автозапуск в фоне»."
                )
                items += OemGuidanceItem(
                    title = "Пауза при неиспользовании",
                    detail = "Отключите автоматический отзыв разрешений при долгом неиспользовании приложения."
                )
            }
            OemFamily.ONE_UI -> {
                items += OemGuidanceItem(
                    title = "Режим батареи «Не ограничен»",
                    detail = "О приложении → Батарея → выберите «Не ограничен» и исключите kagami из спящих приложений."
                )
            }
            OemFamily.ORIGINOS_FUNTOUCH -> {
                items += OemGuidanceItem(
                    title = "Фоновое энергопотребление и автозапуск",
                    detail = "О приложении → Батарея → «Высокое энергопотребление в фоне» и разрешите автозапуск."
                )
            }
            OemFamily.EMUI_MAGIC -> {
                items += OemGuidanceItem(
                    title = "Запуск приложений вручную",
                    detail = "Настройки → Батарея → Запуск приложений → kagami → «Управление вручную» (включите все 3 тумблера)."
                )
            }
            OemFamily.GENERIC_ANDROID -> {
                items += OemGuidanceItem(
                    title = "Режим батареи «Без ограничений»",
                    detail = "О приложении → Батарея → выберите «Без ограничений» (Unrestricted) и выключите паузу неиспользуемых приложений."
                )
            }
        }

        if (apiLevel >= 33) {
            items += OemGuidanceItem(
                title = "Ограниченные настройки (для APK вне магазина)",
                detail = "Если система блокирует выдачу системных прав: откройте «О приложении» → меню ⋮ в правом верхнем углу → «Разрешить ограниченные настройки».",
                critical = false
            )
        }
        return items
    }
}
