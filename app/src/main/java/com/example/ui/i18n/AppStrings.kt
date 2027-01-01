package com.example.ui.i18n

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.data.local.AppLanguage
import com.example.vpn.VpnFailure

@Immutable
data class AppStrings(
    val language: AppLanguage,
    val appTitle: String,
    val appSubtitle: String,
    // Nav
    val navHome: String,
    val navServers: String,
    val navSources: String,
    val navSettings: String,
    val navPayments: String,
    // Home
    val statusNotInstalled: String,
    val statusDisconnected: String,
    val statusConnecting: String,
    val statusConnected: String,
    val statusError: String,
    val connectButtonLabel: String,
    val disconnectButtonLabel: String,
    val coreNotInstalledHint: String,
    val coreNotInstalledBannerTitle: String,
    val coreNotInstalledBannerBody: String,
    val selectedServerLabel: String,
    val noServerSelected: String,
    val selectServerCta: String,
    val lastUpdatedLabel: String,
    val neverUpdated: String,
    val updateNow: String,
    val updating: String,
    val cachedServersCount: (Int) -> String,
    val activeSourcesCount: (Int) -> String,
    val tcpPingLabel: String,
    val pingUntested: String,
    val pingTimeout: String,
    val testSingleServer: String,
    // Servers
    val serversTitle: String,
    val searchPlaceholder: String,
    val testAll: String,
    val testingProgress: (Int, Int) -> String,
    val sortByPing: String,
    val groupedByLocation: String,
    val unknownLocation: String,
    val noServersTitle: String,
    val noServersBody: String,
    val noSearchResults: String,
    val clearSearch: String,
    val selectedBadge: String,
    // Sources
    val sourcesTitle: String,
    val addLocalSource: String,
    val refreshAll: String,
    val remoteSourcesSection: String,
    val localSourcesSection: String,
    val remoteReadOnlyBadge: String,
    val localEditableBadge: String,
    val noRemoteSourcesTitle: String,
    val noRemoteSourcesBody: String,
    val noLocalSourcesHint: String,
    val sourceServersCount: (Int) -> String,
    val deleteSourceTitle: String,
    val deleteSourceConfirm: (String) -> String,
    val delete: String,
    val cancel: String,
    val addSourceDialogTitle: String,
    val sourceNameLabel: String,
    val sourceNamePlaceholder: String,
    val sourceUrlLabel: String,
    val sourceUrlPlaceholder: String,
    val httpsOnlyHint: String,
    val save: String,
    val invalidHttpsUrlError: String,
    val duplicateSourceUrlError: String,
    val sourceAddedSuccess: String,
    val sourceDeleted: String,
    val remoteSourceErrorTag: String,
    val cacheRetainedPrefix: String,
    // Settings
    val settingsTitle: String,
    val languageSection: String,
    val languagePersian: String,
    val languageEnglish: String,
    val syncSection: String,
    val autoUpdateTitle: String,
    val autoUpdateSubtitle: String,
    val engineSection: String,
    val engineName: String,
    val engineStateValue: String,
    val engineReadmeHint: String,
    val privacySection: String,
    val privacyTitle: String,
    val privacyBody: String,
    val aboutSection: String,
    val versionLabel: String,
    val sourcesEndpointLabel: String,
    val sourcesNotConfigured: String,
    val sourcesConfigured: String,
    // Errors & Feedback
    val syncSuccessMessage: (Int) -> String,
    val vpnPermissionDenied: String,
    val vpnNotInstalledToast: String,
    val selectServerFirstToast: String,
    val errorCodeMessage: (String) -> String,
    val refreshSourceSuccess: String,
    val refreshSourceFailed: String,
    val timeJustNow: String,
    val timeMinutesAgo: (Long) -> String,
    val timeHoursAgo: (Long) -> String,
)

val PersianStrings = AppStrings(
    language = AppLanguage.PERSIAN,
    appTitle = "Avatar Ping Free VPN",
    appSubtitle = "کلاینت اشتراک V2Ray / Xray",
    navHome = "خانه",
    navServers = "سرورها",
    navSources = "منابع",
    navSettings = "تنظیمات",
    navPayments = "پرداخت",
    statusNotInstalled = "هسته VPN نصب نشده",
    statusDisconnected = "قطع است",
    statusConnecting = "در حال اتصال…",
    statusConnected = "متصل",
    statusError = "خطا",
    connectButtonLabel = "اتصال",
    disconnectButtonLabel = "قطع اتصال",
    coreNotInstalledHint = "هستهٔ انتخاب‌شده در این دستگاه بارگذاری نشد.",
    coreNotInstalledBannerTitle = "هستهٔ VPN در دسترس نیست",
    coreNotInstalledBannerBody = "نسخهٔ رسمی برنامه یا هستهٔ دیگر را امتحان کنید.",
    selectedServerLabel = "سرور انتخاب‌شده",
    noServerSelected = "سروری انتخاب نشده است",
    selectServerCta = "انتخاب سرور",
    lastUpdatedLabel = "آخرین بروزرسانی",
    neverUpdated = "هنوز همگام‌سازی نشده",
    updateNow = "بروزرسانی",
    updating = "در حال دریافت…",
    cachedServersCount = { "$it سرور" },
    activeSourcesCount = { "$it منبع فعال" },
    tcpPingLabel = "پینگ TCP",
    pingUntested = "تست نشده",
    pingTimeout = "ناموفق",
    testSingleServer = "تست پینگ TCP",
    serversTitle = "سرورها",
    searchPlaceholder = "جستجو نام، کشور یا آدرس…",
    testAll = "تست همه",
    testingProgress = { done, total -> "تست $done از $total" },
    sortByPing = "مرتب‌سازی بر اساس پینگ",
    groupedByLocation = "گروه‌بندی بر اساس موقعیت",
    unknownLocation = "نامشخص",
    noServersTitle = "سروری در حافظه نیست",
    noServersBody = "ابتدا منابع را بروزرسانی کنید یا یک لینک اشتراک HTTPS محلی در بخش «منابع» بیفزایید.",
    noSearchResults = "سروری با این عبارت پیدا نشد.",
    clearSearch = "پاک کردن جستجو",
    selectedBadge = "انتخاب‌شده",
    sourcesTitle = "منابع اشتراک",
    addLocalSource = "افزودن لینک محلی",
    refreshAll = "بروزرسانی همه",
    remoteSourcesSection = "منابع از راه دور (مدیریت‌شده)",
    localSourcesSection = "منابع محلی شما",
    remoteReadOnlyBadge = "راه دور",
    localEditableBadge = "محلی",
    noRemoteSourcesTitle = "منبع از راه دوری دریافت نشده",
    noRemoteSourcesBody = "نشانی SOURCES_URL در Config.kt خالی یا در دسترس نیست. منابع محلی شما کاملاً مستقل باقی می‌مانند.",
    noLocalSourcesHint = "می‌توانید لینک‌های اشتراک HTTPS شخصی خود را اضافه کنید؛ همگام‌سازی راه دور هرگز آن‌ها را حذف نمی‌کند.",
    sourceServersCount = { "$it کانفیگ" },
    deleteSourceTitle = "حذف منبع محلی",
    deleteSourceConfirm = { name -> "آیا مطمئن هستید که می‌خواهید منبع «$name» و سرورهای آن را حذف کنید؟" },
    delete = "حذف",
    cancel = "انصراف",
    addSourceDialogTitle = "افزودن لینک اشتراک محلی",
    sourceNameLabel = "نام منبع",
    sourceNamePlaceholder = "مثلاً اشتراک شخصی",
    sourceUrlLabel = "لینک HTTPS",
    sourceUrlPlaceholder = "https://example.com/sub.txt",
    httpsOnlyHint = "فقط لینک‌های امن HTTPS پذیرفته می‌شوند.",
    save = "افزودن",
    invalidHttpsUrlError = "لطفاً یک نشانی معتبر HTTPS وارد کنید.",
    duplicateSourceUrlError = "این لینک قبلاً اضافه شده است.",
    sourceAddedSuccess = "منبع محلی اضافه شد.",
    sourceDeleted = "منبع محلی حذف شد.",
    remoteSourceErrorTag = "خطای همگام‌سازی",
    cacheRetainedPrefix = "حافظه قبلی حفظ شد: ",
    settingsTitle = "تنظیمات",
    languageSection = "زبان رابط کاربری",
    languagePersian = "فارسی (راست‌به‌چپ)",
    languageEnglish = "English (LTR)",
    syncSection = "همگام‌سازی",
    autoUpdateTitle = "بروزرسانی خودکار هنگام اجرا",
    autoUpdateSubtitle = "دریافت خودکار منبع پیش‌فرض در شروع برنامه",
    engineSection = "معماری هسته VPN",
    engineName = "موتور فعلی",
    engineStateValue = "NotInstalledEngine (بدون هسته بومی)",
    engineReadmeHint = "راهنمای اتصال AndroidLibXrayLite (libv2ray.aar) و tun2socks در فایل README.md پروژه قرار دارد.",
    privacySection = "حریم خصوصی و امنیت",
    privacyTitle = "بدون تبلیغات، آنالیتیکس و لاگ",
    privacyBody = "هیچ تبلیغ یا ردیابی وجود ندارد و اطلاعات کانفیگ‌ها یا ترافیک شما ثبت نمی‌شود. تمام ارتباطات فقط با HTTPS انجام می‌شوند.",
    aboutSection = "درباره برنامه",
    versionLabel = "نسخه",
    sourcesEndpointLabel = "منبع پیش‌فرض",
    sourcesNotConfigured = "تنظیم نشده",
    sourcesConfigured = "تنظیم شده (آدرس مخفی)",
    syncSuccessMessage = { count -> "همگام‌سازی کامل شد ($count سرور فعال)" },
    vpnPermissionDenied = "مجوز VPN داده نشد.",
    vpnNotInstalledToast = "هسته VPN نصب نشده است",
    selectServerFirstToast = "ابتدا یک سرور را از تب سرورها انتخاب کنید.",
    errorCodeMessage = { code ->
        when {
            code == "EMPTY_SOURCES_URL" -> "آدرس SOURCES_URL خالی است."
            code == "INSECURE_URL" -> "فقط لینک‌های HTTPS مجاز هستند."
            code == "INVALID_MANIFEST_JSON" -> "قالب JSON منابع نامعتبر است."
            code == "PAYLOAD_TOO_LARGE" -> "حجم پاسخ سرور بیش از حد مجاز است."
            code == "EMPTY_RESPONSE" -> "پاسخ سرور خالی بود."
            code == "NETWORK_UNREACHABLE" -> "خطا در اتصال به سرور منابع."
            code.startsWith("HTTP_") -> "پاسخ ناموفق از سرور (${code.replace('_', ' ')})"
            code.startsWith("PARTIAL_FETCH_ERROR:") -> {
                val n = code.substringAfter(":")
                "$n منبع بروزرسانی نشد؛ نسخه ذخیره‌شده حفظ شد."
            }
            else -> "خطا در همگام‌سازی منابع."
        }
    },
    refreshSourceSuccess = "منبع با موفقیت بروزرسانی شد.",
    refreshSourceFailed = "خطا در دریافت منبع؛ سرورهای قبلی حفظ شدند.",
    timeJustNow = "لحظاتی پیش",
    timeMinutesAgo = { "$it دقیقه پیش" },
    timeHoursAgo = { "$it ساعت پیش" },
)

val EnglishStrings = AppStrings(
    language = AppLanguage.ENGLISH,
    appTitle = "Avatar Ping Free VPN",
    appSubtitle = "V2Ray / Xray Subscription Client",
    navHome = "Home",
    navServers = "Servers",
    navSources = "Sources",
    navSettings = "Settings",
    navPayments = "Payments",
    statusNotInstalled = "VPN core not installed",
    statusDisconnected = "Disconnected",
    statusConnecting = "Connecting…",
    statusConnected = "Connected",
    statusError = "Error",
    connectButtonLabel = "Connect",
    disconnectButtonLabel = "Disconnect",
    coreNotInstalledHint = "The selected VPN core could not load on this device.",
    coreNotInstalledBannerTitle = "VPN core unavailable",
    coreNotInstalledBannerBody = "Try the official APK or the other VPN core.",
    selectedServerLabel = "Selected Server",
    noServerSelected = "No server selected",
    selectServerCta = "Choose Server",
    lastUpdatedLabel = "Last Update",
    neverUpdated = "Not synced yet",
    updateNow = "Update",
    updating = "Syncing…",
    cachedServersCount = { "$it servers" },
    activeSourcesCount = { "$it active sources" },
    tcpPingLabel = "TCP ping",
    pingUntested = "Untested",
    pingTimeout = "Timeout",
    testSingleServer = "Test TCP ping",
    serversTitle = "Servers",
    searchPlaceholder = "Search name, country, or host…",
    testAll = "Test all",
    testingProgress = { done, total -> "Testing $done / $total" },
    sortByPing = "Sort by latency",
    groupedByLocation = "Grouped by location",
    unknownLocation = "Unknown",
    noServersTitle = "No cached servers",
    noServersBody = "Update remote sources or add your own HTTPS subscription link under Sources.",
    noSearchResults = "No servers match your search.",
    clearSearch = "Clear search",
    selectedBadge = "Selected",
    sourcesTitle = "Subscription Sources",
    addLocalSource = "Add local link",
    refreshAll = "Refresh all",
    remoteSourcesSection = "Remote Sources (Owner-Managed)",
    localSourcesSection = "Your Local Sources",
    remoteReadOnlyBadge = "Remote",
    localEditableBadge = "Local",
    noRemoteSourcesTitle = "No remote sources loaded",
    noRemoteSourcesBody = "SOURCES_URL in Config.kt is empty or unreachable. Your local sources stay untouched.",
    noLocalSourcesHint = "Add personal HTTPS subscription links here. Remote sync will never remove them.",
    sourceServersCount = { "$it configs" },
    deleteSourceTitle = "Remove local source",
    deleteSourceConfirm = { name -> "Remove \"$name\" and all servers imported from it?" },
    delete = "Remove",
    cancel = "Cancel",
    addSourceDialogTitle = "Add local subscription link",
    sourceNameLabel = "Source name",
    sourceNamePlaceholder = "e.g. Personal sub",
    sourceUrlLabel = "HTTPS URL",
    sourceUrlPlaceholder = "https://example.com/sub.txt",
    httpsOnlyHint = "Only HTTPS URLs are permitted.",
    save = "Add",
    invalidHttpsUrlError = "Please enter a valid HTTPS URL.",
    duplicateSourceUrlError = "This URL is already added.",
    sourceAddedSuccess = "Local source added.",
    sourceDeleted = "Local source removed.",
    remoteSourceErrorTag = "Sync error",
    cacheRetainedPrefix = "Cache kept: ",
    settingsTitle = "Settings",
    languageSection = "Language",
    languagePersian = "فارسی (RTL)",
    languageEnglish = "English (LTR)",
    syncSection = "Synchronization",
    autoUpdateTitle = "Auto-update on launch",
    autoUpdateSubtitle = "Refresh the default source when the app starts.",
    engineSection = "VPN Core Architecture",
    engineName = "Active engine",
    engineStateValue = "NotInstalledEngine (no native core)",
    engineReadmeHint = "See README.md for step-by-step AndroidLibXrayLite (libv2ray.aar) and tun2socks integration.",
    privacySection = "Privacy & Security",
    privacyTitle = "No ads, no analytics, no logging",
    privacyBody = "Zero ads or trackers. Configs and user traffic are never logged. Network requests require HTTPS.",
    aboutSection = "About",
    versionLabel = "Version",
    sourcesEndpointLabel = "Default source",
    sourcesNotConfigured = "Not configured",
    sourcesConfigured = "Configured (address hidden)",
    syncSuccessMessage = { count -> "Sync complete ($count active servers)" },
    vpnPermissionDenied = "VPN permission was denied.",
    vpnNotInstalledToast = "VPN core not installed",
    selectServerFirstToast = "Select a server first.",
    errorCodeMessage = { code ->
        when {
            code == "EMPTY_SOURCES_URL" -> "SOURCES_URL is empty."
            code == "INSECURE_URL" -> "Only HTTPS URLs are allowed."
            code == "INVALID_MANIFEST_JSON" -> "Remote sources JSON is invalid."
            code == "PAYLOAD_TOO_LARGE" -> "Response exceeded the size limit."
            code == "EMPTY_RESPONSE" -> "Server returned an empty response."
            code == "NETWORK_UNREACHABLE" -> "Unable to reach the sources endpoint."
            code.startsWith("HTTP_") -> "Server returned ${code.replace('_', ' ')}"
            code.startsWith("PARTIAL_FETCH_ERROR:") -> {
                val n = code.substringAfter(":")
                "$n source(s) failed to refresh; cache retained."
            }
            else -> "Failed to sync sources."
        }
    },
    refreshSourceSuccess = "Source refreshed.",
    refreshSourceFailed = "Failed to fetch source; previous cache kept.",
    timeJustNow = "Just now",
    timeMinutesAgo = { "$it min ago" },
    timeHoursAgo = { "$it hr ago" },
)

val LocalAppStrings = staticCompositionLocalOf { PersianStrings }

fun stringsFor(language: AppLanguage): AppStrings = when (language) {
    AppLanguage.PERSIAN -> PersianStrings
    AppLanguage.ENGLISH -> EnglishStrings
}

/** Fixed, localized diagnostic messages; never interpolate native exception details or server secrets. */
fun AppStrings.vpnFailureMessage(reason: VpnFailure): String =
    if (language == AppLanguage.PERSIAN) when (reason) {
        VpnFailure.SERVER_NOT_FOUND -> "سرور انتخاب‌شده در دسترس نیست؛ دوباره انتخاب کنید."
        VpnFailure.NETWORK -> "شبکهٔ اصلی گوشی در دسترس نیست؛ وای‌فای یا اینترنت همراه را بررسی کنید."
        VpnFailure.ENDPOINT_DNS -> "آدرس سرور روی شبکهٔ اصلی ترجمه نشد؛ سرور یا شبکهٔ دیگری را امتحان کنید."
        VpnFailure.CONFIGURATION -> "کانفیگ با هستهٔ انتخاب‌شده سازگار نیست. سرور یا هستهٔ دیگری را امتحان کنید."
        VpnFailure.TUN -> "ایجاد رابط VPN اندروید ناموفق بود. مجوز VPN را بررسی کنید."
        VpnFailure.CORE_START -> "راه‌اندازی هستهٔ VPN ناموفق بود. سرور یا هستهٔ دیگری را امتحان کنید."
        VpnFailure.TUN_BRIDGE -> "راه‌اندازی پل اتصال VPN ناموفق بود."
        VpnFailure.SERVICE -> "سرویس VPN اجرا نشد. دوباره امتحان کنید."
    } else when (reason) {
        VpnFailure.SERVER_NOT_FOUND -> "Selected server unavailable. Select it again."
        VpnFailure.NETWORK -> "No underlying network is available. Check Wi-Fi or mobile data."
        VpnFailure.ENDPOINT_DNS -> "The proxy endpoint could not be resolved on the underlying network."
        VpnFailure.CONFIGURATION -> "Configuration incompatible with the selected core. Try another server or core."
        VpnFailure.TUN -> "Android VPN interface could not be established. Check VPN permissions."
        VpnFailure.CORE_START -> "VPN core failed to start. Try another server or core."
        VpnFailure.TUN_BRIDGE -> "VPN tunnel bridge failed to start."
        VpnFailure.SERVICE -> "VPN service could not start. Please retry."
    }
